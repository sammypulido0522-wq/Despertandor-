package com.samuel.despertador

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.util.Locale
import kotlin.random.Random
import android.util.Log
import kotlin.math.ceil
import kotlin.math.max

/**
 * Cómo suena cada etapa.
 * volume: porcentaje del volumen de alarma del celular (nunca baja del que tenía el usuario).
 * rampFrom/rampMs: arranca más bajito y sube en ese tiempo, para no asustar de golpe.
 */
private data class StageSound(
    val soundRes: Int,
    val volume: Float,
    val rampFrom: Float,
    val rampMs: Long,
    val vibrate: Boolean
)

private fun stageSound(stage: Int): StageSound = when (stage) {
    1 -> StageSound(R.raw.tono_suave, 0.55f, 0.15f, 40_000L, false)
    2 -> StageSound(R.raw.tono_medio, 0.85f, 0.50f, 15_000L, false)
    else -> StageSound(R.raw.tono_fuerte, 1.00f, 0.80f, 4_000L, true)
}

/**
 * Servicio en primer plano que hace sonar la alarma.
 * En Android 17 es obligatorio: sin él, el sonido en segundo plano falla en silencio.
 */
class AlarmService : Service() {

    companion object {
        private const val TAG = "Despertador"
        const val ACTION_START = "com.samuel.despertador.START"
        const val ACTION_DISMISS = "com.samuel.despertador.DISMISS"
        const val ACTION_SNOOZE = "com.samuel.despertador.SNOOZE"
        const val ACTION_TIMEOUT = "com.samuel.despertador.TIMEOUT"
        const val ACTION_CHECK = "com.samuel.despertador.CHECK"
        const val ACTION_CHECK_OK = "com.samuel.despertador.CHECK_OK"

        /** Si nadie confirma la comprobación, se silencia sola después de este tiempo. */
        const val CHECK_MAX_MS = 10 * 60_000L

        fun startCheck(ctx: Context, alarmId: Int, n: Int) {
            val i = Intent(ctx, AlarmService::class.java)
                .setAction(ACTION_CHECK)
                .putExtra(Scheduler.EXTRA_ID, alarmId)
                .putExtra(Scheduler.EXTRA_STAGE, n)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo iniciar la comprobación", e)
                Session.info(ctx, "⏰ ¿Sigues despierto?", "Abre la app Despertador.")
            }
        }

        const val CHANNEL_RING = "alarma_sonando"
        const val CHANNEL_INFO = "alarma_avisos"
        const val NOTIF_RING = 1001
        const val NOTIF_INFO = 1002

        fun startStage(ctx: Context, alarmId: Int, stage: Int) {
            val i = Intent(ctx, AlarmService::class.java)
                .setAction(ACTION_START)
                .putExtra(Scheduler.EXTRA_ID, alarmId)
                .putExtra(Scheduler.EXTRA_STAGE, stage)
            try {
                ctx.startForegroundService(i)
            } catch (e: Exception) {
                Log.e(TAG, "No se pudo iniciar el servicio de alarma", e)
                Session.info(ctx, "⏰ ¡Tu alarma está sonando!", "Android no dejó abrir el sonido. Revisa los permisos en la app.")
            }
        }

        /** Manda una orden al servicio (apagar, posponer, silenciar). */
        fun send(ctx: Context, action: String) {
            try {
                ctx.startService(Intent(ctx, AlarmService::class.java).setAction(action))
            } catch (e: Exception) {
                // El servicio no estaba corriendo y Android no deja abrirlo: se hace la limpieza a mano.
                when (action) {
                    ACTION_DISMISS -> Session.finish(ctx, missed = false)
                    ACTION_TIMEOUT -> Session.finish(ctx, missed = true)
                    ACTION_SNOOZE -> Session.snooze(ctx)
                }
            }
        }

