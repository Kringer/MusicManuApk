package fr.musicpdfs

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint

/** Page dont le papier devient transparent ; l'encre et les couleurs restent. */
object SeeThrough {
    const val WHITE = "white"
    const val BLACK = "black"

    /**
     * Copie de [src] sans son papier, blanc ou [dark] noir (thread d'arrière-plan). Exact : posée sur du papier de la même
     * couleur, on retrouve la page d'origine. [filter] : appliqué avant (mode sombre).
     */
    fun cut(src: Bitmap, dark: Boolean, filter: ColorFilter? = null): Bitmap {
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, 0f, 0f, Paint().apply { colorFilter = filter })
        val row = IntArray(w)
        for (y in 0 until h) {
            out.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) row[x] = pixel(row[x], dark)
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }

    private fun pixel(c: Int, dark: Boolean): Int {
        val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
        // ce qui sépare ce point du papier ; un peu de marge pour les défauts de compression
        val a = if (dark) maxOf(r, g, b) else 255 - minOf(r, g, b)
        if (a < 12) return 0
        fun part(v: Int) = ((if (dark) v else v - (255 - a)) * 255 / a).coerceIn(0, 255)
        return (a shl 24) or (part(r) shl 16) or (part(g) shl 8) or part(b)
    }
}
