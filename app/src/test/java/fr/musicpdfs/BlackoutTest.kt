package fr.musicpdfs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.After
import org.junit.Assert.assertNotNull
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

/** « ⬛ Noir » dans le lecteur : tout s'éteint d'un appui, et le réappui rend exactement ce qu'il y avait. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlackoutTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
    }

    /** Des images : il n'y a pas de moteur PDF sur l'ordinateur. */
    private fun image(id: String, origin: String? = null) = Song(id, id, "png").also { s ->
        s.origin = origin; if (origin != null) s.owner = "x"
        val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
        Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s)
    }
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun tap(root: View, t: String) { all(root).filterIsInstance<TextView>().first { it.text.toString() == t }.performClick(); ShadowLooper.idleMainLooper() }
    private fun dialogView() = (ShadowDialog.getLatestDialog() as AlertDialog).window!!.decorView
    private fun later(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun shot(v: View, name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun reader(vararg ids: String): ViewerActivity {
        val a = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf(*ids)).putExtra(ViewerActivity.EXTRA_KEY, "k")).setup().get()
        val page = all(a.window.decorView).filterIsInstance<android.widget.ImageView>().first()
        val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        return a
    }
    private fun key(a: ViewerActivity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); a.onKeyUp(code, KeyEvent(1, code)); ShadowLooper.idleMainLooper() }
    private fun id() = Lights.Output.currentId
    private fun text(a: ViewerActivity, t: String) = all(a.window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString() == t && it.isShown }
    private lateinit var fx: String
    private lateinit var page1: String
    private lateinit var page2: String

    private fun lit(): ViewerActivity {
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1),
            Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 4, tail = listOf("auto"))))
        Lights.setEnabled(app, true)
        val sc = Lights.scenes(app); page1 = sc[0].id; page2 = sc[1].id; fx = sc[2].id
        Lights.setFxButtons(app, null, sc.drop(2).map { it.id })
        val s = image("a"); val t = image("b")
        Lights.saveFor(app, s, null, Lights.Config(page1)); Lights.saveFor(app, t, null, Lights.Config(page2))
        return reader("a", "b").also { assertEquals(page1, id()) }
    }
    @After fun off() { Lights.setAuto(app, false); Lights.Output.stop(); Lights.setEnabled(app, false) }

    @Test fun givesBackTheLightItCut() {
        val a = lit()
        val since = Lights.Output.startedAt
        later(5000); shot(a.window.decorView, "noir-avant")
        tap(a.window.decorView, "⬛ Noir"); assertEquals(Lights.OFF, id()); shot(a.window.decorView, "noir-pendant")
        later(3000)
        tap(a.window.decorView, "💡 Rallumer"); assertEquals(page1, id())
        assertEquals("reprend là où il en serait", since, Lights.Output.startedAt)
        // page tournée dans le noir : on reste dans le noir, puis la lumière de la nouvelle page
        tap(a.window.decorView, "⬛ Noir"); key(a, KeyEvent.KEYCODE_PAGE_DOWN); later(1000); assertEquals(Lights.OFF, id())
        tap(a.window.decorView, "💡 Rallumer"); assertEquals(page2, id())
    }

    @Test fun goesOverAnEffect() {
        val a = lit(); val name = "⚡ " + Lights.sceneLabel(app, fx)
        tap(a.window.decorView, name); assertEquals(fx, id())
        tap(a.window.decorView, "⬛ Noir"); assertEquals(Lights.OFF, id())
        tap(a.window.decorView, "💡 Rallumer"); assertEquals(fx, id())
        tap(a.window.decorView, name); assertEquals(page1, id())
        // un effet touché pendant le noir rallume, puis rend la lumière de la page
        tap(a.window.decorView, "⬛ Noir"); tap(a.window.decorView, name); assertEquals(fx, id()); assertNotNull(text(a, "⬛ Noir"))
        tap(a.window.decorView, name); assertEquals(page1, id())
    }

    @Test fun cutsTheMusicModeAndGivesItBack() {
        val a = lit(); val bar = Lights.devices(app).single { it.hasAuto }
        fun out() = ByteArray(512).also { Lights.render(Lights.look(app, id()) as Lights.Scene, 0.0, Lights.Patch(bar, 0, 1, 0), it, 0, 4, 100) }
        tap(a.window.decorView, "🤖 Auto"); assertTrue(out().any { it.toInt() != 0 })
        tap(a.window.decorView, "⬛ Noir"); assertTrue("tout à zéro", out().all { it.toInt() == 0 })
        tap(a.window.decorView, "🤖 Auto"); assertTrue(Lights.autoAll); assertEquals(Lights.OFF, id())
        tap(a.window.decorView, "💡 Rallumer"); assertTrue(Lights.autoAll); assertTrue(out().any { it.toInt() != 0 })
    }

    @Test fun staysBlackAfterAnotherScreen() {
        val a = lit(); tap(a.window.decorView, "⬛ Noir")
        Lights.play(app, fx)
        ViewerActivity::class.java.getDeclaredMethod("onResume").apply { isAccessible = true }.invoke(a); ShadowLooper.idleMainLooper()
        assertEquals(Lights.OFF, id()); tap(a.window.decorView, "💡 Rallumer"); assertEquals(page1, id())
    }

    @Test fun fadesToBlackFromTheReader() {
        val a = lit(); val w = a.window.decorView; val name = "⚡ " + Lights.sceneLabel(app, fx)
        tap(w, "🌘 Fondu"); assertEquals("off_2", id()); assertNotNull(text(a, "⬛ Noir")); shot(w, "fondu")
        tap(w, "💡 Rallumer"); assertEquals(page1, id())
        // Noir pendant le fondu, par-dessus un effet : on retrouve l'effet
        tap(w, name); tap(w, "🌘 Fondu"); tap(w, "⬛ Noir"); assertEquals(Lights.OFF, id())
        tap(w, "💡 Rallumer"); assertEquals(fx, id()); tap(w, name); assertEquals(page1, id())
        all(w).filterIsInstance<TextView>().first { it.text.toString() == "🌘 Fondu" }.performLongClick(); ShadowLooper.idleMainLooper()
        (ShadowDialog.getLatestDialog() as AlertDialog).listView.let { it.performItemClick(null, 0, 0) }; ShadowLooper.idleMainLooper()
        tap(w, "🌘 Fondu"); assertEquals("off_1", id())
    }

    /** Ce que reçoit vraiment le boîtier : tout baisse ensemble, barre en mode musique comprise, puis plus rien. */
    @Test fun dimsEverythingOnTheWire() {
        // la recherche du boîtier (testée ailleurs, peut-être en même temps) occupe ce port pendant 2 s
        fun listen(): java.net.DatagramSocket {
            for (i in 1..50) try { return java.net.DatagramSocket(Lights.PORT, java.net.InetAddress.getByName("127.0.0.1")) } catch (e: java.net.BindException) { Thread.sleep(100) }
            throw AssertionError("port ${Lights.PORT} occupé")
        }
        listen().use { box ->
            box.soTimeout = 300
            app.getSharedPreferences("settings", 0).edit().putString("dmx_ip", "127.0.0.1").commit()
            Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1, address = 1, auto = false),
                Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 1, address = 4, auto = false, tail = listOf("auto"))))
            Lights.setEnabled(app, true); Lights.setAuto(app, true)
            /** Dernier envoi après [ms] (le fil d'envoi a 250 ms pour suivre, même sur un ordinateur chargé) : bleu du PAR, bleu de la barre, canal auto. */
            fun after(ms: Long): List<Int> {
                later(ms); Thread.sleep(250); var d: ByteArray? = null
                val p = java.net.DatagramPacket(ByteArray(600), 600)
                try { box.soTimeout = 300; while (true) { box.receive(p); d = p.data.copyOf(); box.soTimeout = 20 } } catch (e: java.net.SocketTimeoutException) {}
                return listOf(20, 23, 24).map { d!![it].toInt() and 0xFF }
            }
            Lights.play(app, "blue"); assertEquals(listOf(255, 0, 255), after(50))
            Lights.play(app, "off_2")
            val seen = (1..5).map { after(400) }
            seen.zip(listOf(204, 153, 102, 51, 0)).forEach { (v, want) ->
                assertEquals("$seen", want.toDouble(), v[0].toDouble(), 12.0); assertEquals("$seen", v[0], v[1]); assertEquals("$seen", 0, v[2])
            }
            later(200); assertEquals(listOf(0, 0, 0), after(1100))
            // rejouer le même fondu ne le relance pas ; Noir coupe net, une ambiance choisie pendant le fondu ne garde rien de l'ancienne
            Lights.setAuto(app, false); Lights.play(app, "blue"); after(50); Lights.play(app, "off_2"); after(1000)
            Lights.play(app, "off_2", instant = true); assertEquals(102.0, after(200)[0].toDouble(), 12.0)
            Lights.play(app, "red"); assertEquals(0, after(50)[0])
            Lights.play(app, "blue"); after(50); Lights.play(app, "off_1"); after(300); Lights.play(app, Lights.OFF, instant = true); assertEquals(0, after(50)[0])
        }
    }

    @Test fun fadesInASequence() {
        val q = Lights.Sequence("q", "Fin", loop = false, steps = mutableListOf(Lights.Step("blue", 2f), Lights.Step("off_2", 3f)))
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1, address = 1, auto = false)))
        Lights.saveSequences(app, listOf(q)); val l = Lights.look(app, "q")!!
        fun blue(t: Double) = l.frame(t, Lights.rig(app), 100)[0]!![2].toInt() and 0xFF
        assertEquals(255, blue(1.0)); assertTrue("${blue(3.0)}", blue(3.0) in 100..155); assertEquals(0, blue(4.5))
    }
}
