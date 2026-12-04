package com.samuel.despertador

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Colores y piezas de interfaz reutilizables (la app no usa librerías externas). */
object Colors {
    val BG = 0xFF0E0E10.toInt()
    val CARD = 0xFF1B1B20.toInt()
    val TEXT = 0xFFF2F2F4.toInt()
    val MUTED = 0xFFA0A3AB.toInt()
    val ACCENT = 0xFFFF6B35.toInt()
    val OK = 0xFF3DDC84.toInt()
    val WARN = 0xFFF2B705.toInt()
    val DANGER = 0xFFE5484D.toInt()
}

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun Context.rounded(color: Int, radiusDp: Int = 16, strokeColor: Int? = null): GradientDrawable =
    GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
        if (strokeColor != null) setStroke(dp(1), strokeColor)
    }

fun Context.label(text: String, sizeSp: Float = 16f, color: Int = Colors.TEXT, bold: Boolean = false): TextView =
    TextView(this).apply {
        this.text = text
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

fun Context.pill(text: String, filled: Boolean = true, color: Int = Colors.ACCENT, onClick: () -> Unit): Button =
    Button(this).apply {
        this.text = text
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (filled) Colors.BG else color)
        background = rounded(if (filled) color else Colors.CARD, 999, if (filled) null else color)
        minHeight = dp(48)
        setPadding(dp(18), dp(10), dp(18), dp(10))
        setOnClickListener { onClick() }
    }

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Colors.CARD, 16)
    setPadding(dp(16), dp(14), dp(16), dp(14))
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
