package fr.musicpdfs.screen

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import java.io.File

/** Lecture des images à une taille raisonnable (les photos de téléphone sont énormes). */
object Pictures {
    fun isImage(f: File): Boolean {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        return o.outWidth > 0 && o.outHeight > 0
    }

    /** [max] : plus grand côté voulu ; le résultat fait entre une et deux fois cette taille, au plus. */
    private fun options(w: Int, h: Int, max: Int) = BitmapFactory.Options().apply {
        inSampleSize = 1
        while (maxOf(w, h) / (inSampleSize * 2) >= max) inSampleSize *= 2
    }

    fun decode(b: ByteArray, max: Int): Bitmap? = try {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(b, 0, b.size, o)
        if (o.outWidth <= 0) null else BitmapFactory.decodeByteArray(b, 0, b.size, options(o.outWidth, o.outHeight, max))
    } catch (e: Throwable) { null }

    fun load(r: Resources, m: Media, max: Int): Bitmap? = try {
        if (m.file == null) BitmapFactory.decodeResource(r, m.res, BitmapFactory.Options().apply { inScaled = false }) else {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(m.file.path, o)
            val raw = if (o.outWidth <= 0) null else BitmapFactory.decodeFile(m.file.path, options(o.outWidth, o.outHeight, max))
            val turn = when (ExifInterface(m.file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f; ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f; else -> 0f
            }
            if (raw == null || turn == 0f) raw
            else Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, Matrix().apply { postRotate(turn) }, true)
        }
    } catch (e: Throwable) { null } // image abîmée ou mémoire insuffisante : on passe à la suivante
}
