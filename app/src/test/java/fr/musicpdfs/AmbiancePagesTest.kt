package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertArrayEquals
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

/** Pages d'ambiance : création, place dans une setlist ou au milieu des paroles, lumière qui suit ses pages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AmbiancePagesTest {
    private val app get() = RuntimeEnvironment.getApplication()

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
    }
    private fun song(id: String, origin: String? = null) = Song(id, id, "pdf").also { it.origin = origin; if (origin != null) it.owner = "x"; Store.file(it).writeBytes(ByteArray(10)); Store.saveSong(it) }
    private fun ambiance(id: String, light: String) = song(id).also { AmbiancePages.mark(it, setOf(0)); Lights.save(app, it.id, Lights.Config(light)) }

    // ---------- calcul ----------

    @Test fun settingsFollowTheirPages() {
        val old = mapOf(0 to "a", 2 to "c")
        assertEquals(mapOf(0 to "a", 3 to "c"), AmbiancePages.remap(old, listOf(0, null, 1, 2), true))
        assertEquals(mapOf(0 to "a", 1 to "c"), AmbiancePages.remap(old, listOf(0, 1, 3).map { if (it == 1) 2 else it }, true))
        // page 3 supprimée : « à partir d'ici » passe à la page d'après, sauf si c'était une page d'ambiance
        assertEquals(mapOf(0 to "a", 2 to "c"), AmbiancePages.remap(old, listOf(0, 1, 3), true))
        assertEquals(mapOf(0 to "a"), AmbiancePages.remap(old, listOf(0, 1, 3), true, setOf(2)))
        assertEquals(mapOf(0 to "a"), AmbiancePages.remap(old, listOf(0, 1, 3), false))
    }

    @Test fun ambiancePagesAreShownAlone() {
        fun s(first: List<Int>, alone: List<Int>, n: Int) = AmbiancePages.spreadStarts((0 until n).map { it in first }, (0 until n).map { it in alone })
        assertArrayEquals(intArrayOf(0, 0, 2, 2, 4, 5, 5), s(listOf(0, 5), emptyList(), 7)) // comme avant
        assertArrayEquals(intArrayOf(0, 1, 2, 2), s(listOf(0), listOf(1), 4))
    }

    @Test fun insertedPageBringsItsLight() {
        val lyrics = song("paroles"); val red = ambiance("rouge", "red")
        Lights.save(app, "paroles", Lights.Config("blue").apply { pages[1] = "green" })
        Projection.save(app, "paroles", Projection.Config().apply { pageText[1] = "couplet" })
        val sl = Store.createSetlist("Set", listOf("paroles"))
        Lights.saveFor(app, lyrics, sl.id, Lights.Config("amber"))
        AmbiancePages.afterEdit(app, lyrics, lyrics, listOf(lyrics to 0, red to 0, lyrics to 1, lyrics to 2))
        val c = Lights.configFor(app, lyrics)
        assertEquals(listOf("blue", "red", "green", "green"), (0..3).map { Lights.sceneIdFor(app, c, it) })
        assertEquals(listOf("amber", "red", "red"), (0..2).map { Lights.sceneIdFor(app, Lights.configFor(app, lyrics, sl.id), it) })
        assertEquals(mapOf(2 to "couplet"), Projection.configFor(app, lyrics).pageText)
        assertEquals(setOf(1), AmbiancePages.of(lyrics)); assertFalse(AmbiancePages.isAmbiance(lyrics))
        // retirée : tout redevient comme avant
        AmbiancePages.afterEdit(app, lyrics, lyrics, listOf(lyrics to 0, lyrics to 2, lyrics to 3))
        assertEquals(mapOf(1 to "green"), Lights.configFor(app, lyrics).pages.toMap()); assertTrue(AmbiancePages.of(lyrics).isEmpty())
    }

    @Test fun setlistVersionDoesNotTouchTheOriginal() {
        val o = song("o"); val red = ambiance("rouge", "red"); val v = song("v", "o")
        AmbiancePages.afterEdit(app, o, o, listOf(o to 0, red to 0))
        assertEquals(setOf(1), AmbiancePages.of(v))
        AmbiancePages.afterEdit(app, v, v, listOf(v to 0))
        assertTrue(AmbiancePages.of(v).isEmpty()); assertEquals(Lights.KEEP, Lights.sceneIdFor(app, Lights.configFor(app, v), 1))
        assertEquals(setOf(1), AmbiancePages.of(o)); assertEquals("red", Lights.sceneIdFor(app, Lights.configFor(app, o), 1))
    }

    @Test fun onlyColouredOrDarkPaperIsKept() {
        fun page(c: Int, draw: (Canvas) -> Unit = {}) = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(c); draw(Canvas(it)) }
        val ink = Paint().apply { color = Color.BLACK }
        assertFalse(AmbiancePages.ownPaper(page(Color.WHITE))); assertFalse(AmbiancePages.ownPaper(page(0xFFF5EBD0.toInt())))
        assertTrue(AmbiancePages.ownPaper(page(Color.RED) { it.drawRect(100f, 100f, 200f, 200f, ink) })); assertTrue(AmbiancePages.ownPaper(page(Color.BLACK)))
        // feuille blanche scannée avec un bord noir
        assertFalse(AmbiancePages.ownPaper(page(Color.BLACK) { it.drawRect(12f, 12f, 288f, 408f, Paint().apply { color = Color.WHITE }) }))
    }

    @Test fun backupsCarryThem() = assertTrue(SettingsMerge.isSongKey("dmx_amb_x"))

    // ---------- écrans ----------

    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun tap(root: View, t: String) {
        val v = all(root).filterIsInstance<TextView>().first { it.text.toString().contains(t) }
        generateSequence(v as View?) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick(); ShadowLooper.idleMainLooper()
    }
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun shot(a: Activity, name: String) = shotOf(a.window.decorView, name)
    private fun shotOf(v: View, name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun fakePdf() { PageDesignerActivity.writePdf = { f, draw -> draw(Canvas(Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888))); f.writeBytes(ByteArray(10)) } }

    /** Paroles et pages d'ambiance sont ici des images : il n'y a pas de moteur PDF sur l'ordinateur. */
    private fun image(id: String, c: Int) = Song(id, id, "png").also { s ->
        val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(c) }
        Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s)
    }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 8000
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
    }

    @Test fun readingASetlistChangesTheLight() {
        app.getSharedPreferences("settings", 0).edit().putString("dmx_ip", "127.0.0.1").putBoolean("reader_dark", true).commit()
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1)))
        Lights.setEnabled(app, true)
        image("a", Color.WHITE); image("rouge", Color.RED).also { AmbiancePages.mark(it, setOf(0)); Lights.save(app, it.id, Lights.Config("red")) }; image("b", Color.WHITE)
        Lights.save(app, "a", Lights.Config("blue"))
        val sl = Store.createSetlist("Set", listOf("rouge", "a", "rouge", "b"))
        val c = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, sl.songIds.toTypedArray()).putExtra(ViewerActivity.EXTRA_SETLIST, sl.id)
            .putExtra(ViewerActivity.EXTRA_TITLE, "Set").putExtra(ViewerActivity.EXTRA_KEY, "k")).setup()
        val a = c.get()
        val page = all(a.window.decorView).filterIsInstance<android.widget.ImageView>().first()
        fun turn() { a.onKeyDown(android.view.KeyEvent.KEYCODE_PAGE_DOWN, android.view.KeyEvent(0, android.view.KeyEvent.KEYCODE_PAGE_DOWN)); a.onKeyUp(android.view.KeyEvent.KEYCODE_PAGE_DOWN, android.view.KeyEvent(1, android.view.KeyEvent.KEYCODE_PAGE_DOWN)); ShadowLooper.idleMainLooper() }
        until("page 1") { page.drawable != null }
        assertEquals("red", Lights.Output.currentId); until("couleur gardée") { page.colorFilter == null }
        shot(a, "lecteur-ambiance")
        turn(); assertEquals("blue", Lights.Output.currentId); until("paroles en sombre") { page.colorFilter != null }
        turn(); assertEquals("red", Lights.Output.currentId); until("couleur gardée") { page.colorFilter == null }
        assertEquals(2, Stage.resume(app, "k")!!.index)
        turn(); assertEquals("red", Lights.Output.currentId) // le titre suivant n'a rien choisi : elle reste
        c.pause().stop().destroy(); Lights.setEnabled(app, false)
    }

    @Test fun sameAmbianceTwiceInASetlist() {
        fakePdf(); val red = ambiance("Ambiance rouge", "red"); ambiance("Ambiance bleue", "blue"); song("Jolene"); song("Hey Joe")
        val sl = Store.createSetlist("Set", listOf("Jolene", "Hey Joe"))
        val a = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get()
        fun insert(pos: Int, where: String) {
            val lists = all(a.window.decorView).filterIsInstance<android.widget.ListView>()
            lists.first { it.visibility == View.VISIBLE }.let { it.onItemLongClickListener!!.onItemLongClick(it, null, pos, 0) }
            val l = dialog().listView; val i = (0 until l.count).first { l.getItemAtPosition(it).toString().contains(where) }
            l.performItemClick(null, i, 0); ShadowLooper.idleMainLooper()
            tap(dialog().window!!.decorView, "Ambiance rouge")
        }
        insert(0, "avant ce titre"); insert(2, "avant ce titre")
        assertEquals(listOf(red.id, "Jolene", red.id, "Hey Joe"), sl.songIds.toList())
        assertEquals("2 titres", titlesLabel(sl.songIds)); assertEquals("2 PDF, 2 ambiances", kindsSummary(sl.songIds))
        Store.reload(); assertEquals(4, Store.setlist(sl.id)!!.songIds.size)
        shot(a, "setlist")
        // sans page d'ambiance dans la bibliothèque : on passe directement à la création
        AmbiancePages.all().forEach { Store.deleteSong(it.id) }
        var asked = false; AmbiancePages.choose(a, { asked = true }) {}; assertTrue(asked)
    }

    @Test fun library() {
        ambiance("Ambiance rouge", "red"); ambiance("Ambiance flash blanc", "flash"); ambiance("Ambiance bleu", "blue"); song("Jolene")
        val a = Robolectric.buildActivity(LibraryActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper(); shot(a, "bibliotheque")
        assertEquals(3, Store.songs.count { KindFilter.LIGHT.accepts(it) }); assertEquals(1, Store.songs.count { KindFilter.PDF.accepts(it) })
        tap(a.window.decorView, "Créer une page"); dialog().listView.performItemClick(null, 0, 0)
        val i = org.robolectric.Shadows.shadowOf(a).nextStartedActivity
        assertTrue(i.getBooleanExtra(PageDesignerActivity.EXTRA_LIGHT, false))
    }

    @Test fun onePageForEveryLight() {
        fakePdf(); ambiance("Ma page rouge", "red")
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 4), Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 4, x = 0.8f)))
        val a = Robolectric.buildActivity(LibraryActivity::class.java).setup().get()
        tap(a.window.decorView, "Créer une page"); dialog().listView.performItemClick(null, 1, 1); ShadowLooper.idleMainLooper()
        shotOf(dialog().window!!.decorView, "toutes-dialogue")
        val kinds = AmbiancePages.kinds(app); val want = kinds.flatMap { it.lights }.map { it.first }
        assertTrue(kinds.all { it.lights.size > 2 })
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        until("pages créées") { AmbiancePages.all().size >= want.size }
        // une seule page par lumière, celle qui existait comprise
        assertEquals(want.sorted(), AmbiancePages.all().map { Lights.configFor(app, it).song!! }.sorted())
        assertTrue(Store.songs.any { it.title == "Ma page rouge" }); assertTrue(Store.songs.none { it.title == "Ambiance rouge" })
        assertEquals(listOf("Ambiances", "Scénarios", "Enchaînements"), Store.tags.filter { t -> Store.songs.any { t.id in Store.tagIdsOf(it.id) } }.map { it.label })
        ShadowLooper.idleMainLooper(); shot(a, "toutes-bibliotheque")
        assertTrue(kinds.all { AmbiancePages.missing(app, it).isEmpty() })
        // une nouvelle lumière : elle seule manque
        Lights.saveScenes(app, Lights.scenes(app) + Lights.Scene("neuve", "Neuve", 1, 2, 3))
        assertEquals(listOf("neuve"), AmbiancePages.missing(app, AmbiancePages.kinds(app)[0]).map { it.first })
        Store.tags.toList().forEach { Store.deleteTag(it.id) }
    }

    @Test fun generatedPageLooks() {
        var shown: Bitmap? = null
        PageDesignerActivity.writePdf = { f, draw -> shown = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }; f.writeBytes(ByteArray(10)) }
        val k = AmbiancePages.Kind("Scénarios", "Scénario", "", emptyList())
        AmbiancePages.write(app, k, "blue", "Un nom de lumière vraiment très long pour voir")
        assertEquals(AmbiancePages.colorOf(app, "blue"), shown!!.getPixel(5, 5)); assertTrue(AmbiancePages.ownPaper(shown!!))
        System.getenv("SHOTS")?.let { d -> File(d, "toutes-page.png").outputStream().use { shown!!.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    @Test fun createFromTheDesigner() {
        fakePdf()
        val a = Robolectric.buildActivity(PageDesignerActivity::class.java, Intent().putExtra(PageDesignerActivity.EXTRA_LIGHT, true)).setup().get()
        tap(dialog().window!!.decorView, "Rouge")
        shot(a, "ambiance-creer")
        tap(a.window.decorView, "Créer la page")
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); ShadowLooper.idleMainLooper()
        val s = Store.songs.single()
        assertEquals("Ambiance rouge", s.title)
        assertEquals("red", Lights.configFor(app, s).song); assertEquals(setOf(0), AmbiancePages.of(s))
        assertTrue(a.isFinishing)
    }

    @Test fun textPageOnColour() {
        fakePdf()
        val a = Robolectric.buildActivity(PageDesignerActivity::class.java).setup().get()
        all(a.window.decorView).first { it.contentDescription == "Bleu" }.performClick()
        all(a.window.decorView).filterIsInstance<android.widget.EditText>().first().setText("RAPPEL")
        ShadowLooper.idleMainLooper(); shot(a, "page-couleur")
        tap(a.window.decorView, "Créer le PDF")
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); ShadowLooper.idleMainLooper()
        assertEquals("RAPPEL", Store.songs.single().title); assertTrue(AmbiancePages.of(Store.songs.single()).isEmpty())
    }
}
