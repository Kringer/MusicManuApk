package fr.musicpdfs

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File

/** Outils communs aux deux types de documents : PDF et images (PNG / JPEG / WebP). */
object Docs {
    val MIME_TYPES = arrayOf("application/pdf", "image/png", "image/jpeg", "image/webp")

    /** Détermine le type à partir du type MIME ou, à défaut, de l'extension du fichier. */
    fun kindFor(mime: String?, name: String): String? {
        when (mime?.lowercase()) {
            "application/pdf" -> return "pdf"
            "image/png" -> return "png"
            "image/jpeg", "image/jpg" -> return "jpg"
            "image/webp" -> return "webp"
        }
        return when (name.substringAfterLast('.', "").lowercase()) {
            "pdf" -> "pdf"
            "png" -> "png"
            "jpg", "jpeg" -> "jpg"
            "webp" -> "webp"
            else -> null
        }
    }

    /** Titre affiché : nom du fichier sans son extension. */
    fun titleFrom(name: String): String {
        val ext = name.substringAfterLast('.', "")
        val base = if (kindFor(null, name) != null) name.dropLast(ext.length + 1) else name
        return base.trim().ifEmpty { "Sans titre" }
    }

    fun isValidImage(f: File): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        return o.outWidth > 0 && o.outHeight > 0
    }

    /**
     * Charge une image en l'adaptant au cadre maxW x maxH (sans dépasser),
     * en tenant compte de la rotation enregistrée par les appareils photo.
     */
    fun decodeImage(f: File, maxW: Int, maxH: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, bounds)
        if (bounds.outWidth <= 0) return null
        val rotation = exifRotation(f)
        val (srcW, srcH) = if (rotation == 90 || rotation == 270) bounds.outHeight to bounds.outWidth
                           else bounds.outWidth to bounds.outHeight
        var sample = 1
        while (srcW / (sample * 2) >= maxW && srcH / (sample * 2) >= maxH) sample *= 2
        val raw = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }) ?: return null
        val m = Matrix()
        if (rotation != 0) m.postRotate(rotation.toFloat())
        val rw = if (rotation == 90 || rotation == 270) raw.height else raw.width
        val rh = if (rotation == 90 || rotation == 270) raw.width else raw.height
        val scale = minOf(1f, minOf(maxW.toFloat() / rw, maxH.toFloat() / rh))
        if (scale < 1f) m.postScale(scale, scale)
        if (m.isIdentity) return raw
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (out != raw) raw.recycle()
        return out
    }

    private fun exifRotation(f: File): Int = try {
        when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90
            ExifInterface.ORIENTATION_ROTATE_180 -> 180
            ExifInterface.ORIENTATION_ROTATE_270 -> 270
            else -> 0
        }
    } catch (e: Exception) { 0 }
}
