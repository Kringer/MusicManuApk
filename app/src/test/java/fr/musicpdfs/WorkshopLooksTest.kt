package fr.musicpdfs

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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

/** Atelier : une ambiance, un scénario ou un enchaînement sur un seul appareil (ou quelques LED), enregistré puis rouvert. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkshopLooksTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun dev(id: String, n: Int, x: Float, head: String = "", tail: String = "") =
        Lights.Device(id, id, if (n > 1) Lights.KIND_BAR else Lights.KIND_PAR, listOf("r", "g", "b"), n, x = x, head = Lights.parseRoles(head), tail = Lights.parseRoles(tail))
    private fun scene(id: String, c: Int, fx: String = Lights.FX_FIXED) = Lights.Scene(id, id, c shr 16 and 255, c shr 8 and 255, c and 255, effect = fx)

    /** LED 1 : Par ; LED 2 à 5 : Barre (canaux 4 à 17 : intensité, 4 × RVB, strobo) ; LED 6 : Lettre. */
    @Before fun rig() {
        app.getSharedPreferences("settings", 0).edit().clear().putBoolean("dmx_pack_seqs", true).putBoolean("dmx_pack_tabs", true).putBoolean("dmx_pack2_seqs", true).putBoolean("dmx_pack2_tabs", true).commit()
        Lights.saveDevices(app, listOf(dev("Par", 1, 0.1f), dev("Barre", 4, 0.5f, "dim", "strobe"), dev("Lettre", 1, 0.9f)))
        Lights.saveScenes(app, listOf(scene("rouge", 0xFF0000), scene("vert", 0x00FF00), scene("bleu", 0x0000FF)))
        Lights.saveSequences(app, listOf(Lights.Sequence("alterne", "Alterne", steps = mutableListOf(Lights.Step("rouge", 2f), Lights.Step("bleu", 2f)))))
        Lights.saveScenarios(app, listOf(Lights.Scenario("trio", "Trio", linkedMapOf("Par" to "rouge", "Barre" to "vert", "Lettre" to "bleu"))))
    }
    /** Couleur de chaque LED sur le câble DMX. */
    private fun leds(l: Lights.Look, t: Double): List<Int> {
        val f = l.frame(t, Lights.rig(app), 100)[0]!!.map { it.toInt() and 255 }
        return listOf(0, 4, 7, 10, 13, 17).map { (f[it] shl 16) or (f[it + 1] shl 8) or f[it + 2] }
    }

    @Test fun oneDevicePlaysASavedLookAndTheOthersKeepTheirDrawing() {
        val white = 0xFFFFFF; val red = 0xFF0000; val blue = 0x0000FF; val green = 0x00FF00
        val base = Lights.Scene("drawing", "", 255, 255, 255, pattern = listOf(white, 1, 2, 3, 4, white), chain = true)
        fun play(vararg parts: Pair<String, String>) = Lights.resolve(app, Lights.Scenario("x", "x", linkedMapOf(*parts), base = base))
        val seq = play("Barre" to "alterne")
        assertTrue(seq.animated)
        assertEquals(listOf(white, red, red, red, red, white), leds(seq, 1.0)); assertEquals(listOf(white, blue, blue, blue, blue, white), leds(seq, 3.0))
        assertEquals(255, seq.frame(1.0, Lights.rig(app), 100)[0]!![3].toInt() and 255) // intensité générale de la barre
        assertEquals(listOf(white, 1, blue, 3, 4, white), leds(play(Lights.segKey("Barre", 1) to "alterne"), 3.0)) // une seule LED
        assertEquals(listOf(red, 1, 2, 3, 4, blue), leds(play("Par" to "trio", "Lettre" to "trio"), 0.0)) // chacun son rôle
        assertEquals(listOf(white, 1, 2, 3, 4, green), leds(play("Lettre" to "vert"), 0.0))
        // rejoué à l'intérieur d'un autre : le dessin reste à sa place
        Lights.saveScenarios(app, Lights.scenarios(app) + Lights.Scenario("dessin", "Dessin", linkedMapOf("Par" to "vert"), base = base))
        assertEquals(listOf(white, 1, 2, 3, 4, white), leds(play("Barre" to "dessin"), 0.0))
        val copy = Lights.scenarios(app).last(); assertEquals(base.signature(), copy.base!!.signature()); assertNotNull(Lights.swatch(app, "dessin"))
    }

    @Test fun looksThatContainEachOtherDoNotLoop() {
        Lights.saveScenarios(app, listOf(Lights.Scenario("a", "A", linkedMapOf("Par" to "s", "Lettre" to "rouge")), Lights.Scenario("b", "B", linkedMapOf("Par" to "a", "Barre" to "b"))))
        Lights.saveSequences(app, listOf(Lights.Sequence("s", "S", steps = mutableListOf(Lights.Step("b", 1f), Lights.Step("bleu", 1f)))))
        assertTrue(Lights.uses(app, "a", "bleu")); assertTrue(Lights.uses(app, "s", "a")); assertFalse(Lights.uses(app, "a", "vert"))
        for (id in listOf("a", "b", "s")) { Lights.look(app, id)!!.frame(0.5, Lights.rig(app), 100); Lights.swatch(app, id) }
        assertEquals(0xFF0000, leds(Lights.look(app, "a")!!, 0.0)[5])
    }

    // ---------- à l'écran ----------
    private fun settle() = ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun tap(root: View, label: String) { all(root).last { it.contentDescription == label && it.isShown }.performClick(); settle() }
    private fun Activity.tap(label: String) = tap(window.decorView, label)
    private fun dialog() = ShadowDialog.getLatestDialog().window!!.decorView
    private fun shot(v: View, name: String) { settle(); File("build/captures").mkdirs()
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b)); File("build/captures/looks-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    private fun Activity.ws() = all(window.decorView).filterIsInstance<WorkshopView>().single()
    private fun save(a: Activity, name: String?, button: Int = android.app.AlertDialog.BUTTON_POSITIVE) {
        a.tap("Enregistrer"); val d = ShadowDialog.getLatestDialog() as android.app.AlertDialog
        if (name != null) all(d.window!!.decorView).filterIsInstance<EditText>().single().setText(name)
        d.getButton(button).performClick(); settle()
    }

    private fun wholeStory(shots: String) {
        Lights.setEnabled(app, true)
        var c = Robolectric.buildActivity(LightsActivity::class.java).setup(); var a = c.get(); a.tap("Atelier"); shot(a.window.decorView, "$shots-vide")
        var ws = a.ws()
        ws.selected.add(0); a.tap("Violet")
        // le nom de la barre choisit ses quatre LED
        ws.selected.clear()
        val step = app.dpf(6f); var y = 0f
        while (ws.selected != setOf(1, 2, 3, 4) && y < ws.height) { var x = step
            while (ws.selected != setOf(1, 2, 3, 4) && x < ws.width) { ws.selected.clear()
                for (e in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) ws.onTouchEvent(MotionEvent.obtain(0, 0, e, x, y, 0)); x += step * 4 }
            y += step }
        assertEquals(setOf(1, 2, 3, 4), ws.selected.toSet())
        a.tap("Ambiances"); a.tap("Enchaînement"); shot(dialog(), "$shots-choix-enchainement"); tap(dialog(), "Alterne")
        assertEquals(listOf(null, "alterne", "alterne", "alterne", "alterne", null), ws.looks.toList())
        ws.selected.clear(); ws.selected.add(5); a.tap("Scénario"); shot(dialog(), "$shots-choix-scenario"); tap(dialog(), "Trio")
        shot(a.window.decorView, shots)
        assertEquals("workshop", Lights.Output.currentId)
        a.tap("Réglages"); save(a, "Ma création")
        val t = Lights.scenarios(app).single { it.name == "Ma création" }
        assertEquals(mapOf("Barre" to "alterne", "Lettre" to "trio"), t.parts)
        assertEquals(listOf(0x8C00FF, 0xFF0000, 0xFF0000, 0xFF0000, 0xFF0000, 0x0000FF), leds(Lights.look(app, t.id)!!, 0.5))

        // l'atelier vidé, puis la création rouverte
        c.pause().stop().destroy(); app.getSharedPreferences("atelier", 0).edit().clear().commit()
        c = Robolectric.buildActivity(LightsActivity::class.java).setup(); a = c.get(); a.tap("Atelier"); ws = a.ws(); a.tap("Réglages")
        assertTrue(ws.colors.all { it == 0 } && ws.looks.all { it == null })
        a.tap("Ouvrir"); shot(dialog(), "$shots-ouvrir"); tap(dialog(), "Ma création")
        assertEquals(0x8C00FF, ws.colors[0]); assertEquals(listOf(null, "alterne", "alterne", "alterne", "alterne", "trio"), ws.looks.toList())
        // elle ne peut pas se contenir elle-même
        ws.selected.add(0); a.tap("Ambiances"); a.tap("Scénario")
        assertTrue(all(dialog()).none { it.contentDescription == "Ma création" }); ShadowDialog.getLatestDialog().dismiss()

        // une ambiance posée puis retouchée devient un dessin ; plus rien d'enregistré dedans : c'est une ambiance, même identifiant
        a.tap("Ambiance"); tap(dialog(), "vert"); assertEquals("vert", ws.looks[0])
        a.tap("Effets"); a.tap("Clignote"); assertNull(ws.looks[0]); assertEquals(0x00FF00, ws.colors[0]); assertEquals(Lights.FX_BLINK, ws.fx[0])
        ws.selected.addAll(0..5); a.tap("Ambiances"); a.tap("Retirer des LED choisies"); assertTrue(ws.looks.all { it == null })
        a.tap("Réglages"); save(a, null)
        assertTrue(Lights.scenarios(app).none { it.id == t.id }); assertEquals("Ma création", Lights.scenes(app).single { it.id == t.id }.name)

        // fermé sans enregistrer : le dessin en cours est encore là
        ws.selected.clear(); ws.selected.add(0); a.tap("Ambiances"); a.tap("Enchaînement"); tap(dialog(), "Alterne")
        c.pause().stop().destroy(); c = Robolectric.buildActivity(LightsActivity::class.java).setup(); a = c.get(); a.tap("Atelier")
        assertEquals("alterne", a.ws().looks[0])
        c.pause().stop().destroy(); Lights.setEnabled(app, false)
    }
    @Test fun phone() = wholeStory("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun tablet() = wholeStory("tablette")
}
