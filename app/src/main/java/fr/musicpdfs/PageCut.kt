package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import java.util.Locale

/**
 * « Couper la page » : le haut et le bas d'une page deviennent deux pages, chacune recentrée et un peu agrandie.
 * Rien n'est converti en image : la page du PDF est gardée, seul le cadre montré change, et un cache retire l'autre moitié.
 */
object PageCut {
    private const val MAX_ZOOM = 1.6f
    private const val MARGIN = 0.05f
    /** Partie visible d'une page coupée, pour ne pas lire le texte caché (recherche, paroles du public). */
    private val CLIP: COSName = COSName.getPDFName("MusicManuClip")

    /**
     * Morceau d'une page, en fractions de la page d'origine telle qu'elle s'affiche : [clip] ce qui en est montré, [view] le cadre
     * de la nouvelle page (il peut dépasser de l'ancienne), de mêmes proportions qu'elle. [paper] : couleur autour.
     */
    class Part(val clip: RectF, val view: RectF, val paper: Int) {
        /** [inner] est un morceau de ce morceau. */
        fun nest(inner: Part): Part {
            fun map(r: RectF) = RectF(view.left + r.left * view.width(), view.top + r.top * view.height(), view.left + r.right * view.width(), view.top + r.bottom * view.height())
            return Part(map(inner.clip).apply { if (!intersect(clip)) setEmpty() }, map(inner.view), inner.paper)
        }
        val key get() = "$clip$view"
    }

    /** Ce qui est écrit sur une page : couleur du papier, et pour chaque ligne de points le début et la fin de l'encre (-1 : vide). */
    class Ink(b: Bitmap) {
        val w = b.width; val h = b.height
        val paper: Int
        private val first = IntArray(h) { -1 }
        private val last = IntArray(h) { -1 }

        init {
            val px = IntArray(w * h)
            b.getPixels(px, 0, w, 0, 0, w, h)
            // le papier : la couleur la plus fréquente près des bords
            val dx = w / 60; val dy = h / 60
            val edge = (0 until 60).flatMap { i ->
                val x = i * (w - 1) / 59; val y = i * (h - 1) / 59
                listOf(px[dy * w + x], px[(h - 1 - dy) * w + x], px[y * w + dx], px[y * w + w - 1 - dx])
            }
            paper = (edge.groupBy { it and 0xF0F0F0 }.values.maxByOrNull { it.size }!!.groupBy { it }.values.maxByOrNull { it.size }!![0]) or 0xFF000000.toInt()
            val pr = Color.red(paper); val pg = Color.green(paper); val pb = Color.blue(paper)
            val min = maxOf(1, w / 300) // un point isolé (poussière d'un scan) ne compte pas
            for (y in 0 until h) {
                var n = 0; var f = -1; var l = -1
                for (x in 0 until w) {
                    val c = px[y * w + x]
                    if (Math.abs(Color.red(c) - pr) + Math.abs(Color.green(c) - pg) + Math.abs(Color.blue(c) - pb) > 110) { n++; if (f < 0) f = x; l = x }
                }
                if (n >= min) { first[y] = f; last[y] = l }
            }
        }

        private fun row(y: Float) = (y * h + 0.5f).toInt().coerceIn(0, h)

        /** Cadre de ce qui est écrit entre [y0] et [y1] (fractions), null s'il n'y a rien. */
        fun box(y0: Float, y1: Float): RectF? {
            val rows = (row(y0) until row(y1)).filter { first[it] >= 0 }
            if (rows.isEmpty()) return null
            return RectF(rows.minOf { first[it] } / w.toFloat(), rows.first() / h.toFloat(), (rows.maxOf { last[it] } + 1) / w.toFloat(), (rows.last() + 1) / h.toFloat())
        }

        /** Espaces vides entre les lignes de texte, sans les marges du haut et du bas. */
        private val gaps: List<IntRange> = ArrayList<IntRange>().apply {
            val all = (0 until h).filter { first[it] >= 0 }
            all.zipWithNext { a, b -> if (b - a > 2) add(a + 1 until b) }
        }

