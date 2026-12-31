package fr.musicpdfs

import android.content.Context

/**
 * Scénarios et enchaînements tout prêts (v10.2), ajoutés une seule fois aux listes de l'utilisateur : ensuite ils se modifient
 * et se suppriment comme les autres, sans revenir. Rien de ce qui existe n'est changé. Clés « dmx_pack_seqs » et « dmx_pack_tabs ».
 * Un scénario dépend des appareils branchés : il est composé pour le montage du moment ([build]).
 */
object LightsPack {
    private const val SEQS_DONE = "dmx_pack_seqs"
    private const val TABS_DONE = "dmx_pack_tabs"
    private const val TAB_ID = "pkt_"

    private fun sc(id: String, name: String, rgb: Int, fx: String = Lights.FX_FIXED, speed: Int = 5, w: Int = 0, dim: Int = 100, on: Int = 0, off: Int = 0) =
        Lights.Scene("pk_$id", name, rgb shr 16 and 255, rgb shr 8 and 255, rgb and 255, w, dim, fx, speed, dot = false, onMs = on, offMs = off)

    /** Les ambiances utilisées. Celles qui existent déjà chez l'utilisateur (même contenu, ou même nom et même effet) sont reprises, pas ajoutées en double. */
    private val SCENES = listOf(
        sc("red", "Rouge", 0xFF0000), sc("blue", "Bleu", 0x0028FF), sc("pink", "Rose", 0xFF1E78), sc("purple", "Violet", 0x8C00FF),
        sc("green", "Vert", 0x00FF1E), sc("amber", "Ambre (chaud)", 0xFF6E00), sc("white", "Blanc", 0xFFFFFF, w = 255),
        sc("night", "Bleu nuit", 0x000C60), sc("cyan", "Turquoise", 0x00DCFF), sc("yellow", "Jaune", 0xFFD200),
        sc("warm", "Blanc chaud", 0xFFB060, w = 120), sc("dimblue", "Bleu tamisé", 0x0028FF, dim = 25),
        sc("blue_pulse", "Respiration bleue", 0x0028FF, Lights.FX_PULSE, 3), sc("cyan_pulse", "Respiration turquoise", 0x00DCFF, Lights.FX_PULSE, 2),
        sc("purple_pulse", "Respiration violette", 0x8C00FF, Lights.FX_PULSE, 3), sc("amber_pulse", "Respiration ambre", 0xFF6E00, Lights.FX_PULSE, 2),
        sc("ember", "Braises rouges", 0xFF0000, Lights.FX_PULSE, 6), sc("flame", "Flammes orange", 0xFF6E00, Lights.FX_PULSE, 8),
        sc("red_blink", "Rouge qui clignote", 0xFF0000, Lights.FX_BLINK, 6), sc("pink_blink", "Rose qui clignote", 0xFF1E78, Lights.FX_BLINK, 4),
        sc("cyan_blink", "Turquoise qui clignote", 0x00DCFF, Lights.FX_BLINK, 5), sc("green_blink", "Vert qui clignote", 0x00FF1E, Lights.FX_BLINK, 6),
        sc("flash", "Flash blanc", 0xFFFFFF, Lights.FX_STROBE, 8, w = 255),
        sc("bolt", "Éclairs espacés", 0xFFFFFF, Lights.FX_STROBE, w = 255, on = 80, off = 2500),
        sc("rainbow", "Arc-en-ciel", 0xFF0000, Lights.FX_RAINBOW, 3), sc("rainbow_fast", "Arc-en-ciel rapide", 0xFF0000, Lights.FX_RAINBOW, 8),
        sc("chase", "Chenillard rouge", 0xFF0000, Lights.FX_CHASE, 6),
        sc("red_music", "Rouge au son", 0xFF0000, Lights.FX_MUSIC, 6), sc("blue_music", "Bleu au son", 0x0028FF, Lights.FX_MUSIC, 6),
        sc("white_music", "Blanc au son", 0xFFFFFF, Lights.FX_MUSIC, 4, w = 255),
    )

