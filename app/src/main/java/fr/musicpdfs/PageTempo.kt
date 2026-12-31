package fr.musicpdfs

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.text.InputType
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * Tempo affiché sur une page du lecteur : une pastille qui clignote sur chaque temps, quelques secondes ou tant que la page est là.
 * Clé `tempo_pages_<titre>` : {"rang de la page": {"bpm": 150, "secs": 10}}. Affichage seulement : les lumières suivent le tempo du titre.
 */
object PageTempo {
    private const val KEY = "tempo_pages_"
    const val ALWAYS = 0
    val DURATIONS = listOf(10, 20, 30, ALWAYS)

    /** [bpm] : 0 = celui du titre, même s'il change plus tard. [secs] : durée d'affichage, [ALWAYS] = tant que la page est affichée. */
    data class Mark(val bpm: Int, val secs: Int)

    private fun parse(raw: String): Map<Int, Mark> = try {
        val o = JSONObject(raw)
        o.keys().asSequence().mapNotNull { k ->
            val p = o.optJSONObject(k) ?: return@mapNotNull null
            k.toIntOrNull()?.let { it to Mark(p.optInt("bpm").coerceIn(0, 300), p.optInt("secs").coerceAtLeast(0)) }
        }.toMap()
    } catch (e: Exception) { emptyMap() }

    /** Pages de [s] qui montrent le tempo ; une version de setlist jamais modifiée a celles du document d'origine. */
    fun of(s: Song): Map<Int, Mark> {
        val p = Store.settings() ?: return emptyMap()
        return (p.getString(KEY + s.id, null) ?: s.origin?.let { p.getString(KEY + it, null) })?.let { parse(it) } ?: emptyMap()
    }

    fun save(s: Song, pages: Map<Int, Mark>) {
        val e = Store.settings()?.edit() ?: return
        // vide mais écrit : une version de setlist ne doit pas reprendre les pages de l'original
        if (pages.isEmpty() && s.origin == null) e.remove(KEY + s.id)
        else e.putString(KEY + s.id, JSONObject().apply {
            for ((p, m) in pages) put(p.toString(), JSONObject().put("bpm", m.bpm).put("secs", m.secs))
        }.toString())
        e.apply()
    }

    fun titleBpm(ctx: Context, s: Song): Int = Lights.bpm(ctx, s.id).takeIf { it > 0 } ?: s.origin?.let { Lights.bpm(ctx, it) } ?: 0

    /** BPM à montrer pour [m] (0 : le tempo du titre a été enlevé, il n'y a plus rien à montrer). */
    fun bpm(ctx: Context, s: Song, m: Mark): Int = if (m.bpm > 0) m.bpm else titleBpm(ctx, s)

    /**
     * Fenêtre « Tempo sur cette page ». [after] : appelé après un changement, avec l'instant du dernier « tap »
     * (elapsedRealtime) pour caler le clignotement, ou -1.
     */
    fun edit(a: Activity, s: Song, page: Int, after: (Long) -> Unit) {
        val pages = of(s); val cur = pages[page]
        val title = titleBpm(a, s)
        var secs = cur?.secs ?: DURATIONS[0]
        var tapped = -1L
        // déjà réglé, sinon le tempo du titre, sinon celui de la page d'avant qui en a un
        val start = cur?.let { bpm(a, s, it) }?.takeIf { it > 0 } ?: title.takeIf { it > 0 }
            ?: pages.filterKeys { it < page }.maxByOrNull { it.key }?.value?.bpm ?: 0
        val bpmE = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(); hint = "BPM (ex. 120)"
            if (start > 0) setText(start.toString())
        }
        val durations = if (secs in DURATIONS) DURATIONS else listOf(secs) + DURATIONS
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(8))
            addView(a.subText().apply {
                setTextColor(TEXT_COLOR)
                text = "Une pastille clignote en bas de la page, sur chaque temps." + if (title > 0) " Tempo du titre : $title BPM." else ""
            })
            addView(bpmE, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
            addView(a.tapPad(bpmE) { _, now -> tapped = now }, LinearLayout.LayoutParams(-1, a.dp(96)).apply { topMargin = a.dp(8) })
            addView(a.subText().apply { text = "Afficher pendant :"; setPadding(0, a.dp(12), 0, 0) })
            addView(a.chips(durations.map { if (it == ALWAYS) "Toujours" else "$it s" }, durations.indexOf(secs)) { secs = durations[it] }.apply { setPadding(0, a.dp(6), 0, a.dp(4)) })
        }
        a.formDialog("🥁 Tempo sur la page ${page + 1}", box, onDelete = if (cur == null) null else ({ save(s, pages - page); after(-1L) })) {
            val v = bpmE.text.toString().toIntOrNull() ?: 0
            if (v !in 30..300) { a.toast("Indiquez un tempo entre 30 et 300 BPM."); false }
            else { save(s, pages + (page to Mark(if (v == title) 0 else v, secs))); after(tapped); true }
        }
    }
}

