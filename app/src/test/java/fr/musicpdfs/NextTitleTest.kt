package fr.musicpdfs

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
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File

/** « Suivant : … » en haut à droite, sur toutes les pages d'un titre. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NextTitleTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun field(n: String) = ViewerActivity::class.java.getDeclaredField(n).apply { isAccessible = true }
    private fun view(a: ViewerActivity, n: String) = field(n).get(a) as View
    private fun next(a: ViewerActivity) = (view(a, "nextInfo") as TextView).takeIf { it.visibility == View.VISIBLE }?.text?.toString()
    private fun key(a: ViewerActivity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); a.onKeyUp(code, KeyEvent(1, code)); ShadowLooper.idleMainLooper() }
    private fun box(a: ViewerActivity, n: String) = Rect().also { assertTrue(n, view(a, n).isShown); view(a, n).getGlobalVisibleRect(it) }
    private fun shot(a: ViewerActivity, name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val v = a.window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    /** Beastie Boys (2 pages), une page d'ambiance, Toto, puis un titre très long. */
    @Suppress("UNCHECKED_CAST")
    private fun reader(): ViewerActivity {
        app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.1").putBoolean("reader_dark", false).commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        val names = listOf("Beastie Boys", "Ambiance", "Toto", "Un titre vraiment très long pour voir où il se coupe")
        for (n in names) Song(n, n, "png").also { s ->
            val b = Bitmap.createBitmap(300, 420, Bitmap.Config.ARGB_8888).also { it.eraseColor(Color.WHITE) }
            Store.file(s).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(s); SetTime.setSecs(app, s, 200)
        }
        val sl = Store.createSetlist("Set", names)
        Tuning.save(Store.song("Toto")!!, Tuning.State(listOf(-2, 0, 0, 0, 0, 0)))
        Tuning.save(Store.song("Ambiance")!!, null)
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1))); Lights.setEnabled(app, true)
        Lights.saveFor(app, Store.song(names[0])!!, sl.id, Lights.Config(null).apply { pages[0] = Lights.OFF; pages[1] = Lights.OFF })
        val a = Robolectric.buildActivity(ViewerActivity::class.java, Intent().putExtra(ViewerActivity.EXTRA_IDS, names.toTypedArray())
            .putExtra(ViewerActivity.EXTRA_SETLIST, sl.id).putExtra(ViewerActivity.EXTRA_KEY, "setlist_${sl.id}")).setup().get()
        val page = view(a, "image") as android.widget.ImageView
        val end = System.currentTimeMillis() + 8000
        while (page.drawable == null) { assertTrue("page affichée", System.currentTimeMillis() < end); Thread.sleep(20); ShadowLooper.idleMainLooper() }
        // pas de vrai PDF dans ces tests : la 2e page et la page d'ambiance sont ajoutées à la main
        val ref = Class.forName("fr.musicpdfs.ViewerActivity\$PageRef").getDeclaredConstructor(Int::class.java, Int::class.java).apply { isAccessible = true }
        (field("pages").get(a) as MutableList<Any>).add(1, ref.newInstance(0, 1))
        (field("songFirst").get(a) as MutableList<Int>).let { l -> for (i in 1 until l.size) l[i] = l[i] + 1 }
        (field("onlyAmbiance").get(a) as MutableSet<Int>).add(1)
        ViewerActivity::class.java.getDeclaredMethod("show", Int::class.java).apply { isAccessible = true }.invoke(a, 0); ShadowLooper.idleMainLooper()
        return a
    }

    private fun read(name: String) {
        val a = reader()
        fun apart(vararg v: String) { val b = v.associateWith { box(a, it) }; for ((k, r) in b) for ((l, s) in b) if (k < l) assertFalse("$name : $k $r sur $l $s", Rect.intersects(r, s)) }
        assertEquals("Suivant : 3. Toto", next(a)); apart("timeView", "nextInfo", "lightMark"); shot(a, "suivant-$name-1")
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); assertEquals("▶ Suivant : 3. Toto", next(a)) // dernière page
        apart("timeView", "nextInfo", "lightMark", "nextTodo"); shot(a, "suivant-$name-2")
        // sans chrono, l'annonce ne couvre pas la poignée des lumières
        field("setClock").set(a, null); view(a, "timeView").visibility = View.GONE; ShadowLooper.idleMainLooper(); ShadowLooper.idleMainLooper()
        apart("nextInfo", "lightMark", "nextTodo")
        assertFalse(Rect.intersects(box(a, "nextInfo"), box(a, "dotsHandle"))); shot(a, "suivant-$name-sans-chrono")
        // sans chrono ni annonce du titre, « Ensuite… » ne passe pas sur le repère des lumières
        Stage.setShowNext(app, false)
        key(a, KeyEvent.KEYCODE_PAGE_UP); assertNull(next(a)); key(a, KeyEvent.KEYCODE_PAGE_DOWN)
        apart("lightMark", "nextTodo"); Stage.setShowNext(app, true)
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); assertEquals("▶ Suivant : 3. Toto", next(a)) // page d'ambiance
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); assertTrue(next(a)!!.contains("4. Un titre vraiment")); shot(a, "suivant-$name-3")
        key(a, KeyEvent.KEYCODE_PAGE_DOWN); assertNull(next(a)) // dernier titre : rien
        Lights.setEnabled(app, false)
    }

    @Test @Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi") fun phone() = read("tel")
    @Test @Config(sdk = [34], qualifiers = "w800dp-h1280dp-port-hdpi") fun tablet() = read("tablette")
}