        fun ensureChannels(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            val ring = NotificationChannel(CHANNEL_RING, "Alarma sonando", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Muestra la alarma a pantalla completa. No la desactives."
                setSound(null, null)          // el sonido lo pone el servicio
                enableVibration(false)        // la vibración también
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
                setShowBadge(false)
            }
            val info = NotificationChannel(CHANNEL_INFO, "Avisos del despertador", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Alarma pospuesta, alarma sin apagar y pruebas."
                setSound(null, null)
            }
            nm.createNotificationChannels(listOf(ring, info))
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var audio: AudioManager
    private var player: MediaPlayer? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var playingAlarmId = -1
    private var playingStage = 0
    private var targetIndex = 0
    private var rampFrom = 1f
    private var rampMs = 1L
    private var rampStart = 0L
    private var ticks = 0
    private var torchId: String? = null
    private var torchOn = false
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    @Volatile private var speaking = false
    private var checking = false

    /** Cada 25 segundos dice en voz alta la fecha y la hora. */
    private val announce = object : Runnable {
        override fun run() {
            if (!checking) return
            speak(announcement())
            handler.postDelayed(this, 25_000L)
        }
    }

    /** Si nadie confirma en 10 minutos, la comprobación se silencia sola. */
    private val checkTimeout = Runnable {
        if (checking) {
            finishCheck(ok = false)
        }
    }

    /** Linterna que parpadea despacio (1 vez por segundo) como luz LED, desde la etapa 2. */
    private val torchTick = object : Runnable {
        override fun run() {
            val id = torchId ?: return
            torchOn = !torchOn
            try {
                getSystemService(CameraManager::class.java).setTorchMode(id, torchOn)
            } catch (e: Exception) {
                torchId = null      // la cámara está ocupada o no hay linterna: se deja de intentar
                return
            }
            handler.postDelayed(this, 500L)
        }
    }

    private val tick = object : Runnable {
        override fun run() {
            val p = player ?: return
            val f = ((SystemClock.elapsedRealtime() - rampStart).toFloat() / rampMs).coerceIn(0f, 1f)
            val v = (rampFrom + (1f - rampFrom) * f) * (if (speaking) 0.15f else 1f)
            try {
                p.setVolume(v, v)
            } catch (e: Exception) {
                return
            }
            // Cada 2 segundos: si alguien bajó el volumen de alarma, se vuelve a subir.
            ticks++
            if (ticks % 8 == 0 && audio.getStreamVolume(AudioManager.STREAM_ALARM) < targetIndex) {
                setAlarmVolume(targetIndex)
            }
            handler.postDelayed(this, 250L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        audio = getSystemService(AudioManager::class.java)
        ensureChannels(this)
    }

    // ---------- Comprobación de que sigues despierto ----------

    private fun startCheck(id: Int, n: Int) {
        val prev = Store.check(this)
        val alarm = Store.get(this, id)
        val st = if (prev != null && prev.optInt("alarmId") == id && prev.optInt("n") == n) prev else JSONObject().apply {
            put("alarmId", id)
            put("n", n)
            put("hold", Random.nextInt(5, 11))       // segundos que hay que mantener el botón (5 a 10)
            put("label", alarm?.label ?: "")
            put("originalVolume", audio.getStreamVolume(AudioManager.STREAM_ALARM))
            put("startedAt", System.currentTimeMillis())
        }
        Store.saveCheck(this, st)
        goForeground(checkNotification(n))
        acquireWakeLock()
        if (checking) return
        checking = true
        // Volumen máximo de una vez, con vibración y linterna.
        stopSound()
        val maxIndex = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        targetIndex = maxIndex
        setAlarmVolume(maxIndex)
        player = createPlayer(R.raw.tono_fuerte)
        rampFrom = 1f
        rampMs = 1L
        rampStart = SystemClock.elapsedRealtime()
        ticks = 0
        player?.let {
            it.setVolume(1f, 1f)
            it.start()
            handler.post(tick)
        }
        startVibration()
        startTorch()
        startTts()
        handler.postDelayed(announce, 1_500L)
        handler.postDelayed(checkTimeout, CHECK_MAX_MS)
    }

    private fun finishCheck(ok: Boolean) {
        val st = Store.check(this)
        checking = false
        handler.removeCallbacks(announce)
        handler.removeCallbacks(checkTimeout)
        stopSound()
        try {
            tts?.stop()
        } catch (e: Exception) {
        }
        if (st != null) {
            val orig = st.optInt("originalVolume", -1)
            if (orig >= 0) setAlarmVolume(orig)
            Store.clearCheck(this)
            val n = st.optInt("n", 1)
            if (ok) {
                Session.info(
                    this, "✅ Confirmado: estás despierto",
                    if (n == 1) "En 5 minutos te vuelvo a comprobar. ¡No vuelvas a la cama!" else "¡Listo! Que tengas un buen día."
                )
            } else {
                Session.info(this, "No confirmaste que estabas despierto", "La comprobación sonó 10 minutos y se silenció sola.")
            }
        }
        getSystemService(NotificationManager::class.java).cancel(NOTIF_RING)
        stopEverything()
    }

    private fun startTts() {
        if (tts != null) return
        tts = TextToSpeech(this) { status ->
            val t = tts ?: return@TextToSpeech
            if (status == TextToSpeech.SUCCESS) {
                val r = t.setLanguage(Locale("es", "CO"))
                if (r < 0) t.setLanguage(Locale("es"))
                t.setAudioAttributes(alarmAttributes())
                t.setSpeechRate(0.95f)
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) { speaking = true }
                    override fun onDone(utteranceId: String?) { speaking = false }
                    override fun onError(utteranceId: String?) { speaking = false }
                })
                ttsReady = true
            }
        }
    }

