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
import org.junit.After
import org.junit.Assert.assertNotNull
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

/** « ⬛ Noir » dans le lecteur : tout s'éteint d'un appui, et le réappui rend exactement ce qu'il y avait. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BlackoutTest {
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
    private fun tap(root: View, t: String) { all(root).filterIsInstance<TextView>().first { it.text.toString() == t }.performClick(); ShadowLooper.idleMainLooper() }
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
    private fun key(a: ViewerActivity, code: Int) { a.onKeyDown(code, KeyEvent(0, code)); ShadowLooper.idleMainLooper() }
    private fun id() = Lights.Output.currentId
    private fun text(a: ViewerActivity, t: String) = all(a.window.decorView).filterIsInstance<TextView>().firstOrNull { it.text.toString() == t && it.isShown }
    private lateinit var fx: String
    private lateinit var page1: String
    private lateinit var page2: String

    private fun lit(): ViewerActivity {
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1),
            Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 4, tail = listOf("auto"))))
        Lights.setEnabled(app, true)
        val sc = Lights.scenes(app); page1 = sc[0].id; page2 = sc[1].id; fx = sc[2].id
        Lights.setFxButtons(app, null, sc.drop(2).map { it.id })
        val s = image("a"); val t = image("b")
        Lights.saveFor(app, s, null, Lights.Config(page1)); Lights.saveFor(app, t, null, Lights.Config(page2))
        return reader("a", "b").also { assertEquals(page1, id()) }
    }
    @After fun off() { Lights.setAuto(app, false); Lights.Output.stop(); Lights.setEnabled(app, false) }

    @Test fun givesBackTheLightItCut() {
        val a = lit()
        val since = Lights.Output.startedAt
        later(5000); shot(a.window.decorView, "noir-avant")
        tap(a.window.decorView, "⬛ Noir"); assertEquals(Lights.OFF, id()); shot(a.window.decorView, "noir-pendant")
        later(3000)
        tap(a.window.decorView, "💡 Rallumer"); assertEquals(page1, id())
        assertEquals("reprend là où il en serait", since, Lights.Output.startedAt)
        // page tournée dans le noir : on reste dans le noir, puis la lumière de la nouvelle page
        tap(a.window.decorView, "⬛ Noir"); key(a, KeyEvent.KEYCODE_PAGE_DOWN); later(1000); assertEquals(Lights.OFF, id())
        tap(a.window.decorView, "💡 Rallumer"); assertEquals(page2, id())
    }

    @Test fun goesOverAnEffect() {
        val a = lit(); val name = "⚡ " + Lights.sceneLabel(app, fx)
        tap(a.window.decorView, name); assertEquals(fx, id())
        tap(a.window.decorView, "⬛ Noir"); assertEquals(Lights.OFF, id())
        tap(a.window.decorView, "💡 Rallumer"); assertEquals(fx, id())
        tap(a.window.decorView, name); assertEquals(page1, id())
        // un effet touché pendant le noir rallume, puis rend la lumière de la page
        tap(a.window.decorView, "⬛ Noir"); tap(a.window.decorView, name); assertEquals(fx, id()); assertNotNull(text(a, "⬛ Noir"))
        tap(a.window.decorView, name); assertEquals(page1, id())
    }

    @Test fun cutsTheMusicModeAndGivesItBack() {
        val a = lit(); val bar = Lights.devices(app).single { it.hasAuto }
        fun out() = ByteArray(512).also { Lights.render(Lights.look(app, id()) as Lights.Scene, 0.0, Lights.Patch(bar, 0, 1, 0), it, 0, 4, 100) }
        tap(a.window.decorView, "🤖 Auto"); assertTrue(out().any { it.toInt() != 0 })
        tap(a.window.decorView, "⬛ Noir"); assertTrue("tout à zéro", out().all { it.toInt() == 0 })
        tap(a.window.decorView, "🤖 Auto"); assertTrue(Lights.autoAll); assertEquals(Lights.OFF, id())
        tap(a.window.decorView, "💡 Rallumer"); assertTrue(Lights.autoAll); assertTrue(out().any { it.toInt() != 0 })
    }

    @Test fun staysBlackAfterAnotherScreen() {
        val a = lit(); tap(a.window.decorView, "⬛ Noir")
        Lights.play(app, fx)
        ViewerActivity::class.java.getDeclaredMethod("onResume").apply { isAccessible = true }.invoke(a); ShadowLooper.idleMainLooper()
        assertEquals(Lights.OFF, id()); tap(a.window.decorView, "💡 Rallumer"); assertEquals(page1, id())
    }
}
