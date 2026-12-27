package fr.musicpdfs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.View

/**
 * Ce que voit le public : image de fond (recadrée pour remplir l'écran), légèrement assombrie quand il y a
 * du texte, et le texte centré, blanc avec un contour noir.
 *  - sans durée : tout le texte à la fois, aussi gros que possible ;
 *  - avec une durée : texte plus gros, qui monte doucement et s'arrête sur les dernières lignes.
 * En mode « page », la page du PDF centrée sur fond noir, ou sur l'image de fond qui se voit à travers le papier.
 */
class ProjectionView(ctx: Context) : View(ctx) {
    private var bg: Bitmap? = null
    private var page: Bitmap? = null
    private var text: String = ""
    private var pageFilter: ColorFilter? = null
    /** Page découpée (voir SeeThrough) : couleur du papier, et part du fond qui se voit à travers ; null = page entière. */
    private var paper: Int? = null
    private var visible = 0f
    private var secs = 0f
    /** Début du défilement (horloge elapsedRealtime) ; 0 = arrêté sur les premières lignes (aperçu). */
    private var start = 0L
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val veil = Paint()
    private val dim = Paint().apply { color = 0x59000000 }
    private val fill = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = Typeface.DEFAULT_BOLD }
    private val stroke = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
        typeface = Typeface.DEFAULT_BOLD
    }
    private var laidOut = false
    private var fillLayout: StaticLayout? = null
    private var strokeLayout: StaticLayout? = null

    init { setBackgroundColor(Color.BLACK) }

    /** [secs] : durée du défilement (0 = texte fixe) ; [start] : son début, en elapsedRealtime (0 = à l'arrêt). */
    fun setContent(bg: Bitmap?, text: String, page: Bitmap? = null, pageFilter: ColorFilter? = null, secs: Int = 0, start: Long = 0L) {
        val t = text.trim()
        if (t != this.text || (secs > 0) != (this.secs > 0)) laidOut = false
        this.bg = bg; this.page = page; this.text = t; this.pageFilter = pageFilter
        this.secs = secs.toFloat(); this.start = start
        paper = null
        invalidate()
    }

    /**
     * Page sans son papier ([cut], voir SeeThrough) sur l'image [bg], ou sur ce qui est placé sous cette vue.
     * [visible] : part du fond qui se voit, de 0 à 1 ; le reste est de la couleur du papier, pour que la page reste lisible.
     */
    fun setPageOver(cut: Bitmap, dark: Boolean, bg: Bitmap?, visible: Float) {
        setContent(bg, "", cut)
        paper = if (dark) Color.BLACK else Color.WHITE
        this.visible = visible.coerceIn(0f, 1f)
    }

    /** Image recadrée pour remplir tout l'écran. */
    private fun drawBg(c: Canvas, b: Bitmap) {
        val s = maxOf(width.toFloat() / b.width, height.toFloat() / b.height)
        val sw = (width / s).toInt(); val sh = (height / s).toInt()
        val sx = (b.width - sw) / 2; val sy = (b.height - sh) / 2
        c.drawBitmap(b, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, width, height), bmpPaint)
    }

    /** Le papier sous la page, et du noir autour, tous deux laissant voir la même part du fond. */
    private fun drawPaper(c: Canvas, r: RectF) {
        val a = ((1 - visible) * 255).toInt()
        val w = width.toFloat(); val h = height.toFloat()
        veil.color = a shl 24
        c.drawRect(0f, 0f, w, r.top, veil); c.drawRect(0f, r.bottom, w, h, veil)
        c.drawRect(0f, r.top, r.left, r.bottom, veil); c.drawRect(r.right, r.top, w, r.bottom, veil)
        veil.color = (a shl 24) or ((paper ?: 0) and 0xFFFFFF)
        c.drawRect(r, veil)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { laidOut = false }

    @Suppress("DEPRECATION")
    private fun makeLayout(t: String, p: TextPaint, w: Int) =
        StaticLayout(t, p, w, Layout.Alignment.ALIGN_CENTER, 1.08f, 0f, false)

    /** Plus grande taille entre [lo] et [hi] qui convient ([lo] si aucune). */
    private fun largest(lo: Float, hi: Float, ok: (Float) -> Boolean): Float {
        var a = lo; var b = hi
        if (ok(b)) return b
        repeat(14) { val mid = (a + b) / 2; if (ok(mid)) a = mid else b = mid }
        return a
    }

    private fun fit(w: Int, h: Int) {
        if (laidOut) return
        laidOut = true
        fillLayout = null; strokeLayout = null
        if (text.isEmpty() || w <= 0 || h <= 0) return
        val maxW = (w * 0.92f).toInt()
        val m = minOf(w, h).toFloat() // écran en portrait : la largeur commande
        val longestWord = text.split(Regex("\\s+")).maxByOrNull { it.length } ?: ""
        // Tout le texte tient dans l'écran
        var size = largest(8f, m / 7f) { s ->
            fill.textSize = s
            fill.measureText(longestWord) <= maxW && makeLayout(text, fill, maxW).height <= h * 0.9f
        }
        if (secs > 0) {
            // Défilement : gros, et sans couper les lignes si possible
            val lines = text.lines()
            val big = largest(m / 14f, m / 9f) { s -> fill.textSize = s; lines.all { fill.measureText(it) <= maxW } }
            size = maxOf(size, minOf(big, largest(8f, m / 9f) { s -> fill.textSize = s; fill.measureText(longestWord) <= maxW }))
        }
        fill.textSize = size
        stroke.textSize = size
        stroke.strokeWidth = maxOf(2f, size / 7f)
        fillLayout = makeLayout(text, fill, maxW)
        strokeLayout = makeLayout(text, stroke, maxW)
    }

    /** Avancement du défilement, de 0 à 1 : les premières lignes restent un instant avant de monter. */
    private fun progress(): Float {
        if (start == 0L || secs <= 0) return 0f
        val hold = secs * 0.06f
        return (((SystemClock.elapsedRealtime() - start) / 1000f - hold) / (secs - hold)).coerceIn(0f, 1f)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width; val h = height
        page?.let { p ->
            val s = minOf(w.toFloat() / p.width, h.toFloat() / p.height)
            val dw = p.width * s; val dh = p.height * s
            // bords sur des pixels entiers : pas de filet entre le papier et le tour
            val at = RectF(Math.round((w - dw) / 2).toFloat(), Math.round((h - dh) / 2).toFloat(), Math.round((w + dw) / 2).toFloat(), Math.round((h + dh) / 2).toFloat())
            if (paper != null) { bg?.let { drawBg(c, it) }; drawPaper(c, at) }
            bmpPaint.colorFilter = pageFilter
            c.drawBitmap(p, null, at, bmpPaint)
            bmpPaint.colorFilter = null
            return
        }
        bg?.let { b ->
            drawBg(c, b)
            if (text.isNotEmpty()) c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), dim)
        }
        fit(w, h)
        val fl = fillLayout ?: return
        val sl = strokeLayout ?: return
        val margin = h * 0.05f
        val extra = fl.height + 2 * margin - h // ce qui dépasse de l'écran
        val p = progress()
        c.save()
        c.translate((w - fl.width) / 2f, if (extra > 0) margin - extra * p else (h - fl.height) / 2f)
        sl.draw(c)
        fl.draw(c)
        c.restore()
        if (extra > 0 && start != 0L && p < 1f) postInvalidateOnAnimation()
    }
}
