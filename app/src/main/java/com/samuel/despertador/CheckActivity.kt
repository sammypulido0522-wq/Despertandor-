package com.samuel.despertador

import android.animation.ValueAnimator
import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import kotlin.random.Random

/**
 * Comprobación de que sigues despierto (5 y 10 minutos después de apagar la alarma).
 * Suena fuerte y dice la fecha y la hora en voz alta hasta que encuentres el botón
 * escondido y lo mantengas presionado de 5 a 10 segundos. El botón cambia de lugar
 * cada vez y si lo sueltas antes de tiempo.
 */
class CheckActivity : Activity() {

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var root: FrameLayout
    private lateinit var top: LinearLayout
    private lateinit var clock: TextView
    private lateinit var ampmText: TextView
    private lateinit var status: TextView
    private lateinit var secret: TextView
    private var pulse: ValueAnimator? = null
    private var holdSec = 7
    private var downAt = 0L

    private val refresh = object : Runnable {
        override fun run() {
            if (Store.check(this@CheckActivity) == null) {
                finish()      // ya se confirmó o se silenció sola
                return
            }
            val now = java.time.LocalTime.now()
            val (t, ampm) = Fmt.parts(now.hour, now.minute)
            clock.text = t
            ampmText.text = ampm
            handler.postDelayed(this, 1_000L)
        }
    }

    private val holding = object : Runnable {
        override fun run() {
            val held = SystemClock.elapsedRealtime() - downAt
            val total = holdSec * 1000L
            if (held >= total) {
                status.setTextColor(Colors.OK)
                status.text = "¡Bien! Estás despierto ✅"
                AlarmService.send(this@CheckActivity, AlarmService.ACTION_CHECK_OK)
                handler.postDelayed({ finish() }, 600L)
                return
            }
            val left = ((total - held) / 1000L) + 1
            status.setTextColor(Colors.WHITE)
            status.text = "¡Ese es! No lo sueltes… $left s"
            val f = held.toFloat() / total
            secret.scaleX = 1f + f * 0.6f
            secret.scaleY = 1f + f * 0.6f
            secret.alpha = 0.35f + f * 0.65f
            handler.postDelayed(this, 100L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON
            )
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { }
        }
        val st = Store.check(this)
        if (st == null) {
            finish()
            return
        }
        holdSec = st.optInt("hold", 7).coerceIn(5, 10)
        val n = st.optInt("n", 1)
        buildUi(n)
    }

    private fun buildUi(n: Int) {
        root = FrameLayout(this).apply { setBackgroundColor(Colors.BG) }
        top = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            padForSystemBars(dp(24))
        }
        clock = digital("", 72f)
        ampmText = label("", 22f, Colors.ACCENT, true).apply { gravity = Gravity.CENTER }
        top.addView(clock, lp(top = dp(36)))
        top.addView(ampmText, lp(top = dp(6)))
        top.addView(label("¿SIGUES DESPIERTO?", 26f, Colors.WHITE, true).apply { gravity = Gravity.CENTER }, lp(top = dp(18)))
        top.addView(label("Comprobación $n de 2", 15f, Colors.ACCENT, true).apply { gravity = Gravity.CENTER }, lp(top = dp(4)))
        top.addView(
            label(
                "Hay un botón escondido en la pantalla. Búscalo y mantenlo presionado $holdSec segundos.\n" +
                    "Si lo sueltas antes, cambia de lugar.",
                16f, Colors.WHITE
            ).apply { gravity = Gravity.CENTER },
            lp(top = dp(14))
        )
        status = label("", 18f, Colors.WHITE, true).apply { gravity = Gravity.CENTER }
        top.addView(status, lp(top = dp(14)))
        root.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        // El botón escondido: un círculo casi transparente, sin texto.
        val size = dp(58)
        secret = TextView(this).apply {
            text = "·"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(0x55FFFFFF)
            background = rounded(0x1FFFFFFF, 999)
            alpha = 0.35f
            contentDescription = "Botón para confirmar que estás despierto"
            setOnTouchListener { _, e -> onSecretTouch(e); true }
        }
        root.addView(secret, FrameLayout.LayoutParams(size, size))
        setContentView(root)
        root.post { moveSecret() }
        startPulse(root)
    }

    /** Pone el botón en un lugar al azar, debajo de las instrucciones. */
    private fun moveSecret() {
        val size = secret.width.takeIf { it > 0 } ?: dp(58)
        val w = root.width
        val h = root.height
        if (w <= 0 || h <= 0) return
        val minY = (top.bottom + dp(16)).coerceAtMost(h - size - dp(40))
        val maxY = h - size - dp(40)
        val x = Random.nextInt(dp(16), (w - size - dp(16)).coerceAtLeast(dp(17)))
        val y = if (maxY > minY) Random.nextInt(minY, maxY) else minY
        secret.x = x.toFloat()
        secret.y = y.toFloat()
        secret.scaleX = 1f
        secret.scaleY = 1f
        secret.alpha = 0.35f
    }

    private fun onSecretTouch(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downAt = SystemClock.elapsedRealtime()
                handler.removeCallbacks(holding)
                handler.post(holding)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val held = SystemClock.elapsedRealtime() - downAt
                handler.removeCallbacks(holding)
                if (held < holdSec * 1000L) {
                    status.setTextColor(Colors.DANGER)
                    status.text = "Lo soltaste antes de tiempo. El botón cambió de lugar: búscalo otra vez."
                    moveSecret()
                }
            }
        }
    }

    private fun startPulse(target: View) {
        pulse = ValueAnimator.ofArgb(Colors.BG, 0xFF8A0014.toInt(), Colors.BG).apply {
            duration = 2_400L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { target.setBackgroundColor(it.animatedValue as Int) }
            start()
        }
    }

    override fun onResume() {
        super.onResume()
        if (!::clock.isInitialized) return
        handler.removeCallbacks(refresh)
        handler.post(refresh)
    }

    override fun onPause() {
        handler.removeCallbacks(refresh)
        super.onPause()
    }

    override fun onDestroy() {
        pulse?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> true
        else -> super.onKeyDown(keyCode, event)
    }

    @Deprecated("Se mantiene para Android 12 o menos")
    override fun onBackPressed() {
        // El botón "atrás" no apaga la comprobación.
    }
}
