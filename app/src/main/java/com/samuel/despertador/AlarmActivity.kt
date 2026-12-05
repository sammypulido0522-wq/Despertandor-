package com.samuel.despertador

import android.app.Activity
import android.app.AlertDialog
import android.animation.ValueAnimator
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.window.OnBackInvokedDispatcher
import kotlin.random.Random

/**
 * Pantalla que aparece cuando suena la alarma, encima de la pantalla bloqueada.
 * Para apagarla hay que resolver operaciones (si el reto está activo).
 */
class AlarmActivity : Activity() {

    companion object {
        const val EMERGENCY_HOLD_MS = 20_000L   // 20 segundos presionando
        const val EMERGENCY_ROUNDS = 2          // hay que hacerlo 2 veces
    }

    private val handler = Handler(Looper.getMainLooper())
    private var answer = 0
    private var solved = 0
    private var snoozeMinutes = 5
    private var difficulty = 1
    private var toSolve = 2

    private lateinit var clock: TextView
    private lateinit var ampmText: TextView
    private var emergencyRound = 1
    private var pulse: ValueAnimator? = null
    private lateinit var stageText: TextView
    private lateinit var problem: TextView
    private lateinit var input: EditText
    private lateinit var feedback: TextView
    private lateinit var snoozeBtn: Button
    private lateinit var emergencyBtn: Button

    private val refresh = object : Runnable {
        override fun run() {
            val state = Store.ringing(this@AlarmActivity)
            if (state == null || state.snoozedUntil > 0) {
                finish()      // la alarma ya se apagó, se pospuso o se silenció sola
                return
            }
            val now = java.time.LocalTime.now()
            val (t, ampm) = Fmt.parts(now.hour, now.minute)
            clock.text = t
            ampmText.text = ampm
            stageText.text = "Etapa ${state.stage} de 3" + when (state.stage) {
                1 -> " · subirá de volumen en unos minutos"
                2 -> " · luego sonará más fuerte y vibrará"
                else -> " · volumen máximo"
            }
            val left = Session.MAX_SNOOZE - state.snoozeCount
            snoozeBtn.visibility = if (left > 0) View.VISIBLE else View.GONE
            snoozeBtn.text = "Posponer $snoozeMinutes min (te quedan $left)"
            handler.postDelayed(this, 1_000L)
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
        // Pantalla al brillo máximo: la luz fuerte ayuda a que el cerebro despierte.
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        if (Build.VERSION.SDK_INT >= 33) {
            // El botón "atrás" no apaga la alarma.
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT) { }
        }
        buildUi()
    }

