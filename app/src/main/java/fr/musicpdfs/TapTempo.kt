package fr.musicpdfs

import android.app.Activity
import android.graphics.Color
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/** Trouve le tempo d'après les appuis du doigt (calcul pur). Un appui raté ou en trop ne fausse pas le résultat. */
class TapTempo {
    private val taps = ArrayList<Long>()
    val count get() = taps.size
    /** BPM trouvé, 0 avant le 2e appui. */
    var bpm = 0; private set

    /** Appui à l'instant [now] (ms). Après une pause, ou si l'on change franchement de rythme, on repart de zéro. */
    fun tap(now: Long): Int {
        if (taps.isNotEmpty() && now - taps.last() < 120) return bpm // rebond du doigt
        if (taps.isNotEmpty() && now - taps.last() > 2500) taps.clear()
        taps.add(now); while (taps.size > MAX) taps.removeAt(0)
        var gaps = gaps()
        if (gaps.size >= 4) {
            val (a, b) = gaps.takeLast(2); val m = median(gaps.dropLast(2))
            if (!near(a, m) && !near(b, m) && near(a, b.toDouble())) { while (taps.size > 3) taps.removeAt(0); gaps = gaps() }
        }
        if (gaps.isNotEmpty()) {
            val m = median(gaps)
            bpm = Math.round(60000.0 / gaps.filter { near(it, m) }.average()).toInt().coerceIn(30, 300)
        } else bpm = 0
        return bpm
    }

    private fun gaps() = taps.zipWithNext { a, b -> b - a }
    private fun near(x: Long, m: Double) = Math.abs(x - m) <= m * 0.25
    /** Toujours un écart réel (pas une moyenne) : il en reste au moins un autour. */
    private fun median(l: List<Long>): Double = l.sorted()[(l.size - 1) / 2].toDouble()

    private companion object { const val MAX = 12 }
}

/**
 * Trouver le tempo au doigt : une grande zone à taper en rythme, qui bat ensuite au tempo de [bpmE] pour le vérifier,
 * et « moitié » / « double » pour qui a tapé un temps sur deux. [onTap] : BPM et instant d'un temps (elapsedRealtime, ou -1).
 */
fun Activity.tapTempo(bpmE: EditText, padDp: Int, onTap: (Int, Long) -> Unit): LinearLayout {
    val finder = TapTempo()
    var last = -1L          // dernier appui : un temps tombe là
    var at = -1L            // instant exact où le doigt s'est posé
    val dark = roundRect(0xFF333333.toInt(), 0xFF999999.toInt(), 16, 2)
    val lit = roundRect(0xFFB71C1C.toInt(), 0xFFFF6B60.toInt(), 16, 2)
    fun typed() = bpmE.text.toString().toIntOrNull()?.takeIf { it in 30..300 } ?: 0
    val pad = TextView(this).apply {
        text = "TAP\ntapez le rythme ici"; gravity = Gravity.CENTER; textSize = 20f
        setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.WHITE)
        background = dark; isFocusable = true
    }
    val beat = object : Runnable {
        override fun run() {
            val b = typed()
            if (b == 0 || !pad.isShown) { pad.background = dark; return }
            val t = SystemClock.elapsedRealtime() - last
            pad.background = if (TempoBadge.level(t, b, TempoStyle.Blink.FLASH) > 0f) lit else dark
            pad.postDelayed(this, TempoBadge.untilChange(t, b, TempoStyle.Blink.FLASH))
        }
    }
    pad.setOnClickListener {
        last = if (at >= 0) at else SystemClock.elapsedRealtime(); at = -1L
        val bpm = finder.tap(last)
        pad.text = "TAP\n" + when {
            finder.count < 2 -> "continuez en rythme…"
            finder.count < 4 -> "$bpm BPM, encore un peu…"
            else -> "$bpm BPM"
        }
        if (bpm > 0) { bpmE.setText(bpm.toString()); bpmE.setSelection(bpmE.text.length); onTap(bpm, last) }
        pad.removeCallbacks(beat); beat.run()
    }
    // compté quand le doigt se pose, pas quand il se lève : plus juste
    pad.setOnTouchListener { v, e ->
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            v.parent?.requestDisallowInterceptTouchEvent(true)
            at = SystemClock.elapsedRealtime() - maxOf(0L, SystemClock.uptimeMillis() - e.eventTime)
            v.performClick()
        }
        true
    }
    pad.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) { pad.removeCallbacks(beat) }
    })
    fun scale(label: String, f: (Int) -> Int) = actionButton(label) {
        val b = typed(); val n = f(b)
        if (b > 0 && n in 30..300) { bpmE.setText(n.toString()); bpmE.setSelection(bpmE.text.length); onTap(n, last) }
    }.apply { minHeight = dp(44) }
    return LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(pad, LinearLayout.LayoutParams(-1, dp(padDp)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(scale("÷ 2  moitié") { (it + 1) / 2 }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(scale("× 2  double") { it * 2 }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }
}

/** Ligne de menu : « 🥁  Tempo : 120 BPM… ». */
fun Activity.tempoMenuLabel(s: Song) = "🥁  Tempo" + Lights.bpm(this, s.id).let { if (it > 0) " : $it BPM…" else " (à saisir ou taper au doigt)…" }

/** Tempo d'un titre depuis une liste : rien ne joue, les lumières sont remises sans tempo après les essais. */
fun Activity.tempoFromMenu(s: Song) = askTempo(s) { saved ->
    Lights.Output.setTempo(0)
    if (saved != null) toast("« ${s.title} » : " + if (saved > 0) "$saved BPM" else "sans tempo")
}
