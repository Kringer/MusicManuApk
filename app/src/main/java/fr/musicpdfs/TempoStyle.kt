package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView

/** Façon de montrer le tempo sur les pages, la même partout : clés `tempo_shape`, `tempo_blink` et `tempo_size` des réglages. */
object TempoStyle {
    enum class Shape(val label: String) { DOT("Rond"), SQUARE("Carré"), METRONOME("Métronome"), POINTS("4 points"), BORDER("Contour de la page") }

    enum class Blink(val label: String, val help: String) {
        FLASH("Flash", "S'allume brièvement sur chaque temps."),
        HALF("Moitié-moitié", "Allumé la moitié du temps, éteint l'autre moitié."),
        LONG("Longtemps allumé", "Reste allumé, s'éteint juste avant le temps suivant."),
        FADE("Fondu", "S'allume d'un coup sur le temps, puis s'éteint doucement."),
        ALTERNATE("Un temps sur deux", "Allumé un temps, éteint le suivant : plus calme quand c'est rapide.")
    }

    val SIZES = listOf("Petit", "Moyen", "Grand")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun shape(ctx: Context): Shape = prefs(ctx).getString("tempo_shape", null).let { k -> Shape.values().firstOrNull { it.name == k } } ?: Shape.DOT
    fun setShape(ctx: Context, s: Shape) = prefs(ctx).edit().putString("tempo_shape", s.name).apply()
    fun blink(ctx: Context): Blink = prefs(ctx).getString("tempo_blink", null).let { k -> Blink.values().firstOrNull { it.name == k } } ?: Blink.FLASH
    fun setBlink(ctx: Context, b: Blink) = prefs(ctx).edit().putString("tempo_blink", b.name).apply()
    fun size(ctx: Context): Int = prefs(ctx).getInt("tempo_size", 1).coerceIn(SIZES.indices)
    fun setSize(ctx: Context, i: Int) = prefs(ctx).edit().putInt("tempo_size", i).apply()

    fun label(ctx: Context) = shape(ctx).label + ", " + blink(ctx).label.lowercase()

    /** Les choix, avec un aperçu qui bat à 110 BPM. */
    fun panel(ctx: Context): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val demo = TempoBadge(ctx).apply { bottomInset = ctx.dpf(10f) }
        addView(FrameLayout(ctx).apply {
            background = ctx.roundRect(0xFFE8E8E8.toInt(), 0xFF777777.toInt(), 4, 1)
            addView(demo, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, ctx.dp(if (ctx.isPhone) 140 else 180)).apply { topMargin = ctx.dp(6) })
        demo.open(110, SystemClock.elapsedRealtime())
        val help = ctx.subText().apply { text = blink(ctx).help; setPadding(ctx.dp(4), ctx.dp(4), 0, 0) }
        fun row(title: String, labels: List<String>, selected: Int, onChange: (Int) -> Unit) {
            addView(ctx.subText().apply { text = title; setTextColor(TEXT_COLOR); setPadding(ctx.dp(4), ctx.dp(12), 0, ctx.dp(6)) })
            // les puces passent à la ligne quand l'écran est étroit
            val chips = ctx.chips(labels, selected) { onChange(it); demo.reloadStyle() }
            val views = (0 until chips.childCount).map { chips.getChildAt(it) }
            chips.removeAllViews()
            addView(FlowLayout(ctx).apply { views.forEach { v -> addView(FrameLayout(ctx).apply { setPadding(0, 0, ctx.dp(6), ctx.dp(6)); addView(v, FrameLayout.LayoutParams(-2, -2)) }) } },
                LinearLayout.LayoutParams(-1, -2))
        }
        row("Forme", Shape.values().map { it.label }, shape(ctx).ordinal) { setShape(ctx, Shape.values()[it]) }
        row("Clignotement", Blink.values().map { it.label }, blink(ctx).ordinal) { setBlink(ctx, Blink.values()[it]); help.text = Blink.values()[it].help }
        addView(help)
        row("Taille", SIZES, size(ctx)) { setSize(ctx, it) }
    }

    fun choose(a: Activity, onClose: () -> Unit) {
        val box = FrameLayout(a).apply { setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(4)); addView(panel(a)) }
        AlertDialog.Builder(a).setTitle("🎨 Style du tempo").setView(ScrollView(a).apply { addView(box) })
            .setPositiveButton("OK", null).create().apply { setOnDismissListener { onClose() } }.show()
    }
}

/**
 * Tempo affiché par-dessus la page, sur toute la surface du lecteur : en bas à gauche la forme choisie et le BPM, ou le contour de l'écran.
 * Elle laisse passer les appuis (ils tournent la page).
 */
