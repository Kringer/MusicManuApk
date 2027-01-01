package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ListView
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

/** Lumières de tout un set : plan, plusieurs titres à la fois, préremplissage, et création de l'atelier posée sur un titre. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h740dp-port-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SetLightsTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private lateinit var sl: Setlist
    private val names = listOf("Johnny B. Goode", "Jolene", "Folsom Prison Blues", "Un titre très long pour voir où il se coupe sur un téléphone", "Hey Joe", "Rappel")

    @Before fun seed() {
        app.getSharedPreferences("settings", 0).edit().clear().commit(); app.getSharedPreferences("atelier", 0).edit().clear().commit()
        Store.init(app); Store.setlists.map { it.id }.forEach { Store.deleteSetlist(it) }; Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        Lights.saveDevices(app, listOf(Lights.Device("p", "Par", Lights.KIND_PAR, listOf("r", "g", "b"), 1, x = 0.1f),
            Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), 4, x = 0.5f), Lights.Device("l", "Lettre", Lights.KIND_LETTERS, listOf("r", "g", "b"), 1, x = 0.9f)))
        names.forEachIndexed { i, t -> Song("s$i", t, "png").also { Store.file(it).writeBytes(ByteArray(100)); Store.saveSong(it) } }
        sl = Store.createSetlist("Fête de la musique", names.indices.map { "s$it" })
    }
    private fun song(i: Int) = Store.song("s$i")!!
    private fun cfg(i: Int, set: String? = sl.id) = Lights.configFor(app, song(i), set)
    private fun light(i: Int) = cfg(i).song

    // ---------- calcul ----------

    @Test fun neighboursNeverShareALight() {
        val ch = mapOf("a" to listOf("x", "y"), "b" to listOf("x"))
        assertEquals(listOf("x", "y", "x", null, "y"), SetLights.pick(listOf("a", "a", "a", null, "a"), List(5) { null }, ch))
        // un titre gardé : ses deux voisins évitent sa lumière
        assertEquals(listOf("y", null, "y"), SetLights.pick(listOf("a", "a", "a"), listOf(null, "x", null), ch))
        assertEquals(listOf("x", "x"), SetLights.pick(listOf("b", "b"), listOf(null, null), ch)) // une seule possible
        assertEquals(listOf<String?>(null), SetLights.pick(listOf("inconnu"), listOf(null), ch))
    }

    @Test fun fillKeepsWhatIsChosenAndEveryLightExists() {
        for ((i, s) in listOf("rock", "ballad", "blues", "pop", null, "final").withIndex()) SetLights.setStyle(app, "s$i", SetLights.STYLES.firstOrNull { it.key == s })
        Lights.save(app, "s1", Lights.Config("off").apply { pages[2] = "red" }) // réglé dans la bibliothèque
        val done = SetLights.fill(app, sl.songIds.map { Store.song(it)!! }, sl.id, false)
        assertEquals(listOf("s0", "s2", "s3", "s5"), done.map { it.id })
        assertEquals("off", light(1)); assertNull(light(4))
        for (i in listOf(0, 2, 3, 5)) assertTrue(light(i), Lights.look(app, light(i)) != null)
        assertTrue(cfg(0, null).isEmpty()) // la bibliothèque ne change pas
        SetLights.fill(app, sl.songIds.map { Store.song(it)!! }, sl.id, true)
        assertTrue(light(1) != "off" && Lights.look(app, light(1)) != null); assertEquals("red", cfg(1).pages[2]); assertEquals("off", cfg(1, null).song)
        assertNull(light(4))
    }

    @Test fun aTitlePutBackTakesTheLibraryLights() {
        Lights.saveFor(app, song(0), sl.id, Lights.Config("red").apply { pages[1] = "green" })
        Lights.save(app, "s0", Lights.Config("blue"))
        sl.songIds.add(sl.songIds.removeAt(0)); Store.saveSetlist(sl) // changer l'ordre ne change rien
        assertEquals("red", light(0))
        Store.addToSetlist(sl, listOf("s0"), 0) // présent deux fois : en retirer un ne change rien non plus
        assertEquals("red", light(0))
        Store.removeFromSetlist(sl, 0); assertEquals("red", light(0))
        Store.removeFromSetlist(sl, sl.songIds.indexOf("s0")); assertFalse(Lights.hasSetlistConfig(app, sl.id, "s0"))
        Store.addToSetlist(sl, listOf("s0"))
        assertEquals("s0", sl.songIds.last()); assertEquals("blue", light(0)); assertTrue(cfg(0).pages.isEmpty())
    }

    @Test fun lightsLeftByAnOldVersionAreForgottenWhenAdding() {
        sl.songIds.remove("s1"); Store.saveSetlist(sl) // retiré avant la v11.5 : ses lumières étaient restées
        Lights.saveFor(app, song(1), sl.id, Lights.Config("red")); Lights.save(app, "s1", Lights.Config("blue"))
        val other = Store.createSetlist("Autre", listOf("s1")); Lights.saveFor(app, song(1), other.id, Lights.Config("green"))
        Store.addToSetlist(sl, listOf("s1"))
        assertEquals("blue", light(1)); assertEquals("green", cfg(1, other.id).song) // les autres setlists ne bougent pas
    }

    @Test fun everyStyleHasLightsOnAnyRig() {
        for (devs in listOf(listOf(Lights.Device("x", "Seul", Lights.KIND_PAR, listOf("r", "g", "b"), 1)), Lights.devices(app))) {
            Lights.saveDevices(app, devs); val c = LightsPack.choices(app)
            for (s in SetLights.STYLES) { assertTrue(s.key, c[s.key]!!.size >= 2); LightsPack.provide(app, c[s.key]!!).forEach { assertTrue(it, Lights.look(app, it) != null) } }
        }
    }

    @Test fun titleLightReplacesTheFirstPageOnly() {
        Lights.save(app, "s0", Lights.Config("red").apply { pages[0] = "blue"; pages[3] = "green" })
        SetLights.setTitleLight(app, song(0), sl.id, "pink")
        assertEquals("pink", Lights.sceneIdFor(app, cfg(0), 0)); assertEquals("green", Lights.sceneIdFor(app, cfg(0), 3))
    }

    @Test fun styleTravelsWithTheLibrary() { SetLights.setStyle(app, "s0", SetLights.STYLES[1]); assertTrue(SettingsMerge.isSongKey("dmx_style_s0"))
        assertTrue(app.getSharedPreferences("settings", 0).contains("dmx_style_s0")) }

    // ---------- à l'écran ----------
    private fun settle() = ShadowLooper.idleMainLooper(400, TimeUnit.MILLISECONDS)
    private fun all(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { all(v.getChildAt(it)) } else emptyList()
    private fun tap(root: View, label: String) { val v = all(root).filter { it.contentDescription == label && it.isShown }; assertTrue(label, v.isNotEmpty()); v.last().performClick(); settle() }
    private fun Activity.tap(label: String) = tap(window.decorView, label)
    private fun dialog() = ShadowDialog.getLatestDialog() as AlertDialog
    private fun item(i: Int) { val l = dialog().listView; l.performItemClick(null, i, i.toLong()); settle() }
    private fun items() = dialog().listView.adapter.let { a -> (0 until a.count).map { a.getItem(it).toString() } }
    private fun shot(v: View, name: String) { settle(); File("build/captures").mkdirs()
        Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { b -> v.draw(Canvas(b)); File("build/captures/set-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
    /** Choisit une lumière dans la fenêtre ouverte, par son nom. */
    private fun pickLight(name: String) { val t = all(dialog().window!!.decorView).filterIsInstance<android.widget.TextView>().first { it.text.toString().startsWith(name) }
        (t.parent as View).performClick(); settle() }
    private fun menu(a: Activity, id: Int) = Shadows.shadowOf(a).clickMenuItem(id).also { settle() }

    private fun scroll(a: Activity, i: Int) { all(a.window.decorView).filterIsInstance<ListView>().first().setSelection(i); settle() }

    private fun plan(name: String) {
        val set = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get()
        shot(set.window.decorView, "$name-setlist"); set.tap("Lumières du set")
        assertEquals(SetLightsActivity::class.java.name, Shadows.shadowOf(set).nextStartedActivity.component!!.className)
        Lights.setBpm(app, "s0", 168)
        val a = Robolectric.buildActivity(SetLightsActivity::class.java, Intent().putExtra(SetLightsActivity.EXTRA_ID, sl.id)).setup().get()
        shot(a.window.decorView, "$name-vide")
        a.tap("Johnny B. Goode"); pickLight("Rouge"); val red = light(0)!!; assertEquals("Rouge", Lights.sceneLabel(app, red))
        assertTrue(cfg(0, null).isEmpty())
        // plusieurs titres d'un coup
        a.tap("Plusieurs titres"); a.tap("Jolene"); a.tap("Hey Joe"); shot(a.window.decorView, "$name-plusieurs")
        a.tap("Lumière"); pickLight("Rouge"); assertEquals(listOf(red, red, null, null, red, null), (0..5).map { light(it) })
        a.tap("Style"); item(0); assertEquals("ballad", SetLights.style(app, "s1")!!.key); assertNull(SetLights.style(app, "s0"))
        menu(a, 1); assertNull(SetLights.style(app, "s1")); menu(a, 1); assertNull(light(1)); assertEquals(red, light(0)) // ↶ deux fois
        a.tap("Terminé")
        // préremplir : d'abord les styles
        a.tap("Préremplir"); dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); settle()
        a.tap("Tout"); a.tap("Style"); item(1); a.tap("Terminé")
        scroll(a, 5); a.tap("Style de « Rappel »"); item(5); scroll(a, 0); a.tap("Style de « Jolene »"); item(0)
        a.tap("Préremplir"); assertEquals(2, items().size); item(0)
        assertEquals(red, light(0)); assertTrue((0..5).all { light(it) != null }); (0..4).forEach { assertTrue(light(it) != light(it + 1)) }
        shot(a.window.decorView, "$name-rempli")
        // effacer, puis revenir
        val was = light(2); a.tap("Plusieurs titres"); a.tap("Folsom Prison Blues"); a.tap("Effacer"); assertTrue(cfg(2).isEmpty()); menu(a, 1); assertEquals(was, light(2)); a.tap("Terminé")
        // le tempo
        a.tap("Tempo de « Jolene »"); all(dialog().window!!.decorView).filterIsInstance<EditText>().single().setText("110")
        dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); settle(); assertEquals(110, Lights.bpm(app, "s1"))
        // essayer, éteindre
        Lights.setEnabled(app, true); a.tap("Essayer « Johnny B. Goode »"); assertEquals(red, Lights.Output.currentId); assertEquals(168, Lights.Output.bpm)
        a.tap("Éteindre « Johnny B. Goode »"); assertEquals(Lights.OFF, Lights.Output.currentId); assertEquals(0, Lights.Output.bpm); Lights.setEnabled(app, false)
        // en sortant : la bibliothèque seulement si on le veut
        a.finish(); assertFalse(a.isFinishing); dialog().getButton(AlertDialog.BUTTON_NEGATIVE).performClick(); settle(); assertTrue(a.isFinishing); assertTrue(cfg(0, null).isEmpty())
    }
    @Test fun phone() = plan("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun tablet() = plan("tablette")

    @Test fun ownLightsAreShownAndGivenBack() {
        Lights.save(app, "s0", Lights.Config("blue")); Lights.saveFor(app, song(0), sl.id, Lights.Config("red"))
        val plan = Robolectric.buildActivity(SetLightsActivity::class.java, Intent().putExtra(SetLightsActivity.EXTRA_ID, sl.id)).setup().get()
        fun marks() = all(plan.window.decorView).filterIsInstance<android.widget.TextView>().count { it.text.toString() == "✎ propres à ce set" }
        settle(); assertEquals(1, marks()); shot(plan.window.decorView, "propres")
        val set = Robolectric.buildActivity(SetlistActivity::class.java, Intent().putExtra(SetlistActivity.EXTRA_ID, sl.id)).setup().get(); settle()
        fun longPress(i: Int) { all(set.window.decorView).filterIsInstance<ListView>().first { it.isShown }.let { l -> l.onItemLongClickListener.onItemLongClick(l, null, i, 0L) }; settle() }
        val back = "↺  Reprendre les lumières de la bibliothèque"
        longPress(1); assertFalse(back in items()); dialog().dismiss()
        longPress(0); item(items().indexOf(back)); dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); settle()
        assertEquals("blue", light(0)); longPress(0); assertFalse(back in items())
        Robolectric.buildActivity(SetLightsActivity::class.java, Intent().putExtra(SetLightsActivity.EXTRA_ID, sl.id)).setup().get().let { b ->
            settle(); assertFalse(all(b.window.decorView).filterIsInstance<android.widget.TextView>().any { it.text.toString().startsWith("✎ propres") }) }
    }

    @Test fun workshopCreationGoesOnATitle() {
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get(); a.tap("Atelier"); a.tap("Réglages"); shot(a.window.decorView, "atelier")
        a.tap("Utiliser sur un titre"); assertTrue(ShadowDialog.getLatestDialog() == null) // rien de dessiné
        val ws = all(a.window.decorView).filterIsInstance<WorkshopView>().single(); ws.selected.add(0); a.tap("Couleurs"); a.tap("Violet"); a.tap("Réglages")
        a.tap("Utiliser sur un titre") // pas encore enregistrée
        all(dialog().window!!.decorView).filterIsInstance<EditText>().single().setText("Mon solo"); dialog().getButton(AlertDialog.BUTTON_POSITIVE).performClick(); settle()
        val id = Lights.scenes(app).single { it.name == "Mon solo" }.id
        assertEquals(2, items().size); item(0); shot(dialog().window!!.decorView, "atelier-titres")
        all(dialog().window!!.decorView).filterIsInstance<ListView>().first { it.adapter.count == 6 }.performItemClick(null, 1, 1L); settle()
        assertEquals(id, light(1)); assertTrue(cfg(1, null).isEmpty())
        // enregistrée et pas retouchée : on choisit directement ; la bibliothèque vaut partout
        a.tap("Utiliser sur un titre"); assertTrue(items().last().startsWith("Bibliothèque")); item(1)
        all(dialog().window!!.decorView).filterIsInstance<ListView>().first { it.adapter.count == 6 }.performItemClick(null, 0, 0L); settle()
        assertEquals(listOf(id), names.indices.mapNotNull { cfg(it, null).song }); assertEquals(1, Lights.scenes(app).count { it.name == "Mon solo" })
    }
}
