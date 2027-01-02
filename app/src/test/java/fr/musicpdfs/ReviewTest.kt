package fr.musicpdfs

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import java.time.LocalDate

/** Bugs trouvés en relisant toute l'application (v11.7). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], shadows = [BoxRenderer::class, BoxPage::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val prefs get() = app.getSharedPreferences("settings", 0)

    @Before fun seed() {
        prefs.edit().clear().commit(); TextIndex.ensureInit(app); Store.init(app)
        Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        Store.contacts.clear(); Store.contactEvents.clear(); Store.bands.clear(); Lights.Output.setTempo(0)
    }
    private fun song(id: String) = Song(id, id, "pdf").also { Store.file(it).writeBytes(ByteArray(10)); Store.saveSong(it) }
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun texts(v: View) = all(v).filterIsInstance<TextView>().joinToString("\n") { it.text }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 8000
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
    }

    // ---------- versions propres à une setlist ----------

    @Test fun ownVersionKeepsTheLightsOfTheSetlist() {
        val s = song("a"); val sl = Store.createSetlist("Set", listOf("a"))
        Lights.save(app, "a", Lights.Config("blue")); Lights.saveFor(app, s, sl.id, Lights.Config("red"))
        val c = Store.detach(sl, 0)!!
        assertEquals("red", Lights.configFor(app, c, sl.id).song)
        Lights.saveFor(app, c, sl.id, Lights.Config("green"))
        assertTrue(Store.reattach(sl, 0))
        assertEquals("red", Lights.configFor(app, s, sl.id).song); assertEquals("blue", Lights.configFor(app, s).song)
    }

    @Test fun ownVersionSurvivesItsOriginal() {
        val s = song("a"); val sl = Store.createSetlist("Set", listOf("a")); val c = Store.detach(sl, 0)!!
        Lights.save(app, "a", Lights.Config("blue").apply { pages[1] = "red" }); Lights.setBpm(app, "a", 96)
        SetLights.setStyle(app, "a", SetLights.STYLES[1]); Projection.save(app, "a", Projection.Config().apply { pageText[0] = "Bonsoir" })
        PageTempo.save(s, mapOf(1 to PageTempo.Mark(120, 10)))
        Store.deleteSong("a")
        assertEquals("red", Lights.configFor(app, c).pages[1]); assertEquals(96, Lights.bpm(app, c.id)); assertEquals("rock", SetLights.style(app, c.id)?.key)
        assertEquals("Bonsoir", Projection.configFor(app, c).pageText[0]); assertEquals(PageTempo.Mark(120, 10), PageTempo.of(c)[1])
        assertEquals(emptyList<String>(), prefs.all.keys.filter { it.endsWith("_a") }) // rien ne traîne
    }

    @Test fun editingTheOriginalLeavesTheOtherVersionAlone() {
        val s = song("a"); val sl = Store.createSetlist("Set", listOf("a")); val c = Store.detach(sl, 0)!!
        Lights.save(app, "a", Lights.Config("blue").apply { pages[1] = "red" })
        AmbiancePages.afterEdit(app, s, s, listOf(null to 0, s to 0, s to 1)) // une page ajoutée au début
        assertEquals("red", Lights.configFor(app, s).pages[2]); assertEquals(mapOf(1 to "red"), Lights.configFor(app, c).pages.toMap())
    }

    @Test fun ownVersionCanHaveNothing() {
        song("a"); val sl = Store.createSetlist("Set", listOf("a")); val c = Store.detach(sl, 0)!!
        Lights.save(app, "a", Lights.Config("blue")); Lights.setBpm(app, "a", 96); Projection.save(app, "a", Projection.Config().apply { pageText[0] = "Bonsoir" })
        assertEquals(96, Lights.bpm(app, c.id)); assertEquals("blue", Lights.configFor(app, c).song)
        Lights.save(app, c.id, Lights.Config()); Lights.setBpm(app, c.id, 0); Projection.save(app, c.id, Projection.Config())
        assertTrue(Lights.configFor(app, c).isEmpty()); assertEquals(0, Lights.bpm(app, c.id)); assertTrue(Projection.configFor(app, c).pageText.isEmpty())
        assertEquals("blue", Lights.config(app, "a").song)
    }

    // ---------- lumières ----------

    /** Avec une image toutes les 28 ms (25 prévues, un peu de retard), chaque flash doit être vu, et un peu de noir entre deux. */
    @Test fun noFlashIsLost() {
        fun check(name: String, s: Lights.Scene, hz: Double) {
            val n = (20 * hz).toInt(); val lit = BooleanArray(n + 2); val dark = BooleanArray(n + 2); var t = 0.0
            while (t < 20) { val on = Lights.ledState(s, t, 0, 0, 1, 100).level > 0f; (if (on) lit else dark)[(t * hz + 1e-6).toInt()] = true; t += 0.028 }
            assertEquals("$name : flashs perdus", 0, (1 until n - 1).count { !lit[it] }); assertTrue("$name : du noir", (1 until n - 1).count { dark[it] } > n * 0.9)
        }
        for (sp in 1..10) check("vitesse $sp", Lights.Scene("f", "Flash", 255, 255, 255, effect = Lights.FX_STROBE, speed = sp), 2 * Math.pow(8.0, (sp - 1) / 9.0))
    }

    @Test fun lapsFollowTheTempo() {
        fun lap(fx: String) = Lights.lapSeconds(Lights.Scene("x", "X", 255, 0, 0, effect = fx, speed = 5), 4)
        Lights.Output.setTempo(120)
        try { assertEquals(0.5, lap(Lights.FX_PULSE), 1e-6); assertEquals(2.0, lap(Lights.FX_CHASE), 1e-6) } finally { Lights.Output.setTempo(0) }
    }

    @Config(qualifiers = "w1280dp-h800dp-land-mdpi")
    @Test fun lightOfTheRightHandPageIsPlayed() {
        prefs.edit().putString("dmx_ip", "127.0.0.1").putBoolean("reader_two_pages", true).commit()
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1))); Lights.setEnabled(app, true)
        val s = Song("a", "a", "pdf"); PDDocument().use { d -> repeat(4) { d.addPage(PDPage(PDRectangle.A4)) }; d.save(Store.file(s)) }; Store.saveSong(s)
        Lights.save(app, "a", Lights.Config("blue").apply { pages[1] = "red"; pages[2] = "green" })
        val c = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf("a")).putExtra(ViewerActivity.EXTRA_TITLE, "a")).setup()
        try {
            until("page 1") { all(c.get().window.decorView).filterIsInstance<ImageView>().any { it.drawable != null } && Lights.Output.currentId == "blue" }
            c.get().run { onKeyDown(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent(0, KeyEvent.KEYCODE_PAGE_DOWN)); onKeyUp(KeyEvent.KEYCODE_PAGE_DOWN, KeyEvent(1, KeyEvent.KEYCODE_PAGE_DOWN)) }; ShadowLooper.idleMainLooper()
            assertEquals("red", Lights.Output.currentId)
        } finally { c.pause().stop().destroy(); Lights.setEnabled(app, false) }
    }

    // ---------- le reste ----------

    @Test fun lostDocumentDoesNotBlockTheBackup() {
        song("a"); val b = song("b"); Store.file(b).delete()
        val out = File(app.cacheDir, "s.zip")
        val r = Backup.export(app, Uri.fromFile(out)) { _, _ -> }
        assertEquals(emptyList<String>(), r.problems); assertEquals(listOf("b"), r.lost)
        assertEquals(1, Backup.unpack(app, Uri.fromFile(out)).missingDocs.size)
    }

    @Test fun sameThumbnailInTwoPlaces() {
        val s = Song("img", "img", "png")
        Store.file(s).outputStream().use { Bitmap.createBitmap(60, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s)
        val a = ImageView(app); val b = ImageView(app)
        Thumbs.load(app, s, Thumbs.FIRST, a); Thumbs.load(app, s, Thumbs.FIRST, b)
        until("les deux miniatures") { a.drawable != null && b.drawable != null }
    }

    @Test fun turningTheScreenKeepsOneContact() {
        val c = Robolectric.buildActivity(ContactEditActivity::class.java, Intent()).setup()
        fun name() = all(c.get().window.decorView).filterIsInstance<EditText>().first { it.hint?.startsWith("Nom du contact") == true }
        name().setText("Zoé")
        c.recreate(); ShadowLooper.idleMainLooper()
        assertEquals("Zoé", name().text.toString())
        c.pause(); assertEquals(1, Store.contacts.size)
    }

    @Test fun futureConcertsAreNotPlayedYet() {
        song("Jolene"); val sl = Store.createSetlist("Set", listOf("Jolene"))
        Store.saveEvent(ContactEvent("e", "", LocalDate.now().plusDays(10).toString(), "Le Pub", "", setlistId = sl.id))
        fun page() = Robolectric.buildActivity(StatsActivity::class.java).setup().get().window.decorView.let { texts(it) }
        page().let { assertFalse(it, it.contains("Jolene")); assertTrue(it, it.contains("prochain :")); assertFalse(it, it.contains("dernier :")) }
        Store.saveEvent(ContactEvent("f", "", LocalDate.now().minusDays(10).toString(), "Le Pub", "", setlistId = sl.id))
        page().let { assertTrue(it, it.contains("Jolene")); assertTrue(it, it.contains("dernier :")) }
    }
}
