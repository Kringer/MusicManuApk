package fr.musicpdfs

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

// Éléments du design « briques » : icônes, cartes lumineuses, boutons à icône, onglets.

const val PANEL_TOP = 0xF21C2028.toInt()
const val PANEL_BOTTOM = 0xF2101216.toInt()
const val PANEL_LINE = 0xFF3A414D.toInt()

fun withAlpha(c: Int, a: Int) = (c and 0xFFFFFF) or (a shl 24)

/** Icône d'une seule couleur. */
fun Context.icon(res: Int, color: Int = TEXT_COLOR): Drawable = getDrawable(res)!!.mutate().apply { setTint(color) }

/** Icône en dégradé, entourée d'un halo de sa couleur. */
fun Context.glowIcon(res: Int, top: Int, bottom: Int, sizeDp: Int): Drawable {
    val s = dp(sizeDp); val m = s / 5
    val shape = Bitmap.createBitmap(s + 2 * m, s + 2 * m, Bitmap.Config.ARGB_8888)
    Canvas(shape).let { c ->
        getDrawable(res)!!.mutate().apply { setBounds(m, m, m + s, m + s); draw(c) }
        c.drawRect(0f, 0f, shape.width.toFloat(), shape.height.toFloat(), Paint().apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_IN)
            shader = LinearGradient(0f, m.toFloat(), 0f, (m + s).toFloat(), top, bottom, Shader.TileMode.CLAMP)
        })
    }
    val out = Bitmap.createBitmap(shape.width, shape.height, Bitmap.Config.ARGB_8888)
    Canvas(out).let { c ->
        val halo = shape.extractAlpha()
        c.drawBitmap(halo, 0f, 0f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = withAlpha(bottom, 120); maskFilter = BlurMaskFilter(m * 0.9f, BlurMaskFilter.Blur.NORMAL) })
        halo.recycle()
        c.drawBitmap(shape, 0f, 0f, null)
    }
    shape.recycle()
    return BitmapDrawable(resources, out)
}

