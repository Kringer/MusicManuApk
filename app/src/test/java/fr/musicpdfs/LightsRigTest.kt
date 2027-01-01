package fr.musicpdfs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Test

/** Calcul des adresses des appareils chaînés et des valeurs DMX envoyées (sans appareil Android). */
class LightsRigTest {
    private fun u(b: Byte) = b.toInt() and 0xFF

    private val par = Lights.Device("p", "PAR", Lights.KIND_PAR, listOf("dim", "r", "g", "b", "strobe"))
    private val bar = Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), count = 4)
    private val letters = Lights.Device("l", "Lettres", Lights.KIND_LETTERS, listOf("r", "g", "b"), count = 1, address = 100, auto = false)
    private val other = Lights.Device("o", "Sortie 2", Lights.KIND_OTHER, listOf("r", "g", "b"), universe = 1)

    @Test fun addressesFollowTheChain() {
        val rig = Lights.buildRig(listOf(par, bar, letters, other), 0)
        assertEquals(listOf(1, 6, 100, 1), rig.patches.map { it.address })
        assertEquals(listOf(5, 17, 102, 3), rig.patches.map { it.last })
        assertEquals(setOf(0, 1), rig.universes)
        assertEquals(1 + 4 + 1 + 1, rig.units)
        assertTrue(Lights.overlaps(rig).isEmpty())
    }

    @Test fun overlapIsDetected() {
        val clash = Lights.Device("c", "Doublon", layout = listOf("r", "g", "b"), address = 3, auto = false)
        assertEquals(1, Lights.overlaps(Lights.buildRig(listOf(par, clash), 0)).size)
    }

    @Test fun sceneLightsEveryDevice() {
        val rig = Lights.buildRig(listOf(par, bar), 0)
        val red = Lights.Scene("red", "Rouge", 255, 0, 0)
        val f = red.frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(255, 255, 0, 0, 0), (0..4).map { u(f[it]) })        // PAR : dim, r, g, b, strobe
        for (seg in 0 until 4) assertEquals(listOf(255, 0, 0), (0..2).map { u(f[5 + seg * 3 + it]) }) // 4 segments
    }

    @Test fun scenarioGivesEachDeviceItsOwnLook() {
        val rig = Lights.buildRig(listOf(par, bar, other), 0)
        val look = Lights.ScenarioLook("t", "Test", mapOf(
            "p" to Lights.Scene("red", "Rouge", 255, 0, 0),
            "o" to Lights.Scene("blue", "Bleu", 0, 0, 255, dim = 50)))
        val f = look.frame(0.0, rig, 100)
        val u0 = f[0]!!; val u1 = f[1]!!
        assertEquals(listOf(255, 255, 0, 0, 0), (0..4).map { u(u0[it]) })
        assertTrue((5..16).all { u0[it].toInt() == 0 })            // barre sans ambiance : éteinte
        assertEquals(listOf(0, 0, 128), (0..2).map { u(u1[it]) })   // univers 1, pas de canal dimmer : couleur × 50 %
    }

    @Test fun masterScalesColoursWithoutDimmer() {
        val rig = Lights.buildRig(listOf(bar), 0)
        val f = Lights.Scene("w", "Blanc", 200, 200, 200).frame(0.0, rig, 50)[0]!!
        assertEquals(100, u(f[0]))
    }

    @Test fun legacySingleFixtureKeepsItsAddress() {
        val legacy = Lights.Device("d1", "Projecteurs", Lights.KIND_PAR, listOf("r", "g", "b"), count = 2, address = 10, auto = false)
        val rig = Lights.buildRig(listOf(legacy), 0)
        val f = Lights.Scene("g", "Vert", 0, 255, 0).frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(0, 255, 0, 0, 255, 0), (9..14).map { u(f[it]) })
        assertTrue((0..8).all { f[it].toInt() == 0 })
    }

    @Test fun chaseRunsAcrossAllDevices() {
        val a = Lights.Device("a", "A", layout = listOf("r", "g", "b"))
        val b = Lights.Device("b", "B", layout = listOf("r", "g", "b"))
        val rig = Lights.buildRig(listOf(a, b), 0)
        val chase = Lights.Scene("c", "Chenillard", 255, 0, 0, effect = Lights.FX_CHASE, speed = 1) // 0,5 pas / s
        val t0 = chase.frame(0.0, rig, 100)[0]!!
        val t1 = chase.frame(2.1, rig, 100)[0]!!
        assertEquals(255 to 0, u(t0[0]) to u(t0[3]))
        assertEquals(0 to 255, u(t1[0]) to u(t1[3]))
    }

    @Test fun scenarioLedByLed() {
        // 2 barres de 6 LED (R, V, B) : 2 rouges, 2 blanches, le reste vert
        val b1 = Lights.Device("b1", "Barre 1", Lights.KIND_BAR, listOf("r", "g", "b"), count = 6)
        val b2 = Lights.Device("b2", "Barre 2", Lights.KIND_BAR, listOf("r", "g", "b"), count = 6)
        val rig = Lights.buildRig(listOf(b1, b2), 0)
        val red = Lights.Scene("red", "Rouge", 255, 0, 0)
        val white = Lights.Scene("white", "Blanc", 255, 255, 255)
        val green = Lights.Scene("green", "Vert", 0, 255, 0)
        val look = Lights.ScenarioLook("t", "LED", mapOf(
            "b1" to green, "b2" to green,
            Lights.segKey("b1", 0) to red, Lights.segKey("b1", 1) to red,
            Lights.segKey("b1", 2) to white, Lights.segKey("b1", 3) to white))
        val f = look.frame(0.0, rig, 100)[0]!!
        fun led(i: Int) = (0..2).map { u(f[i * 3 + it]) }
        assertEquals(listOf(255, 0, 0), led(0)); assertEquals(listOf(255, 0, 0), led(1))
        assertEquals(listOf(255, 255, 255), led(2)); assertEquals(listOf(255, 255, 255), led(3))
        for (i in 4 until 12) assertEquals(listOf(0, 255, 0), led(i))
    }

    @Test fun segmentTurnedOffInsideALitBar() {
        val bar4 = Lights.Device("b", "Barre", Lights.KIND_BAR, listOf("r", "g", "b"), count = 4)
        val rig = Lights.buildRig(listOf(bar4), 0)
        val off = Lights.Scene(Lights.OFF, "Éteint", 0, 0, 0, dim = 0)
        val look = Lights.ScenarioLook("t", "x", mapOf("b" to Lights.Scene("blue", "Bleu", 0, 0, 255), Lights.segKey("b", 1) to off))
        val f = look.frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(0, 0, 255, 0, 0, 0, 0, 0, 255), (0..8).map { u(f[it]) })
    }

    @Test fun ambianceWithLedPatternRepeatsOnEachBar() {
        val b1 = Lights.Device("b1", "Barre 1", Lights.KIND_BAR, listOf("r", "g", "b"), count = 6)
        val b2 = Lights.Device("b2", "Barre 2", Lights.KIND_BAR, listOf("r", "g", "b"), count = 6)
        val rig = Lights.buildRig(listOf(b1, b2), 0)
        val s = Lights.Scene("p", "Motif", 0, 255, 0, pattern = listOf(0xFF0000, 0xFF0000, 0xFFFFFF, 0xFFFFFF, 0x00FF00, 0x00FF00))
        val f = s.frame(0.0, rig, 100)[0]!!
        fun led(i: Int) = (0..2).map { u(f[i * 3 + it]) }
        for (bar in 0..1) {
            val o = bar * 6
            assertEquals(listOf(255, 0, 0), led(o)); assertEquals(listOf(255, 0, 0), led(o + 1))
            assertEquals(listOf(255, 255, 255), led(o + 2)); assertEquals(listOf(0, 255, 0), led(o + 5))
        }
    }

    // ---------- Stairville CLB5 6P RGB WW, mode 26 canaux : [dim] + 6 × [R, V, B, Blanc] + [strobo] ----------

    private fun clb5(id: String, addr: Int = 1, auto: Boolean = true) = Lights.Device(id, "CLB5 $id", Lights.KIND_BAR,
        listOf("r", "g", "b", "w"), count = 6, address = addr, auto = auto, head = listOf("dim"), tail = listOf("strobe"))

    @Test fun clb5UniformColour() {
        val rig = Lights.buildRig(listOf(clb5("a")), 0)
        assertEquals(26, rig.patches[0].device.channels)
        val f = Lights.Scene("vb", "Vert bleuté", 0, 255, 30).frame(0.0, rig, 100)[0]!!
        val expected = listOf(255) + List(6) { listOf(0, 255, 30, 0) }.flatten() + listOf(0)
        assertEquals(expected, (0 until 26).map { u(f[it]) })
        assertEquals(0, u(f[26]))
    }

    @Test fun clb5IndividualColours() {
        val rig = Lights.buildRig(listOf(clb5("a")), 0)
        val red = Lights.Scene("red", "Rouge", 255, 0, 0)
        val white = Lights.Scene("white", "Blanc", 0, 0, 0, w = 255)
        val blue = Lights.Scene("blue", "Bleu", 0, 0, 255)
        val violet = Lights.Scene("violet", "Violet", 180, 0, 255)
        val look = Lights.ScenarioLook("t", "Test 2", mapOf(
            Lights.segKey("a", 0) to red, Lights.segKey("a", 1) to red,
            Lights.segKey("a", 2) to white, Lights.segKey("a", 3) to white,
            Lights.segKey("a", 4) to blue, Lights.segKey("a", 5) to violet))
        val f = look.frame(0.0, rig, 100)[0]!!
        val expected = listOf(255, 255, 0, 0, 0, 255, 0, 0, 0, 0, 0, 0, 255, 0, 0, 0, 255, 0, 0, 255, 0, 180, 0, 255, 0, 0)
        assertEquals(expected, (0 until 26).map { u(f[it]) })
    }

    @Test fun twoClb5BarsAreIndependent() {
        val rig = Lights.buildRig(listOf(clb5("a"), clb5("b")), 0)
        assertEquals(listOf(1, 27), rig.patches.map { it.address })
        assertEquals(listOf(26, 52), rig.patches.map { it.last })
        val look = Lights.ScenarioLook("t", "x", mapOf("b" to Lights.Scene("red", "Rouge", 255, 0, 0)))
        val f = look.frame(0.0, rig, 100)[0]!!
        assertTrue((0 until 26).all { f[it].toInt() == 0 })                 // barre 1 intacte (éteinte)
        assertEquals(listOf(255, 255, 0, 0, 0), (26..30).map { u(f[it]) })  // barre 2 : dim + spot 1 rouge
        assertEquals(0, u(f[51]))                                            // strobo de la barre 2 à 0
        assertEquals(0, u(f[52]))                                            // rien au-delà
    }

    @Test fun clb5MasterDimsColoursNotTheGeneralDimmer() {
        val rig = Lights.buildRig(listOf(clb5("a")), 0)
        val f = Lights.Scene("w", "Blanc", 200, 200, 200).frame(0.0, rig, 50)[0]!!
        assertEquals(255, u(f[0]))
        assertEquals(100, u(f[1]))
    }

    @Test fun ambianceOnlySomeLedsBlink() {
        // 2 rouges fixes, 2 blanches qui clignotent, 2 rouges fixes (barre CLB5 26 canaux)
        val dev = Lights.Device("a", "CLB5", Lights.KIND_BAR, listOf("r", "g", "b", "w"), count = 6, head = listOf("dim"), tail = listOf("strobe"))
        val rig = Lights.buildRig(listOf(dev), 0)
        val s = Lights.Scene("solo", "Solo batterie", 255, 0, 0, effect = Lights.FX_BLINK,
            pattern = listOf(0xFF0000, 0xFF0000, 0xFFFFFF, 0xFFFFFF, 0xFF0000, 0xFF0000), still = setOf(0, 1, 4, 5))
        val again = s.copy()
        assertEquals(setOf(0, 1, 4, 5), again.still)
        val on = again.frame(0.0, rig, 100)[0]!!
        val off = again.frame(0.45, rig, 100)[0]!!   // demi-période du clignotement (vitesse 5)
        fun seg(f: ByteArray, k: Int) = (0 until 4).map { u(f[1 + k * 4 + it]) }
        assertEquals(listOf(255, 255, 255, 0), seg(on, 2))
        assertEquals(listOf(255, 0, 0, 0), seg(on, 0))
        assertEquals(listOf(0, 0, 0, 0), seg(off, 2)); assertEquals(listOf(0, 0, 0, 0), seg(off, 3))
        assertEquals(listOf(255, 0, 0, 0), seg(off, 0)); assertEquals(listOf(255, 0, 0, 0), seg(off, 5))
    }

    @Test fun someLedsFollowTheMusic() {
        val dev = Lights.Device("a", "CLB5", Lights.KIND_BAR, listOf("r", "g", "b", "w"), count = 6, head = listOf("dim"), tail = listOf("strobe"))
        val rig = Lights.buildRig(listOf(dev), 0)
        val s = Lights.Scene("m", "Musique", 255, 0, 0, effect = Lights.FX_MUSIC, speed = 3,
            pattern = List(6) { 0xFF0000 }, still = setOf(0, 1, 2))
        assertTrue(s.listens)
        fun seg(f: ByteArray, k: Int) = u(f[1 + k * 4])
        try {
            Sound.available = true
            Sound.level = 0f
            var f = s.frame(0.0, rig, 100)[0]!!
            assertEquals(listOf(255, 255, 255, 0, 0, 0), (0 until 6).map { seg(f, it) })   // silence : 3 fixes, 3 éteintes
            Sound.level = 0.5f
            f = s.frame(0.0, rig, 100)[0]!!
            assertEquals(255, seg(f, 0)); assertEquals(Math.round(255 * 0.5f * 0.96f), seg(f, 4))
            Sound.available = false                                                       // pas de micro : reste allumé
            f = s.frame(0.0, rig, 100)[0]!!
            assertEquals(255, seg(f, 5))
        } finally { Sound.available = false; Sound.level = 0f }
    }

    /** Bruit de fond, un coup de caisse claire, puis [after] s de bruit : niveau selon le seuil et la retombée. */
    private fun afterHit(after: Double, gate: Int = 0, fall: Int = Sound.FALL): Double {
        var st = doubleArrayOf(0.0, 0.0, 0.0); var lv = FloatArray((Sound.MAX_GATE + 1) * Sound.MAX_FALL)
        fun hear(rms: Double) { st = Sound.measure(rms, st[0], st[1], 0.02); lv = Sound.next(lv, st[2], 0.02) }
        repeat(100) { hear(100.0) }
        hear(5000.0); repeat(Math.round(after / 0.02).toInt()) { hear(100.0) }
        return lv[gate * Sound.MAX_FALL + fall - 1].toDouble()
    }

    @Test fun soundEnvelopeJumpsThenFalls() {
        assertTrue(afterHit(0.0) > 0.9); assertTrue(afterHit(0.5) < 0.1)
        assertTrue(afterHit(0.1, fall = 1) < afterHit(0.1)); assertTrue(afterHit(0.5, fall = 10) > 0.6)   // sèche, longue
        assertTrue(afterHit(0.0, gate = 9) > 0.9)                                                         // un gros coup passe tous les seuils
        assertEquals(afterHit(0.2), afterHit(0.2, gate = 5), 0.05)                                        // le seuil ne raccourcit pas la retombée
    }

    @Test fun smallSoundsStayUnderTheGate() {
        val lv = Sound.next(FloatArray(100), 0.45, 0.02)
        assertEquals(0.45f, lv[Sound.FALL - 1], 0.001f); assertTrue(lv[10 + Sound.FALL - 1] > 0f)
        assertEquals(0f, lv[50 + Sound.FALL - 1], 0f)
    }

    @Test fun blinkWithChosenMilliseconds() {
        val rig = Lights.buildRig(listOf(Lights.Device("p", "PAR", layout = listOf("r", "g", "b"))), 0)
        val s = Lights.Scene("b", "Blanc 300/200", 255, 255, 255, effect = Lights.FX_BLINK, onMs = 300, offMs = 200)
        assertEquals(300 to 200, Lights.blinkMs(s))
        fun lit(t: Double) = u(s.frame(t, rig, 100)[0]!![0]) > 0
        assertTrue(lit(0.0)); assertTrue(lit(0.29)); assertFalse(lit(0.31)); assertFalse(lit(0.49)); assertTrue(lit(0.51))
        assertEquals(331 to 331, Lights.blinkMs(Lights.Scene("x", "x", 1, 1, 1, effect = Lights.FX_BLINK)))
    }

    @Test fun patternChainsAcrossDevices() {
        // barre CLB5 de 6 puis 2 PAR : LED 1 à 8 à la suite
        val bar = Lights.Device("a", "CLB5", Lights.KIND_BAR, listOf("r", "g", "b", "w"), count = 6, head = listOf("dim"), tail = listOf("strobe"))
        val p1 = Lights.Device("p1", "PAR 1", layout = listOf("r", "g", "b"))
        val p2 = Lights.Device("p2", "PAR 2", layout = listOf("r", "g", "b"))
        val rig = Lights.buildRig(listOf(bar, p1, p2), 0)
        val cols = listOf(0xFF0000, 0xFF0000, 0x0000FF, 0x0000FF, 0xFF0000, 0xFF0000, 0x00FF00, 0xFFFF00)
        val s = Lights.Scene("c", "8 LED", 0, 0, 0, pattern = cols, chain = true)
        val f = s.frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(0, 0, 255), (9..11).map { u(f[it]) })          // LED 3 (barre) bleue
        assertEquals(listOf(0, 255, 0), (26..28).map { u(f[it]) })         // PAR 1 = LED 7 verte
        assertEquals(listOf(255, 255, 0), (29..31).map { u(f[it]) })       // PAR 2 = LED 8 jaune
        val rep = s.copy().apply { chain = false }.frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(255, 0, 0), (26..28).map { u(rep[it]) })       // sans « à la suite » : LED 1 du motif, comme avant
    }

    @Test fun blinkFollowsTheSongTempo() {
        val rig = Lights.buildRig(listOf(Lights.Device("p", "PAR", layout = listOf("r", "g", "b"))), 0)
        val s = Lights.Scene("b", "Clignote", 255, 255, 255, effect = Lights.FX_BLINK, speed = 1)
        try {
            Lights.beats = 2.1; assertTrue(u(s.frame(0.0, rig, 100)[0]!![0]) > 0)    // début du temps : allumé
            Lights.beats = 2.6; assertEquals(0, u(s.frame(0.0, rig, 100)[0]!![0]))    // 2e moitié : éteint
            val timed = s.copy().apply { onMs = 1000; offMs = 1000 }
            Lights.beats = 2.6; assertTrue(u(timed.frame(0.2, rig, 100)[0]!![0]) > 0) // durées en ms prioritaires
        } finally { Lights.beats = -1.0 }
    }

    @Test fun workshopSceneBlinksOnlyChosenLedsAcrossDevices() {
        // atelier : barre de 6 + 1 PAR, à la suite ; seule la LED 7 (le PAR) clignote
        val bar = Lights.Device("a", "CLB5", Lights.KIND_BAR, listOf("r", "g", "b", "w"), count = 6, head = listOf("dim"), tail = listOf("strobe"))
        val par = Lights.Device("p", "PAR", layout = listOf("r", "g", "b"))
        val rig = Lights.buildRig(listOf(bar, par), 0)
        val s = Lights.Scene("w", "Atelier", 255, 0, 0, effect = Lights.FX_BLINK, speed = 1, chain = true,
            pattern = List(6) { 0xFF0000 } + 0x0000FF, still = (0 until 6).toSet())
        val off = s.frame(1.5, rig, 100)[0]!!   // 2e moitié du clignotement lent (1 s allumé / 1 s éteint)
        assertEquals(255, u(off[1]))                              // barre : fixe
        assertEquals(listOf(0, 0, 0), (26..28).map { u(off[it]) }) // PAR : éteint pendant le clignotement
        val on = s.frame(0.2, rig, 100)[0]!!
        assertEquals(listOf(0, 0, 255), (26..28).map { u(on[it]) })
    }

    @Test fun eachLedHasItsOwnEffect() {
        // 4 PAR : 1 clignote, 2 arc-en-ciel, 3 et 4 en chenillard… et un 5e fixe
        val pars = (1..5).map { Lights.Device("p$it", "PAR $it", layout = listOf("r", "g", "b")) }
        val rig = Lights.buildRig(pars, 0)
        val s = Lights.Scene("x", "Mix", 255, 255, 255, effect = Lights.FX_CHASE, speed = 1, chain = true,
            pattern = List(5) { 0xFFFFFF }, still = setOf(4), ledFx = mapOf(0 to Lights.FX_BLINK, 1 to Lights.FX_PULSE))
        assertEquals(listOf(2, 3), s.chaseGroup())
        fun rgb(f: ByteArray, i: Int) = (i * 3 until i * 3 + 3).map { u(f[it]) }
        val a = s.frame(0.2, rig, 100)[0]!!; val b = s.frame(1.5, rig, 100)[0]!!
        assertEquals(listOf(255, 255, 255), rgb(a, 0)); assertEquals(listOf(0, 0, 0), rgb(b, 0))   // PAR 1 clignote
        assertTrue(rgb(a, 1) != rgb(b, 1))                                                          // PAR 2 respire (arc-en-ciel : Android seulement)
        assertEquals(listOf(255, 255, 255), rgb(a, 2)); assertEquals(listOf(0, 0, 0), rgb(a, 3))   // chenillard : 3 puis 4
        val c = s.frame(2.5, rig, 100)[0]!!                                                           // pas suivant du chenillard
        assertEquals(listOf(0, 0, 0), rgb(c, 2)); assertEquals(listOf(255, 255, 255), rgb(c, 3))
        assertEquals(listOf(255, 255, 255), rgb(a, 4)); assertEquals(listOf(255, 255, 255), rgb(b, 4)) // PAR 5 fixe
        assertTrue(s.animated)
    }

    @Test fun ledStateForTheWorkshopPreview() {
        val s = Lights.Scene("b", "x", 0, 0, 255, effect = Lights.FX_BLINK, speed = 1, chain = true, pattern = listOf(0x00FF00, 0xFF0000),
            still = setOf(1))
        assertEquals(1f, Lights.ledState(s, 0.2, 0, 0, 2, 100).level)
        assertEquals(0f, Lights.ledState(s, 1.5, 0, 0, 2, 100).level)       // LED 1 clignote : éteinte
        assertEquals(1f, Lights.ledState(s, 1.5, 1, 1, 2, 100).level)       // LED 2 fixe
        assertEquals(listOf(255, 0, 0), Lights.ledState(s, 1.5, 1, 1, 2, 100).rgb.toList())
    }

    @Test fun ledHasItsOwnSpeed() {
        val s = Lights.Scene("p", "x", 255, 255, 255, effect = Lights.FX_BLINK, speed = 1, chain = true, pattern = listOf(0xFFFFFF, 0xFFFFFF),
            ledSpeed = mapOf(1 to 10))
        assertEquals(1, s.speedAt(0)); assertEquals(10, s.speedAt(1))
        // vitesse 1 : 1 s allumé / 1 s éteint ; vitesse 10 : ~83 ms
        assertEquals(1f, Lights.ledState(s, 0.1, 0, 0, 2, 100).level)
        assertEquals(0f, Lights.ledState(s, 0.1, 1, 1, 2, 100).level)
    }

    @Test fun templatesFitAnyRig() {
        for (n in listOf(1, 2, 6, 8, 13)) for (t in WorkshopTemplates.ALL) {
            val d = t.build(n)
            assertEquals(t.name, n, d.colors.size); assertEquals(n, d.fx.size); assertEquals(n, d.speed.size)
            assertTrue(t.name, d.fx.all { it in Lights.EFFECTS } && d.speed.all { it in 1..10 })
        }
        assertTrue(WorkshopTemplates.ALL.size >= 30)
        assertEquals(setOf(2, 3), WorkshopTemplates.middle(6))
        assertEquals(listOf(0xFF0000, 0x00FF00), WorkshopTemplates.grad(2, listOf(0xFF0000, 0x00FF00)).toList())
    }

    @Test fun clb24AddedAtTheEndKeepsTheRestInPlace() {
        // CLB5 (26) + 2 PAR RVB (3) puis la CLB2.4 en 14 canaux : elle commence à 33, les autres ne bougent pas
        val prof = Lights.DEVICE_PROFILES.first { it.label.startsWith("Stairville CLB2.4") }
        val clb24 = Lights.Device("c", "CLB2.4", Lights.KIND_BAR, Lights.parseLayout(prof.seg), count = prof.count,
            head = Lights.parseRoles(prof.head), tail = Lights.parseRoles(prof.tail))
        val devs = listOf(clb5("a"), Lights.Device("p1", "PAR 1", layout = listOf("r", "g", "b")),
            Lights.Device("p2", "PAR 2", layout = listOf("r", "g", "b")), clb24)
        val rig = Lights.buildRig(devs, 0)
        assertEquals(listOf(1, 27, 30, 33), rig.patches.map { it.address })
        assertEquals(14, rig.patches[3].device.channels)
        assertEquals(46, rig.patches[3].last)
        val f = Lights.Scene("v", "Vert", 0, 255, 30).frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(255) + List(4) { listOf(0, 255, 30) }.flatten() + listOf(0), (32 until 46).map { u(f[it]) })
        assertEquals(255, u(f[0])); assertEquals(listOf(0, 255, 30), (26..28).map { u(f[it]) })   // CLB5 et PAR 1 inchangés
    }

    @Test fun twoClb24BarsMakeSixteenLeds() {
        val prof = Lights.DEVICE_PROFILES.first { it.label.startsWith("Stairville CLB2.4") }
        fun bar(id: String) = Lights.Device(id, id, Lights.KIND_BAR, Lights.parseLayout(prof.seg), count = prof.count,
            head = Lights.parseRoles(prof.head), tail = Lights.parseRoles(prof.tail))
        val devs = listOf(clb5("a"), Lights.Device("p1", "PAR 1", layout = listOf("r", "g", "b")),
            Lights.Device("p2", "PAR 2", layout = listOf("r", "g", "b")), bar("g"), bar("d"))
        val rig = Lights.buildRig(devs, 0)
        assertEquals(listOf(1, 27, 30, 33, 47), rig.patches.map { it.address })
        assertEquals(60, rig.patches[4].last)
        assertEquals(16, rig.units)
        // à la suite : LED 13 à 16 = PAR de la 2e CLB2.4
        val cols = List(16) { if (it >= 12) 0x0000FF else 0xFF0000 }
        val f = Lights.Scene("x", "x", 0, 0, 0, pattern = cols, chain = true).frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(255, 0, 0), (33..35).map { u(f[it]) })   // 1re CLB2.4, PAR 1 rouge
        assertEquals(listOf(0, 0, 255), (47..49).map { u(f[it]) })   // 2e CLB2.4, PAR 1 bleu
        assertEquals(255, u(f[46])); assertEquals(0, u(f[59]))       // intensité à fond, strobo à 0
    }

    private fun clb24x7(id: String): Lights.Device {
        val prof = Lights.DEVICE_PROFILES.first { it.label.contains("CLB2.4") && it.label.contains("7 canaux") }
        return Lights.Device(id, id, Lights.KIND_BAR, Lights.parseLayout(prof.seg), count = prof.count,
            head = Lights.parseRoles(prof.head), tail = Lights.parseRoles(prof.tail))
    }

    @Test fun clb24SevenChannelsColourAndAuto() {
        // ordre de Manu : CLB2.4, PAR, PAR, CLB2.4 (7 canaux) → adresses 1, 8, 11, 14
        val devs = listOf(clb24x7("g"), Lights.Device("p1", "PAR 1", layout = listOf("r", "g", "b")),
            Lights.Device("p2", "PAR 2", layout = listOf("r", "g", "b")), clb24x7("d"))
        val rig = Lights.buildRig(devs, 0)
        assertEquals(listOf(1, 8, 11, 14), rig.patches.map { it.address })
        assertEquals(7, rig.patches[0].device.channels); assertTrue(rig.patches[0].device.hasAuto)
        val pink = Lights.Scene("p", "Rose", 255, 30, 120)
        var f = pink.frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(255, 255, 30, 120, 0, 0, 0), (0 until 7).map { u(f[it]) })      // je pilote : couleur, programme 0
        // barre 1 en mode musique (Atelier), PAR bleu / rouge, barre 2 pilotée
        val s = Lights.Scene("m", "Mix", 0, 0, 0, chain = true, pattern = listOf(0xFFFFFF, 0x0000FF, 0xFF0000, 0x00FF00),
            ledFx = mapOf(0 to Lights.FX_AUTO))
        f = s.frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(255, 0, 0, 0, 255, 0, 0), (0 until 7).map { u(f[it]) })          // barre 1 : se débrouille
        assertEquals(listOf(0, 0, 255), (7..9).map { u(f[it]) })                              // PAR 1 bleu
        assertEquals(listOf(255, 0, 0), (10..12).map { u(f[it]) })                            // PAR 2 rouge
        assertEquals(listOf(255, 0, 255, 0, 0, 0, 0), (13..19).map { u(f[it]) })             // barre 2 : verte, pilotée
        try {
            Lights.autoDevices = setOf("d")                                                    // depuis le lecteur : barre 2 rendue
            f = pink.frame(0.0, rig, 100)[0]!!
            assertEquals(255, u(f[17])); assertEquals(listOf(0, 0, 0), (14..16).map { u(f[it]) })
            assertEquals(0, u(f[4])); assertEquals(255, u(f[1]))                              // barre 1 reste à moi
            Lights.autoAll = true
            f = Lights.Scene(Lights.OFF, "Noir", 0, 0, 0, dim = 0).frame(0.0, rig, 100)[0]!!                                     // Noir : jamais de mode musique
            assertTrue((0 until 20).all { f[it].toInt() == 0 || it == 0 || it == 13 })
            assertEquals(0, u(f[4])); assertEquals(0, u(f[17]))
        } finally { Lights.autoAll = false; Lights.autoDevices = emptySet() }
    }

    @Test fun twoLedsAlternateWithChase() {
        // barre rouge et barre bleue qui clignotent en alternance, PAR fixes
        val devs = listOf(clb24x7("g"), Lights.Device("p1", "PAR 1", layout = listOf("r", "g", "b")), clb24x7("d"))
        val rig = Lights.buildRig(devs, 0)
        val s = Lights.Scene("a", "Alterne", 0, 0, 0, effect = Lights.FX_CHASE, speed = 1, chain = true,
            pattern = listOf(0xFF0000, 0xFFFFFF, 0x0000FF), still = setOf(1))
        val a = s.frame(0.2, rig, 100)[0]!!; val b = s.frame(2.5, rig, 100)[0]!!
        assertEquals(255, u(a[1])); assertEquals(0, u(a[13]))     // d'abord la rouge
        assertEquals(0, u(b[1])); assertEquals(255, u(b[13]))     // puis la bleue
        assertEquals(255, u(a[7])); assertEquals(255, u(b[7]))    // PAR fixe blanc
    }

    @Test fun sequenceWithSecondsLapsAndUntilTheEnd() {
        val rig = Lights.buildRig(listOf(Lights.Device("p", "PAR", layout = listOf("r", "g", "b")), Lights.Device("q", "PAR", layout = listOf("r", "g", "b"))), 0)
        val blue = Lights.Scene("b", "Bleu", 0, 0, 255)
        val chase = Lights.Scene("c", "Chenillard", 255, 0, 0, effect = Lights.FX_CHASE, speed = 1)
        val pink = Lights.Scene("p", "Rose", 255, 30, 120)
        // 2 tours de chenillard sur 2 PAR à vitesse 1 (0,5 pas/s) = 2 × 2 / 0,5 = 8 s
        assertEquals(4.0, Lights.lapSeconds(chase, 2), 1e-6)
        assertEquals(8.0, Lights.stepSeconds(Lights.Step("c", 1f, laps = 2), chase, 2), 1e-6)
        val q = Lights.Sequence("q", "Début", loop = true, steps = mutableListOf(
            Lights.Step("b", 20f), Lights.Step("c", 1f, laps = 2), Lights.Step("p", 1f, end = true), Lights.Step("b", 5f)))
        // comme resolve : l'étape « jusqu'à la fin » arrête l'enchaînement, pas de boucle
        val look = Lights.SequenceLook(q.copy().apply { loop = false }, listOf(blue, chase, pink), listOf(20.0, 8.0, 1.0))
        assertEquals(255, u(look.frame(10.0, rig, 100)[0]!![2]))     // bleu
        assertEquals(255, u(look.frame(20.5, rig, 100)[0]!![0]))     // chenillard
        assertEquals(30, u(look.frame(600.0, rig, 100)[0]!![1]))     // rose jusqu'à la fin
    }

    @Test fun slowPassageOverTheWholeStep() {
        val rig = Lights.buildRig(listOf(Lights.Device("p", "PAR", layout = listOf("r", "g", "b"))), 0)
        val blue = Lights.Scene("b", "Bleu", 0, 0, 255); val red = Lights.Scene("r", "Rouge", 255, 0, 0)
        val q = Lights.Sequence("q", "Bleu vers rouge", loop = false)
        // étape 2 : passage lent sur ses 20 s, puis l'étape 3 arrive d'un coup
        val look = Lights.SequenceLook(q, listOf(blue, red, blue), listOf(1.0, 20.0, 5.0), listOf(0.0, 20.0, 0.0))
        val mid = look.frame(11.0, rig, 100)[0]!!
        assertTrue(u(mid[0]) in 120..135); assertTrue(u(mid[2]) in 120..135)
        assertEquals(255, u(look.frame(21.05, rig, 100)[0]!![2]))   // d'un coup : bleu tout de suite
    }

    @Test fun autoAmbianceForAPage() {
        val rig = Lights.buildRig(listOf(clb24x7("g"), Lights.Device("p1", "PAR 1", layout = listOf("r", "g", "b"))), 0)
        val f = Lights.Scene(Lights.AUTO_ID, "Auto", 0, 0, 0, dim = 0, auto = true).frame(0.0, rig, 100)[0]!!
        assertEquals(listOf(255, 0, 0, 0, 255, 0, 0), (0 until 7).map { u(f[it]) })   // barre : mode musique
        assertEquals(listOf(0, 0, 0), (7..9).map { u(f[it]) })                         // PAR éteint
    }
}
