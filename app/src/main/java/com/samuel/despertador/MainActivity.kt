package com.samuel.despertador

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.AlertDialog
import android.app.NotificationManager
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.InputType
import android.text.format.DateFormat
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast
import android.widget.ToggleButton
import java.time.Instant
import java.time.ZoneId

/** Pantalla principal: revisión de permisos, lista de alarmas, crear, editar y probar. */
class MainActivity : Activity() {

    private class Check(
        val ok: Boolean,
        val title: String,
        val detail: String,
        val fixLabel: String,
        val extraLabel: String? = null,
        val extra: (() -> Unit)? = null,
        val fix: () -> Unit
    )

    private lateinit var checksBox: LinearLayout
    private lateinit var listBox: LinearLayout
    private lateinit var nextText: android.widget.TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AlarmService.ensureChannels(this)
        buildUi()
        if (Build.VERSION.SDK_INT >= 33 && !Store.flag(this, "notif_asked") &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            Store.setFlag(this, "notif_asked", true)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
    }

    override fun onResume() {
        super.onResume()
        Scheduler.rescheduleAll(this, resumeRinging = false)
        refresh()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refresh()
    }

    // ---------- Interfaz ----------

    private fun buildUi() {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Colors.BG)
            addView(col)
            padForSystemBars(dp(16))
        }

        col.addView(label("⏰ Despertador", 28f, Colors.TEXT, true), lp(top = dp(8)))
        col.addView(label("Para los que tienen el sueño pesado: suena, a los 10 min suena más duro y a los 20 min al máximo con vibración.", 14f, Colors.MUTED), lp(top = dp(4)))
        nextText = label("", 16f, Colors.ACCENT, true)
        col.addView(nextText, lp(top = dp(12)))

        checksBox = card()
        col.addView(checksBox, lp(top = dp(16)))

        val buttons = row()
        buttons.addView(pill("+ Nueva alarma") { showEditor(null) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(
            pill("Probar (1 min)", filled = false) { startTest() },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) }
        )
        col.addView(buttons, lp(top = dp(16)))

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(listBox, lp(top = dp(4)))

        val how = card()
        how.addView(label("Cómo funciona", 16f, Colors.TEXT, true))
        how.addView(
            label(
                "• Etapa 1: tono suave que sube poco a poco.\n" +
                    "• Etapa 2 (a los 10 min): más fuerte.\n" +
                    "• Etapa 3 (a los 20 min): volumen máximo y vibración.\n" +
                    "• Si nadie la apaga, se silencia sola 15 min después y te avisa.\n" +
                    "• Puedes posponer 2 veces; al volver sigue en la misma etapa, no empieza de cero.\n" +
                    "• Al terminar, el volumen de alarma vuelve a como lo tenías.",
                14f, Colors.MUTED
            ),
            lp(top = dp(6))
        )
        col.addView(how, lp(top = dp(20)))
        col.addView(label("Esta app ayuda a despertar, pero no reemplaza a un médico si tienes un problema de sueño.", 12f, Colors.MUTED), lp(top = dp(12)))

        setContentView(scroll)
    }

    private fun refresh() {
        // Revisión de permisos
        checksBox.removeAllViews()
        val checks = checks()
        val pending = checks.count { !it.ok }
        checksBox.addView(
            label(
                if (pending == 0) "✅ Todo listo para que suene siempre" else "⚠️ Falta configurar $pending cosa(s)",
                16f, if (pending == 0) Colors.OK else Colors.WARN, true
            )
        )
        for (c in checks) {
            val r = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            r.addView(label((if (c.ok) "✅ " else "⚠️ ") + c.title, 15f, Colors.TEXT, true))
            if (!c.ok) {
                r.addView(label(c.detail, 13f, Colors.MUTED))
                val actions = row()
                actions.addView(pill(c.fixLabel) { c.fix() })
                val extra = c.extra
                if (c.extraLabel != null && extra != null) {
                    actions.addView(
                        pill(c.extraLabel, filled = false) { extra() },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) }
                    )
                }
                r.addView(actions, lp(top = dp(6)))
            }
            checksBox.addView(r, lp(top = dp(10)))
        }

        // Lista de alarmas
        listBox.removeAllViews()
        val alarms = Store.alarms(this)
        if (alarms.isEmpty()) {
            listBox.addView(label("Todavía no tienes alarmas. Toca «+ Nueva alarma».", 15f, Colors.MUTED).apply { gravity = Gravity.CENTER }, lp(top = dp(24)))
        }
        for (a in alarms) listBox.addView(alarmRow(a), lp(top = dp(12)))

        // Próxima alarma
        val next = alarms.filter { it.enabled }.mapNotNull { Scheduler.nextTrigger(it) }.minOrNull()
        nextText.text = if (next == null) "No hay alarmas activas" else
            "Próxima: ${Fmt.dayAndTime(this, next)} (${Fmt.inHowLong(next)})"
    }

    private fun alarmRow(a: Alarm): LinearLayout {
        val c = card()
        val top = row()
        top.addView(
            label(Fmt.hm(this, a.hour, a.minute), 34f, if (a.enabled) Colors.TEXT else Colors.MUTED, true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val sw = Switch(this).apply {
            isChecked = a.enabled
            setOnCheckedChangeListener { _, on -> toggle(a, on) }
        }
        top.addView(sw)
        c.addView(top)

        val info = buildString {
            append(if (a.isTest) "Prueba · etapas cada 1 min" else Fmt.days(a.days))
            if (a.label.isNotBlank() && !a.isTest) append(" · ${a.label}")
            append(if (a.challenge) " · con reto" else " · sin reto")
        }
        c.addView(label(info, 14f, Colors.MUTED))
        if (a.enabled) {
            Scheduler.nextTrigger(a)?.let {
                c.addView(label("Suena ${Fmt.dayAndTime(this, it)} (${Fmt.inHowLong(it)})", 14f, Colors.ACCENT), lp(top = dp(4)))
            }
        }

        val actions = row()
        if (!a.isTest) actions.addView(pill("Editar", filled = false) { showEditor(a) })
        actions.addView(
            pill("Borrar", filled = false, color = Colors.DANGER) { confirmDelete(a) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = if (a.isTest) 0 else dp(8)
            }
        )
        c.addView(actions, lp(top = dp(10)))
        return c
    }

    // ---------- Permisos ----------

    private fun checks(): List<Check> {
        val list = mutableListOf<Check>()
        val nm = getSystemService(NotificationManager::class.java)
        val channelOk = (nm.getNotificationChannel(AlarmService.CHANNEL_RING)?.importance
            ?: NotificationManager.IMPORTANCE_HIGH) != NotificationManager.IMPORTANCE_NONE
        list += Check(
            nm.areNotificationsEnabled() && channelOk, "Notificaciones",
            "Sin esto la alarma no puede aparecer ni sonar bien.", "Permitir"
        ) { fixNotifications() }

        if (Build.VERSION.SDK_INT >= 34) {
            list += Check(
                nm.canUseFullScreenIntent(), "Pantalla completa",
                "Para que la alarma salga encima de la pantalla bloqueada.", "Activar"
            ) {
                open(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
            }
        }

        if (Build.VERSION.SDK_INT >= 31) {
            val am = getSystemService(AlarmManager::class.java)
            list += Check(
                am.canScheduleExactAlarms(), "Alarmas exactas",
                "Para que suene a la hora exacta.", "Activar"
            ) {
                open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
            }
        }

        val pm = getSystemService(PowerManager::class.java)
        list += Check(
            pm.isIgnoringBatteryOptimizations(packageName), "Batería sin restricciones",
            "Para que el ahorro de batería no duerma la app.", "Permitir"
        ) { fixBattery() }

        if (Build.MANUFACTURER.equals("samsung", ignoreCase = true)) {
            list += Check(
                ok = Store.flag(this, "samsung_ok"),
                title = "Samsung: «Apps que nunca se suspenden»",
                detail = "Es lo más importante en Samsung: si no, el celular puede dormir la app después de unos días y la alarma no suena.",
                fixLabel = "Abrir ajustes",
                extraLabel = "Ya lo hice",
                extra = { Store.setFlag(this, "samsung_ok", true); refresh() },
                fix = { openSamsung() }
            )
        }
        return list
    }

    private fun open(intent: Intent, fallback: Intent? = null) {
        try {
            startActivity(intent)
            return
        } catch (e: Exception) {
        }
        try {
            startActivity(fallback ?: Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        } catch (e: Exception) {
            toast("Abre Ajustes > Aplicaciones > ${getString(R.string.app_name)}")
        }
    }

    private fun fixNotifications() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
            shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        } else {
            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
    }

    private fun fixBattery() {
        open(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        )
    }

    private fun openSamsung() {
        AlertDialog.Builder(this)
            .setTitle("Apps que nunca se suspenden")
            .setMessage(
                "1. En la pantalla que se abre, toca «+» o «Agregar».\n" +
                    "2. Busca «${getString(R.string.app_name)}» y márcala.\n" +
                    "3. Vuelve aquí y toca «Ya lo hice».\n\n" +
                    "Si no se abre esa pantalla, ve a Ajustes > Batería > Límites de uso en segundo plano > Apps que nunca se suspenden."
            )
            .setPositiveButton("Abrir") { _, _ ->
                val samsung = Intent("com.samsung.android.sm.ACTION_OPEN_CHECKABLE_LISTACTIVITY")
                    .setPackage("com.samsung.android.lool")
                    .putExtra("activity_type", 2)
                open(samsung)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    // ---------- Alarmas ----------

    private fun toggle(a: Alarm, on: Boolean) {
        val updated = a.copy(enabled = on)
        Store.upsert(this, updated)
        val t = Scheduler.scheduleAlarm(this, updated)
        if (on && t != null) toast("Sonará ${Fmt.dayAndTime(this, t)} (${Fmt.inHowLong(t)})")
        refresh()
    }

    private fun confirmDelete(a: Alarm) {
        AlertDialog.Builder(this)
            .setTitle("¿Borrar la alarma de las ${Fmt.hm(this, a.hour, a.minute)}?")
            .setPositiveButton("Borrar") { _, _ ->
                if (Store.ringing(this)?.alarmId == a.id) AlarmService.send(this, AlarmService.ACTION_DISMISS)
                Scheduler.cancelAll(this, a.id)
                Store.delete(this, a.id)
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun showEditor(existing: Alarm?) {
        val h0 = existing?.hour ?: 6
        val m0 = existing?.minute ?: 0
        TimePickerDialog(this, { _, h, m -> showDetails(existing, h, m) }, h0, m0, DateFormat.is24HourFormat(this)).show()
    }

    private fun showDetails(existing: Alarm?, h: Int, m: Int) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
        }
        val name = EditText(this).apply {
            hint = "Nombre (opcional), ej.: Universidad"
            setText(existing?.label ?: "")
            setTextColor(Colors.TEXT)
            setHintTextColor(Colors.MUTED)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        box.addView(name)

        box.addView(label("Repetir (si no marcas ningún día, suena una sola vez)", 14f, Colors.MUTED), lp(top = dp(12)))
        val dayRow = row()
        val toggles = (1..7).map { d ->
            ToggleButton(this).apply {
                val t = Fmt.shortDay(d - 1)
                textOn = t
                textOff = t
                text = t
                isChecked = existing?.days?.contains(d) == true
                minWidth = 0
                minimumWidth = 0
            }
        }
        toggles.forEach { dayRow.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)) }
        box.addView(dayRow, lp(top = dp(4)))

        val quick = row()
        quick.addView(pill("Lunes a viernes", filled = false) { toggles.forEachIndexed { i, t -> t.isChecked = i < 5 } })
        quick.addView(
            pill("Todos los días", filled = false) { toggles.forEach { it.isChecked = true } },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) }
        )
        box.addView(quick, lp(top = dp(8)))

        val challenge = CheckBox(this).apply {
            text = "Reto de matemáticas para apagarla (recomendado)"
            isChecked = existing?.challenge ?: true
            setTextColor(Colors.TEXT)
        }
        box.addView(challenge, lp(top = dp(12)))

        AlertDialog.Builder(this)
            .setTitle("Alarma de las ${Fmt.hm(this, h, m)}")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Guardar") { _, _ ->
                val days = toggles.mapIndexedNotNull { i, t -> if (t.isChecked) i + 1 else null }.toSet()
                val base = existing ?: Alarm(id = Store.nextId(this), hour = h, minute = m)
                val a = base.copy(
                    hour = h, minute = m, days = days, label = name.text.toString().trim(),
                    challenge = challenge.isChecked, enabled = true, oneShotAt = 0L, isTest = false
                )
                Store.upsert(this, a)
                val t = Scheduler.scheduleAlarm(this, a)
                if (t != null) toast("Sonará ${Fmt.dayAndTime(this, t)} (${Fmt.inHowLong(t)})")
                refresh()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Alarma de prueba: suena en 1 minuto y cada etapa dura 1 minuto, para probar todo rápido. */
    private fun startTest() {
        val ringingId = Store.ringing(this)?.alarmId
        Store.alarms(this).filter { it.isTest && it.id != ringingId }.forEach {
            Scheduler.cancelAll(this, it.id)
            Store.delete(this, it.id)
        }
        val at = System.currentTimeMillis() + 60_000L
        val z = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        val a = Alarm(
            id = Store.nextId(this), hour = z.hour, minute = z.minute, label = "Prueba",
            challenge = true, stepMinutes = 1, capMinutes = 2, oneShotAt = at, isTest = true
        )
        Store.upsert(this, a)
        Scheduler.scheduleAlarm(this, a)
        refresh()
        AlertDialog.Builder(this)
            .setTitle("Prueba programada")
            .setMessage(
                "Bloquea el celular ahora y déjalo quieto.\n\n" +
                    "• Minuto 1: etapa 1 (suave)\n" +
                    "• Minuto 2: etapa 2 (más fuerte)\n" +
                    "• Minuto 3: etapa 3 (máximo y vibración)\n\n" +
                    "Para apagarla resuelve las 2 operaciones. Si no la apagas, se silencia sola a los 5 minutos."
            )
            .setPositiveButton("Entendido", null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
