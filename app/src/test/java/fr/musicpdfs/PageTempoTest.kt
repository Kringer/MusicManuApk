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
    private fun key(a: ViewerActivity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); a.onKeyUp(code, KeyEvent(1, code)); ShadowLooper.idleMainLooper() }

    @Test fun blinksOnEveryBeatWithoutDrifting() {
        for (b in TempoStyle.Blink.values()) for (bpm in listOf(30, 110, 150, 300)) {
            fun on(t: Long) = TempoBadge.level(t, bpm, b) > 0f
            var t = 0L; var flashes = 0
            while (t < 60_000) { if (on(t)) flashes++; val n = t + TempoBadge.untilChange(t, bpm, b); assertTrue("$b $bpm $t", on(t) != on(n)); t = n }
            assertEquals("$b", if (b == TempoStyle.Blink.ALTERNATE) bpm / 2 else bpm, flashes)
        }
    }

    @Test fun eachStyleDrawsItsOwnBeat() {
        val a = Robolectric.buildActivity(android.app.Activity::class.java).setup().get()
        val sheet = Bitmap.createBitmap(1440, 5 * 300, Bitmap.Config.ARGB_8888); val all = Canvas(sheet)
        for (s in TempoStyle.Shape.values()) for (size in 0..2) {
            TempoStyle.setShape(app, s); TempoStyle.setSize(app, size)
            val b = TempoBadge(a).apply { bottomInset = 20f; layout(0, 0, 700, 290) }
            // juste sur un temps, puis entre deux temps
            val shots = listOf(0L, 300L).map { ms ->
                b.open(150, android.os.SystemClock.elapsedRealtime() - ms)
                Bitmap.createBitmap(700, 290, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE); b.draw(Canvas(it)) }
            }
            assertFalse("$s $size", shots[0].sameAs(shots[1]))
            assertEquals(s == TempoStyle.Shape.BORDER, shots[0].getPixel(2, 2) != Color.WHITE)
            assertEquals("tient dans la largeur", s == TempoStyle.Shape.BORDER, (0 until 290).any { shots[0].getPixel(698, it) != Color.WHITE })
            if (size == 1) shots.forEachIndexed { i, x -> all.drawBitmap(x, i * 720f, s.ordinal * 300f, null) }
        }
        System.getenv("SHOTS")?.let { d -> File(d, "tempo-formes.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    @Test fun styleChosenInTheSettings() {
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get(); val root = a.window.decorView
        tap(root, "Contour de la page"); tap(root, "Longtemps allumé"); tap(root, "Grand")
        assertEquals(TempoStyle.Shape.BORDER, TempoStyle.shape(app)); assertEquals(TempoStyle.Blink.LONG, TempoStyle.blink(app)); assertEquals(2, TempoStyle.size(app))
        tap(root, "Métronome")
        later(500)
        val panel = all(root).filterIsInstance<TempoBadge>().single().parent.parent as View
        shot(panel, "tempo-reglages")
        // et depuis la fenêtre du tempo, dans le lecteur
        image("a"); val r = reader("a"); tap(r.window.decorView, "Tempo (page)"); tap(dialogView(), "Style : Métronome"); tap(dialogView(), "Carré")
        assertEquals(TempoStyle.Shape.SQUARE, TempoStyle.shape(app))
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

    @Test fun tempoFoundFromTheTaps() {
        fun find(vararg gaps: Long): Int { val t = TapTempo(); var now = 1000L; t.tap(now); gaps.forEach { now += it; t.tap(now) }; return t.bpm }
        assertEquals(0, find()); assertEquals(120, find(500))
        assertEquals(120, find(480, 520, 510, 490, 505, 495))
        assertEquals("appui oublié", 120, find(500, 500, 1000, 500, 500))
        assertEquals("appui en trop", 120, find(500, 500, 250, 250, 500, 500, 500))
        assertEquals("rebond", 120, find(500, 500, 40, 460, 500))
        assertEquals("autre rythme", 90, find(400, 400, 400, 400, 667, 667, 667))
        assertEquals("après une pause", 100, find(400, 400, 5000, 600, 600))
        assertEquals(30, find(2000, 2000)); assertEquals(300, find(200, 200, 200))
    }

    @Test fun titleTempoFromTheLibraryMenu() {
        val s = image("Jolene"); val a = Robolectric.buildActivity(LibraryActivity::class.java).setup().get(); ShadowLooper.idleMainLooper()
        LibraryActivity::class.java.getDeclaredMethod("actions", Song::class.java).apply { isAccessible = true }.invoke(a, s)
        val l = (ShadowDialog.getLatestDialog() as AlertDialog).listView
        val i = (0 until l.count).first { l.getItemAtPosition(it).toString().contains("Tempo") }; l.performItemClick(null, i, 0); ShadowLooper.idleMainLooper()
        val pad = all(dialogView()).filterIsInstance<TextView>().first { it.text.startsWith("TAP") }
        // le doigt qui se pose compte une fois, celui qui se lève jamais
        repeat(5) {
            val now = android.os.SystemClock.uptimeMillis()
            for (k in listOf(android.view.MotionEvent.ACTION_DOWN, android.view.MotionEvent.ACTION_UP)) pad.dispatchTouchEvent(android.view.MotionEvent.obtain(now, now, k, 5f, 5f, 0))
            later(800)
        }
        assertEquals("TAP\n75 BPM", pad.text.toString()); shot(dialogView(), "tempo-doigt")
        tap(dialogView(), "double"); tap(dialogView(), "Enregistrer"); assertEquals(150, Lights.bpm(app, s.id)); assertEquals(0, Lights.Output.bpm)
    }

    @Test fun followsItsPagesAndCopies() {
        val s = image("a"); val v = image("v", "a"); val m = PageTempo.Mark(150, 10)
        PageTempo.save(s, mapOf(1 to m)); assertEquals(mapOf(1 to m), PageTempo.of(v))
        AmbiancePages.afterEdit(app, s, s, listOf(s to 0, null to 0, s to 1)); assertEquals(mapOf(2 to m), PageTempo.of(s))
        PageTempo.save(v, emptyMap()); assertTrue(PageTempo.of(v).isEmpty()); assertFalse(PageTempo.of(s).isEmpty())
        assertTrue(SettingsMerge.isSongKey("tempo_pages_a"))
    }
}