    private fun buildUi() {
        val state = Store.ringing(this)
        val alarm = state?.let { Store.get(this, it.alarmId) }
        difficulty = alarm?.difficulty ?: 1
        toSolve = (alarm?.problems ?: 2).coerceIn(1, 3)
        val withChallenge = difficulty > 0
        snoozeMinutes = if (alarm?.isTest == true) 1 else 5

        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Colors.BG)
            isFillViewport = true
            addView(col)
            padForSystemBars(dp(24))
        }

        clock = digital("", 76f)
        ampmText = label("", 22f, Colors.ACCENT, true).apply { gravity = Gravity.CENTER }
        val name = label(alarm?.label?.takeIf { it.isNotBlank() } ?: "¡Hora de levantarse!", 24f, Colors.WHITE, true)
            .apply { gravity = Gravity.CENTER }
        stageText = label("", 15f, Colors.WHITE).apply { gravity = Gravity.CENTER }
        col.addView(clock, lp(top = dp(40)))
        col.addView(ampmText, lp(top = dp(6)))
        col.addView(name, lp(top = dp(18)))
        col.addView(stageText, lp(top = dp(8)))

        val box = card()
        col.addView(box, lp(top = dp(28)))

        if (withChallenge) {
            box.addView(label(if (toSolve == 1) "Para apagarla, resuelve esta operación" else "Para apagarla, resuelve $toSolve operaciones", 15f, Colors.MUTED).apply {
                gravity = Gravity.CENTER
            })
            problem = label("", 40f, Colors.TEXT, true).apply { gravity = Gravity.CENTER }
            box.addView(problem, lp(top = dp(12)))
            input = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_SIGNED
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
                setTextColor(Colors.TEXT)
                setHintTextColor(Colors.MUTED)
                hint = "Respuesta"
                gravity = Gravity.CENTER
                imeOptions = EditorInfo.IME_ACTION_DONE
                setOnEditorActionListener { _, _, _ -> checkAnswer(); true }
            }
            box.addView(input, lp(top = dp(8)))
            feedback = label("", 15f, Colors.MUTED).apply { gravity = Gravity.CENTER }
            box.addView(feedback, lp(top = dp(6)))
            box.addView(pill("Comprobar") { checkAnswer() }, lp(top = dp(12)))
            newProblem()
            input.requestFocus()
        } else {
            box.addView(pill("APAGAR ALARMA") { dismissAlarm() }.apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                minHeight = dp(72)
            })
        }

        snoozeBtn = pill("Posponer 5 min", filled = false, color = Colors.WHITE) { snooze() }
        col.addView(snoozeBtn, lp(top = dp(20)))

        emergencyBtn = pill(emergencyText(), filled = false, color = Colors.MUTED) { }
        emergencyBtn.setOnTouchListener(EmergencyHold())
        col.addView(emergencyBtn, lp(top = dp(12)))

        setContentView(scroll)
        startPulse(scroll)
    }

    /** Fondo que "respira" entre negro y rojo, como una luz LED (despacio, sin destellos rápidos). */
    private fun startPulse(target: View) {
        pulse = ValueAnimator.ofArgb(Colors.BG, 0xFF8A0014.toInt(), Colors.BG).apply {
            duration = 2_400L
            repeatCount = ValueAnimator.INFINITE
            addUpdateListener { target.setBackgroundColor(it.animatedValue as Int) }
            start()
        }
    }

    private fun emergencyText(): String =
        "Apagado de emergencia ($emergencyRound de $EMERGENCY_ROUNDS): mantén presionado 20 s"

    private fun newProblem() {
        when (difficulty) {
            1 -> {   // Fácil: sumas de números del 1 al 9
                val a = Random.nextInt(1, 10)
                val b = Random.nextInt(1, 10)
                answer = a + b
                problem.text = "$a + $b"
            }
            2 -> {   // Media: un número de dos cifras más uno de una cifra
                val a = Random.nextInt(10, 50)
                val b = Random.nextInt(2, 10)
                answer = a + b
                problem.text = "$a + $b"
            }
            else -> {   // Difícil: sumas grandes o con multiplicación
                if (Random.nextBoolean()) {
                    val a = Random.nextInt(12, 60)
                    val b = Random.nextInt(12, 60)
                    answer = a + b
                    problem.text = "$a + $b"
                } else {
                    val a = Random.nextInt(3, 10)
                    val b = Random.nextInt(3, 10)
                    val c = Random.nextInt(2, 20)
                    answer = a * b + c
                    problem.text = "$a × $b + $c"
                }
            }
        }
        input.setText("")
    }

    private fun checkAnswer() {
        val value = input.text.toString().trim().toIntOrNull()
        if (value == answer) {
            solved++
            if (solved >= toSolve) {
                dismissAlarm()
                return
            }
            feedback.setTextColor(Colors.OK)
            feedback.text = "¡Bien! Te falta ${toSolve - solved}."
        } else {
            feedback.setTextColor(Colors.DANGER)
            feedback.text = "No es correcto. Intenta con esta otra."
        }
        newProblem()
    }

    private fun dismissAlarm() {
        AlarmService.send(this, AlarmService.ACTION_DISMISS)
        finish()
    }

    private fun snooze() {
        if (!Session.canSnooze(this)) return
        AlarmService.send(this, AlarmService.ACTION_SNOOZE)
        finish()
    }

    /** Para una urgencia: mantener presionado 5 segundos y confirmar. */
    private inner class EmergencyHold : View.OnTouchListener {
        private var downAt = 0L
        private val counter = object : Runnable {
            override fun run() {
                val held = SystemClock.elapsedRealtime() - downAt
                if (held >= EMERGENCY_HOLD_MS) {
                    reset()
                    confirmEmergency()
                } else {
                    val left = ((EMERGENCY_HOLD_MS - held) / 1000L) + 1
                    emergencyBtn.text = "Sigue presionando… $left s"
                    handler.postDelayed(this, 100L)
                }
            }
        }

        override fun onTouch(v: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downAt = SystemClock.elapsedRealtime()
                    handler.post(counter)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> reset()
            }
            return true
        }

        private fun reset() {
            handler.removeCallbacks(counter)
            emergencyBtn.text = emergencyText()
        }
    }

    private fun confirmEmergency() {
        val last = emergencyRound >= EMERGENCY_ROUNDS
        AlertDialog.Builder(this)
            .setTitle(if (last) "¿De verdad quieres apagarla?" else "¿En verdad quieres apagar la alarma?")
            .setMessage(
                if (last) "Esta es la última confirmación. Úsalo solo si de verdad lo necesitas."
                else "Para apagarla sin el reto tienes que repetirlo una vez más: otros 20 segundos."
            )
            .setPositiveButton(if (last) "Sí, apagar" else "Sí, seguir") { _, _ ->
                if (last) {
                    dismissAlarm()
                } else {
                    emergencyRound++
                    emergencyBtn.text = emergencyText()
                }
            }
            .setNegativeButton("No") { _, _ ->
                emergencyRound = 1
                emergencyBtn.text = emergencyText()
            }
            .setCancelable(false)
            .show()
    }

    override fun onResume() {
        super.onResume()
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

    // Los botones de volumen no bajan ni apagan la alarma mientras esta pantalla está abierta.
    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP, KeyEvent.KEYCODE_VOLUME_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE -> true
        else -> super.onKeyDown(keyCode, event)
    }

    @Deprecated("Se mantiene para Android 12 o menos")
    override fun onBackPressed() {
        // No hace nada: el botón "atrás" no apaga la alarma.
    }
}