        /** Endroit où couper près de [y] sans traverser une ligne de texte. */
        fun snap(y: Float): Float {
            val p = row(y)
            val g = gaps.minByOrNull { if (p in it) 0 else minOf(Math.abs(p - it.first), Math.abs(p - it.last)) } ?: return y.coerceIn(0f, 1f)
            val m = minOf((g.last - g.first) / 2, h / 100)
            return p.coerceIn(g.first + m, g.last + 1 - m) / h.toFloat()
        }

        /** Coupe proposée : le plus grand espace, de préférence vers le milieu (souvent entre couplet et refrain). */
        fun suggest(): Float {
            val g = gaps.maxByOrNull { (it.last - it.first + 1) * (1f - 1.6f * Math.abs((it.first + it.last) / 2f / h - 0.5f)) } ?: return 0.5f
            return (g.first + g.last + 1) / 2f / h
        }
    }

    /** Les deux pages obtenues en coupant à la hauteur [y] ; null s'il n'y a rien d'un côté. */
    fun cut(ink: Ink, y: Float): Pair<Part, Part>? {
        fun part(y0: Float, y1: Float): Part? {
            val b = ink.box(y0, y1) ?: return null
            val zoom = minOf(MAX_ZOOM, (1 - 2 * MARGIN) / b.width(), (1 - 2 * MARGIN) / b.height()).coerceAtLeast(1f)
            val half = 0.5f / zoom
            return Part(RectF(0f, y0, 1f, y1), RectF(b.centerX() - half, b.centerY() - half, b.centerX() + half, b.centerY() + half), ink.paper)
        }
        return (part(0f, y) ?: return null) to (part(y, 1f) ?: return null)
    }

    // ---------- Dessiner ----------