class TempoBadge(c: Context) : View(c) {
    private var bpm = 0
    /** BPM dessiné : il reste pendant que le tempo s'efface. */
    private var shown = 0
    private var origin = 0L
    private var shape = TempoStyle.shape(c)
    private var blink = TempoStyle.blink(c)
    private var size = TempoStyle.size(c)
    /** Place à laisser en bas (boutons d'effet, nom du titre). */
    var bottomInset = 0f
        set(v) { if (v != field) { field = v; invalidate() } }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
    private val step = object : Runnable {
        override fun run() {
            if (bpm <= 0 || !isShown) return
            invalidate()
            if (blink == TempoStyle.Blink.FADE || shape == TempoStyle.Shape.METRONOME) postDelayed(this, 16L)
            else postDelayed(this, untilChange(SystemClock.elapsedRealtime() - origin, bpm, blink))
        }
    }

    init { visibility = GONE }

    /** Montre [value] BPM, avec un temps à l'instant [at] (elapsedRealtime). */
    fun open(value: Int, at: Long) {
        val closed = bpm <= 0
        bpm = value; shown = value; origin = at
        contentDescription = "Tempo : $value BPM"
        animate().cancel()
        if (closed) alpha = 0f
        visibility = VISIBLE
        animate().alpha(1f).setDuration(150).withEndAction(null)
        reloadStyle()
    }

    fun close() {
        if (bpm <= 0) return
        bpm = 0
        removeCallbacks(step)
        animate().cancel()
        animate().alpha(0f).setDuration(300).withEndAction { visibility = GONE }
    }

    /** Le style vient peut-être de changer dans les réglages. */
    fun reloadStyle() {
        shape = TempoStyle.shape(context); blink = TempoStyle.blink(context); size = TempoStyle.size(context)
        restart()
    }