    private fun st(scene: String, sec: Double, fadeIn: Int = -1, laps: Int = 0, end: Boolean = false) =
        Lights.Step(if (scene == Lights.OFF) scene else "pk_$scene", sec.toFloat(), laps, end, fadeIn)
    private fun seq(id: String, name: String, loop: Boolean, fade: Int, vararg steps: Lights.Step) =
        Lights.Sequence("pkq_$id", name, loop, fade, steps.toMutableList(), dot = false)

    private fun sequences() = listOf(
        // ---- Calmes ----
        seq("ballad", "Ballade bleu et violet", true, 40, st("blue", 8.0), st("purple", 8.0), st("cyan", 8.0)),
        seq("aurora", "Aurore boréale", true, 50, st("green", 7.0), st("cyan", 7.0), st("blue", 7.0), st("purple", 7.0)),
        seq("sunrise", "Lever de soleil", false, 60, st("night", 6.0), st("red", 8.0), st("amber", 8.0), st("warm", 8.0)),
        seq("sunset", "Coucher de soleil", false, 60, st("warm", 6.0), st("amber", 8.0), st("red", 8.0), st("purple", 8.0), st("night", 8.0)),
        // ---- Rythmés ----
        seq("fire", "Feu qui danse", true, 4, st("red", 0.9), st("amber", 0.6), st("yellow", 0.4), st("amber", 0.8), st("red", 0.5), st("yellow", 0.3)),
        seq("rock", "Rock : rouge et éclats blancs", true, 0, st("red", 4.0), st("flash", 0.5), st("red", 2.0), st("white", 0.3)),
        seq("pop", "Pop : rose, turquoise, jaune", true, 0, st("pink", 1.0), st("cyan", 1.0), st("yellow", 1.0), st("purple", 1.0)),
        seq("siren", "Rouge / bleu rapide", true, 0, st("red", 0.5), st("blue", 0.5)),
        seq("storm", "Orage", true, 0, st("night", 4.0), st("flash", 0.3), st("night", 1.5), st("flash", 0.5), st("purple", 3.0, fadeIn = 10), st("night", 3.0, fadeIn = 20)),
        seq("disco", "Disco", true, 0, st("chase", 4.0, laps = 3), st("rainbow_fast", 6.0), st("pink_blink", 4.0), st("cyan_blink", 4.0)),
        // ---- Fins de titre ou de concert ----
        seq("build", "Montée puis plein feu", false, 0, st("blue_pulse", 6.0), st("purple", 4.0, fadeIn = 20), st("red_blink", 4.0), st("flash", 2.0), st("white", 2.0, end = true)),
        seq("finale", "Grand final et salut", false, 0, st("rainbow_fast", 8.0), st("chase", 4.0, laps = 3), st("flash", 2.0), st("warm", 4.0, fadeIn = 20, end = true)),
        seq("fadeout", "Extinction douce", false, 40, st("warm", 4.0), st("amber", 5.0), st("night", 5.0), st(Lights.OFF, 5.0, end = true)),
    )

    /** Un scénario : les appareils « vedettes » (lettres, sinon le centre) et les autres, de gauche à droite (couleurs répétées). */
    private class Model(val id: String, val name: String, val star: String, vararg val sides: String)
    private val MODELS = listOf(
        Model("rock", "Rock rouge et blanc", "white", "red"),
        Model("blues", "Blues de nuit", "amber_pulse", "blue", "night"),
        Model("camp", "Feu de camp", "flame", "ember", "amber"),
        Model("ocean", "Océan", "cyan", "blue_pulse", "cyan_pulse"),
        Model("love", "Romantique", "pink", "purple_pulse", "purple"),
        Model("punk", "Punk vert et violet", "green_blink", "purple", "green"),
        Model("storm", "Orage", "bolt", "night", "dimblue"),
        Model("solo", "Solo au centre", "white", "dimblue"),
        Model("warm", "Cabaret (chaud et rouge)", "warm", "red", "amber"),
        Model("sound", "Tout au son", "white_music", "red_music", "blue_music"),
        Model("disco", "Disco", "rainbow_fast", "pink_blink", "cyan_blink"),
        Model("finale", "Grand final", "flash", "rainbow_fast"),
    )

