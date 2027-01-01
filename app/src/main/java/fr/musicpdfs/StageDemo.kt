package fr.musicpdfs

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView

/**
 * « 👁 Démo lumières » du lecteur : les projecteurs du montage dessinés sur la page, avec ce que le boîtier reçoit ou recevrait,
 * trame par trame ([Lights.Output.watcher]). Marche sans boîtier, et même avec l'envoi désactivé : rien ne part alors.
 * Seulement sur la tablette : la télé et le projecteur reçoivent la page, pas l'écran.
 */
object StageDemo {
    /** Gardée d'un titre à l'autre, mais pas quand l'application redémarre : elle ne doit pas réapparaître un soir de concert. */
    var on = false

    private fun local(ctx: Context) = ctx.getSharedPreferences("local", Context.MODE_PRIVATE)
    /** Lumières derrière les paroles, sinon en bandeau au-dessus de la page. */
    fun behind(ctx: Context) = local(ctx).getBoolean("light_demo_behind", false)
    fun setBehind(ctx: Context, b: Boolean) = local(ctx).edit().putBoolean("light_demo_behind", b).apply()

    /** Un appareil à l'instant présent : la couleur de chaque LED (noir : éteinte). [auto] : il suit son propre mode musique, qu'on ne peut pas prévoir. */
    class Lamp(val device: Lights.Device, val colors: List<Int>, val auto: Boolean) {
        override fun equals(other: Any?) = other is Lamp && other.device.id == device.id && other.device.name == device.name && other.device.kind == device.kind &&
            other.colors == colors && other.auto == auto
        override fun hashCode() = colors.hashCode()
    }

    /** Relit les canaux DMX comme le ferait chaque projecteur. Les appareils sont rangés comme sur le dessin du montage, de gauche à droite. */
    fun lamps(rig: Lights.Rig, frames: Map<Int, ByteArray>): List<Lamp> = rig.patches.map { p ->
        val d = p.device; val f = frames[p.universe]
        fun at(ch: Int) = if (f == null || ch !in f.indices) 0 else f[ch].toInt() and 0xFF
        val base = p.address - 1; val segs = base + d.head.size; val tail = segs + d.layout.size * d.count
        // canaux généraux, valables pour tout l'appareil
        val general = d.head.mapIndexed { i, r -> r to at(base + i) } + d.tail.mapIndexed { i, r -> r to at(tail + i) }
        val all = general.filter { it.first == "dim" }.fold(1f) { m, g -> m * g.second / 255f }
        var auto = general.any { it.first == "auto" && it.second > 0 }
        val colors = (0 until d.count).map { k ->
            val seg = d.layout.mapIndexed { i, r -> r to at(segs + k * d.layout.size + i) }
            if (seg.any { it.first == "auto" && it.second > 0 }) auto = true
            fun sum(r: String) = seg.filter { it.first == r }.sumOf { it.second }
            val dim = seg.filter { it.first == "dim" }.fold(all) { m, g -> m * g.second / 255f }
            // sans canal de couleur (simple projecteur blanc) : l'intensité fait tout
            val plain = d.layout.none { it in listOf("r", "g", "b", "w", "a") } && "dim" in d.layout
            val w = if (plain) 255 else sum("w"); val a = sum("a")
            fun mix(v: Int) = Math.round(minOf(255, v) * dim)
            Color.rgb(mix(sum("r") + w + a), mix(sum("g") + w + a * 2 / 3), mix(sum("b") + w))
        }
        Lamp(d, colors, auto)
    }.sortedBy { it.device.x }

