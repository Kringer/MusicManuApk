package fr.musicpdfs

import org.json.JSONArray
import org.json.JSONObject

/**
 * Réglages (préférences `settings`) reçus dans une sauvegarde : ce qui part avec chaque partie, et comment
 * les réunir avec ceux de l'appareil sans casser les liens titre → ambiance, scénario ou enchaînement.
 * Calcul pur (aucun accès à Android) : clé → valeur.
 */
object SettingsMerge {
    /** Réglages propres à un titre ou à une setlist : ils voyagent avec la bibliothèque. */
    private val SONG_PREFIXES = Store.SONG_KEYS + listOf("dmx_sl_", "dmx_fx_")
    fun isSongKey(k: String) = SONG_PREFIXES.any { k.startsWith(it) }

    const val SCENES = "dmx_scenes"
    const val TABS = "dmx_tabs"
    const val SEQS = "dmx_seqs"
    /** Listes auxquelles les titres renvoient par identifiant. */
    val LOOKS = listOf(SCENES, TABS, SEQS, LightsFx.KEY)
    private const val PROFILES = "dmx_profiles"
    private const val DEVICES = "dmx_devices"
    /** Le boîtier et les appareils branchés. */
    private val RIG = listOf("dmx_ip", "dmx_universe", "dmx_address", "dmx_layout", "dmx_count", DEVICES)

    /** Ce qui accompagne la bibliothèque exportée sans les réglages : lumières et projection des titres, et ce qu'elles utilisent. */
    fun forLibrary(all: Map<String, Any>) = all.filterKeys { isSongKey(it) || it in LOOKS || it in RIG }

    /** Les réglages exportés sans la bibliothèque : ceux des titres n'en font pas partie. */
    fun withoutSongs(all: Map<String, Any>) = all.filterKeys { !isSongKey(it) }

    /** Images importées (« file:… ») utilisées par la projection des titres. */
    fun projectionFiles(all: Map<String, Any>): Set<String> {
        val out = HashSet<String>()
        fun add(v: String) { if (v.startsWith("file:")) out.add(v.removePrefix("file:")) }
        for ((k, v) in all) if (k.startsWith("proj_song_")) try {
            val o = JSONObject(v.toString())
            add(o.optString("bg"))
            o.optJSONObject("pages")?.let { p -> p.keys().forEach { add(p.optJSONObject(it)?.optString("bg").orEmpty()) } }
        } catch (e: Exception) {}
        return out
    }

    class Result(val settings: Map<String, Any>, /** Nom sous lequel le montage d'avant a été gardé (null : inchangé). */ val savedRig: String? = null)