    /** [b] est la page entière ; rend le morceau [p], aux mêmes proportions, dans [maxW] x [maxH]. */
    fun draw(b: Bitmap, p: Part, maxW: Int, maxH: Int): Bitmap {
        val fw = b.width * p.view.width(); val fh = b.height * p.view.height()
        val s = minOf(maxW / fw, maxH / fh)
        val out = Bitmap.createBitmap(maxOf(1, (fw * s).toInt()), maxOf(1, (fh * s).toInt()), Bitmap.Config.ARGB_8888)
        Canvas(out).apply {
            drawColor(p.paper)
            scale(out.width / fw, out.height / fh); translate(-p.view.left * b.width, -p.view.top * b.height)
            clipRect(p.clip.left * b.width, p.clip.top * b.height, p.clip.right * b.width, p.clip.bottom * b.height)
            drawBitmap(b, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return out
    }

    /** Une page de PDF, ou son morceau [p], dans [maxW] x [maxH]. */
    fun render(page: PdfRenderer.Page, p: Part?, maxW: Int, maxH: Int): Bitmap {
        val fw = page.width * (p?.view?.width() ?: 1f); val fh = page.height * (p?.view?.height() ?: 1f)
        val s = minOf(maxW / fw, maxH / fh)
        val out = Bitmap.createBitmap(maxOf(1, (fw * s).toInt()), maxOf(1, (fh * s).toInt()), Bitmap.Config.ARGB_8888)
        if (p == null) {
            out.eraseColor(Color.WHITE)
            page.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return out
        }
        out.eraseColor(p.paper)
        val pw = page.width * s; val ph = page.height * s
        val dx = -p.view.left * pw; val dy = -p.view.top * ph
        val clip = Rect((p.clip.left * pw + dx).toInt(), (p.clip.top * ph + dy).toInt(), (p.clip.right * pw + dx).toInt(), (p.clip.bottom * ph + dy).toInt())
        if (clip.intersect(0, 0, out.width, out.height))
            page.render(out, clip, Matrix().apply { postScale(s, s); postTranslate(dx, dy) }, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        return out
    }

    // ---------- Écrire dans le PDF ----------

    /** [r], en fractions de la page affichée, dans les unités du PDF (la page peut être tournée). */
    fun toPdf(r: RectF, box: PDRectangle, rotation: Int): PDRectangle {
        val w = box.width; val h = box.height
        fun rect(x0: Float, y0: Float, x1: Float, y1: Float) = PDRectangle(x0, y0, x1 - x0, y1 - y0)
        return when (((rotation % 360) + 360) % 360) {
            90 -> rect(box.lowerLeftX + r.top * w, box.lowerLeftY + r.left * h, box.lowerLeftX + r.bottom * w, box.lowerLeftY + r.right * h)
            180 -> rect(box.upperRightX - r.right * w, box.lowerLeftY + r.top * h, box.upperRightX - r.left * w, box.lowerLeftY + r.bottom * h)
            270 -> rect(box.upperRightX - r.bottom * w, box.upperRightY - r.right * h, box.upperRightX - r.top * w, box.upperRightY - r.left * h)
            else -> rect(box.lowerLeftX + r.left * w, box.upperRightY - r.bottom * h, box.lowerLeftX + r.right * w, box.upperRightY - r.top * h)
        }
    }

    /** Réduit [page] (déjà copiée dans [doc]) au morceau [p]. */
    fun apply(doc: PDDocument, page: PDPage, p: Part) {
        val box = page.cropBox
        val view = toPdf(p.view, box, page.rotation); val clip = toPdf(p.clip, box, page.rotation)
        fun PDRectangle.re() = String.format(Locale.US, "%.3f %.3f %.3f %.3f re", lowerLeftX, lowerLeftY, width, height)
        fun stream(s: String) = PDStream(doc, s.toByteArray(Charsets.US_ASCII).inputStream())
        val rgb = String.format(Locale.US, "%.4f %.4f %.4f rg", Color.red(p.paper) / 255f, Color.green(p.paper) / 255f, Color.blue(p.paper) / 255f)
        val before = stream("q $rgb ${view.re()} f Q\nq ${clip.re()} W n\n")
        val body = page.contentStreams.asSequence().toList()
        page.setContents(listOf(before) + body + stream("\nQ\n"))
        page.mediaBox = view; page.cropBox = view
        for (k in listOf(COSName.ART_BOX, COSName.TRIM_BOX, COSName.BLEED_BOX)) page.cosObject.removeItem(k)
        // déjà coupée auparavant : ce qui était caché le reste
        val seen = clipOf(page)?.let { o -> RectF(o.lowerLeftX, o.lowerLeftY, o.upperRightX, o.upperRightY) }?.let { o ->
            if (o.intersect(clip.lowerLeftX, clip.lowerLeftY, clip.upperRightX, clip.upperRightY)) PDRectangle(o.left, o.top, o.width(), o.height()) else null
        } ?: clip
        page.cosObject.setItem(CLIP, seen.cosArray)
        // liens et remarques : ceux de l'autre moitié s'en vont
        if (page.cosObject.containsKey(COSName.ANNOTS)) page.annotations = page.annotations.filter { a ->
            a.rectangle?.let { seen.contains((it.lowerLeftX + it.upperRightX) / 2, (it.lowerLeftY + it.upperRightY) / 2) } ?: false
        }
    }

    private fun clipOf(page: PDPage): PDRectangle? =
        (page.cosObject.getDictionaryObject(CLIP) as? COSArray)?.takeIf { it.size() == 4 }?.let { PDRectangle(it) }

    /** Lit le texte d'un PDF sans ce que les pages coupées cachent. */
    class Stripper : PDFTextStripper() {
        override fun processTextPosition(t: TextPosition) {
            val clip = clipOf(currentPage)
            if (clip != null) {
                // PdfBox compte depuis le coin du cadre ; on vise le milieu des lettres, pas leur base
                val m = t.textMatrix; val box = currentPage.cropBox
                val x = m.translateX + m.shearX * 0.3f + box.lowerLeftX; val y = m.translateY + m.scaleY * 0.3f + box.lowerLeftY
                if (!clip.contains(x, y)) return
            }
            super.processTextPosition(t)
        }
    }

    // ---------- Fenêtre ----------

    /** Choisir où couper [page] (la page telle qu'elle est). [done] reçoit les deux morceaux, en fractions de cette image. */
    fun ask(a: Activity, title: String, page: Bitmap, ink: Ink, done: (Part, Part) -> Unit) {
        lateinit var dialog: AlertDialog
        val dm = a.resources.displayMetrics
        val h = (dm.heightPixels * if (dm.widthPixels > dm.heightPixels) 0.5f else 0.56f).toInt()
        fun sheet(name: String) = ImageView(a).apply { scaleType = ImageView.ScaleType.FIT_CENTER; adjustViewBounds = false; contentDescription = name }
        val top = sheet("Aperçu de la première page"); val bottom = sheet("Aperçu de la deuxième page")
        var parts: Pair<Part, Part>? = null
        val ok = a.actionButton("✂ Couper ici", primary = true) { parts?.let { dialog.dismiss(); done(it.first, it.second) } }
        val line = CutView(a, page, ink) { y ->
            parts = cut(ink, y)
            top.setImageBitmap(parts?.let { draw(page, it.first, h / 2, h / 2) }); bottom.setImageBitmap(parts?.let { draw(page, it.second, h / 2, h / 2) })
            ok.isEnabled = parts != null; ok.alpha = if (parts != null) 1f else 0.4f
        }
        val side = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            for ((i, v) in listOf(top, bottom).withIndex()) {
                addView(a.subText().apply { text = if (i == 0) "Page du haut" else "Nouvelle page"; gravity = Gravity.CENTER })
                addView(v, LinearLayout.LayoutParams(-1, 0, 1f).apply { bottomMargin = a.dp(6) })
            }
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(a.smallHint("Faites glisser la ligne rouge : elle se place entre deux lignes de texte."))
            addView(LinearLayout(a).apply {
                setPadding(a.dp(12), a.dp(4), a.dp(12), 0)
                addView(line, LinearLayout.LayoutParams(0, -1, 1.7f)); addView(side, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = a.dp(10) })
            }, LinearLayout.LayoutParams(-1, h))
            addView(a.buttonRow(a.actionButton("Annuler") { dialog.dismiss() }, ok).apply { setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(12)) })
        }
        dialog = AlertDialog.Builder(a).setCustomTitle(a.closableTitle("✂  $title") { dialog.dismiss() }).setView(box).create()
        line.moveTo(ink.suggest())
        dialog.show()
    }
}

