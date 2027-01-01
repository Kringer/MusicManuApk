package fr.musicpdfs

import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** « 🤖 Auto » : les appareils à mode musique jouent seuls, les autres continuent ce qu'ils jouaient. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AutoLookTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun clb5(ch: Int) = Lights.DEVICE_PROFILES.single { "CLB5" in it.label && "$ch canaux" in it.label }.let {
        Lights.Device("bar", "CLB5", Lights.KIND_BAR, Lights.parseLayout(it.seg), it.count, head = Lights.parseRoles(it.head), tail = Lights.parseRoles(it.tail)) }
    private val par = Lights.Device("par", "PAR", layout = listOf("r", "g", "b"))
    private fun ch(f: Map<Int, ByteArray>, r: IntRange) = r.map { f[0]!![it].toInt() and 0xFF }
    private fun look(id: String) = Lights.look(app, id)!!

    @Before fun seed() { app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.9").commit(); Store.init(app); Lights.Output.stop() }
    @After fun off() { Lights.Output.watcher = null; Lights.Output.stop(); Lights.setEnabled(app, false) }

    @Test fun clb5PlaysAloneAndTheParGoesOn() {
        val rig = Lights.buildRig(listOf(clb5(8), par), 0); assertEquals(listOf(1, 9), rig.patches.map { it.address })
        val blink = Lights.Scene("x", "x", 255, 0, 0, effect = Lights.FX_BLINK, speed = 1) // 1 s allumé, 1 s éteint
        assertEquals(listOf(255, 255, 0, 0, 0, 0, 0, 0), ch(blink.frame(0.1, rig, 100), 0..7))
        val auto = Lights.AutoLook(blink)
        assertEquals(listOf(255, 0, 0, 0, 0, 255, 0, 0), ch(auto.frame(0.1, rig, 100), 0..7))
        assertEquals(listOf(255, 0, 0), ch(auto.frame(0.1, rig, 100), 8..10)); assertEquals(listOf(0, 0, 0), ch(auto.frame(1.1, rig, 100), 8..10))
    }

    @Test fun withoutMusicModeNothingBecomesFixed() {
        val rig = Lights.buildRig(listOf(clb5(26), par), 0)
        val blink = Lights.Scene("x", "x", 255, 0, 0, effect = Lights.FX_BLINK)
        for (t in listOf(0.0, 0.4, 1.3)) assertTrue(blink.frame(t, rig, 100)[0]!!.contentEquals(Lights.AutoLook(blink).frame(t, rig, 100)[0]!!))
        // rien ne jouait : ça bouge quand même ; l'effet « Auto » d'une LED aussi
        for (l in listOf(Lights.AutoLook(null), Lights.Scene("y", "y", 0, 0, 255, effect = Lights.FX_AUTO))) {
            assertTrue(l.animated); assertTrue((0..8).map { ch(l.frame(it * 0.3, rig, 100), 26..28) }.distinct().size > 3) }
    }

    @Test fun aFadeNeverStartsAnotherProgram() {
        val rig = Lights.buildRig(listOf(clb5(8), par), 0)
        val red = Lights.Scene("r", "r", 255, 0, 0); val blue = Lights.Scene("b", "b", 0, 0, 255)
        val out = Lights.AutoLook(blue).frame(0.0, rig, 100); rig.fade(red.frame(0.0, rig, 100), out, 0.5)
        assertEquals(255, ch(out, 5..5)[0]); assertEquals(listOf(128, 0, 128), ch(out, 8..10))
    }

    @Test fun sequencesAndScenariosGoOn() {
        Lights.saveDevices(app, listOf(clb5(8), par))
        Lights.saveSequences(app, listOf(Lights.Sequence("q", "q", false, 0, mutableListOf(Lights.Step("red", 2f), Lights.Step(Lights.AUTO_ID, 2f), Lights.Step("blue", 2f)))))
        val f = look("q").frame(3.0, Lights.rig(app), 100)
        assertEquals(255, ch(f, 5..5)[0]); assertEquals(listOf(255, 0, 0), ch(f, 8..10))
        Lights.saveScenarios(app, listOf(Lights.Scenario("t", "t", linkedMapOf("par" to Lights.AUTO_ID, "bar" to Lights.AUTO_ID), base = Lights.Scene("d", "d", 0, 255, 0))))
        val g = look("t").frame(0.0, Lights.rig(app), 100)
        assertEquals(255, ch(g, 5..5)[0]); assertEquals(listOf(0, 255, 0), ch(g, 8..10))
    }

    @Test fun whatPlayedGoesOnInTheReader() {
        Lights.saveDevices(app, listOf(clb5(8), par)); Lights.setEnabled(app, true)
        var f: Map<Int, ByteArray> = emptyMap(); Lights.Output.watcher = { f = it.frames }
        fun play(id: String, instant: Boolean = false): List<Int> { Lights.play(app, id, instant)
            for (l in ShadowLooper.getAllLoopers().filter { it.thread.name == "artnet" && it.thread.isAlive }) org.robolectric.Shadows.shadowOf(l).idleFor(50, TimeUnit.MILLISECONDS)
            return ch(f, 5..5) + ch(f, 8..10) }
        assertEquals(listOf(0, 255, 0, 0), play("red"))
        assertEquals(listOf(255, 255, 0, 0), play(Lights.AUTO_ID)); assertEquals(Lights.AUTO_ID, Lights.Output.currentId)
        assertEquals(listOf(0, 0, 0, 0), play(Lights.OFF, true)); assertEquals(listOf(255, 255, 0, 0), play(Lights.AUTO_ID, true))   // ⬛ Noir, puis rallumer
        play("blue", true); assertEquals(listOf(255, 255, 0, 0), play(Lights.AUTO_ID, true))                                           // un effet ⚡, puis retour
        play("blue"); assertEquals(listOf(255, 0, 40, 255), play(Lights.AUTO_ID))
        play(Lights.OFF); assertEquals(listOf(255, 0, 0, 0), play(Lights.AUTO_ID))                                                     // éteint avant : le PAR le reste
    }

    // ---------- à l'écran ----------
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun settle() = ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
    private fun message() = (ShadowDialog.getLatestDialog() as AlertDialog).findViewById<TextView>(android.R.id.message)!!.text.toString()

    @Test fun autoIsAlwaysOffered() {
        for ((n, bar) in listOf(clb5(26), clb5(8)).withIndex()) {
            Lights.saveDevices(app, listOf(bar, par))
            val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get(); settle()
            val tile = all(a.window.decorView).single { it.tag == Lights.AUTO_ID }
            File("build/captures").mkdirs(); val sv = generateSequence(tile.parent) { it.parent }.filterIsInstance<android.widget.ScrollView>().first()
            val r = android.graphics.Rect(0, 0, tile.width, tile.height); sv.offsetDescendantRectToMyCoords(tile, r); sv.scrollTo(0, r.top - 300); settle()
            Bitmap.createBitmap(720, 1480, Bitmap.Config.ARGB_8888).also { b -> a.window.decorView.draw(Canvas(b)); File("build/captures/auto-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            tile.performClick(); settle()
            assertEquals(n == 0, message().startsWith("Aucun appareil")); assertEquals(n == 1, "Jouent seuls au rythme : CLB5." in message())
            a.finish()
        }
        assertFalse(Lights.sceneLabel(app, Lights.AUTO_ID).contains("supprimée"))
    }
}
