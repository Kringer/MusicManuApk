package fr.musicpdfs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import java.io.File
import java.util.IdentityHashMap
import java.util.Locale

/**
 * Réduit la taille des documents, 100 % hors ligne (PdfBox-Android) :
 *  - PDF : les images (photos, scans) sont réduites à ~150 ppp et réenregistrées en JPEG ;
 *    le texte, les polices et le dessin vectoriel ne sont pas touchés (le texte reste net et cherchable) ;
 *    les objets inutilisés disparaissent à l'enregistrement.
 *  - Images : réduites à 2400 px maximum (JPEG qualité 80 ; PNG sans perte).
 * Le fichier n'est remplacé que si le gain est d'au moins 5 % (et 20 Ko) ; sinon l'original est gardé.
 */
object Compressor {
    private const val DPI = 150f
    private const val JPEG_QUALITY = 0.75f
    private const val IMAGE_MAX = 2400

    class Result(val before: Long, val after: Long) {
        val saved get() = before - after
        val changed get() = after < before
    }

    fun mo(bytes: Long): String = when {
        bytes >= 1048576 -> String.format(Locale.FRANCE, "%.1f Mo", bytes / 1048576.0)
        else -> String.format(Locale.FRANCE, "%d Ko", (bytes + 1023) / 1024)
    }

    fun importEnabled(ctx: Context) =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("compress_import", true)

    fun setImportEnabled(ctx: Context, on: Boolean) =
        ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("compress_import", on).apply()

    /** Compresse [f] sur place (thread d'arrière-plan). Ne lève pas d'exception : en cas de souci, l'original reste. */
    fun compressFile(ctx: Context, f: File, kind: String): Result {
        val before = f.length()
        val tmp = File(ctx.cacheDir, "compress-" + System.nanoTime() + "." + kind)
        try {
            val ok = if (kind == "pdf") compressPdf(ctx, f, tmp) else compressImage(f, tmp, kind)
            val after = tmp.length()
            if (ok && after > 0 && after < before * 0.95 && before - after > 20 * 1024 && valid(tmp, kind)) {
                tmp.copyTo(f, overwrite = true)
                return Result(before, f.length())
            }
        } catch (e: Throwable) {
            // OutOfMemoryError, PDF protégé ou abîmé… : on garde l'original
        } finally {
            tmp.delete()
        }
        return Result(before, before)
    }

    /** Compresse un document de la bibliothèque (ou d'une setlist). */
    fun compressSong(ctx: Context, s: Song): Result {
        return compressFile(ctx, Store.file(s), s.kind) // le texte ne change pas : l'index de recherche reste valable
    }