/** La page et sa ligne de coupe, qui suit le doigt et s'arrête entre deux lignes de texte. */
class CutView(c: Context, private val page: Bitmap, private val ink: PageCut.Ink, private val onMove: (Float) -> Unit) : View(c) {
    private var y = -1f
    private val frame = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val icon = c.getDrawable(R.drawable.ic_cut)!!.mutate()

    init { contentDescription = "Page à couper" }

    fun moveTo(f: Float) {
        val s = ink.snap(f)
        if (s == y) return
        y = s; onMove(s); invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        val s = minOf(w.toFloat() / page.width, h.toFloat() / page.height)
        val fw = page.width * s; val fh = page.height * s
        frame.set((w - fw) / 2, (h - fh) / 2, (w + fw) / 2, (h + fh) / 2)
    }

    override fun onDraw(canvas: Canvas) {
        paint.color = Color.WHITE
        canvas.drawBitmap(page, null, frame, paint)
        val ly = frame.top + y * frame.height()
        // le bas, un peu teinté : c'est lui qui part sur la nouvelle page
        paint.color = 0x33E53935; canvas.drawRect(frame.left, ly, frame.right, frame.bottom, paint)
        paint.color = RED; canvas.drawRect(frame.left, ly - context.dpf(1.5f), frame.right, ly + context.dpf(1.5f), paint)
        val r = context.dpf(17f); val cx = frame.right - r
        canvas.drawCircle(cx, ly, r, paint)
        val i = (r * 0.62f).toInt()
        icon.setBounds((cx - i).toInt(), (ly - i).toInt(), (cx + i).toInt(), (ly + i).toInt()); icon.draw(canvas)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        if (e.actionMasked != MotionEvent.ACTION_CANCEL && frame.height() > 0) moveTo((e.y - frame.top) / frame.height())
        return true
    }
}
