package fr.musicpdfs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.GridView
import android.widget.TextView
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.rendering.PDFRenderer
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
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File

/**
 * Page dessinée par PdfBox. Sur Android il ignore les caches (« W n ») du PDF, contrairement au vrai moteur (PDFium) :
 * celui des pages coupées est donc posé ici.
 */
private fun boxImage(d: PDDocument, i: Int, scale: Float): Bitmap {
    val p = d.getPage(i); val b = PDFRenderer(d).renderImage(i, scale)
    val clip = (p.cosObject.getDictionaryObject("MusicManuClip") as? COSArray)?.let { PDRectangle(it) } ?: return b
    check(p.contents.readBytes().toString(Charsets.ISO_8859_1).contains(" re W n"))
    val out = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888); val box = p.cropBox
    Canvas(out).apply {
        drawColor(b.getPixel(2, 2)); scale(scale, scale); translate(-box.lowerLeftX, box.upperRightY)
        if (p.rotation == 0) clipRect(clip.lowerLeftX, -clip.upperRightY, clip.upperRightX, -clip.lowerLeftY)
        translate(box.lowerLeftX, -box.upperRightY); scale(1 / scale, 1 / scale); drawBitmap(b, 0f, 0f, null)
    }
    return out
}

/** Pas de moteur PDF d'Android sur l'ordinateur : PdfBox dessine les pages à sa place. */
@Implements(PdfRenderer::class)
class BoxRenderer {
    private lateinit var doc: PDDocument
    @Implementation fun __constructor__(fd: ParcelFileDescriptor) { doc = PDDocument.load(ParcelFileDescriptor.AutoCloseInputStream(fd)) }
    @Implementation fun getPageCount() = doc.numberOfPages
    @Implementation fun openPage(i: Int): PdfRenderer.Page = Shadow.newInstanceOf(PdfRenderer.Page::class.java).also { (Shadow.extract(it) as BoxPage).open(doc, i) }
    @Implementation fun close() = doc.close()
    @Implementation fun finalize() {}
}

