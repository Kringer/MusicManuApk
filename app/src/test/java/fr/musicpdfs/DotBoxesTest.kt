package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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

/** Cases à cocher de l'écran Lumières : ce qui est montré dans le lecteur. Captures dans build/captures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DotBoxesTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun settle() = ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun Activity.boxes() = all(window.decorView).filterIsInstance<CheckBox>().filter { it.isShown }
    private fun Activity.rows() = boxes().drop(1)
    /** La ligne « Afficher dans le lecteur », en haut de la liste. */
    private fun Activity.head() = boxes().first()
    private fun Activity.tapHead() { (head().parent as View).performClick(); settle() }
    private fun Activity.tab(i: Int) { all(window.decorView).filterIsInstance<FolderTabs>().first { it.isShown }.select(i); settle() }
    private fun answer(button: Int) { (ShadowDialog.getLatestDialog() as AlertDialog).getButton(button).performClick(); settle() }
    private fun shot(a: Activity, name: String) {
        settle(); val v = a.window.decorView; File("build/captures").mkdirs()
        a.boxes().first().let { b -> b.requestRectangleOnScreen(android.graphics.Rect(0, 0, b.width, v.height / 2), true) }; settle()
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b)); File("build/captures/cases-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    }

    @Before fun rig() {
        app.getSharedPreferences("settings", 0).edit().clear().commit()
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par 6", Lights.KIND_PAR, listOf("r", "g", "b"), 6, x = 0.2f),
            Lights.Device("a", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 1, x = 0.6f)))
    }
    private fun open() = Robolectric.buildActivity(LightsActivity::class.java).setup().get().also { settle() }

    private fun check(kind: Int, a: Activity) {
        a.tab(kind)
        Lights.setDots(app, kind, false); a.recreateLists(); a.tab(kind)
        assertEquals(Lights.dotStates(app, kind).size, a.rows().size)
        val box = a.rows()[1]
        box.performClick(); a.rows()[2].performClick(); settle()
        assertSame("la liste ne bouge pas", box, a.rows()[1])
        assertEquals(2, Lights.dotStates(app, kind).count { it })
        assertEquals(2, Lights.dotTabs(app)[kind].sumOf { it.second.size })
        // choix partiel : on demande avant de le remplacer
        a.tapHead(); answer(AlertDialog.BUTTON_NEUTRAL)
        assertEquals(2, Lights.dotStates(app, kind).count { it })
        a.tapHead(); answer(AlertDialog.BUTTON_POSITIVE)
        assertTrue(Lights.dotStates(app, kind).all { it } && a.boxes().all { it.isChecked })
        a.tapHead() // tout est coché : tout décocher d'un appui
        assertTrue(Lights.dotStates(app, kind).none { it } && a.boxes().none { it.isChecked })
    }
    /** Comme au retour d'un autre écran. */
    private fun Activity.recreateLists() { LightsActivity::class.java.getDeclaredMethod("refreshLooks").apply { isAccessible = true }.invoke(this); settle() }

    @Test fun scenes() = check(0, open())
    @Test fun scenarios() = check(1, open())
    @Test fun sequences() = check(2, open())

    @Test fun editingKeepsTheTick() {
        val a = open(); Lights.setDots(app, 0, false); a.recreateLists()
        val box = a.rows().first(); box.performClick(); settle()
        (box.parent as View).performClick(); settle() // ouvre l'ambiance
        answer(AlertDialog.BUTTON_POSITIVE)
        assertEquals(1, Lights.dotStates(app, 0).count { it })
    }

    /** Étape d'un enchaînement : choix rangés par onglets et par groupes, sans enchaînement ni « ne rien changer ». */
    private fun step(name: String) {
        val a = open(); a.tab(2); val q = Lights.sequences(app).first(); val t = Lights.scenarios(app).first()
        (a.rows().first().parent as View).performClick(); settle()
        val editor = ShadowDialog.getLatestDialog()
        fun texts() = all(ShadowDialog.getLatestDialog().window!!.decorView).filterIsInstance<android.widget.TextView>().filter { it.isShown }
        fun openStep() { (all(editor.window!!.decorView).first { it is android.widget.TextView && it.text.startsWith("1. ") }.parent as View).performClick(); settle() }
        fun tap(s: String) { texts().first { it.contentDescription == s }.performClick(); settle() }
        openStep()
        assertTrue(texts().any { it.text.startsWith("Couleurs fixes (") } && texts().any { it.text.startsWith("Avec effets (") })
        assertTrue(texts().none { it.text == "Enchaînements" || it.text.startsWith("Ne rien changer") })
        dialogShot("$name-etape-ambiances"); tap("Scénarios"); dialogShot("$name-etape-scenarios")
        (texts().first { it.text == t.name }.parent as View).performClick(); settle()
        openStep(); assertTrue("rouvre sur l'onglet du choix", texts().any { it.text == t.name })
        answer(AlertDialog.BUTTON_NEGATIVE)
        assertEquals(q.steps.size, Lights.sequences(app).first { it.id == q.id }.steps.size)
    }
    private fun dialogShot(name: String) { val v = ShadowDialog.getLatestDialog().window!!.decorView; settle(); File("build/captures").mkdirs()
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b)); File("build/captures/cases-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    @Test fun stepPhone() = step("tel")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun stepTablet() = step("tablette")

    private fun shots(name: String) { val a = open(); for (i in 0..2) { a.tab(i); a.rows()[1].performClick(); shot(a, "$name-$i") } }
    @Test fun phone() = shots("tel")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun tablet() = shots("tablette")
}
