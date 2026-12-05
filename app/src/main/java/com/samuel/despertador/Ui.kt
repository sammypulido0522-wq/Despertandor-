package com.samuel.despertador

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView

/** Colores y piezas de interfaz reutilizables (la app no usa librerías externas). */
object Colors {
    val BG = 0xFF050505.toInt()        // negro
    val BG2 = 0xFF2A0006.toInt()       // rojo muy oscuro (para el degradado)
    val CARD = 0xFF121214.toInt()      // negro brillante de las tarjetas
    val LINE = 0xFF3A0A0E.toInt()      // borde rojo oscuro
    val CHIP = 0xFF1F1F23.toInt()      // fondo de días apagados
    val TEXT = 0xFFFFFFFF.toInt()      // blanco brillante
    val MUTED = 0xFFA8A3A6.toInt()
    val ACCENT = 0xFFFF1E2D.toInt()    // rojo LED
    val ACCENT2 = 0xFF8B0012.toInt()   // rojo oscuro
    val WHITE = 0xFFFFFFFF.toInt()
    val OK = 0xFF2EE87A.toInt()
    val WARN = 0xFFFFC233.toInt()
    val DANGER = 0xFFFF4D4D.toInt()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, radiusDp: Int = 20, strokeColor: Int? = null): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) setStroke(dp(2), strokeColor)
    }

fun Context.gradient(radiusDp: Int = 24): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Colors.BG2, Colors.CARD, Colors.BG2)).apply {
        cornerRadius = dp(radiusDp).toFloat()
        setStroke(dp(2), Colors.ACCENT)
    }

/** Números grandes tipo reloj digital, blancos y con brillo de luz LED. */
fun Context.digital(text: String, sizeSp: Float, color: Int = Colors.WHITE, glow: Int = Colors.ACCENT): TextView =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = try {
            resources.getFont(R.font.reloj_digital)
        } catch (e: Exception) {
            Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        }
        gravity = Gravity.CENTER
        includeFontPadding = false
        setShadowLayer(dp(14).toFloat(), 0f, 0f, glow)
        setLayerType(View.LAYER_TYPE_SOFTWARE, null)   // necesario para que el brillo se vea
    }

fun Context.label(text: String, sizeSp: Float = 16f, color: Int = Colors.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

/**
 * Botón redondeado.
 * filled = true: fondo de color y letra blanca. filled = false: solo borde y letra de color.
 */
fun Context.pill(text: String, filled: Boolean = true, color: Int = Colors.ACCENT, onClick: () -> Unit): Button =
    Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (filled) Colors.WHITE else color)
        background = rounded(if (filled) color else 0x00000000, 999, if (filled) null else color)
        stateListAnimator = null
        minHeight = dp(48)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        setOnClickListener { onClick() }
    }

/** Tarjeta blanca con sombra suave. */
fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Colors.CARD, 20, Colors.LINE)
    elevation = dp(2).toFloat()
    setPadding(dp(18), dp(16), dp(18), dp(16))
}

/** Título de sección, por ejemplo "Mis alarmas". */
fun Context.section(text: String): TextView = label(text, 20f, Colors.TEXT, true)

/** Círculo pequeño con la letra del día (encendido o apagado). */
fun Context.dayChip(letter: String, on: Boolean): TextView = label(letter, 12f, if (on) Colors.WHITE else Colors.MUTED, true).apply {
    gravity = Gravity.CENTER
    background = rounded(if (on) Colors.ACCENT else Colors.CHIP, 999)
}

/** Interruptor con los colores de la app. */
fun Context.colorSwitch(): Switch = Switch(this).apply {
    val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
    thumbTintList = ColorStateList(states, intArrayOf(Colors.ACCENT, 0xFF9A9A9A.toInt()))
    trackTintList = ColorStateList(states, intArrayOf(0x88FF1E2D.toInt(), 0xFF3A3A3F.toInt()))
}

fun lp(w: Int = LinearLayout.LayoutParams.MATCH_PARENT, h: Int = LinearLayout.LayoutParams.WRAP_CONTENT, top: Int = 0): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(w, h).apply { topMargin = top }

fun Context.row(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
}

/** Deja espacio para la barra de estado y la de navegación (Android 15 dibuja la app de borde a borde). */
fun View.padForSystemBars(base: Int) {
    setOnApplyWindowInsetsListener { v, insets ->
        if (Build.VERSION.SDK_INT >= 30) {
            val b = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            v.setPadding(base + b.left, base + b.top, base + b.right, base + b.bottom)
        } else {
            v.setPadding(
                base + insets.systemWindowInsetLeft, base + insets.systemWindowInsetTop,
                base + insets.systemWindowInsetRight, base + insets.systemWindowInsetBottom
            )
        }
        insets
    }
}
