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
        assertEquals(22, keys.size); assertEquals(22, keys.map { it.does }.toSet().size)
        assertTrue(keys.all { Lights.look(app, it.look) != null && it.note.isNotEmpty() })
        assertEquals(listOf("Flash", "Flash gauche", "Flash droite"), keys.filter { LightsFx.get(app, it.look)?.mode == LightsFx.HOLD }.map { it.label })
        assertEquals(keys, Remote.keys(app)) // relue, pas refaite
        // une seule lumière : pas de scénario, donc pas leurs boutons
        rig(); Lights.saveDevices(app, listOf(dev("seul", 1, 0.5f)))
        assertEquals(14, Remote.proposed(app).size)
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
        Remote.hold(app, flash); assertTrue(Remote.isLit(flash)); assertEquals(rouge.look, playing)
        Remote.release(app, flash); assertFalse(Remote.isLit(flash)); assertEquals(rouge.look, playing)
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

    /** Dans le noir, on sait quels boutons vont revenir. */
    @Test fun waitingButtonsDuringTheBlack() {
        val rouge = key("Rouge"); val bleu = key("Bleu"); val half = bleu.copy(zone = LightsZone.RIGHT)
        fun waiting() = listOf(rouge, bleu, half).filter { Remote.isWaiting(it) }
        Remote.press(app, rouge); Remote.press(app, half); assertTrue(waiting().isEmpty())
        later(5); Remote.dark(app, "off_2"); assertEquals(listOf(rouge, half), waiting()); assertFalse(Remote.isLit(rouge) || Remote.isLit(half))
        Remote.dark(app, Lights.OFF); assertTrue(waiting().isEmpty()); assertTrue(Remote.isLit(rouge) && Remote.isLit(half))
        // un autre bouton touché dans le noir : plus rien n'attend
        later(5); Remote.dark(app, Lights.OFF); Remote.press(app, bleu); assertTrue(waiting().isEmpty())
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

    // ---------- une partie de la scène ----------

    /** Couleur de chaque LED, telle qu'envoyée : PAR de gauche, 6 LED de la barre, PAR de droite. */
    private fun leds(): List<Int> {
        var got: Lights.Output.Shown? = null; val latch = java.util.concurrent.CountDownLatch(1)
        Lights.Output.watcher = { got = it; latch.countDown() }
        try { Lights.Output.refresh(); ShadowLooper.idleMainLooper(); org.robolectric.Shadows.shadowOf(looper()).idle(); assertTrue(latch.await(2, TimeUnit.SECONDS)) } finally { Lights.Output.watcher = null }
        val f = got!!.frames[0]!!; return (0 until 8).map { i -> (0..2).fold(0) { a, c -> a * 256 + (f[i * 3 + c].toInt() and 0xFF) } }
    }
    private fun looper(): android.os.Looper { val f = Lights.Output::class.java.getDeclaredField("thread"); f.isAccessible = true; return (f.get(Lights.Output) as android.os.HandlerThread).looper }
    private fun later(ms: Long) { SystemClock.setCurrentTimeMillis(SystemClock.uptimeMillis() + ms) }
    private val red = 0xFF0000; private val green = 0x00FF1E; private val white = 0xFFFFFF
    private fun row(l: Int, r: Int) = List(4) { l } + List(4) { r }

    @Test fun halvesPlayAlone() {
        Lights.play(app, "green"); assertEquals(row(green, green), leds())
        val cutLeft = key("Couper la gauche"); val rouge = key("Rouge")
        Remote.press(app, cutLeft); assertEquals(row(0, green), leds()); assertTrue(Remote.isLit(cutLeft))
        Remote.press(app, rouge); assertEquals("la coupure reste", row(0, red), leds())
        Remote.press(app, cutLeft); assertEquals(row(red, red), leds())
        // le rouge à droite seulement, par-dessus le vert ; puis « Tout » reprend toute la scène
        Remote.press(app, rouge); assertEquals(row(green, green), leds())
        Remote.press(app, rouge.copy(zone = LightsZone.RIGHT)); assertEquals(row(green, red), leds())
        Remote.press(app, key("Blanc chaud")); assertFalse(red in leds())
        // un appareil choisi
        Lights.play(app, "green"); Remote.press(app, rouge.copy(zone = "d:g")); assertEquals(listOf(red) + List(7) { green }, leds())
        // Noir couvre tout, puis rend tout
        later(5); Remote.dark(app, Lights.OFF); assertEquals(row(0, 0), leds())
        Remote.dark(app, Lights.OFF); assertEquals(listOf(red) + List(7) { green }, leds())
    }

    @Test fun halfDuringTheBlack() {
        Lights.play(app, "green"); Remote.dark(app, Lights.OFF); later(50)
        val left = key("Rouge").copy(zone = LightsZone.LEFT)
        Remote.press(app, left); assertEquals(row(red, 0), leds()); assertFalse(Remote.canRelight)
        later(50); Remote.dark(app, Lights.OFF); assertEquals(row(0, 0), leds()); assertTrue(Remote.canRelight)
        Remote.dark(app, Lights.OFF); assertEquals(row(green, green), leds())
    }

    @Test fun pingPongSwapsByItself() {
        Lights.play(app, "green"); val k = key("Ping-pong"); Remote.press(app, k)
        assertEquals(row(red, 0), leds()); later(600); assertEquals(row(0, red), leds()); later(500); assertEquals(row(red, 0), leds())
        Remote.press(app, k); assertEquals(row(green, green), leds())
    }

    @Test fun burstSpreadsThenLeaves() {
        Lights.play(app, "green"); Remote.press(app, key("Pow !"))
        assertEquals(row(white, white), leds())
        later(350); val mid = leds()
        fun blue(i: Int) = mid[i] and 0xFF
        assertTrue("$mid", blue(3) in 31..254 && blue(0) > blue(3) && blue(7) > blue(4)) // les bords s'éteignent après le milieu
        later(700); assertEquals(row(green, green), leds()); assertTrue(Lights.Output.layers.isEmpty())
    }

    @Test fun halvesFollowTheRig() {
        fun z(zone: String, vararg d: Lights.Device) = LightsZone.units(Lights.buildRig(d.toList(), 0), zone).map { it.key.device.id to it.value }
        assertEquals(listOf("g" to listOf(0), "m" to listOf(0, 1)), z(LightsZone.LEFT, dev("g", 1, 0.3f), dev("m", 5, 0.5f), dev("d", 1, 0.7f)))
        assertEquals(listOf("s" to listOf(3, 4, 5)), z(LightsZone.RIGHT, dev("s", 6, 0.2f)))
        assertEquals(listOf("a" to listOf(0)), z(LightsZone.LEFT, dev("a", 1, 0.5f), dev("b", 1, 0.5f))) // jamais placés
        assertTrue(z(LightsZone.LEFT, dev("seul", 1, 0.5f)).isEmpty())
    }

    /** Télécommande déjà composée en v12.0 : les nouveaux boutons arrivent à la fin, une seule fois. */
    @Test fun olderRemoteGetsTheNewButtonsOnce() {
        Remote.save(app, listOf(Remote.Key("green", "Le mien")))
        assertEquals(listOf("Le mien", "Pow !", "Flash gauche", "Flash droite", "Couper la gauche", "Couper la droite", "Ping-pong"), Remote.keys(app).map { it.label })
        Remote.save(app, Remote.keys(app).take(1)); assertEquals(1, Remote.keys(app).size)
    }

    /** Télécommande de la v12.1 : ses boutons deviennent les effets qu'on retrouve partout ; les autres gardent leurs réglages. */
    @Test fun oldButtonsBecomeEffects() {
        app.getSharedPreferences("settings", 0).edit().putBoolean("dmx_remote_zones", true).commit()
        Remote.save(app, listOf(Remote.Key("white", "Boum", "à moi", burst = true), Remote.Key("flash", "Flash droite", hold = true, zone = LightsZone.RIGHT),
            Remote.Key(Lights.OFF, "Couper", zone = LightsZone.LEFT), Remote.Key("blue", "Bleu à gauche", zone = LightsZone.LEFT), Remote.Key("red", "Rouge")))
        val k = Remote.keys(app)
        assertEquals(listOf("fx_pow", "fx_flash_r", "fx_cut_l", "blue", "red"), k.map { it.look })
        assertEquals("Boum" to "à moi", k[0].let { it.label to it.note }); assertEquals(LightsZone.LEFT, k[3].zone); assertEquals(k, Remote.keys(app))
    }

    @Test fun sortedByColor() {
        val l = Remote.sorted(app, Remote.keys(app)).map { it.label }
        fun at(x: String) = l.indexOf(x)
        assertTrue("les blancs d'abord", at("Flash") < at("Rouge")); assertTrue(at("Rouge") < at("Ambre") && at("Ambre") < at("Bleu") && at("Bleu") < at("Violet"))
        assertEquals("le noir à la fin", setOf("Couper la gauche", "Couper la droite"), l.takeLast(2).toSet())
        val blues = listOf("Bleu", "Solo", "Ballade").map { at(it) }; assertEquals("les bleus ensemble", 2, blues.max() - blues.min())
        Remote.setOrder(app, Remote.BY_NAME); assertEquals(listOf("Ambre", "Ballade", "Batterie"), Remote.sorted(app, Remote.keys(app)).take(3).map { it.label })
    }

    private fun fullScreen(name: String) {
        val a = Robolectric.buildActivity(RemoteActivity::class.java).setup(); settle(); val act = a.get()
        act.tap("Rouge"); assertEquals(key("Rouge").look, playing); assertTrue(act.find("Rouge").isSelected)
        act.tap("Droite"); act.tap("Bleu"); act.shot(name); act.tap("Tout"); act.tap("Rouge") // le rouge reprend toute la scène
        assertTrue(Lights.Output.layers.isEmpty()); assertEquals(key("Rouge").look, playing)
        act.tap("Noir"); assertTrue(act.find("Rouge").contentDescription.endsWith("Revient quand on rallume")); assertFalse(act.find("Rouge").isSelected); act.shot("$name-noir")
        act.tap("Rallumer"); assertTrue(act.find("Rouge").isSelected)
        // doigt posé, puis l'écran s'en va : le flash ne reste pas bloqué
        // tous les boutons tiennent à l'écran, sans défiler
        Remote.keys(app).forEach { act.find(it.label) }
        val t = SystemClock.uptimeMillis()
        act.find("Flash. ").dispatchTouchEvent(MotionEvent.obtain(t, t, MotionEvent.ACTION_DOWN, 5f, 5f, 0)); settle()
        assertTrue(Remote.isLit(key("Flash")))
        a.pause(); assertFalse(Remote.isLit(key("Flash"))); assertEquals(key("Rouge").look, playing); a.resume()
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
        fun at(l: String) = Remote.sorted(app, Remote.keys(app)).indexOfFirst { it.label == l }
        click(at("Ambre"))
        val fields = all(dlg().window!!.decorView).filterIsInstance<EditText>()
        System.getenv("SHOTS")?.let { dir -> val v = dlg().window!!.decorView; val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888); v.draw(Canvas(b))
            File(dir, "$name-fiche.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
        fields[0].setText("Slow"); fields[1].setText("Pour les slows")
        button("Enregistrer")
        assertEquals("Slow" to "Pour les slows", key("Slow").let { it.label to it.note })
        // déplacer, puis enlever
        grid.onMove!!(at("Slow"), 0); grid.onDrop!!(); assertEquals(Remote.BY_HAND, Remote.order(app)); assertEquals("Slow", Remote.keys(app)[0].label)
        click(0); button("Enlever")
        assertTrue(Remote.keys(app).none { it.label == "Slow" }); assertEquals(21, Remote.keys(app).size)
        // ajouter : la lumière d'abord, le nom suit
        act.tap("Ajouter"); button("Vert"); button("Enregistrer")
        assertEquals(Remote.Key("green", "Vert"), Remote.keys(app).last())
        act.tap("Modifier"); act.tap("Vert"); assertEquals("green", playing)
        c.pause().stop().destroy()
    }
    @Test fun editOnPhone() = editInTab("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-hdpi") fun editOnTablet() = editInTab("tablette")
}
