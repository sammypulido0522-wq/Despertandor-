package com.samuel.despertador

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.Instant
import java.time.ZoneId

/**
 * Programa las alarmas con AlarmManager.setAlarmClock, el método más confiable de Android:
 * despierta al celular aunque esté en ahorro de batería (Doze) y muestra el ícono de alarma.
 *
 * Cada alarma usa varias "ranuras" (slots), cada una con su propio PendingIntent:
 *   1, 2, 3 = etapas de la alarma
 *   4       = silenciar sola si nadie la apaga
 *   5       = continuar (después de posponer o de un reinicio mientras sonaba)
 *   6, 7    = comprobaciones de que sigues despierto (5 y 10 min después de apagarla)
 */
object Scheduler {
    private const val TAG = "Despertador"

    const val EXTRA_ID = "id"
    const val EXTRA_STAGE = "stage"
    const val EXTRA_KIND = "kind"

    const val KIND_STAGE = "stage"
    const val KIND_TIMEOUT = "timeout"
    const val KIND_CONTINUE = "continue"
    const val KIND_CHECK = "check"

    const val SLOT_TIMEOUT = 4
    const val SLOT_CONTINUE = 5
    const val SLOT_CHECK1 = 6
    const val SLOT_CHECK2 = 7

    private fun am(ctx: Context): AlarmManager = ctx.getSystemService(AlarmManager::class.java)

    private fun firePi(ctx: Context, alarmId: Int, slot: Int, kind: String, stage: Int, create: Boolean): PendingIntent? {
        val i = Intent(ctx, AlarmReceiver::class.java).apply {
            action = "com.samuel.despertador.FIRE.$alarmId.$slot"
            putExtra(EXTRA_ID, alarmId)
            putExtra(EXTRA_STAGE, stage)
            putExtra(EXTRA_KIND, kind)
        }
        val flags = PendingIntent.FLAG_IMMUTABLE or
            (if (create) PendingIntent.FLAG_UPDATE_CURRENT else PendingIntent.FLAG_NO_CREATE)
        return PendingIntent.getBroadcast(ctx, alarmId * 10 + slot, i, flags)
    }

