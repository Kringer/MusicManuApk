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

/** Tempo affiché sur une page : réglage, durée, clignotement, et réglages qui suivent leurs pages. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PageTempoTest {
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
    private fun tap(root: View, t: String) { all(root).filterIsInstance<TextView>().first { it.text.toString().contains(t) }.performClick(); ShadowLooper.idleMainLooper() }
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
    private fun badge(a: ViewerActivity) = all(a.window.decorView).filterIsInstance<TempoBadge>().single()
    private fun key(a: ViewerActivity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); ShadowLooper.idleMainLooper() }

    @Test fun blinksOnEveryBeatWithoutDrifting() {
        for (bpm in listOf(30, 110, 150, 300)) {
            var t = 0L; var flashes = 0
            while (t < 60_000) { if (TempoBadge.isOn(t, bpm)) flashes++; val n = t + TempoBadge.untilChange(t, bpm); assertTrue(TempoBadge.isOn(t, bpm) != TempoBadge.isOn(n, bpm)); t = n }
            assertEquals(bpm, flashes)
        }
    }

    @Test fun shownForTheChosenTimeThenGone() {
        val s = image("a"); image("b"); PageTempo.save(s, mapOf(0 to PageTempo.Mark(150, 10))); setReaderDark(app, false)
        val a = reader("a", "b"); val b = badge(a)
        later(9000); assertEquals(View.VISIBLE, b.visibility); assertEquals("Tempo : 150 BPM", b.contentDescription)
        later(1500); assertEquals(View.GONE, b.visibility)
        // on revient sur la page : la pastille aussi, et tourner la page l'enlève
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); later(500); assertEquals(View.GONE, b.visibility)
        key(a, KeyEvent.KEYCODE_PAGE_UP); later(500); assertEquals(View.VISIBLE, b.visibility)
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); later(500); assertEquals(View.GONE, b.visibility)
        // tout le temps
        PageTempo.save(s, mapOf(0 to PageTempo.Mark(150, PageTempo.ALWAYS)))
        key(a, KeyEvent.KEYCODE_PAGE_UP); later(120_050); assertEquals(View.VISIBLE, b.visibility)
        shot(a.window.decorView, "tempo-page")
    }

    @Test fun setFromTheReader() {
        val s = image("Jolene"); Lights.setBpm(app, s.id, 110)
        val a = reader("Jolene"); val b = badge(a)
        assertEquals(View.GONE, b.visibility)
        all(a.window.decorView).filterIsInstance<android.widget.ImageView>().first()
        ViewerActivity::class.java.getDeclaredMethod("openNav").apply { isAccessible = true }.invoke(a); ShadowLooper.idleMainLooper()
        shot(a.window.decorView, "tempo-menu")
        tap(a.window.decorView, "Tempo (page)"); shot(dialogView(), "tempo-reglage")
        val e = all(dialogView()).filterIsInstance<EditText>().single(); assertEquals("110", e.text.toString())
        tap(dialogView(), "20 s"); tap(dialogView(), "Enregistrer")
        assertEquals(mapOf(0 to PageTempo.Mark(0, 20)), PageTempo.of(s)); assertEquals("Tempo : 110 BPM", b.contentDescription)
        // la page suit le tempo du titre
        Lights.setBpm(app, s.id, 120); assertEquals(120, PageTempo.bpm(app, s, PageTempo.of(s)[0]!!))
        // tempo tapé : 5 appuis toutes les 400 ms = 150 BPM ; celui du titre ne change pas
        tap(a.window.decorView, "Tempo (page)")
        repeat(5) { tap(dialogView(), "TAP"); later(400) }
        tap(dialogView(), "Enregistrer")
        assertEquals(PageTempo.Mark(150, 20), PageTempo.of(s)[0]); assertEquals(120, Lights.bpm(app, s.id))
        // hors limites : la fenêtre reste ouverte
        tap(a.window.decorView, "Tempo (page)")
        all(dialogView()).filterIsInstance<EditText>().single().setText("5"); tap(dialogView(), "Enregistrer")
        assertTrue(ShadowDialog.getLatestDialog().isShowing); assertEquals(150, PageTempo.of(s)[0]!!.bpm)
        tap(dialogView(), "🗑"); later(500)
        assertTrue(PageTempo.of(s).isEmpty()); assertEquals(View.GONE, b.visibility)
    }

    @Test fun followsItsPagesAndCopies() {
        val s = image("a"); val v = image("v", "a"); val m = PageTempo.Mark(150, 10)
        PageTempo.save(s, mapOf(1 to m)); assertEquals(mapOf(1 to m), PageTempo.of(v))
        AmbiancePages.afterEdit(app, s, s, listOf(s to 0, null to 0, s to 1)); assertEquals(mapOf(2 to m), PageTempo.of(s))
        PageTempo.save(v, emptyMap()); assertTrue(PageTempo.of(v).isEmpty()); assertFalse(PageTempo.of(s).isEmpty())
        assertTrue(SettingsMerge.isSongKey("tempo_pages_a"))
    }
}
