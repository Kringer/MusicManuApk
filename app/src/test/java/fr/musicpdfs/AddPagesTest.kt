package fr.musicpdfs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.GridView
import android.widget.ListView
import android.widget.TextView
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** Pas de moteur PDF sur l'ordinateur : seul le nombre de pages est lu, par PdfBox. */
@Implements(PdfRenderer::class)
class PageCounter {
    private var n = 0
    @Implementation fun __constructor__(fd: ParcelFileDescriptor) { n = PDDocument.load(ParcelFileDescriptor.AutoCloseInputStream(fd)).use { it.numberOfPages } }
    @Implementation fun getPageCount() = n
    @Implementation fun close() {}
    @Implementation fun finalize() {}
}

/** « Modifier le PDF » › « Ajouter des pages » : choix dans la bibliothèque rangée, page de texte propre au document. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi", shadows = [PageCounter::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AddPagesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val realWriter = PageDesignerActivity.writePdf

    /** Un PDF dont chaque page se reconnaît à sa largeur. */
    private fun pdf(f: File, vararg widths: Int) = PDDocument().use { d -> widths.forEach { d.addPage(PDPage(PDRectangle(it.toFloat(), 842f))) }; d.save(f) }
    private fun widths(f: File) = PDDocument.load(f).use { d -> (0 until d.numberOfPages).map { d.getPage(it).mediaBox.width.toInt() } }
    private fun song(t: String, vararg w: Int) = Song(t, t, "pdf").also { pdf(Store.file(it), *w); Store.saveSong(it) }
    private fun light(t: String, id: String) = song(t, 595).also { AmbiancePages.mark(it, setOf(0)); Lights.save(app, it.id, Lights.Config(id)) }

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit(); TextIndex.ensureInit(app)
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }; Store.tags.map { it.id }.forEach { Store.deleteTag(it) }
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 4), Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 4, x = 0.8f)))
        LightsPack.installOnce(app)
        song("Jolene", 101, 102, 103); song("Hey Joe", 201, 202); song("Folsom Prison Blues", 301)
        Song("Affiche", "Affiche", "png").also { s -> Store.file(s).outputStream().use { Bitmap.createBitmap(30, 42, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s) }
        light("Ambiance rouge", "red"); light("Ambiance bleue", "blue")
        light("Scénario test", Lights.scenarios(app).first().id); light("Enchaînement test", Lights.sequences(app).first().id)
        PageDesignerActivity.writePdf = { f, draw -> page = Bitmap.createBitmap(595, 842, Bitmap.Config.ARGB_8888).also { draw(Canvas(it)) }; pdf(f, 595) }
    }
    @After fun restore() { PageDesignerActivity.writePdf = realWriter }
    private var page: Bitmap? = null

    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun tap(root: View, t: String) {
        val v = all(root).filterIsInstance<TextView>().first { it.text.toString().contains(t) }
        generateSequence(v as View?) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick(); ShadowLooper.idleMainLooper()
    }
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun pick(t: String) { val l = dialog().listView; l.performItemClick(null, (0 until l.count).first { l.getItemAtPosition(it).toString().contains(t) }, 0); ShadowLooper.idleMainLooper() }
    private fun shot(v: View, name: String) {
        ShadowLooper.idleMainLooper()
        val dir = System.getenv("SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 8000
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
    }

    private fun editor(id: String, pages: Int): PageEditorActivity {
        val a = Robolectric.buildActivity(PageEditorActivity::class.java, Intent().putExtra(PageEditorActivity.EXTRA_ID, id)).setup().get()
        until("pages lues") { count(a) == pages }
        return a
    }
    private fun count(a: PageEditorActivity) = all(a.window.decorView).filterIsInstance<GridView>().single().adapter.count
    private fun add(a: PageEditorActivity, what: String) { tap(a.window.decorView, "Ajouter des pages"); pick(what) }
    private fun save(a: PageEditorActivity) { tap(a.window.decorView, "Enregistrer"); until("enregistré") { a.isFinishing } }

    private fun picker() = all(dialog().window!!.decorView).filterIsInstance<ListView>().first { it.isShown }
    private fun rows(): List<String> { ShadowLooper.idleMainLooper(); val l = picker(); return (0 until l.adapter.count).map { i -> all(l.adapter.getView(i, null, l)).filterIsInstance<TextView>().map { it.text.toString() }.first { it.length > 1 } } }
    private fun row(t: String) { val i = rows().indexOfFirst { it.contains(t) }; assertTrue(t, i >= 0); picker().performItemClick(null, i, 0); ShadowLooper.idleMainLooper() }

    private fun library(name: String) {
        val rock = Tag("t1", "🎸", "Rock"); Store.saveTag(rock); Store.setTags("Hey Joe", listOf("t1"))
        val a = editor("Jolene", 3)
        tap(a.window.decorView, "Ajouter des pages"); shot(dialog().window!!.decorView, "$name-menu"); pick("Depuis la bibliothèque")
        assertEquals(listOf("▸  📄  PDF  (3)", "▸  📷  Images  (1)", "▸  💡  Pages d'ambiance  (2)", "▸  🎛  Pages de scénario  (1)", "▸  🔁  Pages d'enchaînement  (1)"), rows())
        shot(dialog().window!!.decorView, "$name-replie")
        row("PDF"); assertEquals(8, rows().size); row("Images"); shot(dialog().window!!.decorView, "$name-deplie")
        row("PDF"); assertEquals(6, rows().size); row("PDF")
        // la croix ferme ; les groupes ouverts le restent la fois suivante
        all(dialog().window!!.decorView).first { it.contentDescription == "Fermer" }.performClick(); assertFalse(dialog().isShowing); assertEquals(3, count(a))
        add(a, "Depuis la bibliothèque"); assertEquals(9, rows().size)
        // recherche : tout est ouvert
        val q = all(dialog().window!!.decorView).filterIsInstance<EditText>().first()
        q.setText("bleue"); assertEquals(2, rows().size); q.setText("zzz"); assertEquals(0, rows().size); q.setText("")
        tap(dialog().window!!.decorView, "Par tag"); assertEquals(2, rows().size); assertTrue(rows()[0].contains("Rock  (1)")); assertTrue(rows()[1].contains("Sans tag  (7)"))
        row("Rock"); shot(dialog().window!!.decorView, "$name-tags"); row("Hey Joe")
        until("ajouté") { count(a) == 5 }
        save(a); assertEquals(listOf(101, 102, 103, 201, 202), widths(Store.file(Store.song("Jolene")!!)))
    }
    @Test fun libraryPhone() = library("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun libraryTablet() = library("tablette")

    /** Page créée depuis l'éditeur, puis posée à [where]. */
    private fun textPage(a: PageEditorActivity, text: String, where: String) {
        add(a, "Créer une page de texte")
        val sent = Shadows.shadowOf(a).nextStartedActivityForResult
        val d = Robolectric.buildActivity(PageDesignerActivity::class.java, sent.intent).setup().get()
        all(d.window.decorView).filterIsInstance<EditText>().first().setText(text); shot(d.window.decorView, "page-creer")
        if (text == "SOLO") Shadows.shadowOf(d).clickMenuItem(1) else tap(d.window.decorView, "Ajouter au PDF")
        assertTrue(d.isFinishing)
        val r = Shadows.shadowOf(d)
        Shadows.shadowOf(a).receiveResult(sent.intent, r.resultCode, r.resultIntent); ShadowLooper.idleMainLooper()
        shot(dialog().window!!.decorView, "page-ou"); pick(where)
    }

    @Test fun textPageStaysInThisDocument() {
        val before = Store.songs.map { it.id }.toSet()
        val a = editor("Jolene", 3)
        textPage(a, "Fin du titre", "À la fin"); textPage(a, "SOLO", "Entre les pages 1 et 2")
        assertEquals(5, count(a)); shot(a.window.decorView, "page-editeur")
        assertTrue((0 until 595).any { x -> (0 until 842).any { y -> page!!.getPixel(x, y) == Color.BLACK } })
        save(a)
        assertEquals(listOf(101, 595, 102, 103, 595), widths(Store.file(Store.song("Jolene")!!)))
        assertEquals("rien de neuf dans la bibliothèque", before, Store.songs.map { it.id }.toSet())
        assertTrue(AmbiancePages.of(Store.song("Jolene")!!).isEmpty())
    }
}
