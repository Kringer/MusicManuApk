package fr.musicpdfs.screen

import android.app.Activity
import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

// Même allure que MusicManu : sombre et rouge, cartes arrondies. Le cadre rouge suit la télécommande.
const val BG = 0xFF0D0D0D.toInt()
const val CARD = 0xFF1A1A1A.toInt()
const val RED = 0xFFE53935.toInt()
const val TEXT = 0xFFF2F2F2.toInt()
const val SUB = 0xFFA8A8A8.toInt()

fun Context.dp(v: Int) = (v * resources.displayMetrics.density + 0.5f).toInt()

private fun Context.shape(fill: Int, stroke: Int, w: Int) = GradientDrawable().apply {
    setColor(fill); cornerRadius = dp(12).toFloat(); setStroke(dp(w), stroke)
}

fun Context.label(t: String, size: Float, color: Int = TEXT, bold: Boolean = false) = TextView(this).apply {
    text = t; textSize = size; setTextColor(color); if (bold) typeface = Typeface.DEFAULT_BOLD
}

/** Une carte à toucher (ou à choisir à la télécommande) : titre, et une ligne d'explication ou la valeur en cours. */
fun Context.card(title: String, sub: String, big: Boolean = false, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    isFocusable = true; isClickable = true
    background = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), shape(0xFF2A1212.toInt(), RED, 3))
        addState(intArrayOf(android.R.attr.state_focused), shape(0xFF2A1212.toInt(), RED, 3))
        addState(intArrayOf(), shape(CARD, 0xFF2F2F2F.toInt(), 1))
    }
    val p = dp(if (big) 22 else 14); setPadding(p, p, p, p)
    addView(label(title, if (big) 24f else 17f, bold = true))
    if (sub.isNotEmpty()) addView(label(sub, if (big) 15f else 14f, SUB).apply { setPadding(0, dp(4), 0, 0) })
    setOnClickListener { onClick() }
}

fun Context.section(t: String) = label(t, 15f, RED, true).apply { setPadding(dp(4), dp(18), 0, dp(6)) }

/** Colonne qui défile, marges pour les télés qui rognent les bords. */
fun Activity.column(): LinearLayout {
    val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(28), dp(24), dp(28), dp(28)) }
    setContentView(ScrollView(this).apply { setBackgroundColor(BG); isFillViewport = true; addView(col) })
    return col
}

fun LinearLayout.put(v: View) = addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = context.dp(8) })
