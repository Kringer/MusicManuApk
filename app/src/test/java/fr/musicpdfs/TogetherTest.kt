package fr.musicpdfs

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

/** Tout ce que le lecteur affiche par-dessus la page, en même temps : chrono, titre suivant, accordage, tempo, Noir et effets. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TogetherTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val names = listOf("Jolene", "Hey Joe", "Wish You Were Here")

    private fun all(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { all(g.getChildAt(it)) } } ?: emptyList())
    private fun later(ms: Long) = ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    private fun shot(v: View, name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun seed(): Setlist {
        app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.1").putBoolean("reader_dark", false).commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        for (n in names) Song(n, n, "png").also { s ->
            val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
            Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s)
            SetTime.setSecs(app, s, 200); Lights.setBpm(app, n, 120); PageTempo.save(s, mapOf(0 to PageTempo.Mark(0, PageTempo.ALWAYS)))
        }
        Tuning.save(Store.song(names[1])!!, Tuning.State(listOf(-2, 0, 0, 0, 0, 0), 2))
        SoundCue.save(Store.song(names[1])!!, SoundCue.Cues(13))
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1))); Lights.setEnabled(app, true)
        return Store.createSetlist("Set", names)
    }

    private fun together(name: String) {
        val sl = seed()
        val set = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get(); later(300)
        shot(set.window.decorView, "$name-setlist")
        val a = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, sl.songIds.toTypedArray())
            .putExtra(ViewerActivity.EXTRA_SETLIST, sl.id).putExtra(ViewerActivity.EXTRA_KEY, "setlist_${sl.id}")).setup().get()
        val page = all(a.window.decorView).filterIsInstance<android.widget.ImageView>().first()
        val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        fun view(f: String) = ViewerActivity::class.java.getDeclaredField(f).apply { isAccessible = true }.get(a) as View
        fun box(f: String) = view(f).takeIf { it.isShown }?.let { v -> Rect().also { r -> v.getGlobalVisibleRect(r) } }
        fun check(vararg shown: String) {
            later(600)
            val tempo = view("tempoBadge") as TempoBadge
            val boxes = shown.associateWith { box(it) ?: throw AssertionError("$it absent") } +
                ("tempo" to (tempo.height - tempo.bottomInset.toInt()).let { Rect(0, it - tempo.boxHeight().toInt(), tempo.width, it) })
            for ((k, r) in boxes) for ((l, s) in boxes) if (k < l) assertFalse("$name : $k $r sur $l $s", Rect.intersects(r, s))
        }
        for (size in 0..2) for (shape in listOf(TempoStyle.Shape.DOT, TempoStyle.Shape.METRONOME)) {
            TempoStyle.setSize(app, size); TempoStyle.setShape(app, shape)
            ViewerActivity::class.java.getDeclaredMethod("jump", Int::class.java).apply { isAccessible = true }.let { it.invoke(a, 0); it.invoke(a, 1) }
            check("timeView", "nextInfo", "tuneCard", "info", "blackButton")
            if (size == 1) shot(a.window.decorView, "$name-alerte-$shape")
            (view("tuneCard") as ViewGroup).let { c -> while (c.childCount > 0) c.getChildAt(0).performClick() }; check("timeView", "nextInfo", "tunePill", "info", "blackButton")
        }
        shot(a.window.decorView, "$name-rappel")
        Lights.setEnabled(app, false)
    }

    @Test @Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi") fun phone() = together("ensemble-tel")
    @Test @Config(sdk = [34], qualifiers = "w800dp-h1280dp-port-hdpi") fun tablet() = together("ensemble-tablette")

    @Test @Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi") fun eachMenuLineOpensItsWindow() {
        val sl = seed(); val s = Store.song(names[0])!!
        for (pdf in listOf(false, true)) for ((line, title) in listOf("Tempo" to "Tempo de", "Durée" to "pas de durée", "Accordage" to "Accordage", "Pédale de sons" to "Au début du titre")) {
            val song = if (pdf) Song("p", "Titre PDF", "pdf").also { Store.file(it).writeBytes(ByteArray(10)); Store.saveSong(it) } else s
            val lib = Robolectric.buildActivity(LibraryActivity::class.java).setup().get()
            LibraryActivity::class.java.getDeclaredMethod("actions", Song::class.java).apply { isAccessible = true }.invoke(lib, song); pick(line, title)
        }
        for ((line, title) in listOf("Tempo" to "Tempo de", "Durée" to "pas de durée", "Accordage" to "Accordage", "Pédale de sons" to "Au début du titre")) {
            val set = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get()
            SetlistActivity::class.java.getDeclaredMethod("rowMenu", Int::class.java).apply { isAccessible = true }.invoke(set, 0); pick(line, title)
        }
        for (k in listOf("tempo_pages_x", "time_song_x", "tuning_x", "cue_song_x")) assertTrue(k, SettingsMerge.isSongKey(k))
        val copy = Store.duplicateSetlist(sl, "Copie"); assertEquals(3, copy.songIds.size)
    }

    private fun pick(line: String, title: String) {
        val menu = ShadowDialog.getLatestDialog() as AlertDialog; val l = menu.listView
        l.performItemClick(null, (0 until l.count).first { l.getItemAtPosition(it).toString().contains(line) }, 0); ShadowLooper.idleMainLooper()
        val d = ShadowDialog.getLatestDialog(); assertTrue(line, d !== menu)
        assertTrue("$line : fenêtre $title", all(d.window!!.decorView).filterIsInstance<TextView>().any { it.text.contains(title) })
    }
}
