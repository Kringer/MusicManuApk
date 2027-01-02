package fr.musicpdfs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** Rig de l'ampli demandé par un titre ou une page : annoncé quand il change, et rappelé comme l'accordage. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi", shadows = [BoxRenderer::class, BoxPage::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AmpRigTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val clean = AmpRig.Rig("12", "Son clair"); private val lead = AmpRig.Rig("12-3", "Solo")

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit(); TextIndex.ensureInit(app)
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
    }
    private fun pdf(id: String, pages: Int) = Song(id, id, "pdf").also { s -> PDDocument().use { d -> repeat(pages) { d.addPage(PDPage(PDRectangle.A4)) }; d.save(Store.file(s)) }; Store.saveSong(s) }
    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun tap(root: View, t: String) { all(root).filterIsInstance<TextView>().first { it.text.toString().contains(t) }.performClick(); ShadowLooper.idleMainLooper() }
    private fun dialogView() = (ShadowDialog.getLatestDialog() as AlertDialog).window!!.decorView
    private fun fields() = all(dialogView()).filterIsInstance<EditText>()
    private fun later(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun shot(v: View, name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun reader(vararg ids: String, start: Int = 0): ViewerActivity {
        val a = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf(*ids))
            .putExtra(ViewerActivity.EXTRA_KEY, "k").putExtra(ViewerActivity.EXTRA_START, start)).setup().get()
        val page = all(a.window.decorView).filterIsInstance<ImageView>().first(); val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        return a
    }
    private fun view(a: ViewerActivity, name: String) = ViewerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a) as View
    private fun seen(a: ViewerActivity, name: String) = view(a, name).takeIf { it.visibility == View.VISIBLE }?.let { v -> all(v).filterIsInstance<TextView>().joinToString("\n") { it.text } }
    private fun key(a: ViewerActivity, code: Int = KeyEvent.KEYCODE_PAGE_DOWN) { a.onKeyDown(code, KeyEvent(0, code)); a.onKeyUp(code, KeyEvent(1, code)); ShadowLooper.idleMainLooper() }

    @Test fun numbers() {
        assertEquals(listOf("12", "12-3", "12-3", "7", null, null, null, null), listOf("12", "12-3", " 12 / 3", "007", "0", "", "abc", "1234").map { AmpRig.number(it) })
    }

    @Test fun saidOnlyWhenItChanges() {
        pdf("a", 3); pdf("b", 1); pdf("c", 1); pdf("d", 1)
        AmpRig.save(Store.song("a")!!, AmpRig.Rigs(clean, mapOf(1 to lead))); AmpRig.save(Store.song("b")!!, AmpRig.Rigs(lead)); AmpRig.save(Store.song("d")!!, AmpRig.Rigs(clean))
        val a = reader("a", "b", "c", "d")
        assertEquals("📻 AMPLI\nMettre le rig 12\n« Son clair »", seen(a, "tuneCard")); assertTrue(seen(a, "nextTodo")!!.contains("rig 12-3"))
        later(3000); shot(a.window.decorView, "rig-alerte")
        later(3000); assertNull(seen(a, "tuneCard")); assertEquals("📻 Rig 12 (Son clair)", seen(a, "tunePill")); shot(a.window.decorView, "rig-rappel")
        // page 2 : il change ; page 3 : rien à dire
        key(a); assertTrue(seen(a, "tuneCard")!!.contains("rig 12-3")); assertNull(seen(a, "nextTodo"))
        key(a); assertNull(seen(a, "tuneCard")); assertNull(seen(a, "tunePill")); assertNull(seen(a, "nextTodo"))
        // b : le même, simple rappel. c n'en demande pas. d : il change
        key(a); assertNull(seen(a, "tuneCard")); assertEquals("📻 Rig 12-3 (Solo)", seen(a, "tunePill"))
        key(a); assertNull(seen(a, "tuneCard")); assertNull(seen(a, "tunePill")); assertTrue(seen(a, "nextTodo")!!.contains("rig 12\n"))
        key(a); assertTrue(seen(a, "tuneCard")!!.contains("rig 12\n"))
        // en arrière dans le premier titre : il faut remettre celui de la page
        repeat(3) { key(a, KeyEvent.KEYCODE_PAGE_UP) }; assertTrue(seen(a, "tunePill") ?: seen(a, "tuneCard")!!, AmpRig.at(Store.song("a")!!, 2) == lead)
        key(a, KeyEvent.KEYCODE_PAGE_UP); key(a, KeyEvent.KEYCODE_PAGE_UP); assertTrue(seen(a, "tuneCard")!!.contains("rig 12\n"))
    }

    @Test fun withTheTuningAndOnItsOwnPage() {
        pdf("a", 1); pdf("b", 1); val b = Store.song("b")!!
        SoundCue.save(b, SoundCue.Cues(4)); AmpRig.save(b, AmpRig.Rigs(lead)); Tuning.save(b, Tuning.State(listOf(-2, 0, 0, 0, 0, 0), 2))
        val a = reader("a", "b"); key(a); val t = seen(a, "tuneCard")!!; later(3000); shot(a.window.decorView, "rig-tout")
        assertTrue(t, t.contains("1 / 4") && t.indexOf("piste 4") < t.indexOf("rig 12-3") && t.indexOf("rig 12-3") < t.indexOf("Mi → Ré"))
        SoundCue.save(b, SoundCue.Cues()); Tuning.save(b, Tuning.State()); Tuning.setMode(Tuning.AROUND)
        val c = reader("a", "b"); key(c); assertTrue(seen(c, "tuneSheet")!!.contains("rig 12-3")); key(c); assertNull(seen(c, "tuneSheet")); assertTrue(seen(c, "tunePill")!!.contains("Rig 12-3"))
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun twoPagesSideBySide() {
        app.getSharedPreferences("settings", 0).edit().putBoolean("reader_two_pages", true).commit()
        pdf("a", 2); AmpRig.save(Store.song("a")!!, AmpRig.Rigs(clean, mapOf(1 to lead)))
        val t = seen(reader("a"), "tuneCard")!!
        assertTrue(t, t.contains("1 / 2") && t.contains("Mettre le rig 12\n") && t.contains("rig 12-3\n« Solo »\nà la page 2"))
    }

    @Test fun setFromTheReader() {
        pdf("a", 3); val s = Store.song("a")!!; val a = reader("a"); key(a)
        ViewerActivity::class.java.getDeclaredMethod("openNav").apply { isAccessible = true }.invoke(a); ShadowLooper.idleMainLooper(); shot(a.window.decorView, "rig-menu")
        tap(a.window.decorView, "Ampli (rig)"); assertEquals(5, fields().size)
        fields().let { f -> f[0].setText("12"); f[1].setText("Son clair"); assertEquals("2", f[2].text.toString()); f[3].setText("12/3"); f[4].setText("Solo") }
        shot(dialogView(), "rig-reglage"); tap(dialogView(), "Enregistrer")
        assertEquals(AmpRig.Rigs(clean, mapOf(1 to lead)), AmpRig.of(s)); assertTrue(seen(a, "tuneCard")!!.contains("rig 12-3"))
        assertEquals("Rig 12 (Son clair)  •  Page 2 : rig 12-3 (Solo)", AmpRig.label(s))
        // refusés : pas un numéro, nom sans numéro, page qui n'existe pas, deux rigs pour la page 1
        AmpRig.edit(a, s) {}; val f = fields()
        for ((i, v) in listOf(0 to "abc", 0 to "", 2 to "9", 2 to "1")) { val was = f[i].text.toString(); f[i].setText(v); tap(dialogView(), "Enregistrer"); assertEquals(clean, AmpRig.of(s).start); assertEquals(lead, AmpRig.of(s).pages[1]); f[i].setText(was) }
        f.forEach { it.setText("") }; tap(dialogView(), "Enregistrer"); assertTrue(AmpRig.of(s).isEmpty)
    }

    @Test fun followsTheTitleEverywhere() {
        val s = pdf("a", 3); AmpRig.save(s, AmpRig.Rigs(clean, mapOf(1 to lead)))
        val sl = Store.createSetlist("Set", listOf("a")); val c = Store.detach(sl, 0)!!; assertEquals(AmpRig.of(s), AmpRig.of(c))
        // page ajoutée au début, puis page du changement supprimée : le rig passe à la suivante
        AmbiancePages.afterEdit(app, s, s, listOf(null to 0, s to 0, s to 1, s to 2)); assertEquals(mapOf(2 to lead), AmpRig.of(s).pages)
        AmbiancePages.afterEdit(app, s, s, listOf(s to 0, s to 1, s to 3)); assertEquals(mapOf(2 to lead), AmpRig.of(s).pages)
        assertEquals(mapOf(1 to lead), AmpRig.of(c).pages); assertTrue(SettingsMerge.isSongKey("rig_song_a"))
        val act = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get(); ShadowLooper.idleMainLooper()
        assertTrue(all(act.window.decorView).filterIsInstance<TextView>().any { it.text.contains("Rig 12 (Son clair)") }); shot(act.window.decorView, "rig-setlist")
        Store.deleteSong("a"); assertEquals(clean, AmpRig.of(c).start)
        AmpRig.save(c, AmpRig.Rigs()); assertTrue(AmpRig.of(c).isEmpty)
    }
}