/** Pastille « ● 150 » du lecteur : le rond s'allume sur chaque temps. Elle laisse passer les appuis (ils tournent la page). */
class TempoBadge(c: Context) : View(c) {
    private var bpm = 0
    private var origin = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD; textSize = c.dpf(if (c.isPhone) 20f else 28f) }
    private val r = c.dpf(if (c.isPhone) 10f else 14f)
    private val pad = c.dpf(if (c.isPhone) 10f else 14f)
    private val blink = object : Runnable {
        override fun run() {
            if (bpm <= 0 || !isShown) return
            invalidate()
            postDelayed(this, untilChange(SystemClock.elapsedRealtime() - origin, bpm))
        }
    }

    init { visibility = GONE }

    /** Montre [value] BPM, avec un temps à l'instant [at] (elapsedRealtime). */
    fun open(value: Int, at: Long) {
        val closed = bpm <= 0
        bpm = value; origin = at
        contentDescription = "Tempo : $value BPM"
        animate().cancel(); alpha = 1f
        visibility = VISIBLE
        requestLayout()
        if (closed) { scaleX = 0f; scaleY = 0f }
        animate().scaleX(1f).scaleY(1f).setDuration(200)
        restart()
    }

    fun close() {
        if (bpm <= 0) return
        bpm = 0
        removeCallbacks(blink)
        animate().cancel()
        animate().alpha(0f).setDuration(300).withEndAction { visibility = GONE }
    }

    private fun restart() { removeCallbacks(blink); post(blink) }

    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); if (v == VISIBLE) restart() else removeCallbacks(blink) }
    override fun onDetachedFromWindow() { removeCallbacks(blink); super.onDetachedFromWindow() }

    private var shown = ""
    override fun onMeasure(w: Int, h: Int) {
        if (bpm > 0) shown = bpm.toString() // en se fermant, elle garde son chiffre
        setMeasuredDimension((pad * 3 + r * 2 + label.measureText(shown)).toInt(), (pad * 1.4f + r * 2).toInt())
    }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat()
        val on = bpm > 0 && isOn(SystemClock.elapsedRealtime() - origin, bpm)
        paint.style = Paint.Style.FILL; paint.color = 0xD9000000.toInt()
        c.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
        paint.color = if (on) 0xFFFF3B30.toInt() else 0xFF4A1A17.toInt()
        c.drawCircle(pad + r, h / 2, if (on) r else r * 0.8f, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dpf(1.5f); paint.color = if (on) 0xFFFF3B30.toInt() else 0xFF777777.toInt()
        val s = paint.strokeWidth / 2
        c.drawRoundRect(s, s, width - s, h - s, h / 2, h / 2, paint)
        c.drawText(shown, pad * 2 + r * 2, h / 2 - (label.ascent() + label.descent()) / 2, label)
    }

    companion object {
        private fun period(bpm: Int) = 60000.0 / bpm
        private fun lit(bpm: Int) = minOf(period(bpm) * 0.4, 200.0)

        /** Allumée à [t] ms du premier temps ? */
        fun isOn(t: Long, bpm: Int): Boolean = maxOf(0L, t) % period(bpm) < lit(bpm)

        /** Millisecondes avant le prochain allumage ou la prochaine extinction : recalculé à chaque fois, le tempo ne dérive pas. */
        fun untilChange(t: Long, bpm: Int): Long {
            val x = maxOf(0L, t) % period(bpm); val on = lit(bpm)
            return Math.ceil((if (x < on) on else period(bpm)) - x).toLong().coerceAtLeast(1L)
        }
    }
}
