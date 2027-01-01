package fr.musicpdfs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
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
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** Accordage et pédale Drop d'un titre : ce qu'il faut changer d'un titre à l'autre, et l'alerte du lecteur. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TuningTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val dropD = Tuning.State(listOf(-2, 0, 0, 0, 0, 0))

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
    }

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
    private fun reader(start: Int, vararg ids: String): ViewerActivity {
        val a = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, arrayOf(*ids))
            .putExtra(ViewerActivity.EXTRA_KEY, "k").putExtra(ViewerActivity.EXTRA_START, start)).setup().get()
        val page = all(a.window.decorView).filterIsInstance<android.widget.ImageView>().first()
        val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        return a
    }
    private fun view(a: ViewerActivity, name: String) = ViewerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a) as TextView
    private fun seen(a: ViewerActivity, name: String) = view(a, name).takeIf { it.visibility == View.VISIBLE }?.text?.toString()
    private fun key(a: ViewerActivity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); ShadowLooper.idleMainLooper() }
    private val down = KeyEvent.KEYCODE_PAGE_DOWN

    @Test fun saysWhatToChange() {
        val std = Tuning.State()
        assertEquals(listOf("Corde de Mi grave : Mi → Ré ↓"), Tuning.changes(std, dropD))
        assertEquals(listOf("Corde de Mi grave : Ré → Mi ↑", "(retour à l'accordage standard)"), Tuning.changes(dropD, std))
        assertEquals(listOf("ACTIVER la pédale Drop : −2 demi-tons"), Tuning.changes(dropD, dropD.copy(drop = 2)))
        assertEquals(listOf("Pédale Drop : passer de −2 demi-tons à −1 demi-ton"), Tuning.changes(std.copy(drop = 2), std.copy(drop = 1)))
        assertEquals(listOf("ÉTEINDRE la pédale Drop"), Tuning.changes(std.copy(drop = 12), std))
        assertEquals(listOf("Toutes les cordes : 1 demi-ton plus bas ↓"), Tuning.changes(std, std.copy(strings = List(6) { -1 })))
        assertTrue(Tuning.changes(dropD, dropD).isEmpty())
        assertEquals("Mi grave en Ré  •  Pédale Drop −2 demi-tons", Tuning.label(dropD.copy(drop = 2)))
        assertEquals("DADGAD (Ré La Ré Sol La Ré)", Tuning.label(Tuning.State(Tuning.PRESETS[4].second)))
        assertEquals("Sol ouvert (Ré Sol Ré Sol Si Ré)", Tuning.label(Tuning.State(Tuning.PRESETS[5].second)))
        assertEquals("Ré ouvert (Ré La Ré Fa♯ La Ré)", Tuning.label(Tuning.State(Tuning.PRESETS[6].second)))
    }

    @Test fun warnsInTheReader() {
        listOf("a", "b", "c", "pause", "d", "e").forEach { image(it) }
        Tuning.save(Store.song("b")!!, dropD.copy(drop = 2)); Tuning.save(Store.song("c")!!, dropD.copy(drop = 2))
        Tuning.save(Store.song("pause")!!, null); Tuning.save(Store.song("d")!!, dropD)
        val a = reader(0, "a", "b", "c", "pause", "d", "e")
        assertNull(seen(a, "tuneCard")); assertNull(seen(a, "tunePill"))
        val next = seen(a, "nextInfo")!!
        assertTrue(next, next.contains("Suivant : 2. b") && next.contains("Mi → Ré") && next.contains("ACTIVER"))
        shot(a.window.decorView, "accord-suivant")
        key(a, down)
        val card = seen(a, "tuneCard")!!
        assertTrue(card, card.contains("Mi → Ré") && card.contains("ACTIVER la pédale Drop : −2 demi-tons"))
        shot(a.window.decorView, "accord-alerte")
        assertFalse(seen(a, "nextInfo")!!.contains("⚠"))
        later(21_000); assertNull(seen(a, "tuneCard")); assertTrue(seen(a, "tunePill")!!.contains("Mi grave en Ré"))
        shot(a.window.decorView, "accord-rappel")
        // même accordage : simple rappel
        key(a, down); assertNull(seen(a, "tuneCard")); assertTrue(seen(a, "tunePill")!!.contains("Mi grave en Ré"))
        // la pause ne demande rien, et la suite est annoncée par-dessus
        assertTrue(seen(a, "nextInfo")!!.contains("ÉTEINDRE"))
        key(a, down); assertNull(seen(a, "tuneCard")); assertNull(seen(a, "tunePill")); assertTrue(seen(a, "nextInfo")!!.contains("ÉTEINDRE"))
        key(a, down); assertEquals("⚠ AVANT DE JOUER\nÉTEINDRE la pédale Drop", seen(a, "tuneCard"))
        // retour au standard
        key(a, down); assertTrue(seen(a, "tuneCard")!!.contains("Ré → Mi")); shot(a.window.decorView, "accord-retour")
        // un saut compare au titre quitté
        ViewerActivity::class.java.getDeclaredMethod("jump", Int::class.java).apply { isAccessible = true }.invoke(a, 1)
        assertTrue(seen(a, "tuneCard")!!.contains("ACTIVER"))
    }

    @Test fun startingMidSetComparesWithTheTitleBefore() {
        listOf("a", "b").forEach { image(it) }; Tuning.save(Store.song("a")!!, dropD)
        val a = reader(1, "a", "b")
        assertTrue(seen(a, "tuneCard")!!.contains("Ré → Mi"))
    }

    @Test fun setFromTheReaderAndShownInTheSetlist() {
        image("a"); image("b"); val a = reader(0, "a", "b")
        ViewerActivity::class.java.getDeclaredMethod("openNav").apply { isAccessible = true }.invoke(a); ShadowLooper.idleMainLooper()
        shot(a.window.decorView, "accord-menu")
        tap(a.window.decorView, "Accordage et pédale"); tap(dialogView(), "Drop D"); tap(dialogView(), "3")
        shot(dialogView(), "accord-reglage")
        tap(dialogView(), "Enregistrer")
        assertEquals(dropD.copy(drop = 3), Tuning.of(Store.song("a")!!))
        assertTrue(seen(a, "tuneCard")!!.contains("3 demi-tons")); assertTrue(seen(a, "nextInfo")!!.contains("ÉTEINDRE"))
        val sl = Store.createSetlist("s", listOf("a", "b"))
        assertEquals("Retour : accordage standard, pédale éteinte", Tuning.setlistNote(sl.songIds, 1))
        val act = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get()
        ShadowLooper.idleMainLooper(); shot(act.window.decorView, "accord-setlist")
        assertTrue(all(act.window.decorView).filterIsInstance<TextView>().any { it.text.contains("Mi grave en Ré") })
        val lib = Robolectric.buildActivity(LibraryActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper(); shot(lib.window.decorView, "accord-biblio")
    }

    @Test fun followsCopies() {
        val s = image("a"); val v = image("v", "a"); Tuning.save(s, dropD)
        assertEquals(dropD, Tuning.of(v))
        Tuning.save(v, Tuning.State()); assertEquals(Tuning.State(), Tuning.of(v)); assertEquals(dropD, Tuning.of(s))
        val w = image("w", "a"); Store.deleteSong("a"); assertEquals(dropD, Tuning.of(w)) // l'original supprimé, la version garde le sien
        assertTrue(SettingsMerge.isSongKey("tuning_a"))
    }
}
