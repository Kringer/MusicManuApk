package fr.musicpdfs

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** Bugs trouvés en relisant la télécommande et les effets (v12.3) : surtout là où ils se rencontrent. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewLightsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun dev(id: String, x: Float) = Lights.Device(id, id, Lights.KIND_PAR, listOf("r", "g", "b"), 1, x = x)
    private val red = 0xFF0000; private val green = 0x00FF1E; private val white = 0xFFFFFF

    @Before fun rig() {
        app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.9").commit()
        Lights.saveDevices(app, listOf(dev("g", 0.1f), dev("d", 0.9f))); Lights.setEnabled(app, true); Remote.reset()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
    }
    @After fun off() { Lights.setEnabled(app, false); Lights.Output.stop() }

    private fun later(ms: Long) { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + ms) }
    /** Ce qui vient d'être envoyé : gauche, droite. */
    private fun leds(): List<Int> {
        var got: Lights.Output.Shown? = null; val latch = java.util.concurrent.CountDownLatch(1)
        val t = Lights.Output::class.java.getDeclaredField("thread").apply { isAccessible = true }.get(Lights.Output) as android.os.HandlerThread
        Lights.Output.watcher = { got = it; latch.countDown() }
        try { Lights.Output.refresh(); Shadows.shadowOf(t.looper).idle(); assertTrue(latch.await(2, TimeUnit.SECONDS)) } finally { Lights.Output.watcher = null }
        val f = got!!.frames[0]!!; return (0..1).map { i -> (0..2).fold(0) { a, c -> a * 256 + (f[i * 3 + c].toInt() and 0xFF) } }
    }
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun image(id: String, c: Lights.Config) = Song(id, id, "png").also { s ->
        val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s); Lights.save(app, id, c)
    }
    private fun reader(vararg ids: String) = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf(*ids)).putExtra(ViewerActivity.EXTRA_KEY, "k")).setup().also { c ->
        val page = all(c.get().window.decorView).filterIsInstance<android.widget.ImageView>().first(); val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
    }

    @Test fun samePowOnTwoPagesInARow() {
        listOf("a", "b").forEach { image(it, Lights.Config("green").apply { pages[0] = "fx_pow" }) }
        val c = reader("a", "b"); assertEquals(listOf(white, white), leds()); later(1200); assertEquals(listOf(green, green), leds())
        c.get().run { onKeyDown(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent(0, KeyEvent.KEYCODE_PAGE_DOWN)); onKeyUp(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent(1, KeyEvent.KEYCODE_PAGE_DOWN)) }; ShadowLooper.idleMainLooper()
        assertEquals(listOf(white, white), leds()); later(1200); assertEquals(listOf(green, green), leds())
        // revenir à l'écran sur la même page ne le relance pas
        c.pause().resume(); assertEquals(listOf(green, green), leds())
        c.pause().stop().destroy()
    }

    /** Titre réglé sur « ne rien changer » : l'éclat rend la lumière du titre d'avant, pas celle par défaut. */
    @Test fun powOnATitleThatChangesNothing() {
        Lights.setDefaultScene(app, "red"); Lights.play(app, "green")
        val c = Lights.Config(Lights.KEEP).apply { pages[1] = "fx_pow" }
        Lights.playFor(app, c, 0); Lights.playFor(app, c, 1); assertEquals(listOf(white, white), leds())
        later(1200); assertEquals(listOf(green, green), leds()); Lights.playFor(app, c, 2); assertEquals(listOf(green, green), leds())
    }

    /** « Auto » puis Pow : sans mode musique, les projecteurs continuent ce qu'ils jouaient, pendant et après. */
    @Test fun powAfterAnAutoPage() {
        val c = Lights.Config("green").apply { pages[1] = Lights.AUTO_ID; pages[2] = "fx_pow" }
        (0..2).forEach { Lights.playFor(app, c, it) }; later(1200); assertEquals(listOf(green, green), leds())
        Lights.playFor(app, c, 3); assertEquals(listOf(green, green), leds())
    }

    /** La page coupe la gauche sur du rouge. Vert à la télécommande, puis réappui : la page retrouve son rouge. */
    @Test fun remoteGivesBackTheLightUnderAPageEffect() {
        val c = Lights.Config("red").apply { pages[1] = "fx_cut_l" }; val k = Remote.Key("green", "Vert")
        Lights.playFor(app, c, 0); Lights.playFor(app, c, 1); assertEquals(listOf(0, red), leds())
        Remote.press(app, k); assertEquals(listOf(green, green), leds()); Remote.press(app, k); assertEquals(listOf(0, red), leds())
        later(5); Remote.press(app, k); Remote.dark(app, Lights.OFF); Remote.dark(app, Lights.OFF); assertEquals(listOf(green, green), leds()); Remote.press(app, k); assertEquals(listOf(0, red), leds())
    }

    /** Pastille touchée, puis « Noir » à la télécommande que l'on ferme : le lecteur reprend la pastille. */
    @Test fun readerTakesItsLightBackFromTheRemote() {
        image("a", Lights.Config("green")); val c = reader("a")
        ViewerActivity::class.java.getDeclaredMethod("tapLight", String::class.java).apply { isAccessible = true }.invoke(c.get(), "red"); assertEquals(listOf(red, red), leds())
        c.pause(); Remote.dark(app, Lights.OFF); assertEquals(listOf(0, 0), leds()); c.resume(); assertEquals(listOf(red, red), leds())
        c.pause().stop().destroy()
    }

    @Test fun deletedPagesAndPow() {
        val s = Song("s", "s", "pdf").also { Store.file(it).writeBytes(ByteArray(10)); Store.saveSong(it) }
        fun after(c: Lights.Config, vararg kept: Int): Map<Int, String> { Lights.save(app, "s", c); AmbiancePages.afterEdit(app, s, s, kept.map { s to it }); return Lights.configFor(app, s).pages.toMap() }
        // le Pow s'en va avec sa page
        assertEquals(mapOf(0 to "red"), after(Lights.Config("green").apply { pages[0] = "red"; pages[1] = "fx_pow" }, 0, 2, 3))
        // page rouge supprimée juste avant le Pow : le rouge reprend après lui
        assertEquals(mapOf(0 to "green", 1 to "fx_pow", 2 to "red"), after(Lights.Config().apply { pages[0] = "green"; pages[1] = "red"; pages[2] = "fx_pow" }, 0, 2, 3))
    }
}
