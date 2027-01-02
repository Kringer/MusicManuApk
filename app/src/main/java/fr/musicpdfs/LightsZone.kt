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

    /** Éclat : plein feu, puis la lumière s'en va du milieu vers les bords. [t] de 0 à 1 : avancement dans sa durée. */
    const val BURST_MS = 1000
    private fun burst(t: Double, far: Double): Double { val m = (1 - (t - 0.1 - 0.27 * far) / 0.63).coerceIn(0.0, 1.0); return m * m }

    /** Une lumière posée par-dessus celle qui joue, sur une zone. [key] : qui l'a posée. [burst] : un éclat. [ms] : s'en va tout seul (0 : reste). [held] : tenue par un doigt. */
    class Layer(val key: String, val look: Lights.Look, val zone: String, val start: Long, val burst: Boolean = false,
                val ms: Int = if (burst) BURST_MS else 0, val held: Boolean = false) {
        fun with(l: Lights.Look) = Layer(key, l, zone, start, burst, ms, held)
        val animated get() = ms > 0 || zone == SWAP || look.animated
        /** Ne restera pas : ce n'est pas un réglage de la scène. */
        val passing get() = ms > 0 || held
        fun over(now: Long) = ms > 0 && now - start > ms
    }

    fun draw(out: Map<Int, ByteArray>, layer: Layer, t: Double, rig: Lights.Rig, master: Int) = draw(out, layer.look, layer.zone, if (layer.burst) layer.ms else 0, t, rig, master)

    /** Écrit [look] sur [zone] dans [out], [t] secondes après son début ; les autres projecteurs ne changent pas. [burstMs] : durée de l'éclat (0 : ce n'en est pas un). */
    fun draw(out: Map<Int, ByteArray>, look: Lights.Look, zone: String, burstMs: Int, t: Double, rig: Lights.Rig, master: Int) {
        val p0 = if (burstMs > 0) t * 1000 / burstMs else 0.0; val at = if (burstMs > 0) places(rig) else emptyMap()
        fun part(p: Lights.Patch, k: Int) = if (burstMs > 0) burst(p0, far(at, p, k)) else 1.0
        if (zone == SWAP) {
            val beat = Lights.beats
            val right = (if (beat >= 0) beat.toLong() else (t * 2).toLong()) % 2 == 1L
            put(out, Lights.darkLook, t, rig, units(rig, ALL), master) { _, _ -> 1.0 }
            put(out, look, t, rig, units(rig, if (right) RIGHT else LEFT), master, ::part)
            return
        }
        put(out, look, t, rig, units(rig, zone), master, ::part)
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

    /** Choix de l'endroit : toute la scène, une moitié, l'une puis l'autre, ou des appareils. */
    fun pick(a: android.app.Activity, title: String, cur: String, then: (String) -> Unit) {
        val zones = listOf(ALL) + if (canSplit(Lights.rig(a))) listOf(LEFT, RIGHT, SWAP) else emptyList()
        val at = zones.indexOf(cur).let { if (it < 0) zones.size else it }
        android.app.AlertDialog.Builder(a).setTitle(title)
            .setSingleChoiceItems((zones.map { label(a, it) } + "Certains appareils…").toTypedArray(), at) { d, w ->
                d.dismiss()
                if (w < zones.size) then(zones[w]) else {
                    val devs = Lights.devices(a); val on = cur.removePrefix(DEVICES).split(',')
                    val checked = BooleanArray(devs.size) { devs[it].id in on }
                    android.app.AlertDialog.Builder(a).setTitle("Quels appareils ?")
                        .setMultiChoiceItems(devs.map { it.name.ifEmpty { "Appareil sans nom" } }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
                        .setPositiveButton("OK") { _, _ -> devs.filterIndexed { i, _ -> checked[i] }.takeIf { it.isNotEmpty() }?.let { l -> then(DEVICES + l.joinToString(",") { it.id }) } }
                        .setNegativeButton("Annuler", null).show()
                }
            }.setNegativeButton("Annuler", null).show()
    }
}