    /** Force de la lumière telle que l'œil la voit : une LED à moitié de sa valeur paraît bien plus claire que la moitié. */
    fun seen(c: Int): Float = Math.pow(maxOf(Color.red(c), Color.green(c), Color.blue(c)) / 255.0, 0.55).toFloat()
    /** La couleur à pleine force, sans son intensité. */
    fun hue(c: Int): Int {
        val m = maxOf(Color.red(c), Color.green(c), Color.blue(c))
        return if (m == 0) Color.BLACK else Color.rgb(Color.red(c) * 255 / m, Color.green(c) * 255 / m, Color.blue(c) * 255 / m)
    }
    fun blend(a: Int, b: Int, t: Float) = Color.rgb(Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * t),
        Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * t), Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t))

    /** Mode musique d'un appareil : couleur de convention, toujours la même. */
    const val AUTO_COLOR = 0xFF7C5CC4.toInt()
}

/** Les projecteurs dessinés côte à côte, sur une ou plusieurs rangées. */
class LampsView(ctx: Context) : View(ctx) {
    var lamps: List<StageDemo.Lamp> = emptyList()
        set(v) { if (v != field) { field = v; postInvalidate() } }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SUB_COLOR; textAlign = Paint.Align.CENTER; textSize = ctx.dpf(if (ctx.isPhone) 9f else 11f) }

    /** Une barre prend plus de place qu'un projecteur. */
    private fun weight(d: Lights.Device) = if (shape(d) == Lights.KIND_BAR) 2f else 1f
    /** Plusieurs zones : une LED par zone, pour les voir toutes. */
    private fun shape(d: Lights.Device) = if (d.count > 12 || (d.count > 1 && d.kind != Lights.KIND_PAR)) Lights.KIND_BAR else d.kind

    override fun onDraw(c: Canvas) {
        if (lamps.isEmpty()) return
        val min = context.dpf(46f); val total = lamps.sumOf { weight(it.device).toDouble() }.toFloat()
        val rows = Math.ceil((total * min / width).toDouble()).toInt().coerceIn(1, 3)
        // rangées remplies à peu près également
        val lines = ArrayList<ArrayList<StageDemo.Lamp>>().apply { add(ArrayList()) }
        var used = 0f
        for (l in lamps) {
            if (used >= total / rows * lines.size - 0.01f) lines.add(ArrayList())
            lines.last().add(l); used += weight(l.device)
        }
        val h = height.toFloat() / lines.size
        lines.forEachIndexed { i, line ->
            val unit = minOf(width / line.sumOf { weight(it.device).toDouble() }.toFloat(), h * 1.7f)
            var x = (width - unit * line.sumOf { weight(it.device).toDouble() }.toFloat()) / 2
            val cells = line.map { l -> val w = unit * weight(l.device); RectF(x, i * h, x + w, (i + 1) * h).also { x += w } }
            // les halos d'abord : ils débordent sur les voisins sans couvrir leur dessin
            line.forEachIndexed { k, l -> halo(c, l, cells[k]) }
            line.forEachIndexed { k, l -> draw(c, l, cells[k]) }
        }
    }

    private fun shown(l: StageDemo.Lamp) = l.colors.map { if (l.auto) StageDemo.AUTO_COLOR else it }

    /** Halo : la couleur moyenne, d'autant plus fort que l'appareil éclaire. */
    private fun halo(c: Canvas, l: StageDemo.Lamp, cell: RectF) {
        val cols = shown(l)
        if (cols.none { StageDemo.seen(it) > 0.05f }) return
        val m = Color.rgb(cols.sumOf { Color.red(it) } / cols.size, cols.sumOf { Color.green(it) } / cols.size, cols.sumOf { Color.blue(it) } / cols.size)
        val hue = StageDemo.hue(m); val r = maxOf(cell.width(), cell.height()) * 0.7f; val y = cell.centerY() - label.textSize * 0.7f
        glow.shader = RadialGradient(cell.centerX(), y, r, withAlpha(hue, Math.round(150 * StageDemo.seen(m))), withAlpha(hue, 0), Shader.TileMode.CLAMP)
        c.drawCircle(cell.centerX(), y, r, glow)
    }

    private fun draw(c: Canvas, l: StageDemo.Lamp, cell: RectF) {
        val d = l.device; val kind = shape(d); val text = label.textSize * 1.35f
        val art = (cell.height() - text) * 0.84f; val wide = cell.width() * 0.84f
        // le dessin d'un projecteur rond ou d'une lettre tient dans un carré, calé à gauche
        val w = if (kind == Lights.KIND_BAR) wide else minOf(wide, art * if (kind == Lights.KIND_OTHER) 1f else 1.1f)
        val h = if (kind == Lights.KIND_BAR) art else minOf(art, w)
        val top = cell.top + (cell.height() - text - h) / 2
        val box = RectF(cell.centerX() - w / 2, top, cell.centerX() + w / 2, top + h)
        val cols = shown(l)
        val n = if (kind == Lights.KIND_BAR) minOf(d.count, 24) else d.count
        FixtureArt.draw(c, box, kind, d.name, n) { k ->
            val col = cols.getOrElse(k * d.count / n) { Color.BLACK }; val s = StageDemo.seen(col)
            if (s < 0.05f) Color.BLACK else StageDemo.blend(0xFF4A505B.toInt(), StageDemo.hue(col), s)
        }
        val name = (if (l.auto) "auto · " else "") + d.name
        c.drawText(TextUtils.ellipsize(name, android.text.TextPaint(label), cell.width() - context.dpf(4f), TextUtils.TruncateAt.END).toString(),
            cell.centerX(), cell.bottom - label.descent() - context.dpf(1f), label)
    }
}

