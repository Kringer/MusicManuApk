package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.NumberPicker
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

/** Durée des titres, total de la setlist et temps restant dans le lecteur. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetTimeTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var sl: Setlist
    private fun song(i: Int) = Store.song("s$i")!!

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit(); app.getSharedPreferences("local", 0).edit().clear().commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        val png = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        listOf("Johnny B. Goode", "Jolene", "Folsom Prison Blues", "Un titre très long pour voir où il se coupe").forEachIndexed { i, t ->
            Song("s$i", t, "png").also { s -> Store.file(s).outputStream().use { png.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s) } }
        sl = Store.createSetlist("Fête de la musique", (0..3).map { "s$it" })
    }

    // ---------- calcul ----------

    @Test fun clockCountsTitleThenRest() {
        val c = SetClock(listOf(60, -1, 120, 0, 30))
        assertEquals(210_000L, c.setLeft(5)); assertFalse(c.started); assertEquals(1, c.missing())
        c.start(1000); assertEquals(200_000L, c.setLeft(11_000)); assertEquals(50_000L, c.titleLeft(11_000))
        // dépassé : le titre passe en négatif, le set ne compte plus que la suite
        assertEquals(-5_000L, c.titleLeft(66_000)); assertEquals(150_000L, c.setLeft(66_000))
        c.move(1, 66_000); assertNull(c.titleLeft(70_000)); assertEquals(150_000L, c.setLeft(70_000))
        c.move(2, 70_000); assertEquals(140_000L, c.setLeft(80_000))
        // retour par erreur, puis suite : rien n'est perdu
        c.move(0, 80_000); c.move(2, 82_000); assertEquals(110_000L, c.titleLeft(82_000))
        c.pause(82_000); assertEquals(110_000L, c.titleLeft(900_000)); assertTrue(c.started); c.start(900_000); assertEquals(109_000L, c.titleLeft(901_000))
        c.move(4, 901_000); assertEquals(0, c.missing()); c.reset(); assertFalse(c.started); assertEquals(30_000L, c.setLeft(999_000))
    }

    @Test fun totalsAndCopies() {
        assertNull(SetTime.total(app, sl.songIds)); assertEquals("1:02:05", SetTime.clock(3725)); assertEquals("0:07", SetTime.clock(7))
        SetTime.setSecs(app, song(0), 225); SetTime.setSecs(app, song(1), 180)
        assertEquals("6:45 + 2 titres", SetTime.total(app, sl.songIds))
        assertTrue(SettingsMerge.isSongKey("time_song_s0"))
        // version propre à la setlist : même durée que l'original, gardée s'il est supprimé
        val c = Store.detach(sl, 0)!!; assertEquals(225, SetTime.secs(app, c)); SetTime.setSecs(app, c, 230); assertEquals(230, SetTime.secs(app, song(0)))
        Store.deleteSong("s0"); assertEquals(230, SetTime.secs(app, c)); SetTime.setSecs(app, c, 0); assertEquals(0, SetTime.secs(app, c))
    }

    // ---------- à l'écran ----------

    private fun settle() = ShadowLooper.idleMainLooper(100, TimeUnit.MILLISECONDS)
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun press(b: Int) { dialog().getButton(b).performClick(); settle() }
    private fun set(min: Int, sec: Int) { val p = all(dialog().window!!.decorView).filterIsInstance<NumberPicker>(); p[0].value = min; p[1].value = sec }
    private fun shot(v: View, name: String) { settle(); File("build/captures").mkdirs()
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b)); File("build/captures/temps-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }

    private fun entry(name: String) {
        val a = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get()
        all(a.window.decorView).first { it.contentDescription == "Durées" }.performClick(); settle()
        dialog().listView.performItemClick(null, 0, 0L); settle()
        set(3, 45); shot(dialog().window!!.decorView, "$name-saisie"); press(AlertDialog.BUTTON_NEUTRAL)   // Suivant
        set(61 - 2, 59); press(AlertDialog.BUTTON_POSITIVE)
        assertEquals(listOf(225, 3599, 0, 0), (0..3).map { SetTime.secs(app, song(it)) })
        shot(dialog().window!!.decorView, "$name-liste"); press(AlertDialog.BUTTON_POSITIVE)
        for (m in 0..2) { app.getSharedPreferences("settings", 0).edit().putInt("setlist_view", m).commit()
            shot(Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get().window.decorView, "$name-setlist$m") }
        assertTrue(all(a.window.decorView).filterIsInstance<TextView>().any { it.text.toString() == "Durée du set : 1:03:44 (2 titres sans durée)" })
    }
    @Test fun entryPhone() = entry("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun entryTablet() = entry("tablette")

    /** Bibliothèque : appui long puis ⏱, pour un ou plusieurs titres ; la setlist prend la même durée. */
    private fun library(name: String) {
        assertEquals("Durée du set : à indiquer", SetTime.totalLabel(app, sl.songIds))
        val a = Robolectric.buildActivity(LibraryActivity::class.java).setup().get(); settle()
        val list = all(a.window.decorView).filterIsInstance<android.widget.ListView>().first { it.isShown }
        fun at(i: Int) = (0 until list.count).first { Store.sortedSongs()[it].id == "s$i" }
        fun timer() { all(a.window.decorView).first { it.isShown && it.contentDescription == "Durée" }.performClick(); settle() }
        list.setItemChecked(at(0), true); settle(); shot(a.window.decorView, "$name-selection"); timer()
        assertNull(dialog().getButton(AlertDialog.BUTTON_NEUTRAL).takeIf { it.visibility == View.VISIBLE })
        set(2, 30); press(AlertDialog.BUTTON_POSITIVE); assertEquals(150, SetTime.secs(app, song(0)))
        // deux titres cochés : l'un après l'autre
        list.setItemChecked(at(1), true); list.setItemChecked(at(2), true); settle(); timer()
        set(1, 0); press(AlertDialog.BUTTON_NEUTRAL); set(1, 5); press(AlertDialog.BUTTON_POSITIVE)
        assertEquals(125, SetTime.secs(app, song(1)) + SetTime.secs(app, song(2))); assertEquals(0, list.checkedItemCount)
        shot(a.window.decorView, "$name-biblio")
        LibraryActivity::class.java.getDeclaredMethod("actions", Song::class.java).apply { isAccessible = true }.invoke(a, song(0)); settle()
        assertTrue(dialog().listView.getItemAtPosition(1).toString().contains("Durée du titre : 2:30")); shot(dialog().window!!.decorView, "$name-menu")
        assertEquals("Durée du set : 4:35 (1 titre sans durée)", SetTime.totalLabel(app, sl.songIds))
        shot(Robolectric.buildActivity(MainActivity::class.java).setup().get().window.decorView, "$name-setlists")
        shot(Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get().window.decorView, "$name-total")
    }
    @Test fun libraryPhone() = library("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun libraryTablet() = library("tablette")

    private fun reader(): ViewerActivity {
        val s = Robolectric.buildActivity(Activity::class.java).setup().get(); Stage.play(s, sl)
        val a = Robolectric.buildActivity(ViewerActivity::class.java, org.robolectric.Shadows.shadowOf(s).nextStartedActivity).setup().get()
        repeat(100) { if (texts(a).none { it.startsWith("1/4") }) { Thread.sleep(20); ShadowLooper.idleMainLooper() } }
        settle(); return a
    }
    private fun texts(a: Activity) = all(a.window.decorView).filterIsInstance<TextView>().map { it.text.toString() }
    private fun view(a: Activity) = all(a.window.decorView).filterIsInstance<SetTimeView>().single()
    private fun left(a: Activity) = all(view(a)).filterIsInstance<TextView>().joinToString("|") { it.text.toString() }
    private fun key(a: Activity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); a.onKeyUp(code, KeyEvent(1, code)); ShadowLooper.idleMainLooper() }
    private fun pass(s: Long) = ShadowLooper.idleMainLooper(s, TimeUnit.SECONDS)

    private fun read(name: String) {
        listOf(60, 120, 0, 180).forEachIndexed { i, s -> SetTime.setSecs(app, song(i), s) }
        Lights.setEnabled(app, true)
        val a = reader()
        assertEquals("▶ 6:00|titre 1:00\n+ 1 titre", left(a)); pass(30); assertTrue(left(a).startsWith("▶ 6:00")) // attend le début
        shot(a.window.decorView, "$name-attente")
        view(a).performClick(); pass(20); assertTrue(left(a), left(a).startsWith("5:40|titre 0:40"))
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); pass(10); assertTrue(left(a), left(a).startsWith("4:50|titre 1:50"))
        view(a).performClick(); pass(30); assertTrue(left(a), left(a).startsWith("▶ 4:50"))
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); pass(5); assertTrue(left(a), left(a).startsWith("▶ 3:00")) // en pause : tourner la page ne relance pas
        view(a).performClick(); key(a, KeyEvent.KEYCODE_PAGE_DOWN); pass(200); assertEquals("0:00|titre +0:20", left(a)); shot(a.window.decorView, "$name-depasse")
        // barre des lumières ouverte : le chrono passe dessous
        ViewerActivity::class.java.getDeclaredMethod("setDotsOpen", Boolean::class.java).apply { isAccessible = true }.invoke(a, true); settle(); settle()
        shot(a.window.decorView, "$name-lumieres")
        view(a).performLongClick(); assertTrue(left(a).startsWith("▶ 3:00")); key(a, KeyEvent.KEYCODE_PAGE_UP); assertTrue(left(a).startsWith("▶"))
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); pass(10); assertEquals("2:50|titre 2:50", left(a)) // part à la page tournée
        Lights.setEnabled(app, false); a.finish()
    }
    @Test fun readPhone() = read("lecteur-tel")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun readTablet() = read("lecteur-tablette")

    @Test fun hiddenWithoutTimesOrWhenTurnedOff() {
        assertEquals(View.GONE, view(reader()).visibility)
        SetTime.setSecs(app, song(0), 60); assertEquals(View.VISIBLE, view(reader()).visibility)
        Stage.setShowTime(app, false); assertEquals(View.GONE, view(reader()).visibility)
    }
}
