package fr.musicpdfs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor

/**
 * Fusionne les PDF et images d'une setlist en un seul fichier PDF, dans l'ordre.
 * N'utilise que les outils intégrés à Android (aucune bibliothèque payante ni Internet) :
 * chaque page est redessinée en haute résolution dans le nouveau PDF.
 */
object PdfExport {
    private const val MAX_SIDE = 2200 // pixels : bonne netteté pour des paroles

    fun merge(ctx: Context, songIds: List<String>, out: Uri, progress: (Int, Int) -> Unit): Int {
        // Ouvre tous les fichiers et compte les pages (une image = une page)
        val docs = songIds.mapNotNull { id ->
            val song = Store.song(id) ?: return@mapNotNull null
            val f = Store.file(song)
            if (!f.exists()) null
            else if (!song.isPdf) Pair<PdfRenderer?, java.io.File?>(null, f)
            else try {
                Pair<PdfRenderer?, java.io.File?>(PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)), null)
            } catch (e: Exception) { null }
        }
        val renderers = docs.mapNotNull { it.first }
        val total = docs.sumOf { it.first?.pageCount ?: 1 }
        val doc = PdfDocument()
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        var n = 0
        try {
            for ((r, img) in docs) {
                if (img != null) {
                    // Image : page au format A4 (largeur), hauteur selon les proportions
                    val bmp = Docs.decodeImage(img, MAX_SIDE, MAX_SIDE) ?: continue
                    val w = 595
                    val h = maxOf(1, (595f * bmp.height / bmp.width).toInt())
                    n++
                    val outPage = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create())
                    outPage.canvas.drawColor(Color.WHITE)
                    outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, w, h), paint)
                    doc.finishPage(outPage)
                    bmp.recycle()
                    progress(n, total)
                    continue
                }
                if (r == null) continue
                for (p in 0 until r.pageCount) {
                    val page = r.openPage(p)
                    val w = page.width; val h = page.height // en points (1/72 pouce)
                    val scale = MAX_SIDE.toFloat() / maxOf(w, h)
                    val bmp = Bitmap.createBitmap((w * scale).toInt(), (h * scale).toInt(), Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                    page.close()

                    n++
                    val outPage = doc.startPage(PdfDocument.PageInfo.Builder(w, h, n).create())
                    outPage.canvas.drawBitmap(bmp, null, Rect(0, 0, w, h), paint)
                    doc.finishPage(outPage)
                    bmp.recycle()
                    progress(n, total)
                }
            }
            // « wt » : un fichier plus long déjà à cette place est vidé d'abord (sinon sa fin resterait après la nôtre)
            ((try { ctx.contentResolver.openOutputStream(out, "wt") } catch (e: Exception) { null }) ?: ctx.contentResolver.openOutputStream(out))!!
                .use { doc.writeTo(it) }
        } finally {
            doc.close()
            renderers.forEach { it.close() }
        }
        return n
    }
}