/**
 * Les lumières derrière les paroles : chaque projecteur éclaire la page depuis le haut. Le fond se colore, l'encre reste :
 * sur page sombre, la lumière s'ajoute au noir ; sur page claire, elle teinte le papier. Jamais à pleine force, pour pouvoir lire.
 */
class WashView(ctx: Context) : View(ctx) {
    var lamps: List<StageDemo.Lamp> = emptyList()
        set(v) { if (v != field) { field = v; postInvalidate() } }
    /** La page en cours est-elle sombre ? */
    var dark = true
        set(v) { if (v != field) { field = v; invalidate() } }
    // dessin en tout petit puis agrandi : de grands dégradés doux, sans effort pour une vieille tablette
    private val small = Bitmap.createBitmap(48, 64, Bitmap.Config.ARGB_8888)
    private val canvas = Canvas(small)
    private val beam = Paint(Paint.ANTI_ALIAS_FLAG)
    private val put = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
    private val at = Matrix()

    override fun onDraw(c: Canvas) {
        if (lamps.isEmpty() || (dark && lamps.all { !it.auto && it.colors.all { x -> StageDemo.seen(x) < 0.02f } })) return
        canvas.drawColor(if (dark) Color.BLACK else Color.WHITE)
        beam.xfermode = if (dark) PorterDuffXfermode(PorterDuff.Mode.ADD) else null
        val w = small.width.toFloat(); val h = small.height.toFloat(); val cell = w / lamps.size
        lamps.forEachIndexed { i, l ->
            val cols = if (l.auto) listOf(StageDemo.AUTO_COLOR) else l.colors
            val n = minOf(cols.size, 8)
            for (k in 0 until n) {
                val part = cols.subList(k * cols.size / n, (k + 1) * cols.size / n)
                val col = Color.rgb(part.sumOf { Color.red(it) } / part.size, part.sumOf { Color.green(it) } / part.size, part.sumOf { Color.blue(it) } / part.size)
                val s = StageDemo.seen(col); if (s < 0.02f) continue
                val hue = StageDemo.hue(col); val x = cell * (i + (k + 0.5f) / n); val r = maxOf(cell * 0.9f, w * 0.2f)
                val a = Math.round(235 * s / Math.sqrt(n.toDouble()).toFloat())
                beam.shader = RadialGradient(0f, 0f, 1f, intArrayOf(withAlpha(hue, a), withAlpha(hue, a / 2), withAlpha(hue, 0)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
                    .apply { at.setScale(r, h); at.postTranslate(x, 0f); setLocalMatrix(at) }
                canvas.drawRect(0f, 0f, w, h, beam)
            }
        }
        val all = Rect(0, 0, width, height)
        if (dark) { put.xfermode = PorterDuffXfermode(PorterDuff.Mode.SCREEN); put.alpha = 110 }
        else { canvas.drawColor(0x66FFFFFF); put.xfermode = PorterDuffXfermode(PorterDuff.Mode.MULTIPLY); put.alpha = 255 }
        c.drawBitmap(small, null, all, put)
    }
}

/** La démo dans le lecteur : une ligne en haut (ce qui joue, la place, ✕), le bandeau des projecteurs dessous, ou [wash] derrière les paroles. */
class StageDemoBar(private val a: Activity, private val wash: WashView, private val onPlace: () -> Unit, private val onClose: () -> Unit) : LinearLayout(a) {
    private val lamps = LampsView(a)
    private val title = TextView(a).apply {
        setTextColor(TEXT_COLOR); textSize = 13f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; setPadding(a.dp(12), 0, a.dp(6), 0)
    }
    private val place = small("") { StageDemo.setBehind(a, !StageDemo.behind(a)); arrange(); onPlace() }
    private var playing: String? = null

    private fun small(t: String, click: () -> Unit) = TextView(a).apply {
        text = t; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER; setPadding(a.dp(12), 0, a.dp(12), 0)
        background = a.roundRect(0xFF2A2A2A.toInt(), 0xFF777777.toInt(), 14, 1); setOnClickListener { click() }
    }

    init {
        orientation = VERTICAL; setBackgroundColor(0xFF0B0B0D.toInt()); visibility = GONE
        isClickable = true // un appui ici ne tourne pas la page
        descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS // la pédale tourne toujours les pages
        addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; setPadding(0, a.dp(3), a.dp(8), a.dp(3))
            addView(title, LayoutParams(0, -2, 1f))
            addView(place, LayoutParams(-2, a.dp(34)))
            addView(small("✕", onClose).apply { contentDescription = "Fermer la démo des lumières" }, LayoutParams(a.dp(48), a.dp(34)).apply { leftMargin = a.dp(8) })
        })
        addView(lamps)
        arrange()
    }

