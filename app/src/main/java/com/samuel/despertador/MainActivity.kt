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
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import android.widget.ToggleButton
import java.time.Instant
import java.time.ZoneId

/** Pantalla principal: próxima alarma, lista de alarmas, configuración y prueba. */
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

    private lateinit var nextTime: TextView
    private lateinit var nextAmPm: TextView
    private lateinit var nextWhen: TextView
    private lateinit var listBox: LinearLayout
    private lateinit var checksBox: LinearLayout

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

        // Encabezado de colores con la próxima alarma
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = gradient()
            elevation = dp(4).toFloat()
            setPadding(dp(20), dp(20), dp(20), dp(22))
        }
        header.addView(label("⏰ Despertador", 24f, Colors.WHITE, true).apply { gravity = Gravity.CENTER })
        header.addView(label("Para los de sueño pesado", 14f, Colors.MUTED).apply { gravity = Gravity.CENTER }, lp(top = dp(2)))
        header.addView(label("PRÓXIMA ALARMA", 12f, Colors.ACCENT, true).apply { gravity = Gravity.CENTER }, lp(top = dp(18)))
        nextTime = digital("--:--", 58f)
        header.addView(nextTime, lp(top = dp(8)))
        nextAmPm = label("", 18f, Colors.ACCENT, true).apply { gravity = Gravity.CENTER }
        header.addView(nextAmPm, lp(top = dp(4)))
        nextWhen = label("", 15f, Colors.WHITE).apply { gravity = Gravity.CENTER }
        header.addView(nextWhen, lp(top = dp(2)))
        col.addView(header, lp(top = dp(4)))

        // Botones principales
        val buttons = row()
        buttons.addView(pill("+ Nueva alarma") { showEditor(null) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(
            pill("Probar (1 min)", filled = false) { startTest() },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(10) }
        )
        col.addView(buttons, lp(top = dp(16)))

        // Mis alarmas
        col.addView(section("Mis alarmas"), lp(top = dp(24)))
        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(listBox)

        // Configuración
        col.addView(section("Configuración"), lp(top = dp(24)))
        checksBox = card()
        col.addView(checksBox, lp(top = dp(10)))

        val lock = card()
        lock.addView(label("🔒 Que no puedan apagar el celular", 16f, Colors.WHITE, true))
        lock.addView(
            label(
                "Opcional. Con esto, para apagar el celular desde la pantalla bloqueada hay que poner tu contraseña. " +
                    "Y si alguien lo reinicia, la alarma vuelve a sonar sola al prender.",
                13f, Colors.MUTED
            ),
            lp(top = dp(4))
        )
        lock.addView(pill("Cómo activarlo") { showPowerLockHelp() }, lp(w = LinearLayout.LayoutParams.WRAP_CONTENT, top = dp(10)))
        col.addView(lock, lp(top = dp(12)))

        // Cómo funciona (se abre y se cierra)
        val how = card()
        val howTitle = label("Cómo funciona  ▾", 16f, Colors.TEXT, true)
        val howBody = label(
            "• Etapa 1: tono suave que sube poco a poco.\n" +
                "• Etapa 2 (a los 10 min): más fuerte.\n" +
                "• Etapa 3 (a los 20 min): volumen máximo y vibración.\n" +
                "• Si nadie la apaga, se silencia sola 15 min después y te avisa.\n" +
                "• Puedes posponer 2 veces; al volver sigue en la misma etapa.\n" +
                "• Al terminar, el volumen de alarma vuelve a como lo tenías.",
            14f, Colors.MUTED
        ).apply { visibility = View.GONE }
        how.addView(howTitle)
        how.addView(howBody, lp(top = dp(8)))
        how.setOnClickListener {
            val open = howBody.visibility != View.VISIBLE
            howBody.visibility = if (open) View.VISIBLE else View.GONE
            howTitle.text = if (open) "Cómo funciona  ▴" else "Cómo funciona  ▾"
        }
        col.addView(how, lp(top = dp(16)))

        col.addView(
            label("Esta app ayuda a despertar, pero no reemplaza a un médico si tienes un problema de sueño.", 12f, Colors.MUTED)
                .apply { gravity = Gravity.CENTER },
            lp(top = dp(16))
        )

        setContentView(scroll)
    }

    private fun refresh() {
        val alarms = Store.alarms(this)

        // Próxima alarma
        val next = alarms.filter { it.enabled }.mapNotNull { Scheduler.nextTrigger(it) }.minOrNull()
        if (next == null) {
            nextTime.text = "--:--"
            nextAmPm.text = ""
            nextWhen.text = "Sin alarmas activas. Toca «+ Nueva alarma»."
        } else {
            val z = Instant.ofEpochMilli(next).atZone(ZoneId.systemDefault())
            val (t, ampm) = Fmt.parts(z.hour, z.minute)
            nextTime.text = t
            nextAmPm.text = ampm
            nextWhen.text = Fmt.dayAndTime(this, next).substringBefore(" ") + " · " + Fmt.inHowLong(next)
        }

        // Lista de alarmas
        listBox.removeAllViews()
        if (alarms.isEmpty()) {
            val empty = card()
            empty.addView(label("Todavía no tienes alarmas.", 15f, Colors.MUTED).apply { gravity = Gravity.CENTER })
            listBox.addView(empty, lp(top = dp(10)))
        }
        for (a in alarms) listBox.addView(alarmRow(a), lp(top = dp(10)))

        // Configuración
        checksBox.removeAllViews()
        val checks = checks()
        val pending = checks.count { !it.ok }
        if (pending == 0) {
            checksBox.addView(label("✅ Todo listo para que suene siempre", 16f, Colors.OK, true))
            return
        }
        checksBox.addView(label("⚠️ Falta configurar $pending cosa(s)", 16f, Colors.WARN, true))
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
            checksBox.addView(r, lp(top = dp(12)))
        }
    }

    private fun alarmRow(a: Alarm): LinearLayout {
        val c = card()
        val on = a.enabled
        val (time, ampm) = Fmt.parts(a.hour, a.minute)

        // Hora grande + a. m./p. m. + interruptor
        val top = row()
        val timeBox = row()
        timeBox.addView(
            digital(time, 34f, if (on) Colors.WHITE else Colors.MUTED, if (on) Colors.ACCENT else 0x00000000)
                .apply { gravity = Gravity.START or Gravity.CENTER_VERTICAL }
        )
        timeBox.addView(
            label(ampm, 16f, if (on) Colors.ACCENT else Colors.MUTED, true),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(6) }
        )
        top.addView(timeBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val sw = colorSwitch().apply {
            isChecked = on
            setOnCheckedChangeListener { _, checked -> toggle(a, checked) }
        }
        top.addView(sw)
        c.addView(top)

        // Días de la semana
        if (a.days.isEmpty() || a.isTest) {
            c.addView(label(if (a.isTest) "Prueba · etapas cada 1 min" else "Una sola vez", 14f, Colors.MUTED), lp(top = dp(4)))
        } else {
            val days = row()
            for (d in 1..7) {
                days.addView(
                    dayChip(Fmt.shortDay(d - 1), d in a.days),
                    LinearLayout.LayoutParams(dp(30), dp(30)).apply { rightMargin = dp(6) }
                )
            }
            c.addView(days, lp(top = dp(6)))
        }

        // Nombre y reto
        val info = buildString {
            if (a.label.isNotBlank() && !a.isTest) append("${a.label} · ")
            append(Fmt.difficultyName(a.difficulty))
            if (a.difficulty > 0) append(" · ${a.problems} operación" + if (a.problems > 1) "es" else "")
            if (a.wakeCheck) append(" · comprueba que despiertes")
        }
        c.addView(label(info, 14f, Colors.MUTED), lp(top = dp(8)))
        if (on) {
            Scheduler.nextTrigger(a)?.let {
                c.addView(label("Suena ${Fmt.dayAndTime(this, it)} (${Fmt.inHowLong(it)})", 14f, Colors.ACCENT, true), lp(top = dp(4)))
            }
        }

        // Editar y borrar
        val actions = row()
        if (!a.isTest) actions.addView(pill("Editar", filled = false) { showEditor(a) })
        actions.addView(
            pill("Borrar", filled = false, color = Colors.DANGER) { confirmDelete(a) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = if (a.isTest) 0 else dp(8)
            }
        )
        c.addView(actions, lp(top = dp(12)))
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
                "1. En la pantalla que se abre, toca «+» o «Añadir».\n" +
                    "2. Busca «${getString(R.string.app_name)}» y márcala.\n" +
                    "3. Vuelve aquí y toca «Ya lo hice».\n\n" +
                    "Si no aparece en la lista, entra a Ajustes > Aplicaciones > ${getString(R.string.app_name)} > Batería " +
                    "y elige «Sin restricciones»; con eso también queda protegida."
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

    private fun showPowerLockHelp() {
        val samsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true)
        val steps = if (samsung) {
            "En tu Samsung:\n\n" +
                "1. Abre Ajustes > Pantalla de bloqueo y AOD.\n" +
                "2. Toca «Ajustes de bloqueo seguro» y pon tu contraseña.\n" +
                "3. Activa «Bloquear red y seguridad».\n\n" +
                "Desde ahí, para apagar el celular con la pantalla bloqueada te pedirá tu contraseña.\n\n" +
                "Ojo: ninguna app puede impedir del todo que se apague (por ejemplo, si se acaba la batería o se fuerza el reinicio). " +
                "Si se reinicia, la alarma vuelve a sonar sola. Y las llamadas de emergencia siempre funcionan."
        } else {
            "Busca en Ajustes una opción como «Requerir desbloqueo para apagar» o «Bloquear red y seguridad» y actívala. " +
                "El nombre cambia según la marca del celular."
        }
        AlertDialog.Builder(this)
            .setTitle("Que no puedan apagar el celular")
            .setMessage(steps)
            .setPositiveButton("Abrir Ajustes") { _, _ ->
                open(Intent(Settings.ACTION_SECURITY_SETTINGS), Intent(Settings.ACTION_SETTINGS))
            }
            .setNegativeButton("Cerrar", null)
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
        // false = reloj de 12 horas con a. m. y p. m.
        TimePickerDialog(this, { _, h, m -> showDetails(existing, h, m) }, h0, m0, false).show()
    }

    private fun showDetails(existing: Alarm?, h: Int, m: Int) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(8), dp(22), 0)
        }

        val name = EditText(this).apply {
            hint = "Nombre (opcional), ej.: Universidad"
            setText(existing?.label ?: "")
            setTextColor(Colors.TEXT)
            setHintTextColor(Colors.MUTED)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        box.addView(name)

        // Días
        box.addView(label("Repetir", 15f, Colors.TEXT, true), lp(top = dp(14)))
        box.addView(label("Si no marcas ningún día, suena una sola vez.", 13f, Colors.MUTED))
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
            pill("Todos", filled = false) { toggles.forEach { it.isChecked = true } },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { leftMargin = dp(8) }
        )
        box.addView(quick, lp(top = dp(8)))

        // Reto para apagarla
        box.addView(label("Para apagarla", 15f, Colors.TEXT, true), lp(top = dp(16)))
        val levels = listOf(
            "Sin reto: solo un botón",
            "Fácil: sumas pequeñas (4 + 7)",
            "Media: sumas más grandes (23 + 8)",
            "Difícil: con multiplicación (7 × 8 + 5)"
        )
        val levelGroup = RadioGroup(this)
        val levelButtons = levels.mapIndexed { i, text ->
            RadioButton(this).apply {
                id = View.generateViewId()
                this.text = text
                setTextColor(Colors.TEXT)
                isChecked = i == (existing?.difficulty ?: 1)
            }
        }
        levelButtons.forEach { levelGroup.addView(it) }
        box.addView(levelGroup)

        val countTitle = label("¿Cuántas operaciones?", 15f, Colors.TEXT, true)
        box.addView(countTitle, lp(top = dp(12)))
        val countGroup = RadioGroup(this).apply { orientation = RadioGroup.HORIZONTAL }
        val countButtons = (1..3).map { n ->
            RadioButton(this).apply {
                id = View.generateViewId()
                text = "$n"
                setTextColor(Colors.TEXT)
                isChecked = n == (existing?.problems ?: 2)
            }
        }
        countButtons.forEach {
            countGroup.addView(it, RadioGroup.LayoutParams(0, RadioGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        box.addView(countGroup)

        fun updateCountVisibility() {
            val noChallenge = levelButtons[0].isChecked
            countTitle.visibility = if (noChallenge) View.GONE else View.VISIBLE
            countGroup.visibility = if (noChallenge) View.GONE else View.VISIBLE
        }
        levelGroup.setOnCheckedChangeListener { _, _ -> updateCountVisibility() }
        updateCountVisibility()

        // Comprobación de que sigues despierto
        box.addView(label("Después de apagarla", 15f, Colors.TEXT, true), lp(top = dp(16)))
        val wakeBox = CheckBox(this).apply {
            text = "Comprobar que sigo despierto a los 5 y 10 minutos (suena fuerte, dice la hora y hay que encontrar un botón escondido)"
            setTextColor(Colors.TEXT)
            isChecked = existing?.wakeCheck ?: true
        }
        box.addView(wakeBox)

        AlertDialog.Builder(this)
            .setTitle("Alarma de las ${Fmt.hm(this, h, m)}")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Guardar") { _, _ ->
                val days = toggles.mapIndexedNotNull { i, t -> if (t.isChecked) i + 1 else null }.toSet()
                val difficulty = levelButtons.indexOfFirst { it.isChecked }.coerceAtLeast(0)
                val problems = (countButtons.indexOfFirst { it.isChecked } + 1).coerceIn(1, 3)
                val base = existing ?: Alarm(id = Store.nextId(this), hour = h, minute = m)
                val a = base.copy(
                    hour = h, minute = m, days = days, label = name.text.toString().trim(),
                    difficulty = difficulty, problems = problems, wakeCheck = wakeBox.isChecked,
                    enabled = true, oneShotAt = 0L, isTest = false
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
            difficulty = 1, problems = 2, stepMinutes = 1, capMinutes = 2, oneShotAt = at, isTest = true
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
                    "Para apagarla resuelve 2 sumas fáciles. Si no la apagas, se silencia sola a los 5 minutos.\n\n" +
                    "Después de apagarla, al minuto 1 y al minuto 2 suena la comprobación: dice la hora en voz alta " +
                    "y tienes que encontrar el botón escondido y mantenerlo presionado."
            )
            .setPositiveButton("Entendido", null)
            .show()
    }

    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}
