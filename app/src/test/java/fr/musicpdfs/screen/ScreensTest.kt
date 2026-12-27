package fr.musicpdfs.screen

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.net.Uri
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import fr.musicpdfs.TvClient
import java.io.File
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.util.concurrent.TimeUnit

/** Les écrans du mode télé, pilotés par le vrai client de la tablette. Captures dans build/captures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w960dp-h540dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreensTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val client = TvClient({ it.openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection }, { DatagramSocket() }, { "127.0.0.1" })

    private fun settle(ms: Long = 1500) { // le réseau et les images sont sur d'autres threads
        repeat(8) { Thread.sleep(60); ShadowLooper.idleMainLooper(ms / 8, TimeUnit.MILLISECONDS) }
    }

    private fun shot(a: Activity, name: String): Bitmap {
        val v = a.window.decorView
        return Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b ->
            v.draw(Canvas(b))
            File("build/captures").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    private fun has(b: Bitmap, color: Int) = (0 until b.height step 2).any { y -> (0 until b.width step 2).any { b.getPixel(it, y) == color } }

    @After fun close() { ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS) }

    @Test fun tabletOpensTheShowAndDrivesIt() {
        val s = Settings(app)
        val photo = File(app.cacheDir, "photo.png")
        Bitmap.createBitmap(1600, 900, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3060C0.toInt()) }.compress(Bitmap.CompressFormat.PNG, 100, photo.outputStream())
        assertNull(s.import(Uri.fromFile(photo), false)); assertEquals(1, s.photos.size)
        s.put(Settings.BEHIND, Settings.PHOTOS); s.put(Settings.OPACITY, 50)

        val home = Robolectric.buildActivity(ScreenHomeActivity::class.java).setup()
        settle(); shot(home.get(), "accueil")
        client.show(TvClient.Frame("a", "Première page", 0)); settle()
        val i: Intent = Shadows.shadowOf(home.get()).nextStartedActivity
        assertEquals(ShowActivity::class.java.name, i.component!!.className)

        val c = Robolectric.buildActivity(ShowActivity::class.java).setup(); val show = c.get(); home.stop()
        settle(3000)
        val b = shot(show, "show-paroles")
        assertTrue(has(b, Color.WHITE)); assertTrue(Color.blue(b.getPixel(5, 5)) in 80..110) // photo à moitié visible
        client.show(TvClient.Frame("b", "")); settle(3000)
        assertEquals(Color.BLACK, shot(show, "show-page-vide").getPixel(5, 5))
        assertTrue(client.screen(false)); settle(); assertEquals("black", client.ping("127.0.0.1").state)
        client.show(TvClient.Frame("c", "Suite")); settle(); assertTrue(!has(shot(show, "show-noir"), Color.WHITE))
        assertTrue(client.screen(true)); settle(3000); assertTrue(has(shot(show, "show-reprise"), Color.WHITE))
        client.show(null); settle(3000); shot(show, "show-apres")
        c.stop()
    }

    @Test fun configuration() {
        val c = Robolectric.buildActivity(ConfigActivity::class.java).setup()
        settle(); assertNotNull(shot(c.get(), "configuration")); c.stop()
    }

    @Test fun badFilesAreRefused() {
        val f = File(app.cacheDir, "faux.png").apply { writeText("pas une image") }
        val s = Settings(app)
        assertNotNull(s.import(Uri.fromFile(f), false)); assertNotNull(s.import(Uri.fromFile(File(app.cacheDir, "absent.jpg")), true))
        assertEquals(0, s.dir.list()!!.size); assertEquals("res:app", s.logo.key)
        s.put(Settings.IDLE, "inconnu"); assertEquals(Settings.LOGO, s.idle)
    }
}
