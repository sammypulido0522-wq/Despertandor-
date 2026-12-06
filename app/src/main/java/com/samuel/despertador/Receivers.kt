package com.samuel.despertador

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Recibe cada etapa de la alarma desde AlarmManager y enciende el servicio que suena. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val id = intent.getIntExtra(Scheduler.EXTRA_ID, -1)
        val stage = intent.getIntExtra(Scheduler.EXTRA_STAGE, 1).coerceIn(1, 3)
        val kind = intent.getStringExtra(Scheduler.EXTRA_KIND) ?: Scheduler.KIND_STAGE
        if (id < 0) return

        if (kind == Scheduler.KIND_TIMEOUT) {
            // Nadie apagó la alarma: se silencia sola y avisa con una notificación.
            AlarmService.send(ctx, AlarmService.ACTION_TIMEOUT)
            return
        }

        if (kind == Scheduler.KIND_CHECK) {
            // Comprobación de que sigues despierto. Si en este momento suena otra alarma, se salta.
            if (Store.ringing(ctx) != null) return
            AlarmService.startCheck(ctx, id, intent.getIntExtra(Scheduler.EXTRA_STAGE, 1))
            return
        }

        val alarm = Store.get(ctx, id) ?: return
        val now = System.currentTimeMillis()
        val current = Store.ringing(ctx)

        if (kind == Scheduler.KIND_STAGE && stage == 1) {
            // Empieza una alarma nueva.
            if (alarm.days.isEmpty()) {
                Store.upsert(ctx, alarm.copy(enabled = false))       // suena una sola vez
            } else {
                Scheduler.scheduleAlarm(ctx, alarm, now + 60_000L)    // deja lista la próxima vez
            }
            if (current == null || current.alarmId != id) {
                if (current != null) Scheduler.cancelSession(ctx, current.alarmId)
                Store.saveRinging(ctx, Ringing(id, 1, -1, 0, 0L, now))
            }
        } else if (current == null || current.alarmId != id) {
            // Etapa de una alarma que ya se apagó: no hacer nada.
            if (kind == Scheduler.KIND_STAGE) return
            Store.saveRinging(ctx, Ringing(id, stage, -1, 0, 0L, now))
        } else if (current.snoozedUntil > 0) {
            if (kind != Scheduler.KIND_CONTINUE) return
            Store.saveRinging(ctx, current.copy(snoozedUntil = 0L))   // terminó el "posponer"
        }

        Scheduler.scheduleFollowing(ctx, alarm, stage, now)
        AlarmService.startStage(ctx, id, stage)
    }
}

/** Vuelve a programar las alarmas al reiniciar, cambiar la hora o actualizar la app. */
class RescheduleReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val boot = intent.action == Intent.ACTION_BOOT_COMPLETED ||
            intent.action == Intent.ACTION_LOCKED_BOOT_COMPLETED
        Scheduler.rescheduleAll(ctx, resumeRinging = boot)
    }
}
