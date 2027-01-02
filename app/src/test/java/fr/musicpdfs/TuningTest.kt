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
    private fun view(a: ViewerActivity, name: String) = ViewerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a) as View
    private fun bubbles(a: ViewerActivity, name: String) = all(view(a, name)).filterIsInstance<TextView>().map { it.text.toString() }
    private fun seen(a: ViewerActivity, name: String) = if (view(a, name).visibility == View.VISIBLE) bubbles(a, name).joinToString("\n") else null
    private fun key(a: ViewerActivity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); a.onKeyUp(code, KeyEvent(1, code)); ShadowLooper.idleMainLooper() }
    private val down = KeyEvent.KEYCODE_PAGE_DOWN

    private fun said(from: Tuning.State, to: Tuning.State) = Tuning.actions(from, to).map { it.text }

    @Test fun saysWhatToChange() {
        val std = Tuning.State()
        assertEquals(listOf("Corde de Mi grave : Mi → Ré ↓"), said(std, dropD))
        assertEquals(listOf("Corde de Mi grave : Ré → Mi ↑\n(retour à l'accordage standard)"), said(dropD, std))
        // deux choses à faire : deux actions
        assertEquals(listOf(Tuning.Gear.GUITAR, Tuning.Gear.PEDAL), Tuning.actions(std, dropD.copy(drop = 2)).map { it.gear })
        assertEquals(listOf("ACTIVER : −2 demi-tons"), said(dropD, dropD.copy(drop = 2)))
        assertEquals(listOf("Passer de −2 demi-tons à −1 demi-ton"), said(std.copy(drop = 2), std.copy(drop = 1)))
        assertEquals(listOf("ÉTEINDRE la pédale"), said(std.copy(drop = 12), std))
        assertEquals(listOf("Toutes les cordes : 1 demi-ton plus bas ↓"), said(std, std.copy(strings = List(6) { -1 })))
        assertTrue(said(dropD, dropD).isEmpty())
        assertEquals("Mi grave en Ré  •  Pédale Drop −2 demi-tons", Tuning.label(dropD.copy(drop = 2)))
        assertEquals("DADGAD (Ré La Ré Sol La Ré)", Tuning.label(Tuning.State(Tuning.PRESETS[4].second)))
        assertEquals("Sol ouvert (Ré Sol Ré Sol Si Ré)", Tuning.label(Tuning.State(Tuning.PRESETS[5].second)))
        assertEquals("Ré ouvert (Ré La Ré Fa♯ La Ré)", Tuning.label(Tuning.State(Tuning.PRESETS[6].second)))
    }

    private fun setup() {
        listOf("a", "b", "c", "pause", "d", "e").forEach { image(it) }
        Tuning.save(Store.song("b")!!, dropD.copy(drop = 2)); Tuning.save(Store.song("c")!!, dropD.copy(drop = 2))
        Tuning.save(Store.song("pause")!!, null); Tuning.save(Store.song("d")!!, dropD)
    }

    @Test fun warnsInTheReader() {
        setup()
        val a = reader(0, "a", "b", "c", "pause", "d", "e")
        assertNull(seen(a, "tuneCard")); assertNull(seen(a, "tunePill"))
        assertEquals("▶ Suivant : 2. b", seen(a, "nextInfo")); assertEquals(2, bubbles(a, "nextTodo").size)
        shot(a.window.decorView, "accord-suivant")
        key(a, down)
        // une bulle par chose à faire
        val b = bubbles(a, "tuneCard"); assertEquals(2, b.size)
        assertTrue(b[0].contains("1 / 2") && b[0].contains("Mi → Ré")); assertTrue(b[1].contains("2 / 2") && b[1].contains("ACTIVER : −2 demi-tons"))
        shot(a.window.decorView, "accord-alerte"); assertNull(seen(a, "nextTodo"))
        // 4 clignotements, puis fixe
        val box = view(a, "tuneCard"); var off = 0; var was = 1f
        repeat(40) { later(100); if (box.alpha < 1f && was == 1f) off++; was = box.alpha }
        assertEquals(4, off); assertEquals(1f, box.alpha)
        // 5 s en haut, puis en miniature, toujours une par chose
        assertTrue(seen(a, "tuneCard") != null); later(1_200); assertNull(seen(a, "tuneCard"))
        assertEquals(listOf("🎸 Mi grave en Ré", "🎛 Pédale Drop −2 demi-tons"), bubbles(a, "tunePill"))
        shot(a.window.decorView, "accord-rappel")
        // la miniature rouvre les bulles ; un appui sur chacune : c'est fait
        tap(view(a, "tunePill"), "Mi grave"); assertEquals(2, bubbles(a, "tuneCard").size)
        tap(view(a, "tuneCard"), "Mi → Ré"); assertEquals(1, bubbles(a, "tuneCard").size); tap(view(a, "tuneCard"), "ACTIVER"); assertNull(seen(a, "tuneCard"))
        // même accordage : simple rappel
        key(a, down); assertNull(seen(a, "tuneCard")); assertEquals(2, bubbles(a, "tunePill").size)
        // la pause ne demande rien, et la suite est annoncée par-dessus
        assertTrue(bubbles(a, "nextTodo").single().contains("ÉTEINDRE"))
        key(a, down); assertNull(seen(a, "tuneCard")); assertNull(seen(a, "tunePill")); assertTrue(seen(a, "nextTodo")!!.contains("ÉTEINDRE"))
        key(a, down); assertEquals("🎛 PÉDALE DROP\nÉTEINDRE la pédale", bubbles(a, "tuneCard").single())
        // retour au standard
        key(a, down); assertTrue(seen(a, "tuneCard")!!.contains("Ré → Mi")); shot(a.window.decorView, "accord-retour")
        // un saut compare au titre quitté
        ViewerActivity::class.java.getDeclaredMethod("jump", Int::class.java).apply { isAccessible = true }.invoke(a, 1)
        assertTrue(seen(a, "tuneCard")!!.contains("ACTIVER"))
    }

    @Test fun durationAndBlinkingAreSettings() {
        setup(); Tuning.setSeconds(20); Tuning.setBlink(false)
        val a = reader(0, "a", "b"); key(a, down)
        repeat(19) { later(1000); assertEquals(1f, view(a, "tuneCard").alpha) }; assertTrue(seen(a, "tuneCard") != null)
        later(1_500); assertNull(seen(a, "tuneCard")); assertTrue(seen(a, "tunePill") != null)
        val s = Robolectric.buildActivity(SettingsActivity::class.java).setup().get().window.decorView
        tap(s, "Une page avant et une page après"); tap(s, "15 s"); assertEquals(Tuning.AROUND, Tuning.mode()); assertEquals(15, Tuning.seconds())
        shot((all(s).filterIsInstance<TextView>().first { it.text.contains("Une page avant le titre") }.parent as View), "accord-options")
        assertFalse(SettingsMerge.isSongKey("tune_alert_mode"))
    }

    @Test fun pageBeforeAndPageAfter() {
        setup(); Tuning.setMode(Tuning.AROUND)
        val a = reader(0, "a", "b", "c", "pause", "e", "d"); val up = KeyEvent.KEYCODE_PAGE_UP
        fun song() = ViewerActivity::class.java.getDeclaredField("current").apply { isAccessible = true }.getInt(a)
        key(a, down); assertTrue(seen(a, "tuneSheet")!!.contains("AVANT DE JOUER")); assertNull(seen(a, "tuneCard")); assertNull(seen(a, "nextInfo"))
        later(3000); shot(a.window.decorView, "accord-page-avant")
        later(30_000); assertTrue(seen(a, "tuneSheet") != null) // une page : elle attend qu'on la tourne
        key(a, down); assertNull(seen(a, "tuneSheet")); assertEquals(1, song()); assertEquals(2, bubbles(a, "tunePill").size)
        // b puis c : même réglage, rien à remettre ni à refaire
        assertNull(seen(a, "nextTodo")); key(a, down); assertEquals(2, song()); assertNull(seen(a, "tuneSheet"))
        // fin de c : tout remettre, avant la pause et un titre standard
        key(a, down); assertEquals(2, song()); assertTrue(seen(a, "tuneSheet")!!.let { it.contains("À REMETTRE") && it.contains("Ré → Mi") && it.contains("ÉTEINDRE") })
        later(3000); shot(a.window.decorView, "accord-page-apres")
        key(a, up); assertNull(seen(a, "tuneSheet")); assertEquals(2, song()); key(a, down)
        key(a, down); assertEquals(3, song()); assertNull(seen(a, "tuneSheet")); assertNull(seen(a, "nextTodo"))
        key(a, down); assertEquals(4, song()); assertNull(seen(a, "tuneSheet")); assertNull(seen(a, "tuneCard"))
        // dernier titre : page avant, paroles, page après, puis fin
        key(a, down); assertEquals(5, song()); assertTrue(seen(a, "tuneSheet")!!.contains("Mi → Ré")); key(a, down)
        key(a, down); assertTrue(seen(a, "tuneSheet")!!.contains("Ré → Mi")); key(a, down); assertEquals(5, song())
        // en arrière : la page après, les paroles, la page avant, le titre d'avant
        key(a, up); assertNull(seen(a, "tuneSheet")); key(a, up); assertTrue(seen(a, "tuneSheet")!!.contains("AVANT")); key(a, up); assertEquals(4, song())
    }

    @Test fun pageBeforeOnly() {
        setup(); Tuning.setMode(Tuning.BEFORE)
        val a = reader(0, "a", "d", "e")
        key(a, down); assertTrue(seen(a, "tuneSheet") != null); key(a, down); assertTrue(seen(a, "nextTodo")!!.contains("Ré → Mi"))
        // le retour au standard se dit sur la page du titre d'après
        key(a, down); assertNull(seen(a, "tuneSheet")); assertTrue(seen(a, "tuneCard")!!.contains("Ré → Mi"))
    }

    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun sideBySideOnATablet() {
        setup(); Tuning.setMode(Tuning.BEFORE); setReaderDark(app, false)
        val a = reader(0, "a", "b"); key(a, down); later(3000); shot(a.window.decorView, "accord-page-tablette")
        Tuning.setMode(Tuning.ON_PAGE)
        val b = reader(0, "a", "b"); key(b, down); later(3000); shot(b.window.decorView, "accord-alerte-tablette")
        assertEquals(2, bubbles(b, "tuneCard").size)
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
        tap(a.window.decorView, "Accordage…"); tap(dialogView(), "Drop D"); tap(dialogView(), "3")
        shot(dialogView(), "accord-reglage")
        tap(dialogView(), "Enregistrer")
        assertEquals(dropD.copy(drop = 3), Tuning.of(Store.song("a")!!))
        assertTrue(seen(a, "tuneCard")!!.contains("3 demi-tons")); assertTrue(seen(a, "nextTodo")!!.contains("ÉTEINDRE"))
        val sl = Store.createSetlist("s", listOf("a", "b"))
        assertEquals("Retour : accordage standard, pédale éteinte", Tuning.setlistNote(sl.songIds, 1))
        val act = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get()
        ShadowLooper.idleMainLooper(); shot(act.window.decorView, "accord-setlist")
        assertTrue(all(act.window.decorView).filterIsInstance<TextView>().any { it.text.contains("Mi grave en Ré") })
        val lib = Robolectric.buildActivity(LibraryActivity::class.java).setup().get()
        ShadowLooper.idleMainLooper(); shot(lib.window.decorView, "accord-biblio")
    }

    private fun field(a: ViewerActivity, n: String) = ViewerActivity::class.java.getDeclaredField(n).apply { isAccessible = true }
    private fun blinks(a: ViewerActivity, i: Int = 0): Boolean {
        val p = (view(a, "tunePill") as ViewGroup).getChildAt(i); return (1..20).map { later(100); p.alpha }.toSet().size > 1
    }

    @Test fun soundTrackComesFirstAndKeepsBlinking() {
        setup(); SoundCue.save(Store.song("b")!!, SoundCue.Cues(13))
        val a = reader(0, "a", "b", "c"); assertTrue(bubbles(a, "nextTodo")[0].contains("piste 13"))
        key(a, down)
        val b = bubbles(a, "tuneCard"); assertEquals(3, b.size); assertTrue(b[0].contains("1 / 3") && b[0].contains("JOUER la piste 13"))
        shot(a.window.decorView, "piste-alerte")
        later(5_300); assertNull(seen(a, "tuneCard")); assertEquals(listOf("🔊 JOUER la piste 13", "🎸 Mi grave en Ré", "🎛 Pédale Drop −2 demi-tons"), bubbles(a, "tunePill"))
        later(60_000); assertTrue(blinks(a)); assertFalse(blinks(a, 1)); assertFalse(blinks(a, 2))
        while ((view(a, "tunePill") as ViewGroup).getChildAt(0).alpha < 1f) later(50)
        shot(a.window.decorView, "piste-rappel")
        // un appui : la piste est lancée, elle ne clignote plus ; un autre rouvre les bulles
        tap(view(a, "tunePill"), "piste 13"); assertFalse(blinks(a)); assertNull(seen(a, "tuneCard")); shot(a.window.decorView, "piste-lancee")
        tap(view(a, "tunePill"), "piste 13"); assertEquals(3, bubbles(a, "tuneCard").size)
        // page tournée : plus rien à lancer, ni à annuler
        key(a, down); assertEquals(2, bubbles(a, "tunePill").size); assertFalse(blinks(a)); assertNull(seen(a, "tuneCard"))
    }

    @Test fun soundTrackWithoutTuning() {
        listOf("a", "b").forEach { image(it) }; Tuning.save(Store.song("a")!!, null); SoundCue.save(Store.song("a")!!, SoundCue.Cues(12))
        Tuning.setMode(Tuning.AROUND)
        val a = reader(0, "a", "b") // première page de la setlist, titre « garder l'accordage », page à part
        assertTrue(seen(a, "tuneSheet")!!.contains("JOUER la piste 12")); later(3000); shot(a.window.decorView, "piste-page")
        key(a, down); assertNull(seen(a, "tuneSheet")); assertTrue(blinks(a)); key(a, down)
        assertNull(seen(a, "tuneSheet")); assertNull(seen(a, "tunePill")); assertEquals(1, field(a, "current").getInt(a))
    }

    @Test fun soundTrackOnAPreciseSide() {
        listOf("a", "b").forEach { image(it) }; SoundCue.save(Store.song("a")!!, SoundCue.Cues(0, mapOf(1 to 7)))
        val a = reader(0, "a", "b"); assertNull(seen(a, "tuneCard")); assertNull(seen(a, "tunePill"))
        // un titre de deux pages (pas de PDF lisible dans ces tests)
        val ref = Class.forName("fr.musicpdfs.ViewerActivity\$PageRef").declaredConstructors[0].apply { isAccessible = true }
        @Suppress("UNCHECKED_CAST") val old = field(a, "pages").get(a) as List<Any>
        field(a, "pages").set(a, arrayListOf(old[0], ref.newInstance(0, 1), old[1]))
        ViewerActivity::class.java.getDeclaredMethod("refreshNext").apply { isAccessible = true }.invoke(a); assertTrue(seen(a, "nextTodo")!!.contains("piste 7"))
        key(a, down); assertTrue(seen(a, "tuneCard")!!.contains("JOUER la piste 7")); assertNull(seen(a, "nextTodo"))
        tap(view(a, "tuneCard"), "piste 7"); assertNull(seen(a, "tuneCard")); assertFalse(blinks(a)) // bulle touchée : lancée
        key(a, KeyEvent.KEYCODE_PAGE_UP); assertNull(seen(a, "tunePill"))
    }

    @Test fun soundTrackSettings() {
        image("a"); image("b"); val s = Store.song("a")!!; val v = image("v", "a"); val a = reader(0, "a", "b")
        ViewerActivity::class.java.getDeclaredMethod("openNav").apply { isAccessible = true }.invoke(a); ShadowLooper.idleMainLooper(); shot(a.window.decorView, "piste-menu")
        tap(a.window.decorView, "Sons (piste)")
        all(dialogView()).filterIsInstance<android.widget.EditText>().first().setText("13"); tap(dialogView(), "Enregistrer")
        assertEquals(SoundCue.Cues(13), SoundCue.of(s)); assertTrue(seen(a, "tuneCard")!!.contains("piste 13"))
        // page précise, numéros refusés
        SoundCue.save(s, SoundCue.Cues(13, mapOf(0 to 5))); SoundCue.edit(a, s) {}; ShadowLooper.idleMainLooper(); shot(dialogView(), "piste-reglage")
        val e = all(dialogView()).filterIsInstance<android.widget.EditText>(); assertEquals(listOf("13", "1", "5"), e.map { it.text.toString() })
        e[1].setText("4"); tap(dialogView(), "Enregistrer"); assertEquals(mapOf(0 to 5), SoundCue.of(s).pages)
        e[1].setText("1"); e[2].setText(""); tap(dialogView(), "Enregistrer"); assertEquals(SoundCue.Cues(13), SoundCue.of(s))
        // une version de setlist suit l'original, puis le sien
        assertEquals(SoundCue.Cues(13), SoundCue.of(v)); SoundCue.save(v, SoundCue.Cues()); assertTrue(SoundCue.of(v).isEmpty)
        val w = image("w", "a"); Store.deleteSong("a"); assertEquals(SoundCue.Cues(13), SoundCue.of(w))
        val sl = Store.createSetlist("s", listOf("w", "b"))
        val act = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get(); ShadowLooper.idleMainLooper()
        assertTrue(all(act.window.decorView).filterIsInstance<TextView>().any { it.text.contains("Piste 13") }); shot(act.window.decorView, "piste-setlist")
    }

    @Test fun followsCopies() {
        val s = image("a"); val v = image("v", "a"); Tuning.save(s, dropD)
        assertEquals(dropD, Tuning.of(v))
        Tuning.save(v, Tuning.State()); assertEquals(Tuning.State(), Tuning.of(v)); assertEquals(dropD, Tuning.of(s))
        val w = image("w", "a"); Store.deleteSong("a"); assertEquals(dropD, Tuning.of(w)) // l'original supprimé, la version garde le sien
        assertTrue(SettingsMerge.isSongKey("tuning_a"))
    }
}