    /**
     * [library], [prefs] : parties présentes dans la sauvegarde. [defaults] : ambiances et enchaînements fournis avec
     * l'app, en vigueur sur un appareil où la liste n'a jamais été modifiée (la clé est alors absente).
     */
    fun merge(cur: Map<String, Any>, inc: Map<String, Any>, replace: Boolean, library: Boolean, prefs: Boolean,
              defaults: Map<String, String>, rigName: String): Result {
        if (replace && library && prefs) return Result(inc)
        if (inc.isEmpty()) return Result(cur) // ancienne sauvegarde de la bibliothèque seule
        if (replace && prefs) {
            // réglages seuls : les titres de l'appareil gardent leurs lumières, et les ambiances qu'elles utilisent
            val mine = cur.filterKeys { isSongKey(it) && it !in inc }
            val out = HashMap(inc)
            out.putAll(mine)
            val need = closure(mine.values.map { it.toString() }, cur, defaults)
            for (key in LOOKS) {
                val base = list(inc[key] ?: defaults[key])
                val ids = base.map { it.optString("id") }.toSet()
                val extra = list(cur[key] ?: defaults[key]).filter { it.optString("id") in need && it.optString("id") !in ids }
                if (extra.isNotEmpty()) out[key] = json(base + extra)
            }
            return Result(out)
        }
        val out = HashMap(cur)
        if (replace) out.keys.filter { isSongKey(it) }.forEach { out.remove(it) } // bibliothèque seule remplacée
        val ownRig = cur.containsKey(DEVICES)
        for ((k, v) in inc) when {
            k in LOOKS || k == PROFILES || k == Remote.KEY -> {}
            k in RIG && !prefs && ownRig -> {} // bibliothèque seule : le montage de l'appareil ne change pas
            !prefs && !isSongKey(k) && k !in RIG -> {}
            else -> out[k] = v
        }
        for (key in LOOKS) {
            if (key !in cur && key !in inc) continue
            val mine = if (key in cur) list(cur[key]) else defaultsUsed(key, cur, defaults)
            val theirs = if (key in inc) list(inc[key]) else {
                val have = mine.map { it.optString("id") }.toSet()
                defaultsUsed(key, inc, defaults).filter { it.optString("id") !in have }
            }
            out[key] = json(union(mine, theirs) { it.optString("id") })
        }
        // télécommande : les boutons de l'appareil restent, ceux qui lui manquent s'ajoutent à la fin
        if (prefs && Remote.KEY in inc) {
            val mine = list(cur[Remote.KEY]); val have = mine.map(::button).toSet()
            out[Remote.KEY] = json(mine + list(inc[Remote.KEY]).filter { button(it) !in have })
        }
        var saved: String? = null
        if (prefs) {
            if (PROFILES in inc) out[PROFILES] = json(union(list(cur[PROFILES]), list(inc[PROFILES])) { it.optString("name").lowercase() })
            // un seul montage à la fois : celui reçu ; celui d'avant reste dans les configurations enregistrées
            if (ownRig && listOf(DEVICES, "dmx_ip", "dmx_universe").any { cur[it] != out[it] }) {
                val l = list(out[PROFILES])
                val used = l.map { it.optString("name").lowercase() }.toSet()
                var name = rigName; var n = 2
                while (name.lowercase() in used) name = "$rigName ($n)".also { n++ }
                out[PROFILES] = json(l + JSONObject().put("name", name).put("ip", cur["dmx_ip"] ?: "255.255.255.255")
                    .put("uni", cur["dmx_universe"] ?: 0).put("devices", JSONArray(cur[DEVICES].toString())))
                saved = name
            }
        }
        return Result(out, saved)
    }

    /** Lumières reçues absentes de [now] après une fusion ou un import partiel. */
    fun missing(now: Map<String, Any>, inc: Map<String, Any>): Int =
        inc.keys.count { isSongKey(it) && now[it] != inc[it] } +
            LOOKS.sumOf { key -> val ids = list(now[key]).map { it.optString("id") }.toSet(); list(inc[key]).count { it.optString("id") !in ids } }

    /** Ce que fait un bouton de la télécommande, sans son nom. */
    private fun button(o: JSONObject) = Remote.key(o).does

    private fun list(v: Any?): List<JSONObject> = if (v == null) emptyList() else try {
        val a = JSONArray(v.toString()); (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    } catch (e: Exception) { emptyList() }

    private fun json(l: List<JSONObject>) = JSONArray().apply { l.forEach { put(it) } }.toString()

    /** Tout [mine] dans son ordre, mis à jour par [theirs] (même clé), puis les nouveaux. */
    private fun union(mine: List<JSONObject>, theirs: List<JSONObject>, key: (JSONObject) -> String): List<JSONObject> {
        val m = LinkedHashMap<String, JSONObject>()
        for (o in mine + theirs) m[key(o)] = o
        return m.values.toList()
    }

    /** Éléments fournis avec l'app que les réglages [s] utilisent, alors que leur liste n'y a jamais été modifiée. */
    private fun defaultsUsed(key: String, s: Map<String, Any>, defaults: Map<String, String>): List<JSONObject> {
        val need = closure(s.filterKeys { isSongKey(it) || it == "dmx_default" || it == Remote.KEY }.values.map { it.toString() } +
            listOfNotNull(s[TABS]?.toString(), s[SEQS]?.toString(), s[LightsFx.KEY]?.toString()), s, defaults)
        return list(defaults[key]).filter { it.optString("id") in need }
    }

    /** Identifiants cités dans [texts], puis dans les enchaînements et scénarios cités, de proche en proche. */
    private fun closure(texts: List<String>, s: Map<String, Any>, defaults: Map<String, String>): Set<String> {
        val all = LOOKS.flatMap { list(s[it] ?: defaults[it]) }.associateBy { it.optString("id") }
        val found = HashSet<String>()
        var todo = texts
        while (todo.isNotEmpty()) {
            val next = all.keys.filter { id -> id !in found && todo.any { it == id || it.contains(JSONObject.quote(id)) } }
            found.addAll(next)
            todo = next.map { all[it].toString() }
        }
        return found
    }
}