    private fun speak(text: String) {
        val t = tts ?: return
        if (!ttsReady) return
        try {
            t.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle().apply {
                putInt(TextToSpeech.Engine.KEY_PARAM_STREAM, AudioManager.STREAM_ALARM)
            }, "anuncio")
        } catch (e: Exception) {
        }
    }

    /** "¡Despierta! Hoy es sábado 5 de diciembre. Son las 6 y 15 de la mañana." */
    private fun announcement(): String {
        val now = java.time.LocalDateTime.now()
        val es = Locale("es", "CO")
        val day = now.dayOfWeek.getDisplayName(java.time.format.TextStyle.FULL, es)
        val month = now.month.getDisplayName(java.time.format.TextStyle.FULL, es)
        val h12 = if (now.hour % 12 == 0) 12 else now.hour % 12
        val art = if (h12 == 1) "Es la 1" else "Son las $h12"
        val min = when (now.minute) {
            0 -> " en punto"
            15 -> " y cuarto"
            30 -> " y media"
            else -> " y ${now.minute}"
        }
        val part = when (now.hour) {
            in 0..11 -> "de la mañana"
            in 12..18 -> "de la tarde"
            else -> "de la noche"
        }
        val st = Store.check(this)
        val label = st?.optString("label", "").orEmpty()
        val hold = st?.optInt("hold", 7) ?: 7
        return "¡Despierta! Hoy es $day ${now.dayOfMonth} de $month. $art$min $part. " +
            (if (label.isNotBlank()) "Tienes: $label. " else "") +
            "Busca el botón escondido en la pantalla y mantenlo presionado $hold segundos."
    }

    private fun checkNotification(n: Int): Notification {
        val open = Intent(this, CheckActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val pi = PendingIntent.getActivity(this, 201, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL_RING)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle("⏰ ¿Sigues despierto? (comprobación $n de 2)")
            .setContentText("Toca para abrir y confirmar")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .build()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            if (player == null) stopEverything()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_CHECK -> {
                if (Store.ringing(this) != null) {
                    if (player == null) stopEverything()
                } else {
                    startCheck(intent.getIntExtra(Scheduler.EXTRA_ID, -1), intent.getIntExtra(Scheduler.EXTRA_STAGE, 1))
                }
            }
            ACTION_CHECK_OK -> finishCheck(ok = true)
            ACTION_START -> {
                val id = intent.getIntExtra(Scheduler.EXTRA_ID, -1)
                val stage = intent.getIntExtra(Scheduler.EXTRA_STAGE, 1)
                startRinging(id, stage)
            }
            ACTION_DISMISS -> {
                stopSound()
                Session.finish(this, missed = false)
                stopEverything()
            }
            ACTION_TIMEOUT -> {
                stopSound()
                Session.finish(this, missed = true)
                stopEverything()
            }
            ACTION_SNOOZE -> {
                if (Session.canSnooze(this)) {
                    stopSound()
                    Session.snooze(this)
                    stopEverything()
                } else if (player == null) {
                    stopEverything()
                }
            }
            else -> if (player == null) stopEverything()
        }
        return START_NOT_STICKY
    }

    private fun startRinging(id: Int, requestedStage: Int) {
        if (checking) {
            // Empezó una alarma nueva mientras sonaba una comprobación: la alarma manda.
            checking = false
            handler.removeCallbacks(announce)
            handler.removeCallbacks(checkTimeout)
            Store.clearCheck(this)
        }
        val alarm = Store.get(this, id)
        val prev = Store.ringing(this)
        val base = if (prev != null && prev.alarmId == id) prev else Ringing(id, 0, -1, 0, 0L, System.currentTimeMillis())
        val stage = max(base.stage, requestedStage).coerceIn(1, 3)

        // Primero: pasar a primer plano (Android exige hacerlo en pocos segundos).
        goForeground(ringNotification(alarm, stage))

        if (alarm == null) {
            // La alarma se borró mientras sonaba.
            stopSound()
            Store.clearRinging(this)
            stopEverything()
            return
        }

        val original = if (base.originalVolume >= 0) base.originalVolume else audio.getStreamVolume(AudioManager.STREAM_ALARM)
        Store.saveRinging(this, base.copy(stage = stage, originalVolume = original, snoozedUntil = 0L))
        acquireWakeLock()

        if (playingAlarmId == id && playingStage == stage && player != null) return   // ya está sonando así
        playStage(id, stage, original)
    }

    private fun playStage(id: Int, stage: Int, originalVolume: Int) {
        stopSound()
        val cfg = stageSound(stage)
        val maxIndex = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        targetIndex = max(originalVolume, ceil(maxIndex * cfg.volume).toInt()).coerceIn(1, maxIndex)
        setAlarmVolume(targetIndex)

        player = createPlayer(cfg.soundRes)
        rampFrom = cfg.rampFrom
        rampMs = cfg.rampMs
        rampStart = SystemClock.elapsedRealtime()
        ticks = 0
        player?.let {
            it.setVolume(rampFrom, rampFrom)
            it.start()
            handler.post(tick)
        }
        if (cfg.vibrate) startVibration()
        if (stage >= 2) startTorch()
        playingAlarmId = id
        playingStage = stage
    }

    private fun alarmAttributes(): AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ALARM)
        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
        .build()

    private fun createPlayer(resId: Int): MediaPlayer? {
        // 1) Tono propio de la app
        try {
            val mp = MediaPlayer()
            mp.setAudioAttributes(alarmAttributes())
            val afd = resources.openRawResourceFd(resId)
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            mp.isLooping = true
            mp.prepare()
            return mp
        } catch (e: Exception) {
            Log.w(TAG, "No se pudo usar el tono propio", e)
        }
        // 2) Respaldo: tono de alarma del celular
        try {
            val uri = RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM)
                ?: Settings.System.DEFAULT_ALARM_ALERT_URI
            val mp = MediaPlayer()
            mp.setAudioAttributes(alarmAttributes())
            mp.setDataSource(this, uri)
            mp.isLooping = true
            mp.prepare()
            return mp
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo usar el tono del celular", e)
        }
        return null
    }

    private fun setAlarmVolume(index: Int) {
        try {
            audio.setStreamVolume(AudioManager.STREAM_ALARM, index, 0)
        } catch (e: SecurityException) {
            Log.w(TAG, "No se pudo cambiar el volumen de alarma", e)
        }
    }

    @Suppress("DEPRECATION")
    private fun vibrator(): Vibrator =
        if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java).defaultVibrator
        else getSystemService(Vibrator::class.java)

    @Suppress("DEPRECATION")
    private fun startVibration() {
        val v = vibrator()
        if (!v.hasVibrator()) return
        val timings = longArrayOf(0, 800, 200, 800, 200, 1500, 300)
        val amplitudes = intArrayOf(0, 255, 0, 255, 0, 255, 0)
        val effect = if (v.hasAmplitudeControl()) {
            VibrationEffect.createWaveform(timings, amplitudes, 0)
        } else {
            VibrationEffect.createWaveform(timings, 0)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            v.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM))
        } else {
            v.vibrate(effect, alarmAttributes())
        }
    }

    private fun startTorch() {
        if (torchId != null) return
        try {
            val cm = getSystemService(CameraManager::class.java)
            torchId = cm.cameraIdList.firstOrNull {
                cm.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (torchId != null) handler.post(torchTick)
        } catch (e: Exception) {
            torchId = null
        }
    }

    private fun stopTorch() {
        handler.removeCallbacks(torchTick)
        val id = torchId
        torchId = null
        torchOn = false
        if (id != null) {
            try {
                getSystemService(CameraManager::class.java).setTorchMode(id, false)
            } catch (e: Exception) {
            }
        }
    }

    private fun stopSound() {
        stopTorch()
        handler.removeCallbacks(tick)
        player?.let {
            try {
                if (it.isPlaying) it.stop()
            } catch (e: Exception) {
            }
            it.release()
        }
        player = null
        try {
            vibrator().cancel()
        } catch (e: Exception) {
        }
        playingAlarmId = -1
        playingStage = 0
    }

    private fun ringNotification(alarm: Alarm?, stage: Int): Notification {
        val open = Intent(this, AlarmActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        val pi = PendingIntent.getActivity(this, 200, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val name = alarm?.label?.takeIf { it.isNotBlank() } ?: "Alarma"
        val time = if (alarm != null) Fmt.hm(this, alarm.hour, alarm.minute) else ""
        return Notification.Builder(this, CHANNEL_RING)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle("⏰ $name $time".trim())
            .setContentText("Etapa $stage de 3 · Toca para apagar")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_stat_alarm), "Abrir y apagar", pi
                ).build()
            )
            .build()
    }

    private fun goForeground(n: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                try {
                    startForeground(NOTIF_RING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
                } catch (e: Exception) {
                    Log.w(TAG, "systemExempted no disponible, uso mediaPlayback", e)
                    startForeground(NOTIF_RING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
                }
            } else if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_RING, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
            } else {
                startForeground(NOTIF_RING, n)
            }
        } catch (e: Exception) {
            Log.e(TAG, "No se pudo pasar a primer plano", e)
            getSystemService(NotificationManager::class.java).notify(NOTIF_RING, n)
        }
    }

    private fun acquireWakeLock() {
        if (wakeLock?.isHeld == true) return
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "despertador:sonando")
            .apply {
                setReferenceCounted(false)
                acquire(60 * 60_000L)
            }
    }

    private fun stopEverything() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        stopSelf()
    }

    override fun onDestroy() {
        checking = false
        try {
            tts?.shutdown()
        } catch (e: Exception) {
        }
        tts = null
        stopSound()
        handler.removeCallbacksAndMessages(null)
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }
}

