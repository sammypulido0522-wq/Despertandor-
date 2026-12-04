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
    val BG = 0xFFFFF6EE.toInt()        // crema claro
    val CARD = 0xFFFFFFFF.toInt()      // blanco
    val LINE = 0xFFF0E4D8.toInt()      // bordes suaves
    val CHIP = 0xFFF4ECE4.toInt()      // fondo de días apagados
    val TEXT = 0xFF1F1A17.toInt()
    val MUTED = 0xFF7A6F68.toInt()
    val ACCENT = 0xFFFF5A1F.toInt()    // naranja
    val ACCENT2 = 0xFFFFB020.toInt()   // amarillo
    val WHITE = 0xFFFFFFFF.toInt()
    val OK = 0xFF1E9E5A.toInt()
    val WARN = 0xFFC27803.toInt()
    val DANGER = 0xFFD93025.toInt()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, radiusDp: Int = 20, strokeColor: Int? = null): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) setStroke(dp(2), strokeColor)
    }

fun Context.gradient(radiusDp: Int = 24): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(Colors.ACCENT, Colors.ACCENT2)).apply {
        cornerRadius = dp(radiusDp).toFloat()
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
    thumbTintList = ColorStateList(states, intArrayOf(Colors.ACCENT, 0xFFFFFFFF.toInt()))
    trackTintList = ColorStateList(states, intArrayOf(0x66FF5A1F, 0xFFCFC4BA.toInt()))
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
