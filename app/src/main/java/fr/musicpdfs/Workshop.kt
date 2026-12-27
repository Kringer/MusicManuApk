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
    /** Vitesse de chaque LED (1 lent … 10 rapide). */
    var speed = IntArray(0)
    val selected = LinkedHashSet<Int>()
    /** Ambiance en cours de dessin : les LED de l'écran s'animent comme les vraies (null = couleurs fixes). */
    var sceneOf: (() -> Lights.Scene)? = null
    private val t0 = android.os.SystemClock.elapsedRealtime()
    var onSelection: () -> Unit = {}
    var onMoved: () -> Unit = {}

    private val cell = ctx.dpf(46f)
    private val gap = ctx.dpf(6f)
    private val pad = ctx.dpf(8f)
    private val header = ctx.dpf(26f)
    /** Place du nom de l'effet sous chaque LED. */
    private val label = ctx.dpf(15f)
    private val selColor = 0xFF2196F3.toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val title = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_COLOR; textSize = ctx.dpf(13f); typeface = Typeface.DEFAULT_BOLD }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(13f); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(12f); textAlign = Paint.Align.CENTER }
    private val fxText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = ctx.dpf(10f); textAlign = Paint.Align.CENTER; color = SUB_COLOR }

    /** Charge le montage ; garde les couleurs déjà posées si le nombre de LED ne change pas. */
    fun setRig(list: MutableList<Lights.Device>, r: Lights.Rig) {
        devices = list; rig = r
        if (colors.size != r.units) {
            colors = IntArray(r.units) { colors.getOrElse(it) { 0 } }
            fx = Array(r.units) { fx.getOrElse(it) { Lights.FX_FIXED } }
            speed = IntArray(r.units) { speed.getOrElse(it) { 5 } }
            selected.retainAll { it < r.units }
        }
        requestLayout(); invalidate()
    }

    private fun perRow(d: Lights.Device) = d.count.coerceIn(1, if (d.count <= 12) 12 else 8)
    private fun blockSize(d: Lights.Device): Pair<Float, Float> {
        val per = perRow(d); val rows = (d.count + per - 1) / per
        val w = maxOf(per * (cell + gap) - gap + pad * 2, context.dpf(110f))
        return w to header + rows * (cell + label + gap) - gap + pad * 2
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
        return (r.left + pad + col * (cell + gap) + cell / 2) to (r.top + header + pad + row * (cell + label + gap) + cell / 2)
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
        val scene = sceneOf?.invoke()
        val t = (android.os.SystemClock.elapsedRealtime() - t0) / 1000.0
        val rad = cell / 2 - context.dpf(5f)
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
                val base = colors[g]
                // couleur vue à cet instant : l'effet de la LED appliqué (clignote, respire, arc-en-ciel…)
                val shown = if (scene != null && base != 0) {
                    val st = Lights.ledState(scene, t, g, g, rig.units, 100)
                    val lv = st.level.coerceIn(0f, 1f)
                    Color.rgb(Math.round(st.rgb[0] * lv), Math.round(st.rgb[1] * lv), Math.round(st.rgb[2] * lv))
                } else if (base == 0) 0xFF202020.toInt() else base or 0xFF000000.toInt()
                fill.color = if (Color.red(shown) + Color.green(shown) + Color.blue(shown) < 24) 0xFF202020.toInt() else shown
                c.drawCircle(cx, cy, rad, fill)
                // liseré de la couleur choisie (visible même quand la LED est éteinte par l'effet)
                stroke.color = if (base == 0) 0xFF555555.toInt() else base or 0xFF000000.toInt()
                stroke.strokeWidth = context.dpf(2f)
                c.drawCircle(cx, cy, rad, stroke)
                if (g in selected) {
                    // sélection : anneau bleu détaché par un trait noir, lisible sur une LED blanche
                    stroke.color = Color.BLACK; stroke.strokeWidth = context.dpf(3f)
                    c.drawCircle(cx, cy, rad + context.dpf(2.5f), stroke)
                    stroke.color = selColor; stroke.strokeWidth = context.dpf(3.5f)
                    c.drawCircle(cx, cy, rad + context.dpf(5f), stroke)
                }
                val light = Color.red(fill.color) * 0.3 + Color.green(fill.color) * 0.59 + Color.blue(fill.color) * 0.11 > 150
                num.color = if (light) Color.BLACK else Color.WHITE
                c.drawText((g + 1).toString(), cx, cy + context.dpf(5f), num)
                val m = fxMark(fx[g])
                if (m.isNotEmpty()) c.drawText(m, cx + cell / 2 - context.dpf(6f), cy - cell / 2 + context.dpf(10f), mark)
                // nom de l'effet sous la LED
                fxText.color = if (fx[g] == Lights.FX_FIXED) SUB_COLOR else TEXT_COLOR
                c.drawText(fxName(fx[g]) + if (fx[g] != Lights.FX_FIXED && fx[g] != Lights.FX_AUTO) " · ${speed[g]}" else "", cx, cy + cell / 2 + context.dpf(11f), fxText)
            }
        }
        // animation tant qu'un effet tourne et que l'atelier est affiché
        if (scene != null && isShown && fx.any { it != Lights.FX_FIXED }) postInvalidateOnAnimation()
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
        fun fxName(f: String) = when (f) {
            Lights.FX_BLINK -> "Clignote"; Lights.FX_STROBE -> "Flash"; Lights.FX_PULSE -> "Respire"; Lights.FX_RAINBOW -> "Arc-en-ciel"
            Lights.FX_CHASE -> "Chenillard"; Lights.FX_MUSIC -> "Musique"; Lights.FX_AUTO -> "Auto"; else -> "Fixe"
        }
        fun fxMark(f: String) = when (f) {
            Lights.FX_BLINK -> "✦"; Lights.FX_STROBE -> "⚡"; Lights.FX_PULSE -> "〰"; Lights.FX_RAINBOW -> "🌈"
            Lights.FX_CHASE -> "➜"; Lights.FX_MUSIC -> "🎵"; Lights.FX_AUTO -> "🤖"; else -> ""
        }
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}