/** Lógica para terminar o posponer una alarma (la usan el servicio y la pantalla de alarma). */
object Session {
    const val MAX_SNOOZE = 2

    fun canSnooze(ctx: Context): Boolean {
        val s = Store.ringing(ctx) ?: return false
        return s.snoozedUntil == 0L && s.snoozeCount < MAX_SNOOZE
    }

    fun finish(ctx: Context, missed: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val state = Store.ringing(ctx)
        if (state == null) {
            nm.cancel(AlarmService.NOTIF_RING)
            return
        }
        restoreVolume(ctx, state)
        Scheduler.cancelSession(ctx, state.alarmId)
        val alarm = Store.get(ctx, state.alarmId)
        Store.clearRinging(ctx)
        val willCheck = !missed && alarm != null && alarm.wakeCheck
        if (willCheck && alarm != null) Scheduler.scheduleChecks(ctx, alarm.id, alarm.isTest)
        if (alarm?.isTest == true) {
            Scheduler.cancelAlarmOnly(ctx, alarm.id)   // deja vivas las comprobaciones
            Store.delete(ctx, alarm.id)
        }
        nm.cancel(AlarmService.NOTIF_RING)
        when {
            missed -> info(ctx, "Alarma sin apagar", "Sonó en las 3 etapas y se silenció sola para no sonar todo el día.")
            alarm?.isTest == true && willCheck -> info(ctx, "Prueba: alarma apagada ✅", "En 1 minuto suena la comprobación de que sigues despierto.")
            alarm?.isTest == true -> info(ctx, "Prueba terminada ✅", "La alarma sonó y se apagó bien. Ya puedes confiar en ella.")
            willCheck -> info(ctx, "Alarma apagada ✅", "No vuelvas a la cama: en 5 y en 10 minutos te comprobaré que sigues despierto.")
        }
    }

