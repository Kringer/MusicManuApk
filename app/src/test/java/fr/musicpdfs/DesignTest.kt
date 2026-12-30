package fr.musicpdfs

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** Accueil, éclairage et atelier sur téléphone et tablette. Captures dans build/captures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DesignTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun settle() = ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
    private fun shot(a: Activity, name: String) {
        settle()
        val v = a.window.decorView
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b ->
            v.draw(Canvas(b))
            File("build/captures").apply { mkdirs() }.resolve("design-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun Activity.views() = all(window.decorView)
    private fun Activity.tap(label: String) = views().filter { it.contentDescription == label && it.isShown }.let { assertTrue(label, it.isNotEmpty()); it.last().performClick(); settle() }
    private fun Activity.workshop() = views().filterIsInstance<WorkshopView>().single()

    private fun par6() = Lights.Device("p", "Par 6", Lights.KIND_PAR, listOf("r", "g", "b"), 6, x = 0.2f)
    @Before fun rig() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        Lights.saveDevices(app, listOf(par6(), Lights.Device("a", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 1, x = 0.5f),
            Lights.Device("b", "Lettre B", Lights.KIND_LETTERS, listOf("r", "g", "b"), 1, x = 0.9f)))
    }

    private fun home(name: String) {
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get(); shot(a, name)
        val scroll = (a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup)
        assertTrue("l'accueil tient sur un écran : ${scroll.getChildAt(0).height} > ${scroll.height}", scroll.getChildAt(0).height <= scroll.height)
        a.tap("Éclairage")
        assertEquals(LightsActivity::class.java.name, Shadows.shadowOf(a).nextStartedActivity.component!!.className)
    }
    @Test fun homeBigText() { RuntimeEnvironment.setFontScale(1.3f); shot(Robolectric.buildActivity(HomeActivity::class.java).setup().get(), "accueil-gros-texte")
        shot(Robolectric.buildActivity(LightsActivity::class.java).setup().get().apply { tap("Atelier"); tap("Effets") }, "atelier-gros-texte") }
    @Test fun homePhone() = home("accueil-tel")
    @Test @Config(qualifiers = "w360dp-h640dp-port-xhdpi") fun homeSmallPhone() = home("accueil-petit-tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun homeTablet() = home("accueil-tablette")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun homeTabletLand() = home("accueil-tablette-couchee")

    private fun lights(name: String) {
        val c = Robolectric.buildActivity(LightsActivity::class.java).setup(); val a = c.get(); shot(a, "$name-dmx")
        a.tap("Atelier")
        val ws = a.workshop()
        ws.colors.indices.forEach { ws.colors[it] = listOf(0xFF0000, 0x8C00FF, 0x00DCFF, 0)[it % 4] }; ws.selected.add(1); ws.invalidate()
        shot(a, "$name-atelier"); a.tap("Effets"); shot(a, "$name-effets"); a.tap("Réglages"); shot(a, "$name-reglages")
        c.pause().stop().destroy()
    }
    @Test fun lightsPhone() = lights("tel")
    @Test @Config(qualifiers = "w740dp-h360dp-land-xhdpi") fun lightsPhoneLand() = lights("tel-couche")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun lightsTablet() = lights("tablette")

    @Test fun otherScreens() {
        for ((n, k) in listOf("setlists" to MainActivity::class.java, "concerts" to AgendaActivity::class.java, "contacts" to ContactsActivity::class.java,
            "groupes" to BandsActivity::class.java, "stats" to StatsActivity::class.java, "bibliotheque" to LibraryActivity::class.java, "appareils" to RigEditorActivity::class.java))
            shot(Robolectric.buildActivity(k).setup().get(), n)
    }

    @Test fun bottomBarReplacesTheModuleAndGoesHome() {
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get()
        a.tap("Lumières"); assertFalse(a.isFinishing)
        a.tap("Accueil"); assertEquals(HomeActivity::class.java.name, Shadows.shadowOf(a).nextStartedActivity.component!!.className)
        a.tap("Setlists"); assertEquals(MainActivity::class.java.name, Shadows.shadowOf(a).nextStartedActivity.component!!.className); assertTrue(a.isFinishing)
    }

    @Test fun sendingIsSwitchedFromTheCard() {
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get()
        assertFalse(Lights.enabled(app))
        a.tap("Envoyer les ambiances aux lumières"); assertTrue(Lights.enabled(app)); shot(a, "envoi-actif")
        a.tap("Envoyer les ambiances aux lumières"); assertFalse(Lights.enabled(app))
    }

    /** Toucher une LED, lui donner une couleur et un effet ; le dessin survit au passage par un autre écran. */
    @Test fun workshopDrawsAndKeepsTheDraft() {
        var c = Robolectric.buildActivity(LightsActivity::class.java).setup(); var a = c.get()
        a.tap("Atelier"); settle(); a.window.decorView.draw(Canvas(Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)))
        val ws = a.workshop()
        // balaye le dessin pour trouver chaque LED : elles doivent toutes être atteignables, une seule fois
        val step = app.dpf(12f); var y = 0f
        while (y < ws.height) { var x = 0f
            while (x < ws.width) {
                val before = ws.selected.size
                for (act in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) ws.onTouchEvent(MotionEvent.obtain(0, 0, act, x, y, 0))
                if (ws.selected.size < before) for (act in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) if (ws.selected.isNotEmpty()) ws.onTouchEvent(MotionEvent.obtain(0, 0, act, x, y, 0))
                seen.addAll(ws.selected); x += step
            }
            y += step }
        assertEquals((0..7).toSet(), seen)
        ws.selected.clear(); ws.selected.add(2)
        a.tap("Violet"); a.tap("Effets"); a.tap("Clignote")
        assertEquals(0x8C00FF, ws.colors[2]); assertEquals(Lights.FX_BLINK, ws.fx[2]); assertEquals(setOf(2), ws.selected.toSet())
        c.pause().stop().destroy()
        c = Robolectric.buildActivity(LightsActivity::class.java).setup(); a = c.get(); a.tap("Atelier")
        assertEquals(0x8C00FF, a.workshop().colors[2]); assertEquals(Lights.FX_BLINK, a.workshop().fx[2])
        c.pause().stop().destroy()
    }
    /** Appareils qui se chevauchent : rangés en lignes, et chacun reste où on le dépose. */
    @Test fun devicesAreTidiedAndCanBeMoved() {
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get(); a.tap("Atelier")
        val ws = a.workshop(); val b = Bitmap.createBitmap(ws.width, ws.height, Bitmap.Config.ARGB_8888); ws.draw(Canvas(b))
        // le nom de la barre est au début de la deuxième ligne ; on la descend tout en bas
        val y0 = app.dpf(8f + 38 + 61 + 6 + 8 + 20); val x0 = app.dpf(90f)
        fun ev(act: Int, x: Float, y: Float) = ws.onTouchEvent(MotionEvent.obtain(0, 0, act, x, y, 0))
        ev(MotionEvent.ACTION_DOWN, x0, y0); ev(MotionEvent.ACTION_MOVE, x0 + 200, y0 + 60); ev(MotionEvent.ACTION_MOVE, x0 + 300, ws.height.toFloat()); ev(MotionEvent.ACTION_UP, x0 + 300, ws.height.toFloat())
        val saved = Lights.devices(app)
        assertEquals(listOf("Par 6", "Barre", "Lettre B"), saved.map { it.name }) // l'ordre du câble ne change pas
        assertEquals(1f, saved[1].y, 0.01f); assertEquals(0f, saved[0].y, 0.05f); assertTrue(saved[2].y in 0.2f..0.9f)
        shot(a, "atelier-deplace")
    }
    private val seen = HashSet<Int>()

    @Test fun fixtureShowsAsManyLedsAsTheRealOne() {
        for (n in listOf(1, 2, 4, 6, 7, 9)) assertEquals(n, FixtureArt.lenses(n).size)
        for (n in 1..64) FixtureArt.lenses(n).forEach { assertTrue(Math.hypot(it[0].toDouble(), it[1].toDouble()) + it[2] <= 1.0) }
        assertEquals("B", FixtureArt.letter("Lettre B")); assertEquals("L", FixtureArt.letter("Led1")); assertEquals("A", FixtureArt.letter(" "))
        assertNotNull(app.glowIcon(R.drawable.ic_music, -1, -1, 34))
    }
}
