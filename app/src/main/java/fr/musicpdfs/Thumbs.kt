package fr.musicpdfs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.widget.ImageView
import java.io.File
import java.util.concurrent.Executors

/**
 * Petites miniatures des documents (image, ou première / dernière page d'un PDF).
 * Dessinées en arrière-plan, gardées en mémoire et sur le disque (dossier cache) pour que les listes restent rapides.
 */
object Thumbs {
    const val FIRST = 0
    const val LAST = 1

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private val memory = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    /** Miniatures en préparation, et les images qui les attendent (une ligne recyclée, ou le même titre à deux endroits). */
    private val pending = HashMap<String, MutableSet<ImageView>>()

    private fun key(s: Song, which: Int): String {
        val f = Store.file(s)
        return "${s.id}_${which}_${f.lastModified()}"
    }

    /** Affiche la miniature dans [view] dès qu'elle est prête (thread principal). */
    fun load(ctx: Context, s: Song, which: Int, view: ImageView) {
        val k = key(s, which)
        view.tag = k
        val cached = memory.get(k)
        if (cached != null) { view.setImageBitmap(cached); return }
        view.setImageDrawable(null)
        pending[k]?.let { it.add(view); return }
        pending[k] = hashSetOf(view)
        val dir = File(ctx.cacheDir, "thumbs").apply { mkdirs() }
        val size = ctx.dp(72)
        val file = Store.file(s)
        val isPdf = s.isPdf
        worker.execute {
            val disk = File(dir, "$k.png")
            var bmp: Bitmap? = if (disk.exists()) BitmapFactory.decodeFile(disk.path) else null
            if (bmp == null) {
                bmp = try { if (isPdf) renderPdf(file, which, size) else Docs.decodeImage(file, size, size) } catch (e: Throwable) { null }
                if (bmp != null) try { disk.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) } } catch (e: Exception) { }
            }
            main.post {
                val waiting = pending.remove(k).orEmpty()
                if (bmp != null) {
                    memory.put(k, bmp)
                    waiting.forEach { if (it.tag == k) it.setImageBitmap(bmp) }
                }
            }
        }
    }

    private fun renderPdf(f: File, which: Int, size: Int): Bitmap? {
        val r = PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
        try {
            if (r.pageCount == 0) return null
            val page = r.openPage(if (which == LAST) r.pageCount - 1 else 0)
            try {
                val s = minOf(size.toFloat() / page.width, size.toFloat() / page.height)
                val b = Bitmap.createBitmap(maxOf(1, (page.width * s).toInt()), maxOf(1, (page.height * s).toInt()), Bitmap.Config.ARGB_8888)
                b.eraseColor(Color.WHITE)
                page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                return b
            } finally { page.close() }
        } finally { r.close() }
    }

    /** Nombre de pages d'un PDF (1 pour une image). */
    fun pageCount(s: Song): Int = if (!s.isPdf) 1 else try {
        val r = PdfRenderer(ParcelFileDescriptor.open(Store.file(s), ParcelFileDescriptor.MODE_READ_ONLY))
        val n = r.pageCount; r.close(); n
    } catch (e: Exception) { 0 }
}
