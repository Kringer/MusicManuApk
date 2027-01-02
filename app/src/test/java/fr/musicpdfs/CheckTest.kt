package fr.musicpdfs

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import fr.musicpdfs.PreCheck.State
import fr.musicpdfs.screen.TvServer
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
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit

/** Contrôle avant concert : ce qui doit être vert, rouge, ou ne pas compter. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CheckTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var sl: Setlist

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        Store.contactEvents.map { it.id }.forEach { Store.deleteEvent(it) }
        listOf("Jolene", "Hey Joe").forEachIndexed { i, t -> Song("s$i", t, "png").also { s ->
            Store.file(s).outputStream().use { Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s) } }
        sl = Store.createSetlist("Fête de la musique", listOf("s0", "s1", "s0"))
    }
    private fun files() = PreCheck.files(app, sl.songIds, sl.songIds.distinct().mapNotNull { Store.song(it) }, sl.id, true)

    @Test fun filesOfTheSet() {
        files().let { assertEquals(it.text, State.OK, it.state); assertTrue(it.text, "3 titres, 3 pages" in it.text) }
        Store.file(Store.song("s1")!!).writeBytes(ByteArray(50))
        files().let { assertEquals(State.BAD, it.state); assertEquals("« Hey Joe » : le fichier ne s'ouvre pas.", it.text) }
        Store.file(Store.song("s1")!!).delete()
        assertEquals("« Hey Joe » : le fichier a disparu.", files().text)
        sl.songIds[1] = "parti"
        assertEquals("Titre 2 : document supprimé.", files().text)
        sl.songIds.clear(); assertEquals(State.BAD, files().state)
    }

    @Test fun brokenPdf() {
        val s = Song("p", "Abîmé", "pdf"); Store.file(s).writeBytes(ByteArray(500)); Store.saveSong(s); sl.songIds.add("p")
        assertEquals("« Abîmé » : le fichier ne s'ouvre pas.", files().text)
    }

    @Test fun deletedLightAndPicture() {
        Lights.setEnabled(app, true)
        Lights.save(app, "s0", Lights.Config("blue")); assertEquals(State.OK, files().state)
        Lights.save(app, "s0", Lights.Config("disparue")); assertEquals("« Jolene » : une de ses lumières a été supprimée.", files().text)
        Lights.setEnabled(app, false); assertEquals(State.OK, files().state)
        Projection.save(app, "s1", Projection.Config("file:absente.jpg")); assertEquals("« Hey Joe » : une image pour le public a été supprimée.", files().text)
    }

    @Test fun lightsNotSent() {
        val songs = listOf(Store.song("s0")!!)
        assertEquals(State.UNUSED, PreCheck.lights(app, songs, sl.id).state)
        Lights.save(app, "s0", Lights.Config("blue"))
        PreCheck.lights(app, songs, sl.id).let { assertEquals(State.BAD, it.state); assertTrue(it.text, "1 titre de la setlist a des" in it.text) }
        Lights.setEnabled(app, true)
        Lights.saveDevices(app, listOf(Lights.Device("a", "A", auto = false, address = 1), Lights.Device("b", "B", auto = false, address = 3)))
        assertTrue("mêmes adresses" in PreCheck.lights(app, songs, sl.id).text)
    }

    @Test fun batteryLimits() {
        assertEquals(State.OK, PreCheck.battery(50, false, false).state); assertEquals(State.BAD, PreCheck.battery(49, false, false).state)
        assertEquals(State.BAD, PreCheck.battery(90, false, true).state)
        assertEquals(State.OK, PreCheck.battery(20, true, true).state); assertEquals(State.BAD, PreCheck.battery(19, true, false).state)
    }

    @Test fun pedalStates() {
        assertEquals(State.BAD, PreCheck.pedal(emptyList(), false, false).state)
        assertEquals(State.OK, PreCheck.pedal(emptyList(), true, false).state)
        assertEquals(State.OK, PreCheck.pedal(listOf("PageFlip" to null), false, false).state)
        assertEquals(State.BAD, PreCheck.pedal(listOf("PageFlip" to 10), true, true).state)
        fun hold(next: Boolean, held: Boolean?) = PreCheck.pedal(listOf("PageFlip" to null), next, false, held)
        assertFalse(hold(false, false).text.contains("flash")); assertFalse(hold(true, null).text.contains("flash"))
        assertTrue(hold(true, false).text.contains("restez appuyé 1 seconde")); assertTrue(hold(true, true).text.contains("le flash marchera")); assertEquals(State.OK, hold(true, false).state)
    }

    /** L'écran pour de vrai, par le réseau de l'ordinateur. */
    @Test fun screenAnswersOrNot() {
        val server = TvServer("Salon", 0, state = { "home" }, onScreen = {}, onTurn = { "" }) { _, _ -> }.also { it.start() }
        val host = "127.0.0.1:${server.localPort}"
        val client = TvClient({ h, p, t -> Socket().apply { connect(InetSocketAddress(h, p), t) } }, { DatagramSocket() }, { host })
        PreCheck.screen(client, host) {}.let { assertEquals(it.text, State.OK, it.state); assertTrue(it.text, "« Salon » répond bien" in it.text) }
        val port = server.localPort
        server.stop()
        // sur une machine chargée, le port accepte encore un court instant après la fermeture
        val end = System.nanoTime() + 5_000_000_000
        while (System.nanoTime() < end && try { Socket().use { it.connect(InetSocketAddress("127.0.0.1", port), 500) }; true } catch (e: java.net.ConnectException) { false }) Thread.sleep(20)
        PreCheck.screen(client, host) {}.let { assertEquals(State.BAD, it.state); assertTrue(it.text, "n'y est pas ouvert" in it.text) }
    }

    @Test fun lightBoxAnswersOrNot() {
        val node = listOf(Lights.Node("192.168.4.7", "ESP32")); val me = "192.168.4.2"
        fun box(ip: String, mine: String = me, found: List<Lights.Node> = emptyList(), vararg there: String) = PreCheck.box(ip, mine, found) { it in there }
        assertEquals(State.OK, box("192.168.4.7", found = node).state)
        assertEquals(State.OK, box("192.168.4.1", there = arrayOf("192.168.4.1")).state)
        box("192.168.4.1").let { assertEquals(State.BAD, it.state); assertTrue(it.text, "Pas de réponse de 192.168.4.1" in it.text && "autre Wi-Fi" !in it.text) }
        assertTrue("autre Wi-Fi" in box("192.168.4.1", "192.168.1.20").text)
        box("192.168.4.1", found = node).let { assertEquals(State.BAD, it.state); assertEquals("Utiliser 192.168.4.7", it.fix!!.label) }
        assertEquals(State.OK, box("255.255.255.255", found = node).state)
        assertEquals("Utiliser 192.168.4.1", box("255.255.255.255", there = arrayOf("192.168.4.1")).fix!!.label)
        assertEquals(State.BAD, box("255.255.255.255").state)
    }

    @Test fun lightTestEndsInTheDark() {
        org.junit.Assume.assumeTrue(Tv.localAddresses().isNotEmpty())
        Lights.setEnabled(app, true)
        // refaire le contrôle, puis allumer et quitter : les lumières s'éteignent
        Lights.saveBox(app, "127.0.0.1", 0)
        val c = Robolectric.buildActivity(CheckActivity::class.java).setup(); val a = c.get()
        settle(a); a.run(); settle(a); shot(a, "tel-boitier")
        all(a.window.decorView).filterIsInstance<android.widget.Button>().first { "Allumer" in it.text }.performClick()
        assertEquals("controle", Lights.Output.currentId)
        c.pause(); assertEquals(Lights.OFF, Lights.Output.currentId)
        ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS); assertEquals(null, Lights.Output.currentId)
        c.stop().destroy()
    }

    // ---------- l'écran de l'application ----------

    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun texts(a: Activity) = all(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
    private fun settle(a: Activity) {
        val end = System.nanoTime() + 15_000_000_000
        do { Thread.sleep(50); ShadowLooper.idleMainLooper(50, TimeUnit.MILLISECONDS) } while (texts(a).any { it.startsWith("Vérification") } && System.nanoTime() < end)
    }
    private fun shot(a: Activity, name: String) { val v = a.window.decorView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b))
            File("build/captures").apply { mkdirs() }.resolve("controle-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }

    private fun page(name: String) {
        app.sendStickyBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra("level", 82).putExtra("scale", 100).putExtra("plugged", 0))
        val c = Robolectric.buildActivity(CheckActivity::class.java, Intent(app, CheckActivity::class.java).putExtra(CheckActivity.EXTRA_ID, sl.id)).setup(); val a = c.get()
        settle(a); shot(a, "$name-rouge")
        assertTrue(texts(a).toString(), "❌ 1 point à voir" in texts(a)) // pas de pédale
        Lights.setEnabled(app, true) // le flash à la pédale ne se vérifie que si les lumières servent
        for (k in listOf(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent.KEYCODE_PAGE_UP)) assertTrue(a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)))
        settle(a); shot(a, "$name-pedale"); assertTrue(texts(a).any { "restez appuyé 1 seconde" in it })
        assertTrue(a.dispatchKeyEvent(KeyEvent(0, 150, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_PAGE_DOWN, 0))); assertFalse(texts(a).any { "le flash marchera" in it })
        assertTrue(a.dispatchKeyEvent(KeyEvent(0, 900, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_PAGE_DOWN, 0))); assertTrue(texts(a).any { "le flash marchera" in it })
        settle(a); shot(a, "$name-vert")
        Lights.setEnabled(app, false)
        assertTrue(texts(a).toString(), "✅ Tout est prêt" in texts(a))
        Store.file(Store.song("s1")!!).delete(); Lights.save(app, "s0", Lights.Config("blue")); a.run()
        settle(a); shot(a, "$name-problemes")
        assertTrue(texts(a).toString(), "❌ 3 points à voir" in texts(a))
        c.pause().stop().destroy()
    }
    @Test fun phone() = page("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun tablet() = page("tablette")
}