    private fun valid(f: File, kind: String): Boolean =
        if (kind == "pdf") try {
            val r = android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(f, android.os.ParcelFileDescriptor.MODE_READ_ONLY))
            try { r.pageCount > 0 } finally { r.close() }
        } catch (e: Throwable) { false }
        else Docs.isValidImage(f)

    // ---------- PDF ----------

    private fun compressPdf(ctx: Context, src: File, dest: File): Boolean {
        TextIndex.ensureInit(ctx)
        PDDocument.load(src).use { doc ->
            if (doc.isEncrypted) return false
            val done = IdentityHashMap<COSBase, PDImageXObject?>()
            for (page in doc.pages) {
                val box = page.mediaBox
                val target = (maxOf(box.width, box.height) / 72f * DPI).toInt().coerceAtLeast(1200)
                page.resources?.let { shrinkResources(doc, it, target, done, 0) }
            }
            // même sans image réduite, le réenregistrement retire les objets inutilisés
            doc.save(dest)
        }
        return true
    }

    private fun shrinkResources(doc: PDDocument, res: PDResources, target: Int, done: IdentityHashMap<COSBase, PDImageXObject?>, depth: Int) {
        if (depth > 6) return
        for (name in res.xObjectNames.toList()) {
            val xo = try { res.getXObject(name) } catch (e: Exception) { null } ?: continue
            when (xo) {
                is PDImageXObject -> {
                    val key = xo.cosObject
                    val small = if (done.containsKey(key)) done[key] else shrinkImage(doc, xo, target).also { done[key] = it }
                    if (small != null) res.put(name, small)
                }
                is PDFormXObject -> xo.resources?.let { shrinkResources(doc, it, target, done, depth + 1) }
            }
        }
    }

    private fun shrinkImage(doc: PDDocument, img: PDImageXObject, target: Int): PDImageXObject? {
        try {
            if (img.isStencil || img.bitsPerComponent == 1) return null           // traits noir et blanc : déjà légers
            if (img.softMask != null) return null                                  // transparence : JPEG impossible
            val w = img.width; val h = img.height
            if (w * h < 300 * 300) return null                                     // petites icônes
            val origLen = img.cosObject.length
            val maxDim = maxOf(w, h)
            val scale = minOf(1f, target.toFloat() / maxDim)
            if (scale >= 1f && img.suffix == "jpg") return null                    // déjà en JPEG à la bonne taille
            val sub = maxOf(1, (maxDim / target.toFloat()).toInt())
            var bmp: Bitmap = img.getImage(Rect(0, 0, w, h), sub) ?: return null
            val tw = maxOf(1, (w * scale).toInt()); val th = maxOf(1, (h * scale).toInt())
            if (bmp.width != tw || bmp.height != th) {
                val scaled = Bitmap.createScaledBitmap(bmp, tw, th, true)
                if (scaled !== bmp) bmp.recycle()
                bmp = scaled
            }
            val out = JPEGFactory.createFromImage(doc, bmp, JPEG_QUALITY)
            bmp.recycle()
            return if (out.cosObject.length < origLen * 0.9) out else null
        } catch (e: Throwable) {
            return null
        }
    }

    // ---------- Images ----------

    private fun compressImage(src: File, dest: File, kind: String): Boolean {
        if (kind != "jpg" && kind != "png") return false
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(src.path, b)
        val maxDim = maxOf(b.outWidth, b.outHeight)
        if (maxDim <= 0) return false
        if (kind == "png" && maxDim <= IMAGE_MAX) return false
        if (kind == "jpg") {
            // photo tournée (information EXIF) : on ne touche pas, pour ne pas perdre le sens d'affichage
            val o = try { android.media.ExifInterface(src.path).getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, 1) } catch (e: Exception) { 1 }
            if (o != 1 && o != 0) return false
        }
        var sample = 1
        while (maxDim / (sample * 2) >= IMAGE_MAX) sample *= 2
        var bmp = BitmapFactory.decodeFile(src.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
        val m = maxOf(bmp.width, bmp.height)
        if (m > IMAGE_MAX) {
            val s = IMAGE_MAX.toFloat() / m
            val scaled = Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true)
            if (scaled !== bmp) bmp.recycle()
            bmp = scaled
        }
        dest.outputStream().use {
            if (kind == "png") bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
            else bmp.compress(Bitmap.CompressFormat.JPEG, 80, it)
        }
        bmp.recycle()
        return true
    }
}

/** Compresse [songs] avec une barre d'avancement, puis affiche le gain. */
fun android.app.Activity.compressSongs(songs: List<Song>, onDone: () -> Unit = {}) {
    if (songs.isEmpty()) return
    val progress = android.app.ProgressDialog(this).apply {
        setTitle("Compression en cours…")
        setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
        max = songs.size
        setCancelable(false)
        show()
    }
    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    Thread {
        var before = 0L; var after = 0L; var changed = 0
        songs.forEachIndexed { i, s ->
            runOnUiThread { progress.setMessage(s.title) }
            val r = Compressor.compressSong(this, s)
            before += r.before; after += r.after
            if (r.changed) changed++
            runOnUiThread { progress.progress = i + 1 }
        }
        runOnUiThread {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            progress.dismiss()
            val msg = if (changed == 0)
                "Rien à gagner : ${if (songs.size == 1) "ce document est déjà" else "ces documents sont déjà"} compact${if (songs.size == 1) "" else "s"} (${Compressor.mo(before)}). Les originaux sont gardés."
            else "✅ $changed document(s) sur ${songs.size} réduit(s).\n\n${Compressor.mo(before)} → ${Compressor.mo(after)} (${Compressor.mo(before - after)} gagnés, −${((before - after) * 100 / maxOf(1, before))} %)." +
                if (changed < songs.size) "\n\nLes autres étaient déjà compacts : inchangés." else ""
            android.app.AlertDialog.Builder(this).setTitle("Compression").setMessage(msg).setPositiveButton("OK", null).show()
            onDone()
        }
    }.start()
}