    fun snooze(ctx: Context): Boolean {
        val state = Store.ringing(ctx) ?: return false
        if (!canSnooze(ctx)) return false
        val alarm = Store.get(ctx, state.alarmId)
        val minutes = if (alarm?.isTest == true) 1 else 5
        restoreVolume(ctx, state)
        Scheduler.cancelSession(ctx, state.alarmId)
        val until = System.currentTimeMillis() + minutes * 60_000L
        Store.saveRinging(ctx, state.copy(snoozeCount = state.snoozeCount + 1, snoozedUntil = until))
        Scheduler.scheduleAt(ctx, state.alarmId, Scheduler.SLOT_CONTINUE, Scheduler.KIND_CONTINUE, state.stage, until)
        ctx.getSystemService(NotificationManager::class.java).cancel(AlarmService.NOTIF_RING)
        info(ctx, "Alarma pospuesta", "Vuelve a sonar a las ${Fmt.time(ctx, until)}, en la etapa ${state.stage} de 3.")
        return true
    }

    private fun restoreVolume(ctx: Context, state: Ringing) {
        if (state.originalVolume < 0) return
        try {
            ctx.getSystemService(AudioManager::class.java)
                .setStreamVolume(AudioManager.STREAM_ALARM, state.originalVolume, 0)
        } catch (e: Exception) {
        }
    }

    fun info(ctx: Context, title: String, text: String) {
        AlarmService.ensureChannels(ctx)
        val open = PendingIntent.getActivity(
            ctx, 300, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(ctx, AlarmService.CHANNEL_INFO)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            ctx.getSystemService(NotificationManager::class.java).notify(AlarmService.NOTIF_INFO, n)
        } catch (e: SecurityException) {
        }
    }
}
