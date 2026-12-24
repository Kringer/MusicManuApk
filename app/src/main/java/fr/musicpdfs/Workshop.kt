package fr.musicpdfs

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/**
 * Atelier : tout le matériel dessiné LED par LED. On place les appareils en glissant leur nom, on choisit des LED
 * d'un appui ou en glissant le doigt dessus (comme un pinceau), puis une couleur et un effet.
 * Le résultat est une ambiance « à la suite » (motif sur toutes les LED du montage, dans l'ordre du plan).
 */
class WorkshopView(ctx: Context) : View(ctx) {
    var devices: MutableList<Lights.Device> = mutableListOf()
    var rig: Lights.Rig = Lights.buildRig(emptyList(), 0)
    /** Couleur de chaque LED du montage (0xRRGGBB, 0 = éteinte), dans l'ordre du plan. */
    var colors = IntArray(0)
    /** Effet de chaque LED (Lights.FX_…) : chacune le sien. */
    var fx = Array(0) { Lights.FX_FIXED }
    val selected = LinkedHashSet<Int>()
    var onSelection: () -> Unit = {}
    var onMoved: () -> Unit = {}

    private val cell = ctx.dpf(46f)
    private val gap = ctx.dpf(6f)
    private val pad = ctx.dpf(8f)
    private val header = ctx.dpf(26f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_COLOR; textSize = ctx.dpf(13f); typeface = Typeface.DEFAULT_BOLD }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(13f); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(12f); textAlign = Paint.Align.CENTER }

    /** Charge le montage ; garde les couleurs déjà posées si le nombre de LED ne change pas. */
    fun setRig(list: MutableList<Lights.Device>, r: Lights.Rig) {
        devices = list; rig = r
        if (colors.size != r.units) {
            colors = IntArray(r.units) { colors.getOrElse(it) { 0 } }
            fx = Array(r.units) { fx.getOrElse(it) { Lights.FX_FIXED } }
            selected.retainAll { it < r.units }
        }
        requestLayout(); invalidate()
    }

    private fun perRow(d: Lights.Device) = d.count.coerceIn(1, if (d.count <= 12) 12 else 8)
    private fun blockSize(d: Lights.Device): Pair<Float, Float> {
        val per = perRow(d); val rows = (d.count + per - 1) / per
        val w = maxOf(per * (cell + gap) - gap + pad * 2, context.dpf(110f))
        return w to header + rows * (cell + gap) - gap + pad * 2
    }
    private fun blockRect(d: Lights.Device): RectF {
        val (w, h) = blockSize(d)
        val x = pad + d.x * (width - w - pad * 2).coerceAtLeast(0f)
        val y = pad + d.y * (height - h - pad * 2).coerceAtLeast(0f)
        return RectF(x, y, x + w, y + h)
    }
    private fun ledCenter(p: Lights.Patch, k: Int): Pair<Float, Float> {
        val r = blockRect(p.device); val per = perRow(p.device)
        val col = k % per; val row = k / per
        return (r.left + pad + col * (cell + gap) + cell / 2) to (r.top + header + pad + row * (cell + gap) + cell / 2)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // assez haut pour empiler les appareils, au moins la place donnée
        val need = (devices.sumOf { blockSize(it).second.toDouble() } + pad * (devices.size + 1)).toInt()
        val h = maxOf(need, MeasureSpec.getSize(heightMeasureSpec), context.dpf(240f).toInt())
        setMeasuredDimension(w, h)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        fill.color = 0xCC0C0C0C.toInt()
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), context.dpf(12f), context.dpf(12f), fill)
        if (rig.patches.isEmpty()) {
            num.color = SUB_COLOR
            c.drawText("Aucun appareil : ajoutez-les dans l'onglet DMX › Appareils.", width / 2f, height / 2f, num)
            return
        }
        for (p in rig.patches) {
            val d = p.device
            val r = blockRect(d)
            fill.color = if (d === dragging) 0xFF2A2A2A.toInt() else CARD
            c.drawRoundRect(r, context.dpf(12f), context.dpf(12f), fill)
            stroke.color = 0xFF4A4A4A.toInt(); stroke.strokeWidth = context.dpf(1.5f)
            c.drawRoundRect(r, context.dpf(12f), context.dpf(12f), stroke)
            c.drawText("⠿ " + d.name, r.left + pad, r.top + context.dpf(18f), title)
            for (k in 0 until d.count) {
                val g = p.first + k
                if (g >= colors.size) break
                val (cx, cy) = ledCenter(p, k)
                val col = colors[g]
                fill.color = if (col == 0) 0xFF202020.toInt() else col or 0xFF000000.toInt()
                c.drawCircle(cx, cy, cell / 2 - context.dpf(2f), fill)
                val on = g in selected
                stroke.color = if (on) Color.WHITE else 0xFF666666.toInt()
                stroke.strokeWidth = context.dpf(if (on) 4f else 1f)
                c.drawCircle(cx, cy, cell / 2 - context.dpf(2f), stroke)
                val light = Color.red(fill.color) * 0.3 + Color.green(fill.color) * 0.59 + Color.blue(fill.color) * 0.11 > 150
                num.color = if (light) Color.BLACK else Color.WHITE
                c.drawText((g + 1).toString(), cx, cy + context.dpf(5f), num)
                val m = fxMark(fx[g])
                if (m.isNotEmpty()) c.drawText(m, cx + cell / 2 - context.dpf(6f), cy - cell / 2 + context.dpf(10f), mark)
            }
        }
    }

    // ---------- toucher ----------
    private var dragging: Lights.Device? = null
    private var grabDx = 0f; private var grabDy = 0f
    private var downX = 0f; private var downY = 0f
    private var moved = false
    private var downLed = -1
    private var painting = false
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    private fun ledAt(x: Float, y: Float): Int {
        for (p in rig.patches) for (k in 0 until p.device.count) {
            val (cx, cy) = ledCenter(p, k)
            if (Math.hypot((x - cx).toDouble(), (y - cy).toDouble()) <= cell / 2) return p.first + k
        }
        return -1
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; moved = false; painting = false
                downLed = ledAt(e.x, e.y)
                dragging = if (downLed >= 0) null else rig.patches.map { it.device }.lastOrNull { blockRect(it).let { r -> e.y < r.top + header && r.contains(e.x, e.y) } }
                dragging?.let { val r = blockRect(it); grabDx = e.x - r.left; grabDy = e.y - r.top }
                parent?.requestDisallowInterceptTouchEvent(dragging != null || downLed >= 0)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) > slop) moved = true
                if (!moved) return true
                val d = dragging
                if (d != null) {
                    val (w, h) = blockSize(d)
                    d.x = ((e.x - grabDx - pad) / (width - w - pad * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    d.y = ((e.y - grabDy - pad) / (height - h - pad * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
                    invalidate()
                } else if (downLed >= 0) {
                    // pinceau : chaque LED survolée s'ajoute à la sélection
                    if (!painting) { painting = true; selected.add(downLed) }
                    val g = ledAt(e.x, e.y)
                    if (g >= 0 && selected.add(g)) { invalidate(); onSelection() }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging != null) { if (moved) onMoved(); dragging = null; invalidate() }
                else if (!moved && downLed >= 0) { if (!selected.remove(downLed)) selected.add(downLed); invalidate(); performClick() }
                else if (!moved && downLed < 0) { selected.clear(); invalidate() }
                onSelection()
                return true
            }
            MotionEvent.ACTION_CANCEL -> { dragging = null; invalidate(); return true }
        }
        return super.onTouchEvent(e)
    }

    companion object {
        /** Petit repère de l'effet sur la LED. */
        fun fxMark(f: String) = when (f) {
            Lights.FX_BLINK -> "✦"; Lights.FX_STROBE -> "⚡"; Lights.FX_PULSE -> "〰"; Lights.FX_RAINBOW -> "🌈"
            Lights.FX_CHASE -> "➜"; Lights.FX_MUSIC -> "🎵"; else -> ""
        }
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