    /** Les emplacements à éclairer, de gauche à droite : les appareils, ou les LED s'il n'y a qu'un appareil. Clé → est-ce une enseigne. */
    private fun spots(devs: List<Lights.Device>): List<Pair<String, Boolean>> =
        if (devs.size == 1) (0 until devs[0].count).map { Lights.segKey(devs[0].id, it) to false }
        else devs.sortedBy { it.x }.map { it.id to (it.kind == Lights.KIND_LETTERS) }

    /** Scénarios pour ce montage (vide s'il n'y a qu'une seule lumière : rien à répartir). Les ambiances sont citées « pk_… ». */
    fun build(devs: List<Lights.Device>): List<Lights.Scenario> {
        val spots = spots(devs)
        if (spots.size < 2) return emptyList()
        val letters = spots.filter { it.second }.map { it.first }
        val keys = spots.map { it.first }
        // sans enseigne (ou s'il n'y a que des lettres) : le tiers du milieu
        val w = maxOf(1, keys.size / 3)
        val stars = if (letters.isNotEmpty() && letters.size < keys.size) letters else keys.drop((keys.size - w) / 2).take(w)
        val sides = keys - stars.toSet()
        // identifiant propre au montage : une bibliothèque reçue d'un autre appareil ne remplace pas ces scénarios
        val rig = Integer.toHexString(devs.map { it.id }.sorted().hashCode())
        return MODELS.map { m ->
            val at = keys.associateWithTo(LinkedHashMap<String, String>()) { k -> "pk_" + if (k in stars) m.star else m.sides[sides.indexOf(k) % m.sides.size] }
            Lights.Scenario("$TAB_ID${m.id}_$rig", m.name, at, dot = false)
        }
    }

    private fun look(s: Lights.Scene) = s.copy().apply { id = ""; name = ""; dot = false }.signature()

    /** Ajoute les ambiances [used] qui manquent ; renvoie pour chacune l'identifiant à utiliser. */
    private fun ensureScenes(ctx: Context, used: Set<String>): Map<String, String> {
        val have = Lights.scenes(ctx)
        val ids = HashMap<String, String>()
        val add = ArrayList<Lights.Scene>()
        for (s in SCENES) if (s.id in used) {
            val same = existing(have, s)
            ids[s.id] = same?.id ?: s.id
            if (same == null) add.add(s.copy())
        }
        if (add.isNotEmpty()) Lights.saveScenes(ctx, have + add)
        return ids
    }

    /** Préremplissage d'un set : lumières proposées pour chaque style ([SetLights.STYLES]). t : scénario, q : enchaînement, s : ambiance. */
    private val BY_STYLE = mapOf(
        "ballad" to "q:ballad t:ocean s:purple_pulse q:aurora t:love s:amber_pulse s:blue_pulse",
        "rock" to "t:rock q:fire t:punk s:red q:rock t:storm s:chase",
        "blues" to "t:blues s:amber t:camp s:night t:warm s:ember",
        "pop" to "q:pop t:disco s:pink s:cyan_blink q:disco s:yellow",
        "solo" to "t:solo s:white s:warm",
        "final" to "q:finale t:finale q:build s:rainbow_fast",
    )

