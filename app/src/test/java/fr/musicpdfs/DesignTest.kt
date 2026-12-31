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
        seed() // un concert à venir : le bouton « lire » du haut doit aussi tenir
        val a = Robolectric.buildActivity(HomeActivity::class.java).setup().get(); shot(a, name)
        val scroll = (a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as ViewGroup)
        assertTrue("l'accueil tient sur un écran : ${scroll.getChildAt(0).height} > ${scroll.height}", scroll.getChildAt(0).height <= scroll.height)
        a.tap("Éclairage")
        assertEquals(LightsActivity::class.java.name, Shadows.shadowOf(a).nextStartedActivity.component!!.className)
    }
    @Test fun homeBigText() { seed(); RuntimeEnvironment.setFontScale(1.3f); shot(Robolectric.buildActivity(HomeActivity::class.java).setup().get(), "accueil-gros-texte")
        shot(Robolectric.buildActivity(LightsActivity::class.java).setup().get().apply { tap("Atelier"); tap("Effets") }, "atelier-gros-texte") }
    @Test fun homePhone() = home("accueil-tel")
    @Test @Config(qualifiers = "w360dp-h640dp-port-xhdpi") fun homeSmallPhone() = home("accueil-petit-tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun homeTablet() = home("accueil-tablette")
    @Test @Config(qualifiers = "w1280dp-h800dp-land-mdpi") fun homeTabletLand() = home("accueil-tablette-couchee")

    // tablettes courantes, debout et couchées : hauteurs que laissent les barres d'Android
    @Test @Config(qualifiers = "w800dp-h1200dp-port-mdpi") fun homeTablet8() = home("accueil-t8")
    @Test @Config(qualifiers = "w600dp-h912dp-port-tvdpi") fun homeTablet7() = home("accueil-t7")
    @Test @Config(qualifiers = "w1280dp-h728dp-land-mdpi") fun homeTablet10Land() = home("accueil-t10c")
    @Test @Config(qualifiers = "w960dp-h552dp-land-hdpi") fun homeTablet7Land() = home("accueil-t7c")
    @Test @Config(qualifiers = "w1100dp-h640dp-land-hdpi") fun homeTablet11Land() = home("accueil-t11c")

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

    /** Un répertoire plausible, pour voir les écrans remplis. */
    private fun seed(): Setlist {
        Store.init(app); listOf(Store.setlists.map { it.id }, emptyList()).flatten().forEach { Store.deleteSetlist(it) }
        Store.songs.map { it.id }.forEach { Store.deleteSong(it) }; Store.contactEvents.map { it.id }.forEach { Store.deleteEvent(it) }
        Store.contacts.map { it.id }.forEach { Store.deleteContact(it) }; Store.bands.map { it.id }.forEach { Store.deleteBand(it) }; Store.tags.map { it.id }.forEach { Store.deleteTag(it) }
        val rock = Tag("t1", "🎸", "Rock"); Store.saveTag(rock); Store.saveTag(Tag("t2", "", "Slow"))
        val songs = listOf("Johnny B. Goode", "Jolene", "Folsom Prison Blues", "Un titre très long pour voir où il se coupe sur un téléphone", "Hey Joe").mapIndexed { i, t ->
            Song("s$i", t, if (i == 1) "jpg" else "pdf").apply { rating = i; Store.file(this).writeBytes(ByteArray(90_000)); Store.saveSong(this) } }
        Store.setTags("s0", listOf("t1")); Store.setTags("s2", listOf("t1", "t2"))
        val sl = Store.createSetlist("Fête de la musique", songs.map { it.id }); Store.createSetlist("Bar de la Marine", listOf("s0", "s1"))
        Store.saveBand(Band("b1", "Les Exemples", rating = 4, members = mutableListOf(BandMember("Alex", "Guitare", "0600000000")), rates = mutableListOf(BandRate("Set 1 h", 200.0))))
        Store.saveContact(Contact("c1", "Camille Exemple", "Café du Port", "0600000001", "a@example.com", "Brest", 4, "Bon accueil", chance = "sure", usualFee = "250 €"))
        Store.saveContact(Contact("c2", "Dominique", "Salle des fêtes de la commune voisine", inactive = true, inactiveReason = "Fermé"))
        Store.saveEvent(ContactEvent("e1", "c1", "2099-06-21", "Café du Port", "", "21:00", 250.0, "GUSO", sl.id, mutableListOf("b1")))
        Store.saveEvent(ContactEvent("e2", "c1", "2020-02-14", "Café du Port", "", "20:30", 200.0, "Espèces", sl.id, mutableListOf("b1")))
        return sl
    }

    private fun screens(prefix: String) {
        val sl = seed()
        fun go(n: String, k: Class<out Activity>, extra: Pair<String, String>? = null) {
            val i = android.content.Intent(app, k).apply { extra?.let { putExtra(it.first, it.second) } }
            val a = Robolectric.buildActivity(k, i).setup().get(); shot(a, "$prefix-$n")
            // suite de la page, si elle est plus haute que l'écran
            a.views().filterIsInstance<android.widget.ScrollView>().firstOrNull()?.let { s ->
                val more = s.getChildAt(0).height - s.height
                if (more > 0) { s.scrollTo(0, minOf(more, s.height)); shot(a, "$prefix-$n-2"); s.scrollTo(0, more); shot(a, "$prefix-$n-3") }
            }
        }
        go("setlists", MainActivity::class.java); go("setlist", SetlistActivity::class.java, SetlistActivity.EXTRA_ID to sl.id)
        go("bibliotheque", LibraryActivity::class.java); go("concerts", AgendaActivity::class.java)
        go("contacts", ContactsActivity::class.java); go("contact", ContactEditActivity::class.java, ContactEditActivity.EXTRA_ID to "c1")
        go("groupes", BandsActivity::class.java); go("groupe", BandEditActivity::class.java, BandEditActivity.EXTRA_ID to "b1")
        go("stats", StatsActivity::class.java); go("tele", TvActivity::class.java); go("reglages", SettingsActivity::class.java)
        go("appareils", RigEditorActivity::class.java); go("lumieres-titre", LightsEditorActivity::class.java, LightsEditorActivity.EXTRA_ID to "s0")
        go("paroles-titre", ProjectionEditorActivity::class.java, ProjectionEditorActivity.EXTRA_ID to "s0"); go("page", PageDesignerActivity::class.java)
    }
    @Test fun screensPhone() = screens("tel")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun screensTablet() = screens("tab")

    @Test fun dialogsPhone() {
        seed()
        fun dlg(n: String) { settle(); val d = org.robolectric.shadows.ShadowDialog.getLatestDialog().window!!.decorView
            Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888).also { b -> d.draw(Canvas(b)); File("build/captures/design-$n.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } } }
        val a = Robolectric.buildActivity(AgendaActivity::class.java).setup().get(); File("build/captures").mkdirs()
        Concerts.edit(a, Store.contactEvents.first(), null) {}; dlg("fen-concert")
        val l = Robolectric.buildActivity(LibraryActivity::class.java).setup().get()
        val list = l.views().filterIsInstance<android.widget.ListView>().first { it.isShown }
        all(list.getChildAt(0)).filterIsInstance<android.widget.TextView>().first { it.text.toString() == "⋮" }.performClick(); dlg("fen-titre")
        l.showHelp("Bibliothèque", listOf("⋮ sur une ligne : tags, 🗑 supprimer.")); dlg("fen-aide")
    }

    /** Les symboles deviennent des icônes sans changer le texte ; ceux choisis par l'utilisateur restent les siens. */
    @Test fun symbolsAreDrawnAsIcons() {
        fun spans(t: CharSequence?) = (t as? android.text.Spanned)?.getSpans(0, t.length, android.text.style.ReplacementSpan::class.java)?.size ?: 0
        val b = app.actionButton("🗑 Supprimer") {}
        assertEquals("🗑 Supprimer", b.text.toString()); assertEquals(1, spans(b.text))
        assertEquals(0, spans(Glyphs.of(app, "Été à 21:00")))
        assertEquals(0, spans(Glyphs.of(app, Tags.text(app, Tag("x", "🎸", "Rock")))))
        assertEquals(1, spans(Glyphs.of(app, Glyphs.of(app, "⚠\uFE0F Attention"))))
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
    @Test fun statusTabHasItsAddressButton() {
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get()
        a.tap("Statut"); shot(a, "statut"); a.tap("Recharger la page du boîtier"); a.tap("Adresse")
        assertTrue(org.robolectric.shadows.ShadowDialog.getLatestDialog().isShowing)
    }

    @Test fun scenesAreSortedByColor() {
        fun sc(n: String, c: Int, fx: String = Lights.FX_FIXED, pat: List<Int> = emptyList()) = Lights.Scene("sc_$n", n, c shr 16 and 255, c shr 8 and 255, c and 255, effect = fx, pattern = pat)
        val all = listOf(sc("Bleu flash", 0x0000FF, Lights.FX_STROBE), sc("Bleu", 0x0000FF), sc("Rouge sombre", 0x800000), sc("Drapeau", 0, pat = listOf(0x0000FF, 0xFFFFFF, 0xFF0000)),
            sc("Rose rouge", 0xFF0020), sc("Vert", 0x00FF00), sc("Arc", 0, Lights.FX_RAINBOW), sc("Rouge", 0xFF0000), sc("Bleu ciel", 0x0020FF), sc("Blanc", 0xFFFFFF), sc("Rouge clignote", 0xFF0000, Lights.FX_BLINK), sc("Ambre", 0xFF8C00))
        assertEquals(listOf("Couleurs fixes" to listOf("Blanc", "Rose rouge", "Rouge", "Rouge sombre", "Ambre", "Vert", "Bleu ciel", "Bleu"),
            "Plusieurs couleurs" to listOf("Drapeau"), "Avec effets" to listOf("Rouge clignote", "Bleu flash", "Arc")), Lights.byColor(all).map { g -> g.first to g.second.map { it.name } })
        Lights.saveScenes(app, all); Lights.setEnabled(app, true)
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get()
        a.views().filterIsInstance<android.widget.ScrollView>().first { it.isShown }.let { it.scrollTo(0, 9999) }
        a.tap("Essayer « Vert »")
        assertEquals(1, a.views().count { it.tag == "sc_Vert" && it.isActivated }) // la case de l'ambiance qui joue est encadrée
        shot(a, "ambiances")
        for ((t, n) in listOf("Scénarios" to "scenarios", "Enchaînements" to "enchainements", "Ambiances" to "ambiances")) {
            a.tap(t); a.views().filterIsInstance<android.widget.ScrollView>().first { it.isShown }.scrollTo(0, app.dp(410)); shot(a, "onglet-$n") }
        a.tap("Scénarios")
        assertFalse(a.views().first { it.tag == "sc_Vert" }.isShown); a.tap("Ambiances"); assertTrue(a.views().first { it.tag == "sc_Vert" }.isShown)
        Lights.setEnabled(app, false)
    }
    @Test fun readyMadeLooksAreInTheirTabs() {
        val a = Robolectric.buildActivity(LightsActivity::class.java).setup().get()
        fun scroll(y: Int) = a.views().filterIsInstance<android.widget.ScrollView>().first { it.isShown }.scrollTo(0, y)
        for ((t, n, l) in listOf(Triple("Scénarios", "scenarios", "Essayer « Feu de camp »"), Triple("Enchaînements", "enchainements", "Essayer « Aurore boréale »"))) {
            a.tap(t); a.tap(l); scroll(app.dp(410)); shot(a, "modeles-$n"); scroll(99999); shot(a, "modeles-$n-bas"); a.tap("Remettre les modèles")
        }
    }
    /** Lecture d'une setlist : la barre des lumières est rangée en onglets, comme l'écran des lumières. */
    private fun reader(name: String, mode: String = Lights.DOTS_TOP) {
        Store.init(app); Store.songs.map { it.id }.forEach { Store.deleteSong(it) }
        val song = Song("img", "Jolene", "png"); val page = Bitmap.createBitmap(600, 850, Bitmap.Config.ARGB_8888).apply { eraseColor(-1) }
        Store.file(song).outputStream().use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }; Store.saveSong(song)
        fun sc(n: String, c: Int, fx: String = Lights.FX_FIXED, dot: Boolean = true) = Lights.Scene("sc_$n", n, c shr 16 and 255, c shr 8 and 255, c and 255, effect = fx).also { it.dot = dot }
        Lights.saveScenes(app, listOf(sc("Bleu flash", 0x0000FF, Lights.FX_STROBE), sc("Bleu", 0x0000FF), sc("Rouge", 0xFF0000), sc("Vert", 0x00FF00), sc("Ambre", 0xFF8C00), sc("Cachée", 0x00FF80, dot = false),
            sc("Rouge clignote", 0xFF0000, Lights.FX_BLINK), sc("Arc-en-ciel", 0, Lights.FX_RAINBOW), sc("Violet", 0x8C00FF), sc("Cyan", 0x00DCFF), sc("Rose", 0xFF0080), sc("Blanc", 0xFFFFFF)))
        Lights.saveScenarios(app, listOf(Lights.Scenario("tab_1", "Duo", linkedMapOf("p" to "sc_Rouge", "a" to "sc_Bleu"))))
        Lights.saveSequences(app, emptyList())
        Lights.setEnabled(app, true); Lights.setBarOpen(app, true); Lights.setDotsMode(app, mode)
        val a = Robolectric.buildActivity(ViewerActivity::class.java, android.content.Intent(app, ViewerActivity::class.java)
            .putStringArrayListExtra(ViewerActivity.EXTRA_IDS, arrayListOf("img"))).setup().get()
        shot(a, "$name-ambiances")
        fun seenDots() = a.views().filter { it.isShown }.mapNotNull { it.tag as? String }.filter { it.startsWith("sc_") || it.startsWith("tab_") }
        assertEquals(listOf("Blanc", "Rouge", "Ambre", "Vert", "Cyan", "Bleu", "Violet", "Rose", "Rouge clignote", "Bleu flash", "Arc-en-ciel").map { "sc_$it" }, seenDots())
        a.tap("Vert"); assertEquals("sc_Vert", Lights.Output.currentId)
        a.tap("Scénarios"); shot(a, "$name-scenarios"); assertEquals(listOf("tab_1"), seenDots())
        a.tap("Programmer") // la barre est reconstruite : l'onglet ouvert reste le même
        a.tap("Programmer ✓"); assertEquals(listOf("tab_1"), seenDots())
        a.tap("Enchaînements"); shot(a, "$name-enchainements"); assertTrue(seenDots().isEmpty())
        a.tap("Éteint"); assertEquals(Lights.OFF, Lights.Output.currentId)
        Lights.setEnabled(app, false)
    }
    @Test fun readerPhone() = reader("lecteur-tel")
    @Test @Config(qualifiers = "w740dp-h360dp-land-xhdpi") fun readerPhoneLand() = reader("lecteur-tel-couche")
    @Test @Config(qualifiers = "w800dp-h1280dp-port-mdpi") fun readerTablet() = reader("lecteur-tablette", Lights.DOTS_BOTTOM)

    private val seen = HashSet<Int>()

    @Test fun fixtureShowsAsManyLedsAsTheRealOne() {
        for (n in listOf(1, 2, 4, 6, 7, 9)) assertEquals(n, FixtureArt.lenses(n).size)
        for (n in 1..64) FixtureArt.lenses(n).forEach { assertTrue(Math.hypot(it[0].toDouble(), it[1].toDouble()) + it[2] <= 1.0) }
        assertEquals("B", FixtureArt.letter("Lettre B")); assertEquals("L", FixtureArt.letter("Led1")); assertEquals("A", FixtureArt.letter(" "))
        assertNotNull(app.glowIcon(R.drawable.ic_music, -1, -1, 34))
    }
}