/**
 * Modèles prêts à l'emploi de l'atelier : chacun se dessine sur le nombre de LED du montage (barre + PAR…),
 * puis se retouche comme on veut. Couleurs, effet et vitesse de chaque LED.
 */
object WorkshopTemplates {
    class Design(val colors: IntArray, val fx: Array<String>, val speed: IntArray)
    class Template(val group: String, val name: String, val build: (Int) -> Design)

    private const val RED = 0xFF0000; private const val ORANGE = 0xFF6E00; private const val AMBER = 0xFFA000
    private const val YELLOW = 0xFFD200; private const val GREEN = 0x00FF1E; private const val CYAN = 0x00DCFF
    private const val BLUE = 0x0028FF; private const val DEEP = 0x000C60; private const val PURPLE = 0x8C00FF
    private const val PINK = 0xFF1E78; private const val WHITE = 0xFFFFFF; private const val WARM = 0xFFB060
    private const val OFF = 0

    /** Dégradé de couleurs le long des LED. */
    fun grad(n: Int, cols: List<Int>): IntArray = IntArray(n) { i ->
        if (cols.size == 1 || n <= 1) return@IntArray cols[0]
        val pos = i.toFloat() / (n - 1) * (cols.size - 1)
        val a = cols[pos.toInt().coerceAtMost(cols.size - 2)]; val b = cols[(pos.toInt() + 1).coerceAtMost(cols.size - 1)]
        val f = pos - pos.toInt().coerceAtMost(cols.size - 2)
        fun mix(sh: Int) = Math.round(((a shr sh) and 0xFF) * (1 - f) + ((b shr sh) and 0xFF) * f)
        (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }
    /** Couleurs répétées une LED sur deux, trois… */
    fun cycle(n: Int, vararg cols: Int) = IntArray(n) { cols[it % cols.size] }
    /** LED du milieu (le tiers central, au moins 2 si possible). */
    fun middle(n: Int): Set<Int> { val w = maxOf(if (n >= 4) 2 else 1, n / 3); val a = (n - w) / 2; return (a until a + w).toSet() }

    private fun d(n: Int, colors: IntArray, fx: (Int) -> String, speed: (Int) -> Int) =
        Design(colors, Array(n) { fx(it) }, IntArray(n) { speed(it).coerceIn(1, 10) })
    private fun all(n: Int, colors: IntArray, f: String, sp: Int) = d(n, colors, { f }, { sp })

    val ALL: List<Template> = listOf(
        // ---- Ballades ----
        Template("Ballade", "Ballade bleue (respiration lente)") { n -> all(n, IntArray(n) { BLUE }, Lights.FX_PULSE, 2) },
        Template("Ballade", "Ballade ambrée") { n -> all(n, IntArray(n) { AMBER }, Lights.FX_PULSE, 1) },
        Template("Ballade", "Coucher de soleil (dégradé fixe)") { n -> all(n, grad(n, listOf(RED, ORANGE, YELLOW)), Lights.FX_FIXED, 5) },
        Template("Ballade", "Océan (bleu → cyan qui ondule)") { n -> d(n, grad(n, listOf(DEEP, BLUE, CYAN)), { Lights.FX_PULSE }, { 2 + it % 3 }) },
        Template("Ballade", "Romantique (rose et violet)") { n -> d(n, cycle(n, PINK, PURPLE), { Lights.FX_PULSE }, { if (it % 2 == 0) 1 else 2 }) },
        Template("Ballade", "Bougies (blanc chaud qui vacille)") { n -> d(n, IntArray(n) { WARM }, { Lights.FX_PULSE }, { 3 + (it * 7) % 4 }) },
        Template("Ballade", "Nuit étoilée (bleu nuit, étoiles blanches)") { n ->
            val c = IntArray(n) { if (it % 3 == 1) WHITE else DEEP }; d(n, c, { if (it % 3 == 1) Lights.FX_PULSE else Lights.FX_FIXED }, { 2 + it % 3 }) },
        Template("Ballade", "Forêt (verts doux)") { n -> d(n, grad(n, listOf(0x005010, GREEN, 0x60FF60)), { Lights.FX_PULSE }, { 1 + it % 2 }) },
        // ---- Rock ----
        Template("Rock", "Rock rouge (rouge fixe, flash blanc)") { n ->
            val c = IntArray(n) { if (it % 3 == 2) WHITE else RED }; d(n, c, { if (it % 3 == 2) Lights.FX_STROBE else Lights.FX_FIXED }, { 7 }) },
        Template("Rock", "Rouge / bleu qui alternent") { n -> d(n, cycle(n, RED, BLUE), { Lights.FX_BLINK }, { 6 }) },
        Template("Rock", "Chenillard rouge") { n -> all(n, IntArray(n) { RED }, Lights.FX_CHASE, 7) },
        Template("Rock", "Chenillard blanc rapide") { n -> all(n, IntArray(n) { WHITE }, Lights.FX_CHASE, 10) },
        Template("Rock", "Feu (rouge, orange, jaune)") { n -> d(n, cycle(n, RED, ORANGE, YELLOW), { Lights.FX_PULSE }, { 6 + (it * 5) % 5 }) },
        Template("Rock", "Orage (bleu, éclairs blancs)") { n ->
            val c = IntArray(n) { if (it % 4 == 1) WHITE else BLUE }; d(n, c, { if (it % 4 == 1) Lights.FX_STROBE else Lights.FX_PULSE }, { if (it % 4 == 1) 9 else 3 }) },
        Template("Rock", "Violet / vert punk") { n -> d(n, cycle(n, PURPLE, GREEN), { Lights.FX_BLINK }, { if (it % 2 == 0) 5 else 7 }) },
        // ---- Solos ----
        Template("Solo", "Solo batterie (blanc au milieu qui clignote)") { n ->
            val m = middle(n); d(n, IntArray(n) { if (it in m) WHITE else RED }, { if (it in m) Lights.FX_BLINK else Lights.FX_FIXED }, { 8 }) },
        Template("Solo", "Solo guitare (projecteur blanc au centre)") { n ->
            val m = middle(n); d(n, IntArray(n) { if (it in m) WHITE else PURPLE }, { if (it in m) Lights.FX_FIXED else Lights.FX_PULSE }, { 2 }) },
        Template("Solo", "Solo basse (bleu profond qui suit la musique)") { n ->
            val m = middle(n); d(n, IntArray(n) { if (it in m) CYAN else DEEP }, { if (it in m) Lights.FX_MUSIC else Lights.FX_FIXED }, { 6 }) },
        Template("Solo", "Solo clavier (arc-en-ciel au milieu)") { n ->
            val m = middle(n); d(n, IntArray(n) { if (it in m) WHITE else BLUE }, { if (it in m) Lights.FX_RAINBOW else Lights.FX_FIXED }, { 4 }) },
        Template("Solo", "Solo chant (blanc chaud, côtés éteints)") { n ->
            val m = middle(n); all(n, IntArray(n) { if (it in m) WARM else OFF }, Lights.FX_FIXED, 5) },
        // ---- Musique ----
        Template("Musique", "Tout suit la musique (dégradé arc-en-ciel)") { n -> all(n, grad(n, listOf(RED, YELLOW, GREEN, CYAN, BLUE, PURPLE)), Lights.FX_MUSIC, 6) },
        Template("Musique", "Musique au centre, côtés bleus fixes") { n ->
            val m = middle(n); d(n, IntArray(n) { if (it in m) WHITE else BLUE }, { if (it in m) Lights.FX_MUSIC else Lights.FX_FIXED }, { 6 }) },
        Template("Musique", "Rouge qui tape sur la musique") { n -> all(n, IntArray(n) { RED }, Lights.FX_MUSIC, 4) },
        Template("Musique", "Côtés musique, centre fixe ambré") { n ->
            val m = middle(n); d(n, IntArray(n) { if (it in m) AMBER else PINK }, { if (it in m) Lights.FX_FIXED else Lights.FX_MUSIC }, { 7 }) },
        // ---- Finals ----
        Template("Final", "Final arc-en-ciel") { n -> all(n, IntArray(n) { WHITE }, Lights.FX_RAINBOW, 6) },
        Template("Final", "Final flash blanc") { n -> all(n, IntArray(n) { WHITE }, Lights.FX_STROBE, 9) },
        Template("Final", "Final couleurs qui clignotent") { n ->
            d(n, cycle(n, RED, GREEN, BLUE, YELLOW, PURPLE, CYAN), { Lights.FX_BLINK }, { 5 + it % 4 }) },
        Template("Final", "Final chenillard arc-en-ciel") { n -> all(n, grad(n, listOf(RED, YELLOW, GREEN, CYAN, BLUE, PURPLE)), Lights.FX_CHASE, 8) },
        Template("Final", "Salut (blanc chaud fixe)") { n -> all(n, IntArray(n) { WARM }, Lights.FX_FIXED, 5) },
        // ---- Intros / fêtes ----
        Template("Ambiance", "Intro douce (bleu nuit)") { n -> all(n, IntArray(n) { DEEP }, Lights.FX_FIXED, 5) },
        Template("Ambiance", "Montée (bleu → blanc qui respire)") { n -> d(n, grad(n, listOf(BLUE, CYAN, WHITE)), { Lights.FX_PULSE }, { 3 }) },
        Template("Ambiance", "Disco (couleurs, vitesses mélangées)") { n ->
            d(n, cycle(n, PINK, CYAN, YELLOW, PURPLE, GREEN), { listOf(Lights.FX_BLINK, Lights.FX_PULSE, Lights.FX_STROBE)[it % 3] }, { 4 + (it * 3) % 6 }) },
        Template("Ambiance", "Gyrophare (bleu / rouge rapide)") { n -> d(n, cycle(n, BLUE, RED), { Lights.FX_STROBE }, { if (it % 2 == 0) 6 else 8 }) },
        Template("Ambiance", "Noël (rouge et vert)") { n -> d(n, cycle(n, RED, GREEN), { Lights.FX_BLINK }, { 3 }) },
        Template("Ambiance", "Halloween (orange et violet)") { n -> d(n, cycle(n, ORANGE, PURPLE), { Lights.FX_PULSE }, { if (it % 2 == 0) 3 else 5 }) },
        Template("Ambiance", "Bleu blanc rouge") { n -> all(n, IntArray(n) { listOf(BLUE, WHITE, RED)[minOf(2, it * 3 / maxOf(n, 1))] }, Lights.FX_FIXED, 5) },
        Template("Ambiance", "Glace (blanc et cyan)") { n -> d(n, cycle(n, WHITE, CYAN), { Lights.FX_PULSE }, { 2 + it % 2 }) },
        Template("Ambiance", "Pastel (couleurs douces fixes)") { n -> all(n, cycle(n, 0xFF8CB4, 0x8CDCFF, 0xFFE68C, 0xB48CFF, 0x8CFFB4), Lights.FX_FIXED, 5) },
    )
}