    /** Lumières possibles par style : les scénarios et enchaînements tout prêts encore là et faits pour ces appareils, et les ambiances (à lui si elles existent). */
    fun choices(ctx: Context): Map<String, List<String>> {
        installOnce(ctx)
        val now = Lights.devices(ctx).map { it.id }.toSet()
        val tabs = Lights.scenarios(ctx).filter { s -> s.parts.keys.map { it.substringBefore('#') }.toSet() == now }
        val seqs = Lights.sequences(ctx).map { it.id }.toSet(); val have = Lights.scenes(ctx)
        return BY_STYLE.mapValues { (_, refs) -> refs.split(' ').mapNotNull { ref ->
            val id = ref.substring(2)
            when (ref[0]) {
                't' -> tabs.firstOrNull { it.id.startsWith("$TAB_ID${id}_") }?.id
                'q' -> "pkq_$id".takeIf { it in seqs }
                else -> SCENES.first { it.id == "pk_$id" }.let { existing(have, it)?.id ?: it.id }
            }
        }.distinct() }
    }

    /** Ajoute les ambiances citées qui manquent encore. */
    fun provide(ctx: Context, ids: List<String?>): List<String?> { ensureScenes(ctx, ids.filterNotNull().toSet()); return ids }

    /** La même ambiance chez l'utilisateur : même identifiant, même contenu, ou retouchée par lui (même nom et même effet). */
    private fun existing(have: List<Lights.Scene>, s: Lights.Scene) = have.firstOrNull { it.id == s.id } ?: have.firstOrNull { look(it) == look(s) }
        ?: have.firstOrNull { it.name.equals(s.name, true) && it.effect == s.effect }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    /** Première ouverture de l'éclairage : ajoute les modèles, une seule fois. Les scénarios attendent d'avoir au moins deux lumières. */
    fun installOnce(ctx: Context) {
        val p = prefs(ctx)
        if (!p.getBoolean(SEQS_DONE, false)) { addSequences(ctx); p.edit().putBoolean(SEQS_DONE, true).apply() }
        if (!p.getBoolean(TABS_DONE, false) && build(Lights.devices(ctx)).isNotEmpty()) { addScenarios(ctx); p.edit().putBoolean(TABS_DONE, true).apply() }
    }

    /** Remet les enchaînements tout prêts qui manquent ; renvoie leur nombre. */
    fun addSequences(ctx: Context): Int {
        val have = Lights.sequences(ctx)
        val new = sequences().filter { q -> have.none { it.id == q.id } }
        if (new.isEmpty()) return 0
        val ids = ensureScenes(ctx, new.flatMap { q -> q.steps.map { it.scene } }.toSet())
        new.forEach { q -> q.steps.forEach { it.scene = ids[it.scene] ?: it.scene } }
        Lights.saveSequences(ctx, have + new)
        return new.size
    }

    /**
     * Remet les scénarios tout prêts qui manquent, et recompose ceux faits pour d'autres appareils que ceux branchés
     * (même identifiant : les pages qui les utilisent les gardent). Renvoie le nombre ajouté ou recomposé.
     */
    fun addScenarios(ctx: Context): Int {
        val devs = Lights.devices(ctx)
        val want = build(devs)
        val have = Lights.scenarios(ctx)
        val now = devs.map { it.id }.toSet()
        val todo = ArrayList<Pair<Lights.Scenario, Lights.Scenario?>>()
        for (n in want) {
            val base = n.id.substringBeforeLast('_') + "_"
            val old = have.filter { it.id.startsWith(base) }
            fun fits(s: Lights.Scenario) = s.parts.keys.map { it.substringBefore('#') }.toSet() == now
            if (old.none { fits(it) }) todo.add(n to old.firstOrNull())
        }
        if (todo.isEmpty()) return 0
        val ids = ensureScenes(ctx, todo.flatMap { it.first.parts.values }.toSet())
        for ((n, old) in todo) {
            n.parts.entries.forEach { e -> ids[e.value]?.let { e.setValue(it) } }
            if (old == null) have.add(n) else { old.parts.clear(); old.parts.putAll(n.parts) }
        }
        Lights.saveScenarios(ctx, have)
        return todo.size
    }
}