/** Fond d'une brique : verre sombre teinté de [accent], reflets en biais dans un coin, bord lumineux (plus vif sous le doigt). */
class BrickDrawable(ctx: Context, private val accent: Int) : Drawable() {
    private val rad = ctx.dpf(16f)
    private val unit = ctx.dpf(1f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val streak = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val clip = Path()
    private val box = RectF()
    private var hot = false

    override fun onBoundsChange(b: android.graphics.Rect) {
        box.set(b.left + unit, b.top + unit, b.right - unit, b.bottom - unit)
        clip.reset(); clip.addRoundRect(box, rad, rad, Path.Direction.CW)
        fill.shader = LinearGradient(0f, box.top, 0f, box.bottom, 0xF0181B22.toInt(), 0xF00C0D11.toInt(), Shader.TileMode.CLAMP)
        glow.shader = RadialGradient(box.centerX(), box.top + box.height() * 0.25f, maxOf(box.width(), box.height(), 1f) * 0.75f,
            withAlpha(accent, 62), withAlpha(accent, 0), Shader.TileMode.CLAMP)
        streak.shader = LinearGradient(box.left, box.top, box.left + unit * 74, box.top + unit * 74, withAlpha(accent, 150), withAlpha(accent, 0), Shader.TileMode.CLAMP)
        line.shader = LinearGradient(box.left, box.top, box.right, box.bottom, intArrayOf(withAlpha(accent, 235), withAlpha(accent, 90), withAlpha(accent, 170)), null, Shader.TileMode.CLAMP)
    }

    override fun draw(c: Canvas) {
        c.drawRoundRect(box, rad, rad, fill)
        c.save(); c.clipPath(clip)
        c.drawRect(box, glow)
        // reflets : trois traits en biais
        for ((at, w) in listOf(24f to 5f, 40f to 9f, 60f to 3f)) {
            streak.strokeWidth = w * unit
            c.drawLine(box.left - 9 * unit, box.top + (at + 9) * unit, box.left + (at + 9) * unit, box.top - 9 * unit, streak)
        }
        if (hot) c.drawColor(withAlpha(accent, 50))
        c.restore()
        line.strokeWidth = unit * if (hot) 3f else 1.4f
        c.drawRoundRect(box, rad, rad, line)
    }

    override fun isStateful() = true
    override fun onStateChange(state: IntArray): Boolean {
        val h = state.any { it == android.R.attr.state_pressed || it == android.R.attr.state_focused || it == android.R.attr.state_activated }
        if (h == hot) return false
        hot = h; invalidateSelf(); return true
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Faisceaux de projecteurs qui descendent du haut de l'écran (en-tête de l'accueil). */
class BeamsDrawable : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    // départ, arrivée (en largeur d'écran), demi-largeur en bas, couleur
    private val beams = listOf(
        floatArrayOf(0.06f, 0.30f, 0.13f) to 0x46FF3B30, floatArrayOf(0.30f, 0.12f, 0.12f) to 0x2EFFFFFF,
        floatArrayOf(0.70f, 0.88f, 0.12f) to 0x2EFFFFFF, floatArrayOf(0.94f, 0.68f, 0.13f) to 0x46FF3B30)
    override fun draw(c: Canvas) {
        val w = bounds.width().toFloat(); val h = bounds.height().toFloat()
        for ((g, col) in beams) {
            path.reset()
            path.moveTo(w * g[0] - w * 0.008f, 0f); path.lineTo(w * g[0] + w * 0.008f, 0f)
            path.lineTo(w * (g[1] + g[2]), h); path.lineTo(w * (g[1] - g[2]), h); path.close()
            p.shader = LinearGradient(0f, 0f, 0f, h, col, col and 0xFFFFFF, Shader.TileMode.CLAMP)
            c.drawPath(path, p)
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Cadre qui regroupe des réglages. */
fun Context.panel(radiusDp: Int = 14, line: Int = PANEL_LINE) = roundRect(PANEL_TOP, line, radiusDp, 1, PANEL_BOTTOM)

/** Fond d'un bouton : gris ardoise, ou rouge lumineux. Bord rouge sous le doigt et à la télécommande. */
fun Context.buttonBackground(primary: Boolean): StateListDrawable {
    val top = if (primary) 0xFFE03A34.toInt() else 0xFF2E343E.toInt()
    val bottom = if (primary) 0xFF8A0C0C.toInt() else 0xFF191C22.toInt()
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundRect(bottom, 0xFFFF6B60.toInt(), 12, 2, top))
        addState(intArrayOf(android.R.attr.state_focused), roundRect(top, 0xFFFFFFFF.toInt(), 12, 2, bottom))
        addState(intArrayOf(), roundRect(top, if (primary) 0xFFFF6B60.toInt() else 0xFF4A515E.toInt(), 12, 1, bottom))
    }
}

/** Bouton avec une icône : à gauche du texte, ou au-dessus ([vertical]). L'ensemble est centré. */
class IconButton(ctx: Context, label: String, iconRes: Int, private val tint: Int, primary: Boolean, vertical: Boolean) : LinearLayout(ctx) {
    private val img = ImageView(ctx)
    private val res = iconRes
    val text = TextView(ctx)
    var primary = primary
        set(v) { if (field != v) { field = v; look() } }

    init {
        orientation = if (vertical) VERTICAL else HORIZONTAL
        gravity = Gravity.CENTER
        isClickable = true; isFocusable = true
        contentDescription = label
        val s = ctx.dp(if (vertical) 22 else 20)
        addView(img, LayoutParams(s, s))
        text.apply {
            this.text = label; setTextColor(TEXT_COLOR); typeface = Typeface.DEFAULT_BOLD
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (vertical) (if (context.isPhone) 11.5f else 14f) else if (context.isPhone) 13.5f else 16f)
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
        }
        addView(text, LayoutParams(-2, -2).apply { if (vertical) topMargin = ctx.dp(2) else leftMargin = ctx.dp(7) })
        setPadding(ctx.dp(5), ctx.dp(5), ctx.dp(5), ctx.dp(5))
        look()
    }
    private fun look() {
        background = context.buttonBackground(primary)
        img.setImageDrawable(context.icon(res, if (primary) TEXT_COLOR else tint))
        isSelected = primary
    }
}

fun Context.iconButton(label: String, icon: Int, tint: Int = TEXT_COLOR, primary: Boolean = false, vertical: Boolean = false, onClick: () -> Unit): IconButton =
    IconButton(this, label, icon, tint, primary, vertical).apply { setOnClickListener { onClick() } }

/** Petit bouton rond ou carré avec une seule icône ; [help] s'affiche sur un appui long. */
fun Context.iconOnly(icon: Int, help: String, framed: Boolean = false, onClick: (View) -> Unit): ImageView = ImageView(this).apply {
    setImageDrawable(icon(icon)); scaleType = ImageView.ScaleType.CENTER_INSIDE
    setPadding(dp(8), dp(8), dp(8), dp(8))
    isClickable = true; isFocusable = true
    background = if (framed) buttonBackground(false) else StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundRect(0x55E53935, 0, 20))
        addState(intArrayOf(android.R.attr.state_focused), roundRect(0x55E53935, RED, 20))
        addState(intArrayOf(), roundRect(0, 0, 20))
    }
    setOnClickListener { onClick(it) }
    helpTip(help)
}

