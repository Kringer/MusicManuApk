package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.TextView
import org.junit.After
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

/** Télécommande des lumières : boutons tout prêts, appui et retour, bouton tenu, noir, modification, verrou. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RemoteTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun dev(id: String, n: Int, x: Float) = Lights.Device(id, id, if (n > 1) Lights.KIND_BAR else Lights.KIND_PAR, listOf("r", "g", "b"), n, x = x)

    @Before fun rig() {
        app.getSharedPreferences("settings", 0).edit().clear().putString("dmx_ip", "127.0.0.9").commit()
        Lights.saveDevices(app, listOf(dev("g", 1, 0.1f), dev("b", 6, 0.5f), dev("d", 1, 0.9f)))
        Lights.setEnabled(app, true); Remote.reset()
    }
    @After fun off() { Lights.setEnabled(app, false); Lights.Output.stop() }

    private val playing get() = Lights.Output.currentId
    private fun key(label: String) = Remote.keys(app).first { it.label == label }
    private fun settle() = ShadowLooper.idleMainLooper(500, TimeUnit.MILLISECONDS)
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun find(root: View, label: String) = all(root).last { it.contentDescription?.startsWith(label) == true && it.isShown }
    private fun Activity.find(label: String) = find(window.decorView, label)
    private fun Activity.tap(label: String) { find(label).performClick(); settle() }
    private fun Activity.shot(name: String) {
        val dir = System.getenv("SHOTS") ?: return
        val v = window.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
        File(dir, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun everyProposedButtonPlays() {
        val keys = Remote.keys(app)
        assertEquals(16, keys.size); assertEquals(16, keys.map { it.look }.toSet().size)
        assertTrue(keys.all { Lights.look(app, it.look) != null && it.note.isNotEmpty() })
        assertEquals(listOf("Flash"), keys.filter { it.hold }.map { it.label })
        assertEquals(keys, Remote.keys(app)) // relue, pas refaite
        // une seule lumière : pas de scénario, donc pas leurs boutons
        rig(); Lights.saveDevices(app, listOf(dev("seul", 1, 0.5f)))
        assertEquals(13, Remote.proposed(app).size)
    }

    @Test fun pressAgainGoesBackToWhatPlayedBefore() {
        Lights.play(app, "green"); val rouge = key("Rouge"); val feu = key("Feu")
        Remote.press(app, rouge); assertTrue(Remote.isLit(rouge))
        Remote.press(app, feu); assertTrue(Remote.isLit(feu)); assertFalse(Remote.isLit(rouge))
        Remote.press(app, feu); assertEquals("green", playing)
        // la page change la lumière entre-temps : c'est elle qu'on rend
        Remote.press(app, rouge); Lights.play(app, "pink"); Remote.press(app, feu); Remote.press(app, feu); assertEquals("pink", playing)
        // rien ne jouait : éteint
        Lights.Output.stop(); Remote.reset(); Remote.press(app, rouge); Remote.press(app, rouge); assertEquals(Lights.OFF, playing)
    }

    @Test fun heldFlashStopsWithTheFinger() {
        val rouge = key("Rouge"); val flash = key("Flash")
        Lights.play(app, "green"); Remote.press(app, rouge)
        Remote.hold(app, flash); assertEquals(flash.look, playing)
        Remote.release(app, flash); assertEquals(rouge.look, playing)
        Remote.press(app, rouge); assertEquals("green", playing) // le flash n'a pas fait oublier ce qui jouait avant
        Remote.release(app, flash); assertEquals("green", playing)
    }

    @Test fun darkThenRelight() {
        val rouge = key("Rouge"); val bleu = key("Bleu")
        Lights.play(app, "green"); Remote.press(app, rouge)
        Remote.dark(app, Lights.OFF); assertTrue(Remote.canRelight); Remote.dark(app, Lights.OFF); assertEquals(rouge.look, playing)
        Remote.dark(app, "off_2"); Remote.press(app, bleu); assertEquals(bleu.look, playing); assertFalse(Remote.canRelight)
        Remote.press(app, bleu); assertTrue("jamais de retour au noir", !Lights.isDark(playing))
    }

    @Test fun nothingIsSentWhenLightsAreOff() {
        Lights.setEnabled(app, false); Remote.press(app, key("Rouge")); Remote.hold(app, key("Flash")); assertNull(playing)
    }

    /** Les boutons voyagent dans une sauvegarde avec les lumières d'origine qu'ils citent. */
    @Test fun backupBringsTheLightsOfTheButtons() {
        val inc = mapOf<String, Any>(Remote.KEY to "[{\"look\":\"green\",\"label\":\"V\"}]", SettingsMerge.TABS to "[]")
        val cur = mapOf<String, Any>(SettingsMerge.SCENES to "[{\"id\":\"s1\",\"name\":\"À moi\"}]")
        val r = SettingsMerge.merge(cur, inc, replace = false, library = true, prefs = true, defaults = Lights.defaultLooks(), rigName = "x").settings
        assertEquals(inc[Remote.KEY], r[Remote.KEY]); assertTrue(r[SettingsMerge.SCENES].toString().contains("\"green\""))
    }

    private fun fullScreen(name: String) {
        val a = Robolectric.buildActivity(RemoteActivity::class.java).setup(); settle(); val act = a.get()
        act.tap("Rouge"); assertEquals(key("Rouge").look, playing); assertTrue(act.find("Rouge").isSelected)
        act.shot(name)
        // doigt posé, puis l'écran s'en va : le flash ne reste pas bloqué
        val grid = all(act.window.decorView).filterIsInstance<DragGridView>().single()
        grid.setSelection(Remote.keys(app).indexOf(key("Flash"))); settle() // sur un téléphone, il est plus bas
        val t = SystemClock.uptimeMillis()
        act.find("Flash").dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 5f, 5f, 0)); settle()
        assertEquals(key("Flash").look, playing)
        a.pause(); assertEquals(key("Rouge").look, playing); a.resume()
        act.tap("Verrouiller"); act.onBackPressed(); assertFalse(act.isFinishing)
        act.find("Appui long").performLongClick(); act.onBackPressed(); assertTrue(act.isFinishing)
        a.pause().stop().destroy()
    }
    @Test fun phone() = fullScreen("remote-tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-hdpi") fun tablet() = fullScreen("remote-tablette")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-hdpi") fun tabletWide() = fullScreen("remote-tablette-large")
    @Test @Config(qualifiers = "w740dp-h360dp-land-xhdpi") fun phoneWide() = fullScreen("remote-tel-large")

    private fun editInTab(name: String) {
        val c = Robolectric.buildActivity(LightsActivity::class.java).setup(); settle(); val act = c.get()
        act.tap("Télécommande"); act.shot("$name-onglet")
        act.tap("Modifier"); act.shot("$name-modifier")
        val view = all(act.window.decorView).filterIsInstance<RemoteView>().single()
        val grid = all(view).filterIsInstance<DragGridView>().single()
        fun click(i: Int) { grid.performItemClick(grid.getChildAt(i), i, i.toLong()); settle() }
        fun dlg() = ShadowDialog.getLatestDialog() as AlertDialog
        fun button(text: String) {
            var v: View? = all(dlg().window!!.decorView).filterIsInstance<TextView>().last { it.text.toString() == text && it.isShown }
            while (v != null && !v.isClickable) v = v.parent as? View // une ligne de liste : c'est elle qu'on touche
            v!!.performClick(); settle()
        }
        click(1) // Ambre
        val fields = all(dlg().window!!.decorView).filterIsInstance<EditText>()
        System.getenv("SHOTS")?.let { dir -> val v = dlg().window!!.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            File(dir, "$name-fiche.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        fields[0].setText("Slow"); fields[1].setText("Pour les slows")
        button("Enregistrer")
        assertEquals("Slow" to "Pour les slows", Remote.keys(app)[1].let { it.label to it.note })
        // déplacer, puis enlever
        grid.onMove!!(1, 0); grid.onDrop!!(); assertEquals(listOf("Slow", "Bleu"), Remote.keys(app).take(2).map { it.label })
        click(0); button("Enlever")
        assertEquals("Bleu", Remote.keys(app)[0].label); assertEquals(15, Remote.keys(app).size)
        // ajouter : la lumière d'abord, le nom suit
        act.tap("Ajouter"); button("Vert"); button("Enregistrer")
        assertEquals(Remote.Key("green", "Vert"), Remote.keys(app).last())
        act.tap("Modifier"); act.tap("Vert"); assertEquals("green", playing)
        c.pause().stop().destroy()
    }
    @Test fun editOnPhone() = editInTab("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-hdpi") fun editOnTablet() = editInTab("tablette")
}
