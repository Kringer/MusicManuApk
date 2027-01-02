package fr.musicpdfs

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Aller-retour complet : on remplit l'app, on sauvegarde, on vide (« autre appareil »), on importe. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()
    private val prefs get() = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Before fun fresh() {
        Store::class.java.getDeclaredField("loaded").apply { isAccessible = true }.setBoolean(Store, false)
        for (l in listOf(Store.songs, Store.setlists, Store.tags, Store.contacts, Store.contactEvents, Store.bands)) l.clear()
        Store.init(ctx)
        wipe()
    }

    /** Un autre appareil, vide. */
    private fun wipe() {
        Store.importJson(JSONObject(), true); Store.reload()
        prefs.edit().clear().commit()
        for (d in listOf(Store.pdfDir(), Store.contactDir(), Store.bandDir(), Backgrounds.dir(ctx))) d.listFiles()?.forEach { it.delete() }
    }

    private fun song(id: String, title: String, owner: String? = null, origin: String? = null) =
        Song(id, title).also { it.owner = owner; it.origin = origin; it.rating = 4; Store.saveSong(it); Store.file(it).writeText("pdf $id") }

    private fun scene(id: String, name: String) = Lights.Scene(id, name, 1, 2, 3, effect = Lights.FX_CHASE, speed = 7,
        pattern = listOf(0xFF0000, 0x00FF00, 0), still = setOf(1), onMs = 120, offMs = 340, chain = true,
        ledFx = mapOf(0 to Lights.FX_AUTO), ledSpeed = mapOf(2 to 9), auto = true)

    /** Tablette avec un exemple de chaque chose que l'app sait enregistrer. */
    private fun fillTablet() {
        song("a", "Hotel California"); song("b", "Angie")
        val sl = Store.createSetlist("Concert", listOf("b", "a"))
        song("a2", "Hotel California", sl.id, "a"); sl.songIds[1] = "a2"; Store.saveSetlist(sl)
        Store.saveTag(Tag("t", "🎸", "Rock")); Store.setTags("a", listOf("t"))
        Store.saveContact(Contact("c", "Zoé", "Le Pub", inactive = true, inactiveReason = "fermé", chance = "hard", usualFee = "200 €"))
        Store.contactImage("c", "logo").writeText("logo")
        Store.saveBand(Band("g", "Les Zicos", members = mutableListOf(BandMember("Al", "Basse")), rates = mutableListOf(BandRate("Set", 250.5)),
            links = linkedMapOf("site" to "https://exemple.fr", "pitch" to "Rock !"), rating = 5))
        Store.bandImage("g", "photo").writeText("photo")
        Store.saveEvent(ContactEvent("e", "c", "2026-12-31", "Le Pub", "", "21:00", 250.0, "GUSO", sl.id, mutableListOf("g")))
        File(Backgrounds.dir(ctx), "bg_1.img").writeText("image"); File(Backgrounds.dir(ctx), "bg_2.img").writeText("inutile")
        Lights.saveBox(ctx, "192.168.1.50", 2); Lights.setMaster(ctx, 80); Lights.setFadeMs(ctx, 700)
        Lights.saveDevices(ctx, listOf(Lights.Device("bar", "CLB5", Lights.KIND_BAR, listOf("r", "g", "b", "w"), 6, 1, true, 3, 0.2f, 0.7f, listOf("dim"), listOf("auto", "strobe"), 200)))
        Lights.saveCurrentAsProfile(ctx, "Salle")
        Lights.saveScenes(ctx, Lights.scenes(ctx) + scene("s1", "Refrain"))
        Lights.saveScenarios(ctx, listOf(Lights.Scenario("t1", "Barre", linkedMapOf("bar" to "s1", Lights.segKey("bar", 2) to "red"))))
        Lights.saveSequences(ctx, listOf(Lights.Sequence("q1", "Intro", false, 5, mutableListOf(Lights.Step("t1", 3f, 2, false, 4), Lights.Step("s1", 1f, end = true)))))
        Lights.setDefaultScene(ctx, "blue")
        Lights.save(ctx, "a", Lights.Config("s1").apply { pages[2] = "q1" }); Lights.setBpm(ctx, "a", 74)
        Lights.saveFor(ctx, Store.song("b")!!, sl.id, Lights.Config("t1")); Lights.setFxButtons(ctx, sl.id, listOf("q1", "flash"))
        Projection.save(ctx, "a", Projection.Config("file:bg_1.img").apply { pageText[1] = "Paroles\n« ici »" })
        fillRecent(sl.id)
        prefs.edit().putStringSet("library_collapsed", setOf("x", "y")).putLong("l", 5L).putBoolean("reader_crop", true).commit()
    }

    /** Les nouveautés de la 9.3 à la 12.2. */
    private fun fillRecent(sl: String) {
        val a = Store.song("a")!!; val b = Store.song("b")!!
        LightsFx.save(ctx, LightsFx.list(ctx) + LightsFx.Effect("fx_mine", "Mon éclat", "s1", LightsFx.BURST, LightsZone.LEFT, 2500, "blue", false))
        Remote.save(ctx, listOf(Remote.Key("fx_mine", "Mon Pow"), Remote.Key("s1", "Refrain", "Fort", hold = true, zone = LightsZone.RIGHT)))
        Remote.setOrder(ctx, Remote.BY_HAND)
        AmpRig.save(a, AmpRig.Rigs(AmpRig.Rig("12", "Crunch"), mapOf(2 to AmpRig.Rig("12-3"))))
        SoundCue.save(a, SoundCue.Cues(3, mapOf(1 to 5))); Tuning.save(b, Tuning.State(drop = 2)); Tuning.setSeconds(9)
        PageTempo.save(a, mapOf(1 to PageTempo.Mark(92, 12))); SetTime.setSecs(ctx, a, 245); AmbiancePages.mark(b, setOf(0, 3))
        Lights.saveFor(ctx, a, sl, Lights.Config("fx_mine").apply { pages[4] = "t1" })
        Tv.setHost(ctx, "192.168.1.77"); TempoStyle.setSize(ctx, 2); Projection.setMode(ctx, Projection.MODE_PAGE)
    }

    private fun backup(parts: Set<String> = Backup.ALL): File =
        File(ctx.cacheDir, "test.zip").also { Backup.buildFile(ctx, it, parts) { _, _ -> } }

    private fun restore(f: File, replace: Boolean): String? {
        val c = Backup.unpack(ctx, Uri.fromFile(f))
        assertEquals(emptyList<String>(), c.missingDocs)
        val rig = Backup.apply(ctx, c, replace)
        Store.reload()
        assertEquals(emptyList<String>(), Backup.checkImported(ctx, c.data, replace))
        return rig
    }

    private fun files() = listOf(Store.pdfDir(), Store.contactDir(), Store.bandDir(), Backgrounds.dir(ctx))
        .flatMap { d -> d.listFiles()!!.map { d.name + "/" + it.name to it.readText() } }.toMap()

    @Test fun fullBackupIsIdenticalOnAnEmptyDevice() {
        fillTablet()
        val data = Store.exportJson().toString(); val set = HashMap(prefs.all); val files = files()
        val f = backup(); wipe()
        assertNull(restore(f, true))
        assertEquals(data, Store.exportJson().toString()); assertEquals(set, prefs.all); assertEquals(files, files())
        assertEquals("Intro", Lights.look(ctx, Lights.config(ctx, "a").pages[2])!!.name)
    }

    @Test fun replaceDropsWhatWasThere() {
        fillTablet(); val f = backup(); val files = files(); wipe()
        song("old", "Ancien"); Lights.save(ctx, "old", Lights.Config("red")); Store.bandImage("z", "photo").writeText("z")
        restore(f, true)
        assertEquals(files, files()); assertFalse(prefs.contains("dmx_song_old"))
    }

    @Test fun mergeKeepsBothSides() {
        fillTablet(); val f = backup(); wipe()
        song("p", "Du téléphone")
        Lights.saveBox(ctx, "10.0.0.9", 0); Lights.saveDevices(ctx, listOf(Lights.Device("par", "PAR")))
        Lights.saveScenes(ctx, listOf(scene("s9", "Mienne"))) // les ambiances fournies ont été effacées ici
        Lights.saveScenarios(ctx, listOf(Lights.Scenario("t9", "Mon scénario", linkedMapOf("par" to "s9"))))
        Lights.save(ctx, "p", Lights.Config("t9").apply { pages[1] = "q_bluered" })
        val rig = restore(f, false)
        assertEquals(setOf("a", "b", "a2", "p"), Store.songs.map { it.id }.toSet())
        for (id in listOf("s9", "s1", "t9", "t1", "q1", "q_bluered", "blue")) assertTrue(id, Lights.look(ctx, id) != null)
        assertEquals("t9", Lights.config(ctx, "p").song); assertEquals("s1", Lights.config(ctx, "a").song)
        assertEquals("192.168.1.50", Lights.ip(ctx)); assertEquals(listOf("bar"), Lights.devices(ctx).map { it.id })
        val old = Lights.profiles(ctx).first { it.name == rig }
        assertEquals("10.0.0.9", old.ip); assertEquals(listOf("par"), old.devices.map { it.id })
        // une seconde fusion du même fichier ne change plus rien
        val again = HashMap(prefs.all); assertNull(restore(f, false)); assertEquals(again, prefs.all)
    }

    @Test fun mergeBringsBuiltInLooksTheSenderUses() {
        song("a", "A"); Lights.save(ctx, "a", Lights.Config("rainbow").apply { pages[3] = "q_intro" })
        val f = backup(); wipe()
        Lights.saveScenes(ctx, listOf(scene("s9", "Mienne"))); Lights.saveSequences(ctx, emptyList())
        restore(f, false)
        assertEquals("Arc-en-ciel", Lights.look(ctx, "rainbow")!!.name)
        assertEquals(3, Lights.sequences(ctx).first { it.id == "q_intro" }.steps.count { Lights.look(ctx, it.scene) != null })
    }

    @Test fun libraryAloneCarriesItsLightsAndProjection() {
        fillTablet(); val f = backup(setOf(Backup.LIBRARY))
        assertEquals(listOf("backgrounds/bg_1.img"), ZipFile(f).use { z -> z.entries().toList().map { it.name }.filter { it.startsWith("backgrounds") } })
        for (replace in listOf(true, false)) {
            wipe()
            Lights.saveDevices(ctx, listOf(Lights.Device("par", "PAR"))); Stage.setDnd(ctx, true)
            song("old", "Ancien"); Lights.save(ctx, "old", Lights.Config("red"))
            assertNull(restore(f, replace))
            assertEquals("s1", Lights.config(ctx, "a").song); assertEquals(74, Lights.bpm(ctx, "a"))
            assertEquals("Paroles\n« ici »", Projection.config(ctx, "a").pageText[1])
            assertEquals("Intro", Lights.look(ctx, "q1")!!.name)
            assertEquals(listOf("par"), Lights.devices(ctx).map { it.id }) // réglages de l'appareil inchangés
            assertTrue(Stage.dnd(ctx)); assertFalse(prefs.contains("reader_crop"))
            assertEquals(!replace, prefs.contains("dmx_song_old"))
        }
    }

    @Test fun settingsAloneLeaveTheSongsOfTheDevice() {
        fillTablet(); val f = backup(setOf(Backup.SETTINGS)); wipe()
        song("p", "Du téléphone"); File(Backgrounds.dir(ctx), "bg_9.img").writeText("neuf")
        Lights.saveScenes(ctx, listOf(scene("s9", "Mienne"), scene("s8", "Inutilisée")))
        Lights.save(ctx, "p", Lights.Config("s9")); Projection.save(ctx, "p", Projection.Config("file:bg_9.img"))
        restore(f, true)
        assertEquals("Mienne", Lights.look(ctx, Lights.config(ctx, "p").song)!!.name)
        assertNull(Lights.look(ctx, "s8")); assertEquals("Refrain", Lights.look(ctx, "s1")!!.name)
        assertFalse(prefs.contains("dmx_song_a"))
        assertEquals(setOf("bg_1.img", "bg_2.img", "bg_9.img"), Backgrounds.dir(ctx).list()!!.toSet())
    }

    /** Fichiers des premières versions : pas de « parts », champs plus récents absents, réglages sans type. */
    @Test fun oldBackupsStillRestoreWithoutWarnings() {
        val data = JSONObject().put("format", 1)
            .put("songs", JSONArray().put(JSONObject().put("id", "a").put("title", "A").put("kind", "pdf")))
            .put("setlists", JSONArray().put(JSONObject().put("id", "s").put("name", "S").put("created", 1).put("songs", JSONArray().put("a"))))
            .put("tags", JSONArray()).put("song_tags", JSONArray())
            .put("contacts", JSONArray().put(JSONObject().put("id", "c").put("name", "C").put("rating", 3).put("created", 1)))
            .put("contact_events", JSONArray().put(JSONObject().put("id", "e").put("contact_id", "c").put("date", "2025-01-01").put("place", "").put("notes", "")))
            .put("settings", JSONObject().put("bg", "none").put("library_grouped", true).put("bg_alpha", 60))
        val f = File(ctx.cacheDir, "old.zip")
        ZipOutputStream(f.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("data.json")); z.write(data.toString().toByteArray()); z.putNextEntry(ZipEntry("pdfs/a.pdf")); z.write(1)
        }
        for (replace in listOf(true, false)) {
            wipe(); restore(f, replace)
            assertEquals(60, Backgrounds.intensity(ctx)); assertEquals(1, Store.eventsOf("c").size)
        }
    }

    @Test fun damagedBackupChangesNothing() {
        fillTablet(); val f = backup(); val files = files(); val data = Store.exportJson().toString()
        f.writeBytes(f.readBytes().copyOf(f.length().toInt() / 2))
        assertTrue(try { Backup.unpack(ctx, Uri.fromFile(f)).missingDocs.isNotEmpty() } catch (e: Exception) { true })
        val bad = Backup.Content(File(ctx.cacheDir, "vide"), JSONObject().put("songs", JSONArray().put(JSONObject())))
        assertTrue(try { Backup.apply(ctx, bad, true); false } catch (e: Exception) { true })
        assertEquals(files, files()); assertEquals(data, Store.exportJson().toString())
    }

    /** Vraies sauvegardes, faites par ces versions de l'app, restaurées sur une installation neuve puis fusionnées. */
    @Test fun backupsMadeByOlderVersionsRestore() {
        for (v in listOf("6.9", "9.1", "12.0")) for (replace in listOf(true, false)) {
            wipe()
            val f = File(ctx.cacheDir, "v.zip"); javaClass.getResourceAsStream("/sauvegarde-$v.zip")!!.use { i -> f.outputStream().use { i.copyTo(it) } }
            restore(f, replace)
            val sl = Store.setlists.single()
            assertEquals(v, listOf("b", "a2"), sl.songIds); assertEquals(listOf("g"), Store.eventsOf("c").single().bandIds)
            assertEquals("Le Pub", Store.contact("c")!!.organisation); assertEquals(250.5, Store.band("g")!!.rates.single().amount!!, 0.0)
            assertEquals("Paroles\n« ici »", Projection.config(ctx, "a").pageText[1])
            assertEquals(setOf("bg_1.img", "bg_2.img"), Backgrounds.dir(ctx).list()!!.toSet())
            if (v == "6.9") continue
            assertEquals("Refrain", Lights.look(ctx, Lights.config(ctx, "a").song)!!.name); assertEquals("Intro", Lights.look(ctx, Lights.config(ctx, "a").pages[2])!!.name)
            assertEquals("t1", Lights.configFor(ctx, Store.song("b")!!, sl.id).song); assertEquals(74, Lights.bpm(ctx, "a"))
            assertEquals(listOf("q1", "flash"), Lights.fxButtons(ctx, sl.id)); assertEquals(27, Lights.devices(ctx).single().channels)
            // la première ouverture de l'éclairage ajoute les nouveautés sans toucher au reste
            LightsPack.installOnce(ctx); val keys = Remote.keys(ctx)
            assertEquals("Refrain", Lights.look(ctx, "s1")!!.name); assertTrue(keys.any { it.look == "fx_pow" })
            assertEquals(v == "12.0", keys.any { it.label == "Mon refrain" && it.hold })
        }
    }

    @Test fun mergeKeepsTheButtonsOfTheRemote() {
        fillTablet(); val f = backup(); wipe()
        song("p", "Du téléphone"); Lights.saveScenes(ctx, listOf(scene("s9", "Mienne")))
        Remote.keys(ctx); Remote.save(ctx, listOf(Remote.Key("s9", "À moi"), Remote.Key("fx_mine", "Mon nom à moi"), Remote.Key("fx_swap", "Ping")))
        restore(f, false)
        assertEquals(listOf("À moi", "Mon nom à moi", "Ping", "Refrain"), Remote.keys(ctx).map { it.label })
        assertTrue(Remote.keys(ctx).all { Lights.look(ctx, it.look) != null })
    }

    /** Une sauvegarde complète d'avant les groupes n'est pas présentée comme un morceau de l'app. */
    @Test fun oldCompleteBackupIsWhole() {
        fun c(j: JSONObject) = Backup.Content(ctx.cacheDir, j).whole
        assertTrue(c(JSONObject().put("songs", JSONArray())))
        assertFalse(c(JSONObject().put("parts", JSONArray().put(Backup.CONTACTS))))
    }

    @Test fun newInstallOffersToRestore() {
        fun home(): Boolean {
            fun texts(v: android.view.View): List<String> = if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else listOfNotNull((v as? android.widget.TextView)?.text?.toString())
            return texts(org.robolectric.Robolectric.buildActivity(HomeActivity::class.java).setup().get().window.decorView).any { "Restaurer une sauvegarde" in it }
        }
        assertTrue(home()); song("a", "A"); assertFalse(home())
        val i = android.content.Intent(ctx, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_RESTORE, true)
        val a = org.robolectric.Robolectric.buildActivity(SettingsActivity::class.java, i).setup().get()
        assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT, org.robolectric.Shadows.shadowOf(a).nextStartedActivity.action)
    }
}
