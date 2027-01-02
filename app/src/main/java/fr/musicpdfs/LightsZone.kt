package fr.musicpdfs

/**
 * Une partie des projecteurs : une moitié de la scène, ou des appareils choisis. Écriture : "" (tous), [LEFT], [RIGHT],
 * [SWAP] (la gauche puis la droite, tout seul) ou "d:<id>,<id>".
 */
object LightsZone {
    const val ALL = ""
    const val LEFT = "left"
    const val RIGHT = "right"
    const val SWAP = "swap"
    const val DEVICES = "d:"

    /** LED concernées (rangs dans l'appareil), par appareil. Vide si aucune : appareils débranchés, ou une seule lumière à couper en deux. */
    fun units(rig: Lights.Rig, zone: String): Map<Lights.Patch, List<Int>> {
        fun whole(p: Lights.Patch) = (0 until p.device.count).toList()
        if (zone == ALL || zone == SWAP) return rig.patches.associateWith { whole(it) }
        if (zone.startsWith(DEVICES)) { val ids = zone.removePrefix(DEVICES).split(','); return rig.patches.filter { it.device.id in ids }.associateWith { whole(it) } }
        val at = places(rig)
        return rig.patches.associateWith { p ->
            val n = p.device.count; val x = at[p]!!
            // un appareil au milieu se partage LED par LED ; un projecteur seul au milieu n'est d'aucun côté
            when { x < -0.1f -> if (zone == LEFT) whole(p) else emptyList(); x > 0.1f -> if (zone == RIGHT) whole(p) else emptyList()
                else -> if (zone == LEFT) (0 until n / 2).toList() else ((n + 1) / 2 until n).toList() }
        }.filterValues { it.isNotEmpty() }
    }

    /** Place de chaque appareil dans le montage : -1 tout à gauche, 0 au milieu, 1 tout à droite. */
    private fun places(rig: Lights.Rig): Map<Lights.Patch, Float> {
        val l = rig.patches
        val lo = l.minOfOrNull { it.device.x } ?: 0f; val hi = l.maxOfOrNull { it.device.x } ?: 0f
        return if (l.size < 2) l.associateWith { 0f }
            else if (hi - lo < 0.02f) l.withIndex().associate { (i, p) -> p to i * 2f / (l.size - 1) - 1 } // jamais placés : l'ordre du branchement
            else l.associateWith { (it.device.x - lo) * 2 / (hi - lo) - 1 }
    }
    /** Éloignement du milieu (0 à 1) de la LED [k] de [p]. */
    private fun far(places: Map<Lights.Patch, Float>, p: Lights.Patch, k: Int): Double {
        val n = p.device.count; val x = places[p]!!.toDouble()
        return Math.abs(x + if (places.size < 2 && n > 1) k * 2.0 / (n - 1) - 1 else 0.0).coerceIn(0.0, 1.0)
    }

    /** Gauche et droite existent-elles pour ce montage ? */
    fun canSplit(rig: Lights.Rig) = units(rig, LEFT).isNotEmpty() && units(rig, RIGHT).isNotEmpty()

    /** Éclat : plein feu, puis la lumière s'en va du milieu vers les bords. Durée totale en secondes. */
    const val BURST = 0.95
    private fun burst(t: Double, far: Double): Double { val m = (1 - (t - 0.1 - 0.25 * far) / 0.6).coerceIn(0.0, 1.0); return m * m }

    /** Une lumière posée par-dessus celle qui joue, sur une zone. [key] : qui l'a posée. [burst] : un éclat, qui s'en va tout seul. */
    class Layer(val key: String, val look: Lights.Look, val zone: String, val start: Long, val burst: Boolean = false) {
        fun with(l: Lights.Look) = Layer(key, l, zone, start, burst)
        val animated get() = burst || zone == SWAP || look.animated
        fun over(now: Long) = burst && now - start > BURST * 1000
    }

    /** Écrit [layer] dans [out], [t] secondes après son début ; les autres projecteurs ne changent pas. */
    fun draw(out: Map<Int, ByteArray>, layer: Layer, t: Double, rig: Lights.Rig, master: Int) {
        if (layer.zone == SWAP) {
            val beat = Lights.beats
            val right = (if (beat >= 0) beat.toLong() else (t * 2).toLong()) % 2 == 1L
            put(out, Lights.darkLook, t, rig, units(rig, ALL), master) { _, _ -> 1.0 }
            put(out, layer.look, t, rig, units(rig, if (right) RIGHT else LEFT), master) { _, _ -> 1.0 }
            return
        }
        val at = if (layer.burst) places(rig) else emptyMap()
        put(out, layer.look, t, rig, units(rig, layer.zone), master) { p, k -> if (layer.burst) burst(t, far(at, p, k)) else 1.0 }
    }

    private fun put(out: Map<Int, ByteArray>, look: Lights.Look, t: Double, rig: Lights.Rig, units: Map<Lights.Patch, List<Int>>, master: Int, part: (Lights.Patch, Int) -> Double) {
        // la zone est jouée comme un petit montage à elle : un chenillard y fait tout son tour
        var n = 0
        val sub = units.keys.map { p -> Lights.Patch(p.device, p.universe, p.address, n, p.at).also { n += p.device.count } }
        val f = look.frame(t, Lights.Rig(sub, n, rig.universes), master)
        for ((p, leds) in units) {
            val from = f[p.universe] ?: continue; val to = out[p.universe] ?: continue
            val d = p.device; val head = p.address - 1; val segs = head + d.head.size; val w = d.layout.size
            /** Mélange ; un canal « auto » change d'un coup (une valeur entre deux lancerait un autre programme). */
            fun mix(c: Int, role: String, m: Double) {
                if (c !in 0..511 || m <= 0) return
                to[c] = if (role == "auto") from[c] else Math.round((to[c].toInt() and 0xFF) * (1 - m) + (from[c].toInt() and 0xFF) * m).toInt().toByte()
            }
            val most = leds.maxOf { part(p, it) }
            d.head.forEachIndexed { i, r -> mix(head + i, r, most) }
            for (k in leds) { val m = part(p, k); d.layout.forEachIndexed { i, r -> mix(segs + k * w + i, r, m) } }
            d.tail.forEachIndexed { i, r -> mix(segs + d.count * w + i, r, most) }
        }
    }

    fun label(ctx: android.content.Context, zone: String): String = when (zone) {
        ALL -> "Toute la scène"; LEFT -> "Moitié gauche"; RIGHT -> "Moitié droite"; SWAP -> "Gauche puis droite, tout seul"
        else -> zone.removePrefix(DEVICES).split(',').let { ids -> Lights.devices(ctx).filter { it.id in ids }.joinToString(", ") { it.name.ifEmpty { "appareil sans nom" } } }.ifEmpty { "Appareil absent" }
    }
}