/** Rangée d'éléments de même largeur et de même hauteur. */
fun Context.evenRow(views: List<View>, heightDp: Int, gapDp: Int = 8): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    views.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, dp(heightDp), 1f).apply { if (i > 0) leftMargin = dp(gapDp) }) }
}

/** Une page d'onglet : nom, icône, couleur de l'icône. */
class TabItem(val label: String, val icon: Int, val tint: Int = TEXT_COLOR)

/** Onglets sur toute la largeur ; celui qui est ouvert est rouge. */
class TabRow(ctx: Context, items: List<TabItem>, /** Icône au-dessus du nom (quatre onglets sur un téléphone). */ stacked: Boolean = false,
             private val onSelect: (Int) -> Unit) : LinearLayout(ctx) {
    private val buttons = items.mapIndexed { i, t -> ctx.iconButton(t.label, t.icon, t.tint, vertical = stacked) { select(i) } }
    var selected = 0; private set

    init {
        orientation = HORIZONTAL
        val tight = stacked && items.size > 4 && ctx.isPhone
        // les noms longs prennent un peu plus de place que les courts
        buttons.forEachIndexed { i, b -> addView(b, LayoutParams(0, ctx.dp(if (stacked) 48 else if (ctx.isPhone) 42 else 50), 6f + items[i].label.length).apply { if (i > 0) leftMargin = ctx.dp(if (tight) 4 else 6) })
            if (tight) { b.setPadding(ctx.dp(1), ctx.dp(5), ctx.dp(1), ctx.dp(5)); b.text.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f) } }
        mark()
    }
    fun select(i: Int) { selected = i; mark(); onSelect(i) }
    private fun mark() = buttons.forEachIndexed { k, b -> b.primary = k == selected }
}

/** Barre du bas, présente dans les modules (jamais pendant la lecture) : revenir à l'accueil ou passer à un autre module. */
class BottomNav(private val a: android.app.Activity, private val current: Int) : LinearLayout(a) {
    companion object {
        const val HOME = 0; const val LIGHTS = 1; const val SETLISTS = 2; const val CONCERTS = 3; const val MORE = 4
        private val ITEMS = listOf("Accueil" to R.drawable.ic_home, "Lumières" to R.drawable.ic_bulb_line, "Setlists" to R.drawable.ic_music,
            "Concerts" to R.drawable.ic_calendar_line, "Plus" to R.drawable.ic_more)

        /** Ajoute la barre sous [content]. */
        fun under(a: android.app.Activity, content: View, current: Int): View = LinearLayout(a).apply {
            orientation = VERTICAL
            addView(content, LayoutParams(-1, 0, 1f))
            addView(BottomNav(a, current), LayoutParams(-1, -2).apply { setMargins(a.dp(8), a.dp(4), a.dp(8), a.dp(6)) })
        }
    }

