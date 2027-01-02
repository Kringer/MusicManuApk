package fr.musicpdfs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.SeekBar
import android.widget.TextView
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** ⚡ Effets (éclat, flash, moitiés) hors de la télécommande : page, enchaînement, scénario, boutons du lecteur, réglages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LightsFxTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun dev(id: String, n: Int, x: Float) = Lights.Device(id, id, if (n > 1) Lights.KIND_BAR else Lights.KIND_PAR, listOf("r", "g", "b"), n, x = x)
    private val red = 0xFF0000; private val green = 0x00FF1E; private val white = 0xFFFFFF
    private fun row(l: Int, r: Int) = List(4) { l } + List(4) { r }

    @Before fun rig() {
        app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.9").commit()
        Lights.saveDevices(app, listOf(dev("g", 1, 0.1f), dev("b", 6, 0.5f), dev("d", 1, 0.9f)))
        Lights.setEnabled(app, true); Remote.reset()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
    }
    @After fun off() { Lights.setEnabled(app, false); Lights.Output.stop() }

    private fun colors(f: ByteArray) = (0 until 8).map { i -> (0..2).fold(0) { a, c -> a * 256 + (f[i * 3 + c].toInt() and 0xFF) } }
    private fun Lights.Look.at(t: Double) = colors(frame(t, Lights.rig(app), 100)[0]!!)
    /** Ce qui vient d'être envoyé. */
    private fun leds(): List<Int> {
        var got: Lights.Output.Shown? = null; val latch = java.util.concurrent.CountDownLatch(1)
        Lights.Output.watcher = { got = it; latch.countDown() }
        try { Lights.Output.refresh(); ShadowLooper.idleMainLooper(); Shadows.shadowOf(looper()).idle(); assertTrue(latch.await(2, TimeUnit.SECONDS)) } finally { Lights.Output.watcher = null }
        return colors(got!!.frames[0]!!)
    }
    private fun looper(): android.os.Looper { val f = Lights.Output::class.java.getDeclaredField("thread"); f.isAccessible = true; return (f.get(Lights.Output) as android.os.HandlerThread).looper }
    private fun later(ms: Long) { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + ms) }

    private fun set(id: String, change: (LightsFx.Effect) -> Unit) = LightsFx.save(app, LightsFx.list(app).onEach { if (it.id == id) change(it) })

    @Test fun lengthIsAdjustable() {
        set("fx_pow") { it.ms = 3000 }
        Lights.play(app, "green"); LightsFx.fire(app, LightsFx.get(app, "fx_pow")!!)
        assertEquals(row(white, white), leds()); later(1500); assertFalse(leds() == row(green, green)); later(1600); assertEquals(row(green, green), leds())
        assertTrue(Lights.Output.layers.isEmpty())
        // elle vaut aussi pour la télécommande
        Remote.press(app, Remote.keys(app).first { it.label == "Pow !" }); later(1500); assertFalse(leds() == row(green, green))
    }

    /** Page 2 : vert ; page 4 : Pow. Il part en arrivant à la page 4, sur le vert, même sans être passé par la page 2. */
    @Test fun burstOnAPage() {
        val c = Lights.Config("red").apply { pages[1] = "green"; pages[3] = "fx_pow"; pages[5] = "fx_cut_l" }
        assertEquals(listOf("red", "green", "green", "fx_pow", "green", "fx_cut_l", "fx_cut_l"), (0..6).map { Lights.sceneIdFor(app, c, it) })
        Lights.playFor(app, c, 0); assertEquals(row(red, red), leds())
        Lights.playFor(app, c, 3); assertEquals(row(white, white), leds())
        later(300); Lights.playFor(app, c, 3); assertFalse("la même page ne le relance pas", leds() == row(white, white))
        later(900); assertEquals(row(green, green), leds())
        Lights.playFor(app, c, 4); assertEquals(row(green, green), leds()); assertEquals("green", Lights.Output.currentId)
        // page tournée pendant l'éclat : il finit
        Lights.playFor(app, c, 3); Lights.playFor(app, c, 4); assertEquals(row(white, white), leds()); later(1100); assertEquals(row(green, green), leds())
        // une moitié coupée reste sur les pages suivantes, et s'en va avec la page qui change
        Lights.playFor(app, c, 6); assertEquals(row(0, green), leds()); Lights.playFor(app, c, 0); assertEquals(row(red, red), leds())
        // l'effet de tout un titre, sans autre lumière : sur celle du titre d'avant
        Lights.playFor(app, Lights.Config("fx_cut_r"), 0); assertEquals(row(red, 0), leds())
    }

    @Test fun effectBringsItsOwnLight() {
        set("fx_pow") { it.after = "red" }
        Lights.play(app, "green"); Lights.play(app, "fx_pow"); assertEquals(row(white, white), leds()); later(1100); assertEquals(row(red, red), leds())
    }

    @Test fun inASequenceAndAScenario() {
        val q = Lights.Sequence("q", "Q", loop = false, fade = 10, steps = mutableListOf(Lights.Step("green", 2f), Lights.Step("fx_pow", 1f), Lights.Step("fx_cut_l", 2f), Lights.Step("red", 2f)))
        Lights.saveSequences(app, listOf(q)); val l = Lights.look(app, "q")!!
        assertEquals(row(green, green), l.at(1.0)); assertEquals("d'un coup, malgré le fondu", row(white, white), l.at(2.01)); assertEquals(row(0, green), l.at(4.5)); assertEquals(row(red, red), l.at(6.5))
        // sur un appareil d'un scénario : la barre flashe tout le temps, les autres ne bougent pas
        Lights.saveScenarios(app, listOf(Lights.Scenario("t", "T", linkedMapOf("g" to "green", "b" to "fx_flash", "d" to "fx_pow"))))
        val t = Lights.look(app, "t")!!
        val seen = (0..40).map { t.at(5 + it * 0.02) }
        assertTrue(seen.all { it[0] == green && it[7] == 0 }); assertTrue(seen.any { it[3] == white } && seen.any { it[3] == 0 })
        assertEquals(white, t.at(0.05)[7])
        // un effet qui s'appelle lui-même, de proche en proche, ne bloque rien
        set("fx_pow") { it.look = "q" }; Lights.look(app, "q"); Lights.look(app, "fx_pow"); assertTrue(Lights.uses(app, "fx_pow", "fx_cut_l"))
    }

    /** Une sauvegarde qui ne contient qu'un titre apporte l'effet qu'il utilise, et sa couleur. */
    @Test fun travelsWithTheBackup() {
        val inc = mapOf<String, Any>("dmx_song_a" to "{\"scene\":\"fx_mine\"}", LightsFx.KEY to "[{\"id\":\"fx_mine\",\"name\":\"M\",\"look\":\"red\"}]", SettingsMerge.SCENES to "[{\"id\":\"red\",\"name\":\"Rouge\",\"r\":255}]")
        val r = SettingsMerge.merge(mapOf(SettingsMerge.SCENES to "[{\"id\":\"s1\",\"name\":\"À moi\"}]"), inc, replace = false, library = true, prefs = false, defaults = Lights.defaultLooks(), rigName = "x").settings
        assertTrue(r[LightsFx.KEY].toString().contains("fx_mine")); assertTrue(r[SettingsMerge.SCENES].toString().contains("\"red\""))
    }

    // ---------- écrans ----------

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun settle() = ShadowLooper.idleMainLooper(300, TimeUnit.MILLISECONDS)
    private fun dlg() = (ShadowDialog.getLatestDialog() as AlertDialog).window!!.decorView
    private fun touch(root: View, text: String) {
        var v: View? = all(root).filterIsInstance<TextView>().last { it.text.toString() == text && it.isShown }
        while (v != null && !v.isClickable) v = v.parent as? View
        v!!.performClick(); settle()
    }
    private fun shot(v: View, name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun effectsTab() {
        val c = Robolectric.buildActivity(LightsActivity::class.java).setup(); settle(); val root = c.get().window.decorView
        touch(root, "Effets"); val pow = all(root).filterIsInstance<TextView>().last { it.text == "Pow !" && it.isShown }
        pow.requestRectangleOnScreen(android.graphics.Rect(0, 0, 10, 600), true); settle(); shot(root, "fx-onglet")
        touch(root, "Pow !"); shot(dlg(), "fx-fiche")
        val bar = all(dlg()).filterIsInstance<SeekBar>().single()
        bar.progress = bar.max; Shadows.shadowOf(bar).onSeekBarChangeListener.onProgressChanged(bar, bar.max, true)
        touch(dlg(), "Toute la scène"); val list = (ShadowDialog.getLatestDialog() as AlertDialog).listView; list.performItemClick(null, 1, 1); settle()
        // la fiche est toujours dessous
        val form = ShadowDialog.getShownDialogs().last { d -> d.isShowing && all(d.window!!.decorView).any { it is EditText } }.window!!.decorView
        all(form).filterIsInstance<EditText>().single().setText("Pow long"); touch(form, "Enregistrer")
        LightsFx.get(app, "fx_pow")!!.let { assertEquals(listOf("Pow long", LightsZone.LEFT, 10000), listOf(it.name, it.zone, it.ms)) }
        c.pause().stop().destroy()
    }

    @Test fun buttonsInTheReader() {
        val s = Song("a", "a", "png").also { s ->
            val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
            Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s)
        }
        Lights.saveFor(app, s, null, Lights.Config("green")); Lights.setFxButtons(app, null, listOf("fx_pow", "fx_flash_r", "fx_cut_l"))
        Lights.setDotsMode(app, Lights.DOTS_TOP); Lights.setBarOpen(app, true)
        val c = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf("a")).putExtra(ViewerActivity.EXTRA_KEY, "k")).setup(); val root = c.get().window.decorView
        val page = all(root).filterIsInstance<android.widget.ImageView>().first(); val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        assertEquals(row(green, green), leds())
        touch(root, "⚡ Pow !"); assertEquals("green", Lights.Output.currentId); assertTrue(Lights.Output.layers.single().burst); later(1100); assertEquals(row(green, green), leds())
        // flash : tant que le doigt appuie
        val flash = all(root).filterIsInstance<TextView>().last { it.text == "⚡ Flash droite" }; val t = SystemClock.uptimeMillis()
        flash.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 5f, 5f, 0)); later(3000); assertTrue(Lights.Output.layers.single().held); assertEquals(row(green, green).take(4), leds().take(4))
        flash.dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_UP, 5f, 5f, 0)); assertTrue(Lights.Output.layers.isEmpty())
        // une moitié coupée reste ; Noir la couvre, Rallumer la rend
        touch(root, "⚡ Couper la gauche"); assertEquals(row(0, green), leds())
        touch(root, "Effets"); shot(root, "fx-lecteur")
        later(5); touch(root, "⬛ Noir"); assertEquals(row(0, 0), leds()); touch(root, "💡 Rallumer"); assertEquals(row(0, green), leds())
        touch(root, "⚡ Couper la gauche"); assertEquals(row(green, green), leds())
        c.pause().stop().destroy()
    }
}