    /** Place choisie et hauteur du bandeau (plus bas quand l'écran est couché). */
    fun arrange() {
        val behind = StageDemo.behind(a)
        val low = resources.configuration.screenHeightDp < 480
        place.text = if (behind) "En haut" else "Derrière le texte"
        place.contentDescription = if (behind) "Montrer les projecteurs en haut" else "Montrer les lumières derrière les paroles"
        lamps.visibility = if (behind) GONE else VISIBLE
        lamps.layoutParams = LayoutParams(-1, a.dp(if (low) 58 else if (a.isPhone) 84 else 116)).apply { bottomMargin = a.dp(4) }
        wash.visibility = if (behind && visibility == VISIBLE) VISIBLE else GONE
    }

    fun open() {
        visibility = VISIBLE; arrange()
        playing = null; title.text = Glyphs.of(a, "👁  Démo : aucune lumière choisie ici")
        // rien ne joue encore : les projecteurs, éteints
        set(Lights.rig(a).let { StageDemo.lamps(it, it.blank()) })
        Lights.Output.watcher = { s ->
            set(StageDemo.lamps(s.rig, s.frames))
            val now = s.look.name + if (s.look.listens) (if (Sound.allowed(a)) "  (écoute le micro)" else "  (micro non autorisé : reste fixe)") else ""
            if (now != playing) { playing = now; post { title.text = Glyphs.of(a, "👁  Démo : $now") } }
        }
        Lights.Output.refresh()
    }

    private fun set(l: List<StageDemo.Lamp>) { lamps.lamps = l; wash.lamps = l }

    fun close() { Lights.Output.watcher = null; visibility = GONE; wash.visibility = GONE }
}