@Implements(PdfRenderer.Page::class)
class BoxPage {
    private lateinit var doc: PDDocument
    private var index = 0
    private val turned get() = doc.getPage(index).rotation % 180 != 0
    fun open(d: PDDocument, i: Int) { doc = d; index = i }
    @Implementation fun getWidth() = doc.getPage(index).cropBox.let { if (turned) it.height else it.width }.toInt()
    @Implementation fun getHeight() = doc.getPage(index).cropBox.let { if (turned) it.width else it.height }.toInt()
    @Implementation fun render(b: Bitmap, clip: Rect?, m: Matrix?, mode: Int) {
        val page = boxImage(doc, index, 2f)
        Canvas(b).apply {
            clip?.let { clipRect(it) }
            if (m == null) scale(b.width / page.width.toFloat(), b.height / page.height.toFloat()) else { concat(m); scale(this@BoxPage.getWidth() / page.width.toFloat(), this@BoxPage.getHeight() / page.height.toFloat()) }
            drawBitmap(page, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
    @Implementation fun close() {}
    @Implementation fun finalize() {}
}

/** « Modifier le PDF » › ✂ : une page devient deux pages recentrées, texte conservé, réglages à leur place. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi", shadows = [BoxRenderer::class, BoxPage::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageCutTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val verse = listOf("Les lumieres de la ville", "Dansent encore sur ma peau", "Je marche seul dans la nuit", "Avec mon vieux chapeau")
    private val chorus = listOf("Et je chante, je chante", "Pour oublier demain", "Et je chante, je chante", "La guitare a la main")

    /** Page 1 : couplet en haut, refrain plus bas, alignés à gauche. Pages suivantes : « Page 2 »… */
    private fun lyrics(f: File, pages: Int = 1, rotation: Int = 0, paper: Int = Color.WHITE, inherited: Boolean = false) = PDDocument().use { d ->
        for (n in 0 until pages) {
            val p = PDPage(PDRectangle.A4); d.addPage(p)
            PDPageContentStream(d, p).use { cs ->
                if (paper != Color.WHITE) { cs.setNonStrokingColor(Color.red(paper) / 255f, Color.green(paper) / 255f, Color.blue(paper) / 255f); cs.addRect(0f, 0f, 595f, 842f); cs.fill(); cs.setNonStrokingColor(1f, 1f, 1f) }
                fun line(t: String, y: Float) { cs.beginText(); cs.setFont(PDType1Font.HELVETICA_BOLD, 22f); cs.newLineAtOffset(60f, y); cs.showText(t); cs.endText() }
                if (n > 0) line("Page ${n + 1}", 700f) else { verse.forEachIndexed { i, t -> line(t, 760f - 30 * i) }; chorus.forEachIndexed { i, t -> line(t, 560f - 30 * i) } }
            }
            p.rotation = rotation
            if (inherited) { val r = p.resources; p.cosObject.removeItem(COSName.RESOURCES); d.pages.cosObject.setItem(COSName.RESOURCES, r.cosObject) }
        }
        d.save(f)
    }
    private fun song(t: String, write: (File) -> Unit) = Song(t, t, "pdf").also { write(Store.file(it)); Store.saveSong(it) }
    private fun render(f: File, i: Int) = PDDocument.load(f).use { boxImage(it, i, 1.5f) }
    private fun texts(f: File) = PDDocument.load(f).use { d -> (1..d.numberOfPages).map { n -> PageCut.Stripper().apply { startPage = n; endPage = n }.getText(d).trim().lines().map { it.trim() } } }

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit(); TextIndex.ensureInit(app)
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
    }

    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 15000
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
    }
    private fun shot(v: View, name: String) {
        ShadowLooper.idleMainLooper()
        val dir = System.getenv("SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun keep(f: File, name: String) { System.getenv("SHOTS")?.let { f.copyTo(File(it, "$name.pdf"), overwrite = true) } }
    private fun tap(root: View, t: String) { all(root).filterIsInstance<TextView>().first { it.text.toString().contains(t) }.let { v -> generateSequence(v as View?) { it.parent as? View }.first { it.hasOnClickListeners() } }.performClick(); ShadowLooper.idleMainLooper() }
    private fun grid(a: PageEditorActivity) = all(a.window.decorView).filterIsInstance<GridView>().single()
    private fun editor(s: Song, pages: Int) = Robolectric.buildActivity(PageEditorActivity::class.java, Intent().putExtra(PageEditorActivity.EXTRA_ID, s.id)).setup().get().also { a -> until("pages lues") { grid(a).count == pages }; ShadowLooper.idleMainLooper() }
    private fun scissors(a: PageEditorActivity, i: Int) { all(grid(a).getChildAt(i)).first { it.contentDescription == "Couper la page en deux" }.performClick() }
    private fun window() = (ShadowDialog.getLatestDialog() as AlertDialog).window!!.decorView
    private fun save(a: PageEditorActivity) { tap(a.window.decorView, "Enregistrer"); until("enregistré") { a.isFinishing } }

    private fun cutOnScreen(name: String) {
        val s = song("Ma chanson") { lyrics(it, 3) }
        Lights.save(app, s.id, Lights.Config("blue").apply { pages[0] = "red"; pages[1] = "green" })
        PageTempo.save(s, mapOf(0 to PageTempo.Mark(120, 10), 2 to PageTempo.Mark(90, PageTempo.ALWAYS)))
        Projection.save(app, s.id, Projection.Config().apply { pageText[1] = "Texte de la 2" })
        SoundCue.save(s, SoundCue.Cues(13, mapOf(0 to 4, 1 to 5)))
        val a = editor(s, 3)
        scissors(a, 0); until("fenêtre") { ShadowDialog.getLatestDialog()?.isShowing == true }
        shot(window(), "$name-coupe")
        // au doigt : tout en haut puis retour dans le refrain, la ligne ne traverse jamais le texte
        val v = all(window()).filterIsInstance<CutView>().single()
        fun touch(f: Float) = v.dispatchTouchEvent(MotionEvent.obtain(0, 0, MotionEvent.ACTION_DOWN, v.width / 2f, v.height / 2f + (f - 0.5f) * minOf(v.height.toFloat(), v.width * 842f / 595), 0))
        touch(0.38f); shot(window(), "$name-coupe-bas"); touch(0.25f)
        tap(window(), "Couper ici")
        assertEquals(4, grid(a).count)
        Thread.sleep(600); ShadowLooper.idleMainLooper(); shot(a.window.decorView, "$name-editeur")
        save(a)
        val f = Store.file(s); keep(f, name)
        assertEquals(listOf(verse, chorus, listOf("Page 2"), listOf("Page 3")), texts(f))
        // les réglages des pages suivantes se décalent ; la deuxième moitié continue avec la lumière de la première
        assertEquals(mapOf(0 to "red", 2 to "green"), Lights.configFor(app, s).pages.toMap())
        assertEquals(mapOf(0 to PageTempo.Mark(120, 10), 3 to PageTempo.Mark(90, PageTempo.ALWAYS)), PageTempo.of(s))
        assertEquals(mapOf(2 to "Texte de la 2"), Projection.configFor(app, s).pageText.toMap())
        assertEquals(SoundCue.Cues(13, mapOf(0 to 4, 2 to 5)), SoundCue.of(s))
        for (i in 0..1) centered(render(f, i))
    }
    @Test fun phone() = cutOnScreen("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun tablet() = cutOnScreen("tablette")

    /** Le texte est au milieu de la page, plus gros, et la page garde ses proportions. */
    private fun centered(b: Bitmap) {
        val box = PageCut.Ink(b).box(0f, 1f)!!
        assertEquals(0.5f, box.centerX(), 0.01f); assertEquals(0.5f, box.centerY(), 0.01f)
        assertTrue("agrandi : ${box.width()}", box.width() > 0.6f)
        assertEquals(595f / 842f, b.width.toFloat() / b.height, 0.01f)
    }

    private fun write(src: File, parts: List<PageCut.Part>): File = File(app.cacheDir, "out.pdf").also { out ->
        PDDocument.load(src).use { s -> PDDocument().use { d -> parts.forEach { p -> PageCut.apply(d, d.importPage(s.getPage(0)), p) }; d.save(out) } }
    }

    /** Page tournée : le cadre écrit dans le PDF est bien celui que l'aperçu montrait. */
    @Test fun rotatedPages() {
        for (r in listOf(0, 90, 180, 270)) {
            val src = File(app.cacheDir, "r$r.pdf"); lyrics(src, rotation = r)
            val page = render(src, 0); val ink = PageCut.Ink(page)
            keep(write(src, PageCut.cut(ink, ink.suggest())!!.toList()), "rotation$r")
            val whole = ink.box(0f, 1f)!!
            val view = RectF(whole.left - 0.05f, whole.top - 0.03f, whole.right + 0.02f, whole.bottom + 0.04f)
            val seen = PageCut.Ink(render(write(src, listOf(PageCut.Part(RectF(0f, 0f, 1f, 1f), view, Color.WHITE))), 0)).box(0f, 1f)!!
            assertEquals("$r", 0.05f / view.width(), seen.left, 0.01f); assertEquals("$r", 0.03f / view.height(), seen.top, 0.01f)
            assertEquals("$r", 1 - 0.02f / view.width(), seen.right, 0.01f); assertEquals("$r", 1 - 0.04f / view.height(), seen.bottom, 0.01f)
        }
    }

    @Test fun cutAgainAndColouredPaper() {
        val src = File(app.cacheDir, "c.pdf"); lyrics(src, paper = 0xFF102060.toInt())
        val page = render(src, 0); val ink = PageCut.Ink(page)
        assertEquals(0xFF102060.toInt(), ink.paper)
        val (_, chorusPart) = PageCut.cut(ink, ink.suggest())!!
        val half = PageCut.draw(page, chorusPart, 900, 1200); val ink2 = PageCut.Ink(half)
        val (a, b) = PageCut.cut(ink2, ink2.snap(0.5f))!!
        val out = write(src, listOf(chorusPart.nest(a), chorusPart.nest(b))); keep(out, "fond-bleu")
        assertEquals(listOf(chorus.take(2), chorus.drop(2)), texts(out))
        assertEquals(0xFF102060.toInt(), render(out, 0).getPixel(3, 3)) // autour : la couleur de la page
        // une page déjà coupée et enregistrée se recoupe
        val src2 = File(app.cacheDir, "d.pdf"); lyrics(src2)
        val i1 = PageCut.Ink(render(src2, 0)); val once = write(src2, listOf(PageCut.cut(i1, i1.suggest())!!.second)).copyTo(File(app.cacheDir, "once.pdf"), overwrite = true)
        val i2 = PageCut.Ink(render(once, 0)); val twice = write(once, PageCut.cut(i2, i2.snap(0.5f))!!.toList())
        assertEquals(listOf(chorus.take(2), chorus.drop(2)), texts(twice))
    }

    @Test fun lineStaysBetweenLines() {
        val src = File(app.cacheDir, "l.pdf"); lyrics(src)
        val ink = PageCut.Ink(render(src, 0))
        // proposé : entre le couplet (base 670) et le refrain (haut vers 577)
        assertTrue(ink.suggest() in 1 - 668f / 842..1 - 576f / 842)
        for (i in 0..100) { val y = ink.snap(i / 100f); assertEquals(y, ink.snap(y), 0.002f); assertNull(ink.box(y - 0.0008f, y + 0.0008f)) }
        assertNull("rien en dessous", PageCut.cut(ink, 0.95f))
        val blank = Bitmap.createBitmap(200, 280, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }
        assertNull(PageCut.cut(PageCut.Ink(blank), PageCut.Ink(blank).suggest()))
    }

    /** Police rangée dans le document et non dans la page : la page copiée doit la garder. Et une image se coupe aussi. */
    @Test fun inheritedFontsAndPictures() {
        val s = song("Heritee") { lyrics(it, 1, inherited = true) }
        Song("Photo", "Photo", "png").also { p -> Store.file(p).outputStream().use { render(Store.file(s), 0).compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(p) }
        val a = editor(s, 1)
        tap(a.window.decorView, "Ajouter des pages"); (ShadowDialog.getLatestDialog() as AlertDialog).listView.let { it.performItemClick(null, 1, 1) }; ShadowLooper.idleMainLooper()
        val q = all(window()).filterIsInstance<android.widget.EditText>().first(); q.setText("Photo"); ShadowLooper.idleMainLooper()
        all(window()).filterIsInstance<android.widget.ListView>().first { it.isShown }.performItemClick(null, 1, 1)
        until("image ajoutée") { grid(a).count == 2 }; shot(a.window.decorView, "image-ajoutee")
        scissors(a, 1); until("fenêtre") { all(window()).any { it is CutView } }; tap(window(), "Couper ici")
        scissors(a, 0); until("fenêtre") { ShadowDialog.getLatestDialog().isShowing && all(window()).any { it is CutView } }; tap(window(), "Couper ici")
        assertEquals(4, grid(a).count); save(a)
        val f = Store.file(s); keep(f, "image")
        assertEquals(listOf(verse, chorus), texts(f).take(2))
        for (i in 0..3) centered(render(f, i))
    }
}
