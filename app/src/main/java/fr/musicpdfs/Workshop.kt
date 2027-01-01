package fr.musicpdfs

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.TextUtils
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

/**
 * Atelier : tout le matériel dessiné LED par LED. On place les appareils en glissant leur nom, on choisit des LED
 * d'un appui ou en glissant le doigt dessus (comme un pinceau), puis une couleur et un effet, ou une lumière déjà
 * enregistrée (ambiance, scénario, enchaînement) qui ne joue que sur elles.
 * Le résultat est une ambiance « à la suite » (motif sur toutes les LED du montage, dans l'ordre du plan), ou un
 * scénario avec ce dessin quand des LED jouent une lumière enregistrée.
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
    /** Effet musique de chaque LED : seuil et retombée. */
    var mic = Array(0) { Lights.Mic() }
    /** Ambiance, scénario ou enchaînement joué par chaque LED à la place de son dessin (id ; null = dessin). */
    var looks = arrayOfNulls<String>(0)
    /** Nom et couleur (selon la sorte) d'une lumière enregistrée, et ce qui joue quand il y en a dans le dessin. */
    var lookName: (String) -> String = { "" }
    var lookTint: (String) -> Int = { TEXT_COLOR }
    var playing: () -> Lights.Look? = { null }
    /** Le montage en couleurs simples (rouge, vert, bleu), un appareil par univers : sert à voir une lumière à l'écran. */
    private var screen: Lights.Rig = Lights.buildRig(emptyList(), 0)
    /** Couleur du moment des LED qui jouent une lumière enregistrée. */
    private var live = IntArray(0)
    val selected = LinkedHashSet<Int>()
    /** Ambiance en cours de dessin : les LED de l'écran s'animent comme les vraies (null = couleurs fixes). */
    var sceneOf: (() -> Lights.Scene)? = null
    private var t0 = android.os.SystemClock.elapsedRealtime()
    /** Repart du début, en même temps que les vraies lumières. */
    fun restart() { t0 = android.os.SystemClock.elapsedRealtime(); invalidate() }
    var onSelection: () -> Unit = {}
    var onMoved: () -> Unit = {}

    /** Tablette : le dessin est plus grand. */
    private val zoom = if (ctx.isPhone) 1f else 1.35f
    private fun u(v: Float) = context.dpf(v * zoom)
    private val cell = u(46f)
    private val gap = u(6f)
    private val pad = u(8f)
    /** Haut d'un bloc : dessin de l'appareil et son nom (c'est aussi la poignée pour le déplacer). */
    private val header = u(38f)
    /** Place du nom de l'effet sous chaque LED. */
    private val label = u(15f)
    private val selColor = 0xFF2196F3.toInt()
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val art = RectF()
    private val title = android.text.TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_COLOR; textSize = u(13f); typeface = Typeface.DEFAULT_BOLD }
    private val num = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = u(13f); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }
    private val mark = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_COLOR; textSize = u(12f); textAlign = Paint.Align.CENTER }
    private val fxText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = u(10f); textAlign = Paint.Align.CENTER; color = SUB_COLOR }

    /** Charge le montage ; garde les couleurs déjà posées si le nombre de LED ne change pas. */
    fun setRig(list: MutableList<Lights.Device>, r: Lights.Rig) {
        devices = list; rig = r
        if (colors.size != r.units) {
            colors = IntArray(r.units) { colors.getOrElse(it) { 0 } }
            fx = Array(r.units) { fx.getOrElse(it) { Lights.FX_FIXED } }
            speed = IntArray(r.units) { speed.getOrElse(it) { 5 } }
            mic = Array(r.units) { mic.getOrElse(it) { Lights.Mic() } }
            looks = Array(r.units) { looks.getOrNull(it) }
            selected.retainAll { it < r.units }
        }
        live = IntArray(r.units)
        screen = Lights.Rig(r.patches.mapIndexed { i, p -> Lights.Patch(p.device.copy().apply { layout = listOf("r", "g", "b"); head = emptyList(); tail = emptyList() }, i, 1, p.first) },
            r.units, r.patches.indices.toSet())
        blocks.clear()
        requestLayout(); invalidate()
    }

    // ---------- place des appareils ----------

    /** Cadre de chaque appareil à l'écran. */
    private val blocks = HashMap<Lights.Device, RectF>()
    private var blocksFor = 0L
    /** Les appareils rangés en lignes par l'atelier, parce que leurs places enregistrées se chevaucheraient. */
    private var flowed = false

    private fun perRow(d: Lights.Device, w: Int = width): Int {
        val fit = ((w - pad * 4 + gap) / (cell + gap)).toInt().coerceAtLeast(1) // jamais plus large que l'écran
        return d.count.coerceIn(1, minOf(fit, if (d.count <= 12) 12 else 8))
    }
    private fun artWidth(d: Lights.Device) = u(if (d.kind == Lights.KIND_BAR) 58f else 34f)
    private fun blockSize(d: Lights.Device, w: Int = width): Pair<Float, Float> {
        val per = perRow(d, w); val rows = (d.count + per - 1) / per
        val need = pad * 3 + artWidth(d) + minOf(title.measureText("⠿ " + d.name), u(150f))
        return maxOf(per * (cell + gap) - gap + pad * 2, need).coerceAtMost((w - pad * 2).coerceAtLeast(1f)) to header + rows * (cell + label + gap) - gap + pad * 2
    }

    /** Appareils en lignes, de haut en bas puis de gauche à droite ; chaque ligne remplit la largeur. Renvoie la hauteur utilisée. */
    private fun flow(w: Int, out: MutableMap<Lights.Device, RectF>): Float {
        var y = pad; val line = ArrayList<Lights.Device>(); var used = 0f
        fun flush() {
            if (line.isEmpty()) return
            val extra = (w - pad * 2 - used).coerceAtLeast(0f) / line.size
            val h = line.maxOf { blockSize(it, w).second }; var x = pad
            for (d in line) { val bw = blockSize(d, w).first + extra; out[d] = RectF(x, y, x + bw, y + h); x += bw + pad }
            y += h + pad; line.clear(); used = 0f
        }
        for (d in rig.patches.map { it.device }.sortedWith(compareBy({ Math.round(it.y * 8) }, { it.x }))) {
            val bw = blockSize(d, w).first
            if (line.isNotEmpty() && used + pad + bw > w - pad * 2) flush()
            used += bw + if (line.isEmpty()) 0f else pad
            line.add(d)
        }
        flush()
        return y
    }

    private fun place() {
        val key = width.toLong() shl 32 or height.toLong()
        if (blocks.isNotEmpty() && blocksFor == key) return
        blocks.clear(); blocksFor = key
        val all = rig.patches.map { it.device }
        for (d in all) {
            val (w, h) = blockSize(d)
            val x = pad + d.x * (width - w - pad * 2).coerceAtLeast(0f)
            val y = pad + d.y * (height - h - pad * 2).coerceAtLeast(0f)
            blocks[d] = RectF(x, y, x + w, y + h)
        }
        flowed = all.indices.any { i -> (i + 1 until all.size).any { j -> RectF.intersects(blocks[all[i]]!!, blocks[all[j]]!!) } }
        if (flowed) { blocks.clear(); flow(width, blocks) }
    }
    private fun blockRect(d: Lights.Device): RectF { place(); return blocks[d] ?: RectF() }

    /** Haut du cadre de l'appareil qui porte la LED [g]. */
    fun topOf(g: Int): Int = rig.patches.firstOrNull { g in it.first until it.first + it.device.count }?.let { blockRect(it.device).top.toInt() } ?: 0

    /** Place enregistrée (entre 0 et 1) d'après le cadre à l'écran. */
    private fun store(d: Lights.Device) {
        val r = blocks[d] ?: return; val (w, h) = blockSize(d)
        d.x = ((r.left - pad) / (width - w - pad * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
        d.y = ((r.top - pad) / (height - h - pad * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
    }

    private fun ledCenter(p: Lights.Patch, k: Int): Pair<Float, Float> {
        val r = blockRect(p.device); val per = perRow(p.device)
        val col = k % per; val row = k / per
        val left = r.centerX() - (per * (cell + gap) - gap) / 2
        return (left + col * (cell + gap) + cell / 2) to (r.top + header + pad / 2 + row * (cell + label + gap) + cell / 2)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // assez haut pour ranger tous les appareils, au moins la place donnée
        setMeasuredDimension(w, maxOf(flow(w, HashMap()).toInt() + 1, MeasureSpec.getSize(heightMeasureSpec), context.dp(if (context.isPhone) 120 else 240)))
    }

    /** Couleur vue à cet instant : l'effet de la LED appliqué (clignote, respire, arc-en-ciel…). Noir = éteinte. */
    private fun shown(g: Int, scene: Lights.Scene?, t: Double): Int {
        if (looks.getOrNull(g) != null) return live[g] or 0xFF000000.toInt()
        val base = colors.getOrElse(g) { 0 }
        if (base == 0) return Color.BLACK
        if (scene == null) return base or 0xFF000000.toInt()
        val st = Lights.ledState(scene, t, g, g, rig.units, 100); val lv = st.level.coerceIn(0f, 1f)
        return Color.rgb(Math.round(st.rgb[0] * lv), Math.round(st.rgb[1] * lv), Math.round(st.rgb[2] * lv))
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (rig.patches.isEmpty()) {
            num.color = SUB_COLOR
            c.drawText("Aucun appareil : ajoutez-les dans l'onglet DMX › Appareils.", width / 2f, height / 2f, num)
            return
        }
        val scene = sceneOf?.invoke()
        val t = (android.os.SystemClock.elapsedRealtime() - t0) / 1000.0
        val rad = cell / 2 - u(5f); val round = u(14f)
        val look = if (looks.any { it != null }) playing() else null
        live.fill(0)
        if (look != null) {
            val f = look.frame(t, screen, 100)
            screen.patches.forEachIndexed { i, p -> val o = f[i]!!
                for (k in 0 until p.device.count) if (k * 3 + 2 < o.size) live[p.first + k] = ((o[k * 3].toInt() and 255) shl 16) or ((o[k * 3 + 1].toInt() and 255) shl 8) or (o[k * 3 + 2].toInt() and 255) }
        }
        for (p in rig.patches) {
            val d = p.device
            val r = blockRect(d)
            val live = (0 until d.count).any { p.first + it in selected }
            fill.shader = LinearGradient(0f, r.top, 0f, r.bottom, if (d === dragging) 0xFF343B47.toInt() else PANEL_TOP, PANEL_BOTTOM, Shader.TileMode.CLAMP)
            c.drawRoundRect(r, round, round, fill)
            fill.shader = null
            // cadre vert : l'appareil contient des LED choisies
            if (live) { stroke.color = 0x4034D97B; stroke.strokeWidth = u(5f); c.drawRoundRect(r, round, round, stroke) }
            stroke.color = if (live) 0xFF34D97B.toInt() else 0xFF55657C.toInt(); stroke.strokeWidth = u(1.5f)
            c.drawRoundRect(r, round, round, stroke)
            val aw = artWidth(d)
            art.set(r.left + pad, r.top + u(5f), r.left + pad + aw, r.top + u(37f))
            FixtureArt.draw(c, art, d.kind, d.name, d.count) { k -> shown(p.first + k, scene, t) }
            val tx = r.left + pad * 2 + aw
            c.drawText(TextUtils.ellipsize("⠿ " + d.name, title, r.right - pad - tx, TextUtils.TruncateAt.END).toString(), tx, r.top + u(26f), title)
            for (k in 0 until d.count) {
                val g = p.first + k
                if (g >= colors.size) break
                val (cx, cy) = ledCenter(p, k)
                val base = colors[g]
                val seen = shown(g, scene, t)
                val lit = Color.red(seen) + Color.green(seen) + Color.blue(seen) >= 24
                if (lit) { fill.color = withAlpha(seen, 60); c.drawCircle(cx, cy, rad + u(4f), fill) }
                fill.color = if (lit) seen else 0xFF1A1D23.toInt()
                c.drawCircle(cx, cy, rad, fill)
                // liseré de la couleur choisie (visible même quand la LED est éteinte par l'effet)
                val saved = looks[g]
                stroke.color = if (saved != null) lookTint(saved) else if (base == 0) 0xFF6B7482.toInt() else base or 0xFF000000.toInt()
                stroke.strokeWidth = u(2f)
                c.drawCircle(cx, cy, rad, stroke)
                if (g in selected) {
                    // sélection : anneau bleu détaché par un trait noir, lisible sur une LED blanche
                    stroke.color = Color.BLACK; stroke.strokeWidth = u(3f)
                    c.drawCircle(cx, cy, rad + u(2.5f), stroke)
                    stroke.color = selColor; stroke.strokeWidth = u(3.5f)
                    c.drawCircle(cx, cy, rad + u(5f), stroke)
                }
                val light = Color.red(fill.color) * 0.3 + Color.green(fill.color) * 0.59 + Color.blue(fill.color) * 0.11 > 150
                num.color = if (light) Color.BLACK else Color.WHITE
                c.drawText((g + 1).toString(), cx, cy + u(5f), num)
                if (saved != null) {
                    // la lumière enregistrée que joue la LED
                    fxText.color = lookTint(saved)
                    c.drawText(TextUtils.ellipsize(lookName(saved), android.text.TextPaint(fxText), cell + gap - u(2f), TextUtils.TruncateAt.END).toString(), cx, cy + cell / 2 + u(11f), fxText)
                    continue
                }
                val m = fxMark(fx[g])
                if (m.isNotEmpty()) c.drawText(m, cx + cell / 2 - u(6f), cy - cell / 2 + u(10f), mark)
                // nom de l'effet sous la LED
                fxText.color = if (fx[g] == Lights.FX_FIXED) SUB_COLOR else TEXT_COLOR
                c.drawText(fxName(fx[g]) + if (fx[g] != Lights.FX_FIXED && fx[g] != Lights.FX_AUTO) " · ${speed[g]}" else "", cx, cy + cell / 2 + u(11f), fxText)
            }
        }
        // animation tant qu'un effet tourne et que l'atelier est affiché
        if (scene != null && isShown && (look?.animated ?: fx.any { it != Lights.FX_FIXED })) postInvalidateOnAnimation()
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
                    blocks[d]?.let { r ->
                        r.offsetTo((e.x - grabDx).coerceIn(pad, maxOf(pad, width - r.width() - pad)), (e.y - grabDy).coerceIn(pad, maxOf(pad, height - r.height() - pad))) }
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
                if (dragging != null) {
                    if (moved) {
                        // rangés en lignes : les autres gardent la place où on les voyait
                        if (flowed) blocks.keys.toList().forEach { store(it) } else store(dragging!!)
                        blocks.clear(); onMoved()
                    } else rig.patches.firstOrNull { it.device === dragging }?.let { p ->
                        // appui sur le nom : tout l'appareil, ou plus rien de lui
                        val leds = (p.first until p.first + p.device.count).toSet()
                        if (selected.containsAll(leds)) selected.removeAll(leds) else selected.addAll(leds)
                    }
                    dragging = null; invalidate()
                }
                else if (!moved && downLed >= 0) { if (!selected.remove(downLed)) selected.add(downLed); invalidate(); performClick() }
                else if (!moved && downLed < 0) { selected.clear(); invalidate() }
                onSelection()
                return true
            }
            MotionEvent.ACTION_CANCEL -> { dragging = null; blocks.clear(); invalidate(); return true }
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

/** Outils de l'atelier qui transforment un dessin : miroir et variantes de couleur ou d'allure. */
object WorkshopTools {
    /** Les LED de gauche à droite, une liste par rangée : les appareils posés à peu près à la même hauteur dans le montage. */
    fun rows(rig: Lights.Rig): List<List<Int>> {
        val rows = ArrayList<MutableList<Lights.Patch>>()
        for (p in rig.patches.sortedBy { it.device.y }) {
            val r = rows.lastOrNull()
            if (r != null && p.device.y - r[0].device.y <= 0.15f) r.add(p) else rows.add(mutableListOf(p))
        }
        return rows.map { r -> r.sortedBy { it.device.x }.flatMap { p -> (0 until p.device.count).map { p.first + it } } }
    }

    const val LEFT_TO_RIGHT = 0; const val RIGHT_TO_LEFT = 1; const val SWAP = 2
    /** Pour chaque LED de [row] qui change, celle dont elle prend le dessin. La LED du milieu ne bouge pas. */
    fun mirror(row: List<Int>, how: Int): Map<Int, Int> = row.indices.filter { i -> val left = i < row.size / 2; val right = i >= (row.size + 1) / 2
        when (how) { LEFT_TO_RIGHT -> right; RIGHT_TO_LEFT -> left; else -> left || right } }.associate { row[it] to row[row.size - 1 - it] }

    private fun hsv(c: Int) = FloatArray(3).also { Color.colorToHSV(c or 0xFF000000.toInt(), it) }
    /**
     * Le même dessin dans une autre couleur : la teinte la plus présente devient celle de [target], les autres tournent d'autant ;
     * les blancs restent blancs, sauf s'il n'y a qu'eux.
     */
    fun recolor(colors: IntArray, target: Int): IntArray {
        fun tinted(c: Int) = c != 0 && hsv(c)[1] >= 0.2f
        val main = colors.filter { tinted(it) }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key; val to = hsv(target)
        return IntArray(colors.size) { i -> val c = colors[i]; val h = hsv(c)
            when {
                c == 0 -> 0
                main == null -> Color.HSVToColor(floatArrayOf(to[0], to[1], h[2])) and 0xFFFFFF
                !tinted(c) -> c
                else -> Color.HSVToColor(floatArrayOf((h[0] + to[0] - hsv(main)[0] + 720) % 360, h[1], h[2])) and 0xFFFFFF
            } }
    }
    /** Plus sombre ou plus clair, sans changer de teinte ni éteindre une LED. */
    fun brighten(c: Int, by: Float): Int {
        if (c == 0) return 0
        val top = maxOf(c shr 16 and 255, c shr 8 and 255, c and 255)
        val f = (top * by).coerceIn(minOf(30, top).toFloat(), 255f) / top
        fun ch(sh: Int) = Math.round((c shr sh and 255) * f).coerceAtMost(255) shl sh
        return ch(16) or ch(8) or ch(0)
    }
}

/** Niveau du micro en direct, avec le repère du seuil : ce qui dépasse le repère fait réagir les lumières. */
class MicMeter(ctx: Context) : View(ctx) {
    var gate = 0
        set(v) { field = v; invalidate() }
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SUB_COLOR; textSize = ctx.dpf(12f) }

    override fun onDraw(c: Canvas) {
        if (!Sound.available) {
            c.drawText(if (Sound.allowed(context)) "Micro indisponible" else "Micro non autorisé : touchez ici", 0f, height / 2f + context.dpf(4f), txt)
            return
        }
        val w = width.toFloat(); val mid = height / 2f; val h = context.dpf(4f); val r = h
        val min = gate / 10f; val lv = Sound.level
        p.color = 0xFF2B303A.toInt(); c.drawRoundRect(0f, mid - h, w, mid + h, r, r, p)
        p.color = if (lv > min) 0xFF34D97B.toInt() else 0xFF7A8494.toInt()
        if (lv > 0.01f) c.drawRoundRect(0f, mid - h, w * lv.coerceAtMost(1f), mid + h, r, r, p)
        if (gate > 0) { p.color = 0xFFFFC107.toInt(); val x = w * min; c.drawRect(x - context.dpf(1.5f), 0f, x + context.dpf(1.5f), height.toFloat(), p) }
    }
}
