package fr.musicpdfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Scénarios et enchaînements tout prêts : ajoutés une fois, adaptés au montage, sans toucher à ce qui existe. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LightsPackTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private fun dev(id: String, n: Int, x: Float, kind: String = Lights.KIND_PAR) = Lights.Device(id, id, kind, listOf("r", "g", "b"), n, x = x)
    private val three get() = listOf(dev("par", 1, 0.1f), dev("bar", 6, 0.5f, Lights.KIND_BAR), dev("sign", 1, 0.9f, Lights.KIND_LETTERS))
    @Before fun clean() { app.getSharedPreferences("settings", 0).edit().clear().commit() }

    @Test fun addsOnceAndKeepsWhatExists() {
        Lights.saveDevices(app, three)
        Lights.saveScenarios(app, listOf(Lights.Scenario("t1", "Le mien", linkedMapOf("bar" to "red"))))
        val before = Lights.scenes(app).map { it.signature() }; val seqs = Lights.sequences(app).map { it.toJson().toString() }
        LightsPack.installOnce(app)
        assertEquals(before, Lights.scenes(app).take(before.size).map { it.signature() })
        assertEquals(seqs, Lights.sequences(app).take(seqs.size).map { it.toJson().toString() })
        assertEquals("Le mien", Lights.scenarios(app)[0].name)
        assertEquals(1 + 18, Lights.scenarios(app).size); assertEquals(seqs.size + 19, Lights.sequences(app).size)
        // pas d'ambiance en double, tout ce qui est cité existe
        val scenes = Lights.scenes(app); val ids = scenes.map { it.id }.toSet() + Lights.OFF
        assertEquals(scenes.size, scenes.map { it.name }.toSet().size)
        assertTrue(Lights.scenarios(app).all { t -> t.parts.values.all { it in ids } }); assertTrue(Lights.sequences(app).all { q -> q.steps.all { it.scene in ids } })
        // supprimés : ils ne reviennent pas tout seuls, le bouton les remet
        Lights.saveScenarios(app, emptyList()); Lights.saveSequences(app, emptyList()); LightsPack.installOnce(app)
        assertTrue(Lights.scenarios(app).isEmpty() && Lights.sequences(app).isEmpty())
        assertEquals(18, LightsPack.addScenarios(app)); assertEquals(19, LightsPack.addSequences(app)); assertEquals(0, LightsPack.addScenarios(app))
    }

    /** Mise à jour : seuls les nouveaux modèles arrivent ; un ancien supprimé ne revient pas. */
    @Test fun updateBringsOnlyTheNewOnes() {
        Lights.saveDevices(app, three)
        app.getSharedPreferences("settings", 0).edit().putBoolean("dmx_pack_seqs", true).putBoolean("dmx_pack_tabs", true).commit()
        Lights.saveSequences(app, emptyList()); LightsPack.installOnce(app)
        assertEquals(6, Lights.sequences(app).size); assertEquals(6, Lights.scenarios(app).size)
        assertEquals(5, Lights.sequences(app).count { Lights.resolve(app, it).listens }); assertEquals(5, Lights.scenarios(app).count { Lights.resolve(app, it).listens })
        Lights.saveSequences(app, emptyList()); LightsPack.installOnce(app); assertTrue(Lights.sequences(app).isEmpty())
    }

    /** VU-mètre : plus le son est fort, plus il y a de LED allumées. */
    @Test fun meterRisesWithTheSound() {
        LightsPack.installOnce(app); LightsPack.ids(app, listOf("s:vu"))
        val vu = Lights.scene(app, "pk_vu")!!
        val rig = Lights.buildRig(listOf(dev("bar", 6, 0.5f)), 0)
        fun lit(hit: Double): Int {
            val f = Sound::class.java.getDeclaredField("levels").apply { isAccessible = true }
            f.set(Sound, Sound.next(FloatArray((Sound.MAX_GATE + 1) * Sound.MAX_FALL), hit, 0.02)); Sound.available = true
            val b = vu.frame(0.0, rig, 100)[0]!!
            return (0 until 6).count { k -> (0..2).any { b[k * 3 + it].toInt() != 0 } }
        }
        try { assertEquals(listOf(0, 2, 4, 6), listOf(0.0, 0.25, 0.55, 1.0).map { lit(it) }) } finally { Sound.available = false; lit(0.0); Sound.available = false }
    }

    @Test fun scenariosFollowTheRig() {
        LightsPack.installOnce(app) // une seule lumière : pas de scénario, mais on réessaiera
        assertTrue(Lights.scenarios(app).isEmpty())
        Lights.saveDevices(app, three); LightsPack.installOnce(app)
        val rock = Lights.scenarios(app).first { it.name == "Rock rouge et blanc" }
        assertEquals(mapOf("par" to "red", "bar" to "red", "sign" to "white"), rock.parts)
        rock.parts["par"] = "blue"; Lights.saveScenarios(app, Lights.scenarios(app).map { if (it.id == rock.id) rock else it })
        assertEquals(0, LightsPack.addScenarios(app)) // modifié à la main : gardé
        Lights.saveDevices(app, listOf(dev("solo", 6, 0.5f, Lights.KIND_BAR)))
        assertEquals(18, LightsPack.addScenarios(app)); assertEquals(18, Lights.scenarios(app).size)
        val again = Lights.scenarios(app).first { it.id == rock.id }
        assertEquals(listOf("red", "red", "white", "white", "red", "red"), (0 until 6).map { again.parts[Lights.segKey("solo", it)] })
    }

    /** Chaque modèle allume vraiment les lumières, et chaque enchaînement change au fil du temps. */
    @Test fun everythingLightsUp() {
        for (rigged in listOf(three, listOf(dev("a", 1, 0.2f), dev("b", 1, 0.8f)), listOf(dev("solo", 4, 0.5f)))) {
            clean(); Lights.saveDevices(app, rigged); LightsPack.installOnce(app)
            val rig = Lights.rig(app)
            for (l in Lights.scenarios(app).map { Lights.resolve(app, it) } + Lights.sequences(app).map { Lights.resolve(app, it) }) {
                val frames = (0..300).map { l.frame(it * 0.13, rig, 100)[0]!!.toList() }
                for (d in rig.patches) assertTrue("${l.name} / ${d.device.name}", frames.any { f -> f.subList(d.address - 1, d.last).any { it.toInt() != 0 } })
                if (l is Lights.SequenceLook) assertTrue(l.name, frames.distinct().size > 1)
            }
        }
        val out = Lights.resolve(app, Lights.sequences(app).first { it.name == "Extinction douce" })
        assertTrue(out.frame(60.0, Lights.rig(app), 100)[0]!!.all { it.toInt() == 0 })
    }
}
