package fr.musicpdfs

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
import java.io.File
import java.util.concurrent.TimeUnit

/** « 👁 Démo lumières » : les projecteurs à l'écran montrent ce que le boîtier recevrait, sans rien envoyer si l'envoi est désactivé. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StageDemoTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val rig = listOf(Lights.Device("l", "PAR gauche", Lights.KIND_PAR, listOf("dim", "r", "g", "b", "strobe"), 1, x = 0f),
        Lights.Device("r", "PAR droit", Lights.KIND_PAR, listOf("dim", "r", "g", "b", "strobe"), 1, x = 1f),
        Lights.Device("b", "Barre du fond", Lights.KIND_BAR, listOf("r", "g", "b", "w"), 6, x = 0.5f, head = listOf("dim"), tail = listOf("auto", "strobe")))

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.9").commit()
        app.getSharedPreferences("local", 0).edit().clear().commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        Lights.saveDevices(app, rig)
        for (n in listOf("Jolene", "Hey Joe")) Song(n, n, "png").also { s ->
            val b = Bitmap.createBitmap(900, 1270, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
            val c = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 46f }
            c.drawText(n, 60f, 90f, p); p.textSize = 34f
            for (i in 0 until 20) c.drawText("Une ligne de paroles, couplet ${i / 5 + 1}, vers ${i % 5 + 1}", 60f, 170f + i * 52, p)
            Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s)
        }
        Lights.saveFor(app, Store.song("Jolene")!!, null, Lights.Config("blue")); Lights.saveFor(app, Store.song("Hey Joe")!!, null, Lights.Config("red_blink"))
    }
    @After fun off() { StageDemo.on = false; Lights.demo = false; Lights.Output.watcher = null; Lights.setAuto(app, false); Lights.Output.stop(); Lights.Output.setTempo(0); Lights.setEnabled(app, false) }

    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun later(ms: Long) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); Thread.sleep(60); ShadowLooper.idleMainLooper() }
    private fun tap(a: ViewerActivity, t: String) { all(a.window.decorView).filterIsInstance<TextView>().first { it.text.toString() == t }.performClick(); later(50) }
    private fun text(a: ViewerActivity, t: String) = all(a.window.decorView).filterIsInstance<TextView>().any { it.isShown && it.text.contains(t) }
    private inline fun <reified T : View> view(a: ViewerActivity) = all(a.window.decorView).filterIsInstance<T>().first()
    private fun lamps(a: ViewerActivity) = view<LampsView>(a).lamps
    private fun shot(a: ViewerActivity, name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun open(): ActivityController<ViewerActivity> {
        val c = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf("Jolene", "Hey Joe")).putExtra(ViewerActivity.EXTRA_KEY, "k")).setup()
        val page = view<ImageView>(c.get()); val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        return c
    }

    @Test fun readsTheChannelsLikeTheProjectors() {
        val r = Lights.rig(app)
        fun of(id: String, t: Double = 0.0, master: Int = 100) = StageDemo.lamps(r, Lights.look(app, id)!!.frame(t, r, master))
        val blue = Color.rgb(0, 40, 255)
        assertEquals(listOf("l", "b", "r"), of("blue").map { it.device.id }) // de gauche à droite, comme sur le dessin du montage
        assertEquals(listOf(1, 6, 1), of("blue").map { it.colors.size })
        assertTrue(of("blue").all { l -> l.colors.all { it == blue } && !l.auto })
        assertEquals(128.0, Color.blue(of("blue", master = 50)[0].colors[0]).toDouble(), 1.0)
        assertEquals(Color.WHITE, of("white")[1].colors[0])
        assertTrue(of(Lights.OFF).all { l -> l.colors.all { it == Color.BLACK } })
        // chenillard : une seule LED allumée à la fois dans tout le montage
        for (i in 0..8) assertEquals(1, of("chase", i * 0.17).sumOf { l -> l.colors.count { it != Color.BLACK } })
        assertEquals(listOf(false, true, false), of(Lights.AUTO_ID).map { it.auto })
        // projecteur à intensité seule, et univers absent
        val w = Lights.buildRig(listOf(Lights.Device("w", "Blanc", layout = listOf("dim"))), 0)
        assertEquals(Color.rgb(200, 200, 200), StageDemo.lamps(w, mapOf(0 to ByteArray(512).also { it[0] = 200.toByte() }))[0].colors[0])
        assertEquals(Color.BLACK, StageDemo.lamps(w, emptyMap())[0].colors[0])
    }

    @Test fun playsWithoutSendingAnything() {
        val box = (1..50).firstNotNullOfOrNull { try { java.net.DatagramSocket(Lights.PORT, java.net.InetAddress.getByName("127.0.0.9")) } catch (e: java.net.BindException) { Thread.sleep(100); null } }!!
        box.use {
            it.soTimeout = 200
            fun got() = try { it.receive(java.net.DatagramPacket(ByteArray(600), 600)); true } catch (e: java.net.SocketTimeoutException) { false }
            val c = open(); val a = c.get()
            assertFalse("éteinte au départ", StageDemo.on); assertFalse(view<StageDemoBar>(a).isShown); assertNull(Lights.Output.currentId)
            tap(a, "👁 Démo lumières"); later(100)
            assertEquals("blue", Lights.Output.currentId); assertTrue(text(a, "Démo : Bleu")); assertEquals(Color.rgb(0, 40, 255), lamps(a)[0].colors[0])
            // page suivante à la pédale : le clignotement se voit, allumé puis éteint
            a.onKeyDown(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent(0, KeyEvent.KEYCODE_PAGE_DOWN)); a.onKeyUp(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent(1, KeyEvent.KEYCODE_PAGE_DOWN)); later(40)
            assertTrue(text(a, "Démo : Rouge qui clignote"))
            val seen = (1..30).map { later(35); lamps(a)[0].colors[0] }.toSet()
            assertEquals(setOf(Color.RED, Color.BLACK), seen)
            tap(a, "🌘 Fondu"); later(1000); assertEquals("off_2", Lights.Output.currentId); later(1500); assertEquals(Color.BLACK, lamps(a)[0].colors[0])
            tap(a, "💡 Rallumer"); assertEquals("red_blink", Lights.Output.currentId)
            // autre écran : tout s'arrête, puis reprend
            c.pause().stop(); assertNull(Lights.Output.currentId); assertFalse(Lights.active(app))
            c.restart().start().resume(); later(50); assertEquals("red_blink", Lights.Output.currentId)
            assertFalse("aucun paquet", got())
            tap(a, "✕"); assertNull(Lights.Output.currentId); assertFalse(view<StageDemoBar>(a).isShown); assertFalse(text(a, "⬛ Noir"))
            // envoi activé : les mêmes paquets qu'avant, démo ou pas, et la fermer n'éteint rien
            Lights.setEnabled(app, true); c.pause().resume(); later(50); assertTrue(got())
            tap(a, "👁 Démo lumières"); later(1100); assertTrue(got()); assertTrue(lamps(a).any { l -> l.colors.any { x -> x == Color.RED } } || Lights.Output.currentId == "red_blink")
            tap(a, "👁 Fermer la démo"); assertEquals("red_blink", Lights.Output.currentId)
            c.pause().stop().destroy()
        }
    }

    private fun looks(name: String) {
        Lights.saveScenarios(app, listOf(Lights.Scenario("t", "Refrain", linkedMapOf("l" to "red", "r" to "purple", "b" to "amber"))))
        Lights.saveFor(app, Store.song("Jolene")!!, null, Lights.Config("t"))
        for (dark in listOf(true, false)) for (behind in listOf(false, true)) {
            setReaderDark(app, dark); StageDemo.setBehind(app, behind); StageDemo.on = true
            val c = open(); val a = c.get(); later(200)
            val bar = view<StageDemoBar>(a); val page = view<ImageView>(a)
            assertEquals("la page commence sous la démo", bar.height, (page.parent as View).top)
            assertEquals(behind, view<WashView>(a).isShown); assertEquals(!behind, view<LampsView>(a).isShown)
            shot(a, "demo-$name-${if (dark) "sombre" else "clair"}-${if (behind) "derriere" else "haut"}")
            c.pause().stop().destroy()
        }
    }
    @Test fun phone() = looks("tel")
    @Test @Config(sdk = [34], qualifiers = "w800dp-h1280dp-port-hdpi") fun tablet() = looks("tablette")
    @Test @Config(sdk = [34], qualifiers = "w740dp-h360dp-land-xhdpi") fun phoneLying() = looks("couche")
}
