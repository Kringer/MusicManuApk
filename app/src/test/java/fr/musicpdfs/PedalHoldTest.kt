package fr.musicpdfs

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.view.KeyEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

/** Pédale : appui court = page, pied qui reste posé = flash. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PedalHoldTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val down = KeyEvent.KEYCODE_PAGE_DOWN; private val up = KeyEvent.KEYCODE_PAGE_UP
    private lateinit var c: ActivityController<ViewerActivity>
    private val a get() = c.get()

    @Before fun reader() {
        app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.9").commit()
        Lights.saveDevices(app, listOf(Lights.Device("g", "g", Lights.KIND_PAR, listOf("r", "g", "b"), 1, x = 0.5f)))
        Lights.setEnabled(app, true); Remote.reset()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        for (id in listOf("a", "b", "c")) Song(id, id, "png").let { s ->
            val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
            Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s)
        }
        Lights.saveFor(app, Store.song("a")!!, null, Lights.Config("green"))
        c = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf("a", "b", "c")).putExtra(ViewerActivity.EXTRA_KEY, "k")).setup()
        val end = System.currentTimeMillis() + 8000
        while (pages() < 3) { assertTrue("pages lues", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
    }
    @After fun off() { c.pause().stop().destroy(); Lights.setEnabled(app, false); Lights.Output.stop() }

    private fun field(n: String): Any? = ViewerActivity::class.java.getDeclaredField(n).let { it.isAccessible = true; it.get(a) }
    private fun pages() = (field("pages") as List<*>).size
    private val page get() = field("current") as Int
    private val flash get() = Lights.Output.layers.any { it.held && it.key == LightsFx.layerKey("fx_flash") }
    private var since = 0L
    private fun press(k: Int, repeat: Int = 0) { if (repeat == 0) since = SystemClock.uptimeMillis(); a.onKeyDown(k, KeyEvent(since, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, k, repeat)) }
    private fun lift(k: Int, flags: Int = 0) { a.onKeyUp(k, KeyEvent(since, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, k, 0, 0, 0, 0, flags)) }
    private fun pass(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)

    @Test fun shortPressTurns() {
        press(down); pass(150); assertEquals(0, page); lift(down); assertEquals(1, page)
        pass(1000); assertFalse(flash)
        press(down); lift(down); assertEquals("appui et relâchement d'un coup", 2, page)
        press(up); pass(100); lift(up); assertEquals(1, page)
    }

    @Test fun heldFootFlashes() {
        for (k in listOf(down, up, KeyEvent.KEYCODE_VOLUME_DOWN)) {
            press(k); pass(390); assertFalse(flash); pass(20); assertTrue(flash)
            repeat(20) { press(k, it + 1); pass(50) }
            assertTrue(flash); assertEquals("green", Lights.Output.currentId); assertEquals(0, page)
            lift(k); assertFalse(flash); assertEquals(0, page)
        }
        press(down); lift(down); assertEquals(1, page)
    }

    /** Appareil occupé : le flash est parti, mais les touches disent que l'appui était court. */
    @Test fun lateKeyUpStillTurns() {
        press(down); pass(600); assertTrue(flash)
        a.onKeyUp(down, KeyEvent(since, since + 120, KeyEvent.ACTION_UP, down, 0)); assertFalse(flash); assertEquals(1, page)
    }

    @Test fun nothingStaysOn() {
        press(down); pass(500); assertTrue(flash); c.pause(); assertFalse(flash); c.resume(); lift(down); assertEquals(0, page)
        press(down); pass(500); lift(down, KeyEvent.FLAG_CANCELED); assertFalse(flash); assertEquals(0, page)
        // l'autre côté pendant le flash : il s'arrête, et l'autre appui compte
        press(down); pass(500); press(up); assertFalse(flash); lift(up); lift(down); assertEquals(0, page)
        // deux appuis qui se chevauchent : les deux pages
        press(down); pass(50); press(KeyEvent.KEYCODE_SPACE); lift(down); lift(KeyEvent.KEYCODE_SPACE); assertEquals(2, page)
    }

    @Test fun withoutLightsTurnsAtOnce() {
        Stage.setPedalFlash(app, false); press(down); assertEquals(1, page); pass(900); assertFalse(flash); lift(down); assertEquals(1, page)
        Stage.setPedalFlash(app, true); Lights.setEnabled(app, false); press(down); assertEquals(2, page); lift(down); assertEquals(2, page)
    }

    @Test fun flashDeletedOrChanged() {
        LightsFx.save(app, LightsFx.list(app).filter { it.mode != LightsFx.HOLD })
        press(down); pass(500); assertTrue(flash); lift(down); assertTrue(Lights.Output.layers.isEmpty())
        LightsFx.save(app, listOf(LightsFx.Effect("fx_mine", "À moi", "red", LightsFx.HOLD))); press(down); pass(500)
        assertEquals("red", Lights.Output.layers.single().look.id); lift(down); assertTrue(Lights.Output.layers.isEmpty())
    }
}