    private fun restart() { removeCallbacks(step); post(step) }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) reloadStyle() }
    override fun onWindowVisibilityChanged(v: Int) { super.onWindowVisibilityChanged(v); if (v == VISIBLE) restart() else removeCallbacks(step) }
    override fun onDetachedFromWindow() { removeCallbacks(step); super.onDetachedFromWindow() }

    private fun mix(level: Float): Int {
        fun ch(a: Int, b: Int) = (a + (b - a) * level).toInt()
        return Color.rgb(ch(0x4A, 0xFF), ch(0x1A, 0x3B), ch(0x17, 0x30))
    }

    /** Hauteur de la pastille (au plus), pour ce qui doit se placer au-dessus ; 0 si rien n'est affiché. */
    fun boxHeight(): Float = if (bpm <= 0) 0f else context.dpf(if (context.isPhone) 10f else 14f) *
        if (TempoStyle.shape(context) == TempoStyle.Shape.BORDER) 2.6f else SCALES[TempoStyle.size(context)] * if (TempoStyle.shape(context) == TempoStyle.Shape.METRONOME) 4.6f else 3.2f

    /** Largeur de la forme, en unités. */
    private fun shapeWidth() = when (shape) {
        TempoStyle.Shape.DOT, TempoStyle.Shape.SQUARE -> 2f
        TempoStyle.Shape.METRONOME -> 4f
        TempoStyle.Shape.POINTS -> 7.4f
        TempoStyle.Shape.BORDER -> 0f
    }

    override fun onDraw(c: Canvas) {
        if (shown <= 0) return
        val t = if (bpm > 0) SystemClock.elapsedRealtime() - origin else 0L
        val level = if (bpm > 0) level(t, bpm, blink) else 0f
        val beats = maxOf(0L, t) * shown / 60000.0
        val base = context.dpf(if (context.isPhone) 10f else 14f)
        val border = shape == TempoStyle.Shape.BORDER
        if (border && level > 0f) {
            val w = base * floatArrayOf(0.6f, 1f, 1.6f)[size]
            paint.style = Paint.Style.STROKE; paint.strokeWidth = w
            paint.color = Color.argb((255 * level).toInt(), 0xFF, 0x3B, 0x30)
            c.drawRect(w / 2, w / 2, width - w / 2, height - w / 2, paint)
        }
        // tout est proportionnel à l'unité u : si c'est trop large pour l'écran, on réduit u
        val margin = context.dpf(12f) + if (border) base * 0.8f else 0f
        var u = base * if (border) 1f else SCALES[size]
        val num = shown.toString(); val sw = shapeWidth()
        fun textWidth(): Float { label.textSize = u * 1.8f; val n = label.measureText(num); label.textSize = u * 0.9f; return n + u * 0.35f + label.measureText("BPM") }
        fun total() = textWidth() + u * (if (sw > 0) sw + 2.8f else 2f)
        val room = width - 2 * margin
        if (room <= 0) return
        total().let { if (it > room) u *= room / it }
        val w = total()
        val h = u * if (shape == TempoStyle.Shape.METRONOME) 4.6f else if (border) 2.6f else 3.2f
        val x = margin; val y = height - bottomInset - h; val cy = y + h / 2
        val round = minOf(h / 2, u * 1.6f)
        paint.style = Paint.Style.FILL; paint.color = 0xD9000000.toInt()
        c.drawRoundRect(x, y, x + w, y + h, round, round, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = context.dpf(1.5f)
        paint.color = if (level > 0.5f) 0xFFFF3B30.toInt() else 0xFF777777.toInt()
        c.drawRoundRect(x, y, x + w, y + h, round, round, paint)
        paint.style = Paint.Style.FILL; paint.color = mix(level)
        val sx = x + u
        val grow = u * (0.8f + 0.2f * level)
        when (shape) {
            TempoStyle.Shape.DOT -> c.drawCircle(sx + u, cy, grow, paint)
            TempoStyle.Shape.SQUARE -> c.drawRoundRect(sx + u - grow, cy - grow, sx + u + grow, cy + grow, u * 0.2f, u * 0.2f, paint)
            TempoStyle.Shape.POINTS -> {
                val now = (beats.toLong() % 4).toInt()
                for (i in 0 until 4) {
                    // le point du temps en cours reste repérable même éteint
                    paint.color = mix(if (i == now) maxOf(level, 0.35f) else 0f)
                    c.drawCircle(sx + u * (0.7f + i * 2f), cy, u * if (i == now) 0.7f else 0.55f, paint)
                }
            }
            TempoStyle.Shape.METRONOME -> metronome(c, sx, y, h, u, beats, level)
            TempoStyle.Shape.BORDER -> {}
        }
        val tx = if (sw > 0) sx + u * (sw + 0.8f) else sx
        label.textSize = u * 1.8f
        val baseLine = cy - (label.ascent() + label.descent()) / 2
        c.drawText(num, tx, baseLine, label)
        val nw = label.measureText(num)
        label.textSize = u * 0.9f
        c.drawText("BPM", tx + nw + u * 0.35f, baseLine, label)
    }

    private val body = android.graphics.Path()

    /** Le balancier est au bout de sa course, à gauche puis à droite, sur chaque temps. */
    private fun metronome(c: Canvas, x: Float, y: Float, h: Float, u: Float, beats: Double, level: Float) {
        val cx = x + 2 * u; val top = y + u * 0.6f; val foot = y + h - u * 0.5f
        body.reset(); body.moveTo(cx - u * 0.6f, top); body.lineTo(cx + u * 0.6f, top)
        body.lineTo(cx + u * 1.5f, foot); body.lineTo(cx - u * 1.5f, foot); body.close()
        paint.style = Paint.Style.FILL; paint.color = 0xFF333333.toInt(); c.drawPath(body, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = u * 0.14f; paint.color = 0xFFAAAAAA.toInt(); c.drawPath(body, paint)
        val a = Math.toRadians(-32 * Math.cos(Math.PI * beats)); val py = foot - u * 0.6f; val len = py - top - u * 0.1f
        fun px(f: Float) = cx + (Math.sin(a) * len * f).toFloat()
        fun pyAt(f: Float) = py - (Math.cos(a) * len * f).toFloat()
        paint.strokeWidth = u * 0.22f; paint.strokeCap = Paint.Cap.ROUND; paint.color = Color.WHITE
        c.drawLine(cx, py, px(1f), pyAt(1f), paint)
        paint.strokeCap = Paint.Cap.BUTT
        paint.style = Paint.Style.FILL; paint.color = mix(level)
        c.drawCircle(px(0.68f), pyAt(0.68f), u * (0.5f + 0.15f * level), paint)
    }

    companion object {
        private val SCALES = floatArrayOf(1f, 1.5f, 2.2f)
        private fun period(bpm: Int) = 60000.0 / bpm
        /** Durée d'un cycle, et de sa partie allumée (au début), en ms. */
        private fun cycle(bpm: Int, b: TempoStyle.Blink): Pair<Double, Double> = period(bpm).let { p ->
            when (b) {
                TempoStyle.Blink.FLASH -> p to minOf(p * 0.4, 200.0)
                TempoStyle.Blink.HALF -> p to p / 2
                TempoStyle.Blink.LONG -> p to p - minOf(p * 0.3, 150.0)
                TempoStyle.Blink.FADE -> p to p * 0.9
                TempoStyle.Blink.ALTERNATE -> p * 2 to p
            }
        }

        /** Éclat (0 à 1) à [t] ms du premier temps. */
        fun level(t: Long, bpm: Int, b: TempoStyle.Blink): Float {
            val (len, on) = cycle(bpm, b)
            val x = maxOf(0L, t) % len
            if (x >= on) return 0f
            return if (b == TempoStyle.Blink.FADE) (1 - x / on).toFloat() else 1f
        }

        /** Millisecondes avant le prochain allumage ou la prochaine extinction : recalculé à chaque fois, le tempo ne dérive pas. */
        fun untilChange(t: Long, bpm: Int, b: TempoStyle.Blink): Long {
            val (len, on) = cycle(bpm, b)
            val x = maxOf(0L, t) % len
            return Math.ceil((if (x < on) on else len) - x).toLong().coerceAtLeast(1L)
        }
    }
}
