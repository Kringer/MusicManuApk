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

    /** Papier remplacé par le fond, encre intacte ; à 0 % de fond, la page d'origine. */
    @Test fun pageOverABackground() {
        val bg = Bitmap.createBitmap(640, 360, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF2060E0.toInt()) }
        val sheet = Bitmap.createBitmap(500, 700, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        Canvas(sheet).apply {
            val p = android.graphics.Paint(1).apply { textSize = 40f }
            for (i in 1..12) drawText("Ligne $i des paroles", 40f, 50f * i, p)
            p.color = 0xFFD00000.toInt(); drawRect(40f, 620f, 240f, 680f, p); p.color = 0xFFFFF176.toInt(); drawRect(260f, 620f, 460f, 680f, p)
        }
        fun near(a: Int, b: Int) = assertTrue("%08x %08x".format(a, b), listOf(0, 8, 16).all { Math.abs((a shr it and 255) - (b shr it and 255)) <= 8 })
        fun at(b: Bitmap, x: Int, y: Int) = b.getPixel(390 + x, 10 + y) // page centrée, un peu agrandie (720 / 700)
        view.setPageOver(fr.musicpdfs.SeeThrough.cut(sheet, false), false, bg, 0.4f)
        val light = shot("page-claire")
        near(at(light, 5, 5), 0xFFA6BFF2.toInt()); near(at(light, 140, 660), 0xFFD00000.toInt()); near(light.getPixel(20, 300), 0xFF0C2659.toInt())
        view.setPageOver(fr.musicpdfs.SeeThrough.cut(sheet, false), false, bg, 0f)
        near(at(shot("page-0"), 5, 5), Color.WHITE); near(at(shot("page-0"), 360, 660), 0xFFFFF176.toInt())
        view.setPageOver(fr.musicpdfs.SeeThrough.cut(sheet, true, fr.musicpdfs.darkFilter()), true, bg, 0.4f)
        near(at(shot("page-sombre"), 5, 5), 0xFF0C2659.toInt())
        view.setContent(null, "", sheet); near(at(shot("page-seule"), 5, 5), Color.WHITE)
        assertEquals(Color.BLACK, shot("page-seule").getPixel(20, 300))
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
