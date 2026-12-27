package fr.musicpdfs.screen

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import fr.musicpdfs.ProjectionView
import java.io.File
import java.time.Duration

/** Rendu réel des paroles ; les images vont dans build/captures pour les regarder. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectionViewTest {
    private val view = ProjectionView(RuntimeEnvironment.getApplication()).apply { layout(0, 0, 1280, 720) }
    private val long = (1..5).joinToString("\n\n") { p -> (1..4).joinToString("\n") { "Paragraphe $p, voici la ligne numéro $it" } }

    private fun shot(name: String): Bitmap = Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888).also { b ->
        view.draw(Canvas(b))
        File("build/captures").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Première et dernière ligne contenant du blanc. */
    private fun rows(b: Bitmap): Pair<Int, Int> {
        val px = IntArray(1280 * 720); b.getPixels(px, 0, 1280, 0, 0, 1280, 720)
        val r = (0 until 720).filter { y -> (0 until 1280).any { px[y * 1280 + it] == Color.WHITE } }
        return if (r.isEmpty()) -1 to -1 else r.first() to r.last()
    }

    @Test fun fixedTextFitsAndNothingIsBlack() {
        view.setContent(null, long); val (a, b) = rows(shot("fixe"))
        assertTrue("$a $b", a > 20 && b < 700)
        view.setContent(null, "Deux lignes\nseulement"); shot("court")
        view.setContent(null, ""); assertEquals(-1 to -1, rows(shot("rien")))
    }

    @Test fun scrollGoesFromFirstToLastLinesThenStops() {
        val bg = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF204080.toInt()) }
        val t0 = SystemClock.elapsedRealtime()
        view.setContent(bg, long, secs = 100, start = t0)
        val first = rows(shot("defile-debut")).first
        assertTrue("$first", first in 20..90)
        fun after(s: Long) = org.robolectric.shadows.ShadowSystemClock.advanceBy(Duration.ofSeconds(s))
        after(3); assertEquals(first, rows(shot("defile-3s")).first) // un instant sur les premières lignes
        after(47); shot("defile-milieu")
        after(50); val end = shot("defile-fin"); val last = rows(end).second
        assertTrue("$last", last in 630..700)
        after(500); assertTrue(end.sameAs(shot("defile-apres")))
        // reprise au milieu
        view.setContent(bg, long, secs = 100, start = SystemClock.elapsedRealtime() - 200_000); assertTrue(end.sameAs(shot("defile-reprise")))
    }
}
