package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.SeekBar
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/** Atelier : annuler et rétablir, copier et coller, miroir, dégradé, variantes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkshopToolsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val red = 0xFF0000; private val blue = 0x0028FF; private val violet = 0x8C00FF; private val white = 0xFFFFFF
    private fun dev(id: String, n: Int, x: Float, y: Float = 0.5f) = Lights.Device(id, id, if (n > 1) Lights.KIND_BAR else Lights.KIND_PAR, listOf("r", "g", "b"), n, x = x, y = y)

    /** Branchés dans un autre ordre que leur place : LED 0 à droite, 1 à 4 au milieu, 5 à gauche. */
    @Before fun rig() {
        app.getSharedPreferences("settings", 0).edit().clear().putBoolean("dmx_pack_seqs", true).putBoolean("dmx_pack_tabs", true).putBoolean("dmx_pack2_seqs", true).putBoolean("dmx_pack2_tabs", true).commit()
        app.getSharedPreferences("atelier", 0).edit().clear().commit()
        Lights.saveDevices(app, listOf(dev("Droite", 1, 0.9f), dev("Barre", 4, 0.5f), dev("Gauche", 1, 0.1f, 0.55f)))
        Lights.saveScenes(app, listOf(Lights.Scene("vert", "Vert", 0, 255, 0)))
        Lights.saveSequences(app, listOf(Lights.Sequence("alterne", "Alterne", steps = mutableListOf(Lights.Step("vert", 2f)))))
    }

    @Test fun ledsAreRankedByTheirPlace() {
        assertEquals(listOf(listOf(5, 1, 2, 3, 4, 0)), WorkshopTools.rows(Lights.rig(app)))
        val two = listOf(dev("Haut", 2, 0.5f, 0.1f), dev("Bas", 3, 0.5f, 0.9f))
        assertEquals(listOf(listOf(0, 1), listOf(2, 3, 4)), WorkshopTools.rows(Lights.buildRig(two, 0)))
    }

    @Test fun mirrorKeepsTheMiddle() {
        val r = listOf(10, 11, 12, 13, 14)
        assertEquals(mapOf(13 to 11, 14 to 10), WorkshopTools.mirror(r, WorkshopTools.LEFT_TO_RIGHT))
        assertEquals(mapOf(10 to 14, 11 to 13), WorkshopTools.mirror(r, WorkshopTools.RIGHT_TO_LEFT))
        assertEquals(mapOf(10 to 14, 11 to 13, 13 to 11, 14 to 10), WorkshopTools.mirror(r, WorkshopTools.SWAP))
    }

    @Test fun variantsKeepWhitesAndDarkLeds() {
        assertEquals(listOf(0x0000FF, white, 0, 0x0000FF), WorkshopTools.recolor(intArrayOf(red, white, 0, red), 0x0000FF).toList())
        assertEquals(listOf(red, red), WorkshopTools.recolor(intArrayOf(white, white), red).toList())
        assertEquals(0x800000, WorkshopTools.brighten(red, 0.5f)); assertEquals(0, WorkshopTools.brighten(0, 2f)); assertEquals(red, WorkshopTools.brighten(red, 2f))
        var c = red; repeat(20) { c = WorkshopTools.brighten(c, 0.6f) }; assertTrue(c != 0) // jamais éteinte
    }

    private fun settle() = ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun tap(root: View, label: String) { val v = all(root).filter { it.contentDescription == label && it.isShown }; assertTrue(label, v.isNotEmpty()); v.last().performClick(); settle() }
    private fun Activity.tap(label: String) = tap(window.decorView, label)
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun inDialog(label: String) = tap(dialog().window!!.decorView, label)
    private fun button(b: Int) { dialog().getButton(b).performClick(); settle() }
    private fun Activity.undo() { Shadows.shadowOf(this).clickMenuItem(9011); settle() }
    private fun Activity.redo() { Shadows.shadowOf(this).clickMenuItem(9012); settle() }
    private fun shot(v: View, name: String) { settle(); File("build/captures").mkdirs()
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b)); File("build/captures/outils-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }

    private fun story(name: String) {
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get(); a.tap("Atelier")
        val ws = all(a.window.decorView).filterIsInstance<WorkshopView>().single()
        fun sel(vararg g: Int) { ws.selected.clear(); ws.selected.addAll(g.toList()) }
        fun colors() = ws.colors.toList()
        val none = List(6) { 0 }
        a.undo(); assertEquals(none, colors()) // rien à annuler
        sel(1); a.tap("Rouge"); a.tap("Effets"); a.tap("Clignote"); sel(2); a.tap("Couleurs"); a.tap("Violet")
        a.undo(); assertEquals(0, ws.colors[2]); a.undo(); assertEquals(Lights.FX_FIXED, ws.fx[1]); a.redo(); assertEquals(Lights.FX_BLINK, ws.fx[1]); a.redo(); assertEquals(violet, ws.colors[2])
        // le curseur de vitesse ne fait qu'une étape
        sel(1); a.tap("Effets"); val bar = all(a.window.decorView).filterIsInstance<SeekBar>().first { it.isShown && it.max == 9 }
        for (p in listOf(6, 7, 8)) Shadows.shadowOf(bar).onSeekBarChangeListener.onProgressChanged(bar, p, true)
        assertEquals(9, ws.speed[1]); a.undo(); assertEquals(5, ws.speed[1]); a.redo()

        // copier la barre à gauche et à droite, avec effet et vitesse ; le motif se répète
        a.tap("Outils"); shot(a.window.decorView, name)
        a.tap("Coller"); sel(1, 2); a.tap("Copier"); sel(0, 3, 4, 5); a.tap("Coller")
        assertEquals(listOf(red, red, violet, violet, red, violet), colors()); assertEquals(Lights.FX_BLINK, ws.fx[4]); assertEquals(9, ws.speed[0])
        // miroir de tout le montage, de gauche (LED 6) à droite (LED 1)
        sel(); a.tap("Miroir"); dialog().listView.performItemClick(null, 0, 0L); settle()
        assertEquals(listOf(violet, red, violet, violet, red, violet), colors())
        a.undo(); assertEquals(red, ws.colors[0])

        // dégradé sur la barre seulement ; annulé, il ne laisse rien
        val was = colors(); sel(1, 2, 3, 4); a.tap("Dégradé"); inDialog("Gauche : bleu"); inDialog("Droite : rouge"); shot(dialog().window!!.decorView, "$name-degrade")
        assertEquals(blue, ws.colors[1]); assertEquals(red, ws.colors[4]); assertEquals(was[0], ws.colors[0]); button(AlertDialog.BUTTON_NEGATIVE); assertEquals(was, colors())
        a.tap("Dégradé"); inDialog("Droite : blanc"); button(AlertDialog.BUTTON_POSITIVE); assertEquals(white, ws.colors[4]); a.undo(); assertEquals(was, colors()); a.redo()

        // enregistrée, puis en bleu : une autre création, l'originale ne bouge pas
        a.tap("Réglages"); a.tap("Enregistrer"); all(dialog().window!!.decorView).filterIsInstance<EditText>().single().setText("Refrain"); button(AlertDialog.BUTTON_POSITIVE)
        val first = Lights.scenes(app).single { it.name == "Refrain" }; val saved = first.signature()
        a.tap("Outils"); a.tap("Variantes"); shot(dialog().window!!.decorView, "$name-variantes"); inDialog("En vert"); inDialog("Plus doux")
        assertTrue(ws.fx.none { it == Lights.FX_BLINK }); button(AlertDialog.BUTTON_NEUTRAL)
        assertEquals("Refrain (doux)", all(dialog().window!!.decorView).filterIsInstance<EditText>().single().text.toString()); button(AlertDialog.BUTTON_POSITIVE)
        assertEquals(saved, Lights.scenes(app).single { it.id == first.id }.signature()); assertEquals(1, Lights.scenes(app).count { it.name == "Refrain (doux)" })
        // deux pas en arrière : c'est de nouveau l'originale, déjà enregistrée
        a.undo(); a.undo(); assertEquals(first.pattern, colors())
        a.tap("Réglages"); a.tap("Enregistrer"); button(AlertDialog.BUTTON_POSITIVE); assertEquals(3, Lights.scenes(app).size) // remplacée, pas ajoutée

        // une LED qui joue un enchaînement le garde ; une ambiance devient un dessin
        sel(0); a.tap("Ambiances"); a.tap("Enchaînement"); inDialog("Alterne"); sel(5); a.tap("Ambiance"); inDialog("Vert")
        a.tap("Outils"); a.tap("Variantes"); inDialog("Plus rapide"); assertEquals("alterne", ws.looks[0]); assertNull(ws.looks[5]); assertEquals(0x00FF00, ws.colors[5]); assertEquals(7, ws.speed[5])
        button(AlertDialog.BUTTON_POSITIVE); a.undo(); assertEquals("vert", ws.looks[5]); assertFalse(a.isFinishing)
    }
    @Test fun musicSettingsAreSaved() {
        // réglages gardés, et absents du fichier quand ils sont ceux d'origine
        val s = Lights.Scene("m", "M", 1, 2, 3, effect = Lights.FX_MUSIC, pattern = listOf(1, 2), mic = Lights.Mic(4, 7), ledMic = mapOf(1 to Lights.Mic(0, 10)))
        val r = Lights.Scene.from(org.json.JSONObject(s.signature()))
        assertEquals(Lights.Mic(4, 7), r.micAt(0)); assertEquals(Lights.Mic(0, 10), r.micAt(3)); assertEquals(s.signature(), r.copy().signature())
        assertFalse("mic" in Lights.Scene("m", "M", 1, 2, 3).signature())
    }

    /** Effet musique : ses réglages n'apparaissent qu'avec lui, valent pour les LED choisies, s'annulent et s'enregistrent. */
    private fun music(name: String) {
        Lights.saveScenes(app, listOf(Lights.Scene("son", "Au son", 0, 255, 0, effect = Lights.FX_MUSIC, speed = 8, mic = Lights.Mic(2, 5))))
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        var n = 0 // un micro qui entend des coups forts entre des silences
        org.robolectric.shadows.ShadowAudioRecord.setSource(object : org.robolectric.shadows.ShadowAudioRecord.AudioRecordSource {
            override fun readInShortArray(a: ShortArray, off: Int, size: Int, blocking: Boolean): Int { Thread.sleep(5); a.fill(if (n++ % 4 == 3) 20000 else 50, off, off + size); return size }
        })
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get(); a.tap("Atelier")
        val ws = all(a.window.decorView).filterIsInstance<WorkshopView>().single()
        fun sel(vararg g: Int) { ws.selected.clear(); ws.selected.addAll(g.toList()); ws.onSelection() }
        fun bar(l: String) = all(a.window.decorView).filterIsInstance<SeekBar>().singleOrNull { it.isShown && it.contentDescription == l }
        fun slide(l: String, p: Int) { val b = bar(l)!!; Shadows.shadowOf(b).onSeekBarChangeListener.onProgressChanged(b, p, true); settle() }
        val gate = "Seuil (ignorer les petits sons)"; val fall = "Retombée après un coup"
        sel(1, 2); a.tap("Rouge"); a.tap("Effets"); a.tap("Clignote"); assertNull(bar(gate)); assertTrue(bar("Vitesse") != null)
        a.tap("Musique"); assertTrue(bar("Sensibilité à la musique") != null)
        slide(gate, 3); slide(gate, 6); slide(fall, 7)
        assertEquals(Lights.Mic(6, 8), ws.mic[1]); assertEquals(Lights.Mic(), ws.mic[3])
        a.undo(); assertEquals(Lights.Mic(6), ws.mic[2]); a.undo(); assertEquals(Lights.Mic(), ws.mic[2]); a.redo(); a.redo()
        sel(3); a.tap("Arc-en-ciel"); assertNull(bar(gate)); a.tap("Musique"); slide(fall, 0) // une autre LED, d'autres réglages
        // le micro est écouté dès que son niveau est à l'écran, même sans lumières ; plus du tout dans un autre onglet
        sel(1, 2); settle(); Thread.sleep(300); assertTrue(Sound.available); assertTrue(Sound.level > 0.5f); shot(a.window.decorView, "musique-$name")
        a.tap("Couleurs"); Thread.sleep(200); assertFalse(Sound.available)
        sel(3); a.tap("Réglages"); a.tap("Enregistrer"); all(dialog().window!!.decorView).filterIsInstance<EditText>().single().setText("Batterie"); button(AlertDialog.BUTTON_POSITIVE)
        val s = Lights.scenes(app).single { it.name == "Batterie" }; assertEquals(Lights.Mic(6, 8), s.micAt(1)); assertEquals(Lights.Mic(0, 1), s.micAt(3))
        // une LED qui joue une ambiance au son : ses réglages s'affichent, et se retouchent
        sel(5); a.tap("Ambiances"); a.tap("Ambiance"); inDialog("Au son"); a.tap("Effets"); assertEquals(2, bar(gate)!!.progress); slide(gate, 4)
        assertNull(ws.looks[5]); assertEquals(Lights.Mic(4, 5), ws.mic[5]); assertEquals(8, ws.speed[5])
    }
    @Test fun musicPhone() = music("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun musicTablet() = music("tablette")
    @Test fun phone() = story("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun tablet() = story("tablette")
}