    private val labels = ArrayList<TextView>()

    init {
        orientation = HORIZONTAL
        background = a.panel(16)
        setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
        ITEMS.forEachIndexed { i, (name, res) ->
            val on = i == current
            addView(LinearLayout(a).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER
                isClickable = true; isFocusable = true; isSelected = on; contentDescription = name
                setPadding(0, a.dp(5), 0, a.dp(4))
                background = StateListDrawable().apply {
                    addState(intArrayOf(android.R.attr.state_pressed), a.roundRect(0x66E53935, 0, 12))
                    addState(intArrayOf(android.R.attr.state_focused), a.roundRect(if (on) 0xFFC62828.toInt() else 0x33FFFFFF, 0xFFFFFFFF.toInt(), 12, 2))
                    addState(intArrayOf(), if (on) a.roundRect(0xFFC62828.toInt(), 0xFFFF6B60.toInt(), 12, 1, 0xFF7A0A0A.toInt()) else a.roundRect(0, 0, 12))
                }
                addView(ImageView(a).apply { setImageDrawable(a.icon(res, if (on) TEXT_COLOR else 0xFFC9CED6.toInt())) }, LayoutParams(a.dp(23), a.dp(23)))
                addView(TextView(a).apply {
                    text = name; setTextColor(if (on) TEXT_COLOR else 0xFFC9CED6.toInt()); maxLines = 1; gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (a.isPhone) 11f else 13f)
                    labels.add(this)
                })
                setOnClickListener { go(i) }
            }, LayoutParams(0, -2, 1f))
        }
        fit(resources.configuration)
        // clavier ouvert : la barre laisse la place à la saisie
        viewTreeObserver.addOnGlobalLayoutListener {
            val r = android.graphics.Rect(); getWindowVisibleDisplayFrame(r)
            val typing = r.height() > 0 && rootView.height - r.bottom > a.dp(160)
            val v = if (typing) GONE else VISIBLE
            if (visibility != v) visibility = v
        }
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); fit(c) }
    /** Téléphone couché : icônes seules, pour laisser de la hauteur. */
    private fun fit(c: Configuration) = labels.forEach { it.visibility = if (c.screenHeightDp in 1..419) GONE else VISIBLE }

    private fun go(i: Int) {
        when (i) {
            HOME -> open(HomeActivity::class.java)
            LIGHTS -> open(LightsActivity::class.java)
            SETLISTS -> open(MainActivity::class.java)
            CONCERTS -> open(AgendaActivity::class.java)
            else -> more()
        }
    }

    private fun open(target: Class<out android.app.Activity>) {
        if (a.javaClass == target) return
        a.startActivity(android.content.Intent(a, target)
            .addFlags(android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP or android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP))
        // un module en remplace un autre : « retour » ne repasse pas par tous les modules visités
        if (target != HomeActivity::class.java) a.finish()
        @Suppress("DEPRECATION") a.overridePendingTransition(0, 0)
    }

    private fun more() {
        var dlg: android.app.AlertDialog? = null
        fun t(label: String, icon: Int, tint: Int, target: Class<out android.app.Activity>) =
            a.iconButton(label, icon, tint, primary = a.javaClass == target, vertical = true) { dlg?.dismiss(); open(target) }
        val box = LinearLayout(a).apply {
            orientation = VERTICAL; setPadding(a.dp(14), a.dp(14), a.dp(14), a.dp(4))
            addView(a.evenRow(listOf(t("Contacts", R.drawable.ic_people, 0xFF60A5FA.toInt(), ContactsActivity::class.java),
                t("Groupes", R.drawable.ic_guitar, 0xFF60A5FA.toInt(), BandsActivity::class.java),
                t("Télé", R.drawable.ic_tv, 0xFF2DD4BF.toInt(), TvActivity::class.java)), 66))
            addView(a.evenRow(listOf(t("Contrôle", R.drawable.ic_checkup, 0xFF4ADE80.toInt(), CheckActivity::class.java), t("Statistiques", R.drawable.ic_chart, 0xFF8BC34A.toInt(), StatsActivity::class.java),
                a.iconButton("Réglages", R.drawable.ic_cog, primary = a is SettingsActivity, vertical = true) { dlg?.dismiss(); if (a !is SettingsActivity) a.startActivity(android.content.Intent(a, SettingsActivity::class.java)) }), 66),
                LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
        }
        dlg = android.app.AlertDialog.Builder(a).setView(box).setNegativeButton("Fermer", null).show()
    }
}