    private fun showPi(ctx: Context): PendingIntent =
        PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    /** Programa una ranura a una hora exacta. */
    fun scheduleAt(ctx: Context, alarmId: Int, slot: Int, kind: String, stage: Int, atMillis: Long) {
        val pi = firePi(ctx, alarmId, slot, kind, stage, true) ?: return
        val am = am(ctx)
        try {
            if (slot == SLOT_TIMEOUT) {
                // El "silenciar sola" no necesita mostrarse como próxima alarma.
                am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
            } else {
                am.setAlarmClock(AlarmManager.AlarmClockInfo(atMillis, showPi(ctx)), pi)
            }
        } catch (e: SecurityException) {
            // Sin permiso de alarma exacta (no debería pasar con USE_EXACT_ALARM): mejor alternativa posible.
            Log.w(TAG, "Sin permiso de alarma exacta", e)
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, atMillis, pi)
        }
    }

    private fun cancelSlot(ctx: Context, alarmId: Int, slot: Int) {
        val pi = firePi(ctx, alarmId, slot, KIND_STAGE, 0, false) ?: return
        am(ctx).cancel(pi)
        pi.cancel()
    }

    /** Cancela todo lo de una alarma (por ejemplo, cuando el usuario la borra o la desactiva). */
    fun cancelAll(ctx: Context, alarmId: Int) {
        for (slot in 1..SLOT_CHECK2) cancelSlot(ctx, alarmId, slot)
    }

    /** Cancela la escalada en curso (etapas 2 y 3, silenciar y continuar), sin tocar la próxima vez que suene. */
    fun cancelSession(ctx: Context, alarmId: Int) {
        for (slot in 2..SLOT_CONTINUE) cancelSlot(ctx, alarmId, slot)
    }

    /** Programa las 2 comprobaciones de despertar (5 y 10 min; en la prueba, 1 y 2 min). */
    fun scheduleChecks(ctx: Context, alarmId: Int, test: Boolean, now: Long = System.currentTimeMillis()) {
        val step = if (test) 60_000L else 5 * 60_000L
        scheduleAt(ctx, alarmId, SLOT_CHECK1, KIND_CHECK, 1, now + step)
        scheduleAt(ctx, alarmId, SLOT_CHECK2, KIND_CHECK, 2, now + 2 * step)
    }

    /** Cancela la alarma y su escalada, pero no las comprobaciones de despertar. */
    fun cancelAlarmOnly(ctx: Context, alarmId: Int) {
        for (slot in 1..SLOT_CONTINUE) cancelSlot(ctx, alarmId, slot)
    }

    fun cancelChecks(ctx: Context, alarmId: Int) {
        cancelSlot(ctx, alarmId, SLOT_CHECK1)
        cancelSlot(ctx, alarmId, SLOT_CHECK2)
    }

    /** Próxima hora en la que debe sonar la alarma, o null si ya no va a sonar. */
    fun nextTrigger(a: Alarm, now: Long = System.currentTimeMillis()): Long? {
        if (a.oneShotAt > 0) return if (a.oneShotAt > now) a.oneShotAt else null
        val zone = ZoneId.systemDefault()
        var date = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        for (i in 0..7) {
            val candidate = date.atTime(a.hour, a.minute).atZone(zone)
            val millis = candidate.toInstant().toEpochMilli()
            val dow = candidate.dayOfWeek.value // 1 = lunes ... 7 = domingo
            if (millis > now && (a.days.isEmpty() || dow in a.days)) return millis
            date = date.plusDays(1)
        }
        return null
    }

    /** Programa la etapa 1 de la próxima vez que debe sonar la alarma. */
    fun scheduleAlarm(ctx: Context, a: Alarm, from: Long = System.currentTimeMillis()): Long? {
        if (!a.enabled) {
            cancelSlot(ctx, a.id, 1)
            return null
        }
        val t = nextTrigger(a, from) ?: return null
        scheduleAt(ctx, a.id, 1, KIND_STAGE, 1, t)
        return t
    }

    /**
     * Cuando suena una etapa, deja programadas las siguientes.
     * Así, aunque Android cierre la app, la siguiente etapa la vuelve a abrir.
     */
    fun scheduleFollowing(ctx: Context, a: Alarm, stage: Int, now: Long) {
        val step = a.stepMinutes * 60_000L
        for (s in stage + 1..3) {
            scheduleAt(ctx, a.id, s, KIND_STAGE, s, now + step * (s - stage))
        }
        val stage3At = now + step * (3 - stage).coerceAtLeast(0)
        scheduleAt(ctx, a.id, SLOT_TIMEOUT, KIND_TIMEOUT, 0, stage3At + a.capMinutes * 60_000L)
    }

    /**
     * Vuelve a programar todo: se usa al abrir la app, al reiniciar el celular,
     * al cambiar la hora o al actualizar la app.
     */
    fun rescheduleAll(ctx: Context, resumeRinging: Boolean) {
        val now = System.currentTimeMillis()
        var ringing = Store.ringing(ctx)
        if (ringing != null && now - ringing.startedAt > 2 * 60 * 60_000L) {
            // Un estado de hace más de 2 horas es basura (por ejemplo, la app se cerró a la fuerza).
            Store.clearRinging(ctx)
            ringing = null
        }
        for (a in Store.alarms(ctx)) {
            if (!a.enabled) continue
            if (scheduleAlarm(ctx, a, now) == null && a.days.isEmpty() && ringing?.alarmId != a.id) {
                // Alarma de una sola vez que ya pasó (por ejemplo, el celular estaba apagado).
                Store.upsert(ctx, a.copy(enabled = false))
            }
        }
        if (resumeRinging && ringing != null && Store.get(ctx, ringing.alarmId) != null) {
            // El celular se reinició mientras la alarma sonaba o estaba pospuesta: que siga.
            val at = if (ringing.snoozedUntil > now) ringing.snoozedUntil else now + 5_000L
            scheduleAt(ctx, ringing.alarmId, SLOT_CONTINUE, KIND_CONTINUE, ringing.stage, at)
        }
    }
}