/** Dessin d'un appareil d'éclairage : autant de LED que sur le vrai, dans leur couleur du moment. */
object FixtureArt {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val s = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private const val METAL = 0xFF7A828F.toInt()
    private const val BODY = 0xFF23272F.toInt()
    private const val DARK_LED = 0xFF4A505B.toInt()

    /** Centres des LED d'un projecteur rond de rayon 1 (x, y, rayon). */
    fun lenses(n: Int): List<FloatArray> {
        fun ring(k: Int, r: Float, size: Float) = (0 until k).map { i ->
            val a = Math.toRadians(-90.0 + 360.0 * i / k); floatArrayOf((r * Math.cos(a)).toFloat(), (r * Math.sin(a)).toFloat(), size) }
        return when {
            n <= 1 -> listOf(floatArrayOf(0f, 0f, 0.62f))
            n == 2 -> ring(2, 0.42f, 0.34f).map { floatArrayOf(it[1], 0f, it[2]) }
            n <= 6 -> ring(n, 0.54f, 0.25f)
            n <= 9 -> listOf(floatArrayOf(0f, 0f, 0.22f)) + ring(n - 1, 0.6f, 0.2f)
            else -> { val inner = minOf(6, (n - 1) / 3); val outer = minOf(12, n - 1 - inner)
                listOf(floatArrayOf(0f, 0f, 0.14f)) + ring(inner, 0.38f, 0.14f) + ring(outer, 0.73f, 0.14f) }
        }
    }

    /** Lettre dessinée pour une enseigne : la lettre isolée du nom (« Lettre B » : B), sinon son initiale. */
    fun letter(name: String): String =
        (name.split(Regex("[^\\p{L}\\p{N}]+")).lastOrNull { it.length == 1 && it[0].isLetter() } ?: name.trim().take(1)).uppercase().ifEmpty { "A" }

    private fun led(c: Canvas, x: Float, y: Float, r: Float, col: Int) {
        val on = android.graphics.Color.red(col) + android.graphics.Color.green(col) + android.graphics.Color.blue(col) > 60
        if (on) { p.color = withAlpha(col, 70); c.drawCircle(x, y, r * 1.45f, p) }
        p.color = if (on) col or 0xFF000000.toInt() else DARK_LED
        c.drawCircle(x, y, r, p)
        p.color = if (on) 0x99FFFFFF.toInt() else 0x33FFFFFF
        c.drawCircle(x - r * 0.25f, y - r * 0.3f, r * 0.3f, p)
    }

    fun draw(c: Canvas, box: RectF, kind: String, name: String, count: Int, colorOf: (Int) -> Int) {
        val h = box.height()
        s.strokeWidth = maxOf(1.5f, h * 0.05f)
        when (kind) {
            Lights.KIND_BAR -> {
                val n = count.coerceIn(1, 24)
                val b = RectF(box.left, box.top + h * 0.26f, box.right, box.top + h * 0.70f)
                s.color = METAL // pieds
                for (x in listOf(b.left + b.width() * 0.16f, b.right - b.width() * 0.16f)) {
                    c.drawLine(x, b.bottom, x, box.bottom - s.strokeWidth, s); c.drawLine(x - h * 0.12f, box.bottom - s.strokeWidth, x + h * 0.12f, box.bottom - s.strokeWidth, s) }
                p.color = BODY; c.drawRoundRect(b, h * 0.1f, h * 0.1f, p); c.drawRoundRect(b, h * 0.1f, h * 0.1f, s)
                val step = b.width() / n; val r = minOf(step * 0.34f, b.height() * 0.28f)
                for (k in 0 until n) led(c, b.left + step * (k + 0.5f), b.centerY(), r, colorOf(k))
            }
            Lights.KIND_LETTERS -> {
                val t = letter(name)
                val on = (0 until count.coerceAtLeast(1)).map { colorOf(it) }.firstOrNull { it and 0xFFFFFF != 0 } ?: DARK_LED
                p.typeface = Typeface.DEFAULT_BOLD; p.textAlign = Paint.Align.CENTER; p.textSize = h * 1.12f
                val y = box.centerY() - (p.ascent() + p.descent()) / 2; val x = box.left + minOf(box.width(), h * 1.1f) / 2
                val path = Path(); p.getTextPath(t, 0, t.length, x, y, path)
                p.color = 0xFF14161B.toInt(); c.save(); c.translate(h * 0.05f, h * 0.05f); c.drawPath(path, p); c.restore() // épaisseur
                val w = s.strokeWidth
                s.color = withAlpha(on, 80); s.strokeWidth = h * 0.16f; c.drawPath(path, s)
                p.color = on or 0xFF000000.toInt(); c.drawPath(path, p)
                s.color = 0xCCFFFFFF.toInt(); s.strokeWidth = w * 0.7f; c.drawPath(path, s)
            }
            Lights.KIND_PAR -> {
                val r = h * 0.40f; val cx = box.left + minOf(box.width(), h * 1.1f) / 2; val cy = box.top + r + h * 0.03f
                s.color = METAL // lyre et pied
                c.drawArc(RectF(cx - r * 1.2f, cy - r * 0.9f, cx + r * 1.2f, cy + r * 1.35f), 0f, 180f, false, s)
                c.drawLine(cx - r * 0.7f, box.bottom - s.strokeWidth, cx + r * 0.7f, box.bottom - s.strokeWidth, s)
                p.color = BODY; c.drawCircle(cx, cy, r, p); c.drawCircle(cx, cy, r, s)
                lenses(count).forEachIndexed { k, l -> led(c, cx + l[0] * r, cy + l[1] * r, l[2] * r, colorOf(k)) }
            }
            else -> {
                val b = RectF(box.left, box.top + h * 0.1f, box.left + minOf(box.width(), h), box.bottom - h * 0.1f)
                s.color = METAL; p.color = BODY; c.drawRoundRect(b, h * 0.14f, h * 0.14f, p); c.drawRoundRect(b, h * 0.14f, h * 0.14f, s)
                led(c, b.centerX(), b.centerY(), h * 0.22f, colorOf(0))
            }
        }
    }
}

/** Onglets de classeur : celui qui est ouvert touche le cadre rouge ([frame]) où se trouve tout ce qui lui appartient. */
class FolderTabs(ctx: Context, private val items: List<TabItem>, pages: List<View>, private val onSelect: (Int) -> Unit = {}) : LinearLayout(ctx) {
    private val cells = ArrayList<TextView>()
    private val pagesShown = pages
    val frame = LinearLayout(ctx)

    init {
        orientation = VERTICAL
        val row = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        items.forEachIndexed { i, t ->
            val c = TextView(ctx).apply {
                text = t.label; contentDescription = t.label; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (ctx.isPhone) (if (items.size > 3) 11.5f else 13f) else 16f)
                isClickable = true; isFocusable = true; setPadding(ctx.dp(3), ctx.dp(7), ctx.dp(3), ctx.dp(5)); compoundDrawablePadding = ctx.dp(2)
                setOnClickListener { select(i); onSelect(i) }
            }
            cells.add(c)
            row.addView(c, LayoutParams(0, ctx.dp(if (ctx.isPhone) 54 else 62), 5f + t.label.length).apply { if (i > 0) leftMargin = ctx.dp(5) })
        }
        addView(row, LayoutParams(-1, -2))
        frame.apply {
            orientation = VERTICAL; setPadding(ctx.dp(7), ctx.dp(8), ctx.dp(7), ctx.dp(9))
            background = shape(PANEL_TOP, PANEL_BOTTOM, LINE, 0f, 14f)
            pages.forEach { addView(it, LayoutParams(-1, -2)) }
        }
        addView(frame, LayoutParams(-1, -2))
        select(0)
    }

    private fun shape(top: Int, bottom: Int, line: Int, up: Float, down: Float) = android.graphics.drawable.GradientDrawable(
        android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
        val u = context.dpf(up); val d = context.dpf(down)
        cornerRadii = floatArrayOf(u, u, u, u, d, d, d, d)
        setStroke(context.dp(if (line == LINE || line == -1) 2 else 1), line)
    }

    fun select(i: Int) {
        pagesShown.forEachIndexed { k, v -> v.visibility = if (k == i) VISIBLE else GONE }
        cells.forEachIndexed { k, c ->
            val on = k == i
            c.isSelected = on
            c.setTextColor(if (on) TEXT_COLOR else 0xFFC9CED6.toInt())
            val s = context.dp(if (context.isPhone) 21 else 24)
            c.setCompoundDrawables(null, context.icon(items[k].icon, if (on) TEXT_COLOR else items[k].tint).apply { setBounds(0, 0, s, s) }, null, null)
            val top = if (on) 0xFFD5342E.toInt() else 0xFF262B34.toInt(); val bottom = if (on) 0xFF9A1512.toInt() else 0xFF15181D.toInt()
            c.background = StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_pressed), shape(bottom, top, LINE, 12f, 0f))
                addState(intArrayOf(android.R.attr.state_focused), shape(top, bottom, -1, 12f, 0f))
                addState(intArrayOf(), shape(top, bottom, if (on) LINE else PANEL_LINE, 12f, 0f))
            }
        }
    }
    private companion object { const val LINE = 0xFFE5483F.toInt() }
}

/** Icône et couleur d'un module : les mêmes sur sa brique d'accueil et dans sa barre de titre. */
enum class Module(val icon: Int, val accent: Int, val light: Int) {
    SETLISTS(R.drawable.ic_music, 0xFFA94DFF.toInt(), 0xFFE0B3FF.toInt()),
    CONTACTS(R.drawable.ic_people, 0xFF4A90FF.toInt(), 0xFFB5DAFF.toInt()),
    CONCERTS(R.drawable.ic_calendar, RED, 0xFFFFA99F.toInt()),
    BANDS(R.drawable.ic_guitar, 0xFF4A90FF.toInt(), 0xFFB5DAFF.toInt()),
    LIGHTS(R.drawable.ic_bulb, 0xFFFFB300.toInt(), 0xFFFFF0A8.toInt()),
    TV(R.drawable.ic_tv, 0xFF1FD1B2.toInt(), 0xFFA8FFF0.toInt()),
    STATS(R.drawable.ic_chart, 0xFF5FB83A.toInt(), 0xFFFFD54F.toInt()),
    SETTINGS(R.drawable.ic_cog, 0xFF9AA1AD.toInt(), 0xFFF2F2F2.toInt());

    companion object {
        /** Module d'un écran, et s'il en est la première page (sinon c'est une fiche ou un éditeur). */
        fun of(a: android.app.Activity): Pair<Module, Boolean>? = when (a) {
            is MainActivity -> SETLISTS to true
            is LibraryActivity -> SETLISTS to true
            is SetlistActivity, is PageEditorActivity, is PageDesignerActivity -> SETLISTS to false
            is ContactsActivity -> CONTACTS to true
            is ContactEditActivity -> CONTACTS to false
            is AgendaActivity -> CONCERTS to true
            is BandsActivity -> BANDS to true
            is BandEditActivity -> BANDS to false
            is LightsActivity -> LIGHTS to true
            is RigEditorActivity, is LightsEditorActivity, is SetLightsActivity, is RemoteActivity -> LIGHTS to false
            is TvActivity -> TV to true
            is ProjectionEditorActivity -> TV to false
            is StatsActivity -> STATS to true
            is SettingsActivity -> SETTINGS to true
            else -> null
        }
    }
}
