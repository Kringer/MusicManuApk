package fr.musicpdfs

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress

/**
 * Lumières : ambiances (couleur, clignotement…) envoyées en Art-Net, par le Wi-Fi, à un boîtier
 * « Art-Net vers DMX » qui pilote les projecteurs LED par câble DMX.
 *
 * Même principe que les images projetées (Projection.kt) : une ambiance pour tout le titre, et sur une
 * page « Ambiance à partir d'ici » (elle reste jusqu'à la prochaine page qui en choisit une autre).
 * Sans réglage, l'app n'envoie rien : les lumières ne bougent pas.
 *
 * Réglages rangés dans les préférences "settings" (clés dmx_*), donc inclus dans les sauvegardes :
 *  - dmx_on        : envoi activé (désactivé par défaut) ;
 *  - dmx_ip        : adresse du boîtier (255.255.255.255 = diffusion à tout le Wi-Fi) ;
 *  - dmx_universe  : univers Art-Net (0 en général) ;
 *  - dmx_address   : adresse DMX du premier projecteur (1 à 512) ;
 *  - dmx_layout    : rôle de chaque canal d'un projecteur (ex. "dim,r,g,b,strobe") ;
 *  - dmx_count     : nombre de projecteurs identiques à la suite (ou de segments d'une barre) ;
 *  - dmx_master    : intensité générale (0 à 100 %) ;
 *  - dmx_devices   : les appareils branchés à la suite (module 1, 2…), chacun avec ses canaux et son adresse
 *                    (sans cette clé : un seul appareil repris de dmx_address / dmx_layout / dmx_count) ;
 *  - dmx_profiles  : configurations enregistrées (boîtier + appareils) à reprendre d'un appui ;
 *  - dmx_tabs      : les scénarios (une ambiance par appareil) ;
 *  - dmx_scenes    : la liste des ambiances ; dmx_default : ambiance par défaut des titres ;
 *  - dmx_song_<id> : réglages d'un titre.
 */
object Lights {
    const val PORT = 6454

    /** Ambiance « ne rien changer » : les lumières gardent l'ambiance précédente. */
    const val KEEP = "keep"
    /** Ambiance « éteint » (toujours présente). */
    const val OFF = "off"
    /** Fondus au noir, toujours présents : ce qui joue baisse jusqu'à s'éteindre, en 1 ou 2 s. Identifiant → durée (ms). */
    val FADE_OUTS = linkedMapOf("off_1" to 1000, "off_2" to 2000)
    /** « Éteint » ou un fondu au noir : rien ne reste allumé, pas même une barre en mode musique. */
    fun isDark(id: String?) = id == OFF || id in FADE_OUTS
    /** Fondu lancé par le bouton « 🌘 Fondu » du lecteur. */
    fun fadeOut(ctx: Context): String = prefs(ctx).getString("dmx_fade_out", null)?.takeIf { it in FADE_OUTS } ?: "off_2"
    fun setFadeOut(ctx: Context, id: String) = prefs(ctx).edit().putString("dmx_fade_out", id).apply()

    // ---------- Effets ----------
    const val FX_FIXED = "fixed"
    const val FX_BLINK = "blink"
    const val FX_STROBE = "strobe"
    const val FX_PULSE = "pulse"
    const val FX_RAINBOW = "rainbow"
    const val FX_CHASE = "chase"
    /** Suit la musique captée par le micro de la tablette (plus fort = plus lumineux). */
    const val FX_MUSIC = "music"
    /** L'appareil se débrouille avec son propre mode musique (canal « auto »), s'il en a un ; sinon il respire (au tempo du titre s'il en a un), jamais fixe. */
    const val FX_AUTO = "auto"
    val EFFECTS = listOf(FX_FIXED, FX_BLINK, FX_STROBE, FX_PULSE, FX_RAINBOW, FX_CHASE, FX_MUSIC, FX_AUTO)
    val EFFECT_LABELS = listOf("Fixe", "Clignotement", "Flash (stroboscope)", "Respiration (monte et descend)",
        "Arc-en-ciel (couleurs qui défilent)", "Chenillard (un projecteur après l'autre)", "🎵 Suit la musique (micro de la tablette)",
        "🤖 Auto : l'appareil joue seul au rythme (sans mode musique : respiration)")

    // ---------- Canaux d'un projecteur ----------
    val ROLES = listOf("r", "g", "b", "w", "a", "dim", "strobe", "auto", "0", "255")
    val ROLE_LABELS = listOf("Rouge", "Vert", "Bleu", "Blanc", "Ambre", "Intensité (dimmer)",
        "Stroboscope du projecteur (laissé à 0)", "Mode musique de l'appareil (« 🎵 Auto » : sa valeur, sinon 0)",
        "Toujours 0 (mode, macro…)", "Toujours 255 (plein)")
    fun roleLabel(r: String) = ROLE_LABELS.getOrNull(ROLES.indexOf(r)) ?: "Toujours $r"

    /** Configurations courantes des projecteurs LED (voir la notice : « 3CH », « 7CH »…). */
    val LAYOUT_PRESETS = listOf(
        "Rouge, Vert, Bleu (3 canaux)" to "r,g,b",
        "Intensité, Rouge, Vert, Bleu (4 canaux)" to "dim,r,g,b",
        "Rouge, Vert, Bleu, Intensité (4 canaux)" to "r,g,b,dim",
        "Rouge, Vert, Bleu, Blanc (4 canaux)" to "r,g,b,w",
        "Intensité, Rouge, Vert, Bleu, Strobo (5 canaux)" to "dim,r,g,b,strobe",
        "Intensité, R, V, B, Strobo, Mode, Vitesse (7 canaux)" to "dim,r,g,b,strobe,0,0",
        "Intensité, R, V, B, Blanc, Strobo (6 canaux)" to "dim,r,g,b,w,strobe",
    )

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun enabled(ctx: Context) = prefs(ctx).getBoolean("dmx_on", false) && !ScreenMode.on(ctx)
    /** « 👁 Démo » du lecteur ([StageDemo]) à l'écran : les lumières sont calculées même si l'envoi est désactivé ; rien ne part alors. */
    @Volatile var demo = false
    /** Les lumières jouent : pour de vrai, ou seulement dans la démo du lecteur. */
    fun active(ctx: Context) = demo || enabled(ctx)
    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean("dmx_on", on).apply()
        if (!on) Output.stop() else Output.reconfigure(ctx)
    }
    fun ip(ctx: Context): String = prefs(ctx).getString("dmx_ip", "255.255.255.255")?.trim().orEmpty().ifEmpty { "255.255.255.255" }
    fun universe(ctx: Context) = prefs(ctx).getInt("dmx_universe", 0).coerceIn(0, 32767)
    fun address(ctx: Context) = prefs(ctx).getInt("dmx_address", 1).coerceIn(1, 512)
    fun layout(ctx: Context): List<String> = parseLayout(prefs(ctx).getString("dmx_layout", "dim,r,g,b,strobe") ?: "")
    fun count(ctx: Context) = prefs(ctx).getInt("dmx_count", 1).coerceIn(1, 64)
    fun master(ctx: Context) = prefs(ctx).getInt("dmx_master", 100).coerceIn(0, 100)
    /** Fondu entre deux ambiances, en millisecondes (0 = changement net). */
    fun fadeMs(ctx: Context) = prefs(ctx).getInt("dmx_fade_ms", 0).coerceIn(0, 10000)
    fun setFadeMs(ctx: Context, ms: Int) { prefs(ctx).edit().putInt("dmx_fade_ms", ms.coerceIn(0, 10000)).apply(); Output.reconfigure(ctx) }

    fun parseLayout(s: String): List<String> = s.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        .map { r -> if (r in ROLES || (r.toIntOrNull() ?: -1) in 0..255) r else "0" }
        .ifEmpty { listOf("r", "g", "b") }

    fun saveOutput(ctx: Context, ip: String, universe: Int, address: Int, layout: List<String>, count: Int) {
        prefs(ctx).edit().putString("dmx_ip", ip.trim()).putInt("dmx_universe", universe.coerceIn(0, 32767))
            .putInt("dmx_address", address.coerceIn(1, 512)).putString("dmx_layout", layout.joinToString(","))
            .putInt("dmx_count", count.coerceIn(1, 64)).apply()
        Output.reconfigure(ctx)
    }

    /** Adresse du boîtier et univers (les appareils sont enregistrés à part, voir [saveDevices]). */
    fun saveBox(ctx: Context, ip: String, universe: Int) {
        prefs(ctx).edit().putString("dmx_ip", ip.trim()).putInt("dmx_universe", universe.coerceIn(0, 32767)).apply()
        Output.reconfigure(ctx)
    }

    fun setMaster(ctx: Context, m: Int) {
        prefs(ctx).edit().putInt("dmx_master", m.coerceIn(0, 100)).apply()
        Output.reconfigure(ctx)
    }

    fun layoutLabel(l: List<String>): String =
        LAYOUT_PRESETS.firstOrNull { parseLayout(it.second) == l }?.first ?: "Personnalisé (${l.size} canaux)"

    // ---------- Appareils (modules d'éclairage branchés à la suite) ----------

    const val KIND_PAR = "par"
    const val KIND_BAR = "bar"
    const val KIND_LETTERS = "letters"
    const val KIND_OTHER = "other"
    val KINDS = listOf(KIND_PAR, KIND_BAR, KIND_LETTERS, KIND_OTHER)
    val KIND_LABELS = listOf("PAR LED (projecteur rond)", "Barre LED (plusieurs segments)", "Lettres / enseigne LED", "Autre appareil")
    fun kindLabel(k: String) = KIND_LABELS.getOrNull(KINDS.indexOf(k))?.substringBefore(" (") ?: "Appareil"

    /**
     * Un appareil branché sur le câble DMX : ses canaux ([layout]), son nombre de projecteurs / segments
     * identiques ([count]), son adresse DMX ([auto] : juste après l'appareil précédent du même univers),
     * son univers (-1 : celui du boîtier) et sa place dans l'éditeur visuel ([x], [y] entre 0 et 1).
     * L'ordre de la liste est l'ordre du branchement : module 1, module 2…
     */
    class Device(var id: String, var name: String, var kind: String = KIND_PAR, var layout: List<String> = listOf("dim", "r", "g", "b", "strobe"),
                 var count: Int = 1, var address: Int = 1, var auto: Boolean = true, var universe: Int = -1,
                 var x: Float = 0.5f, var y: Float = 0.5f,
                 /**
                  * Canaux généraux de tout l'appareil, avant ([head]) et après ([tail]) les segments.
                  * Ex. Stairville CLB5 en 26 canaux : [dim] + 6 × [r, g, b, w] + [strobe].
                  * Avec une intensité générale, elle reste à fond et la couleur de chaque segment est dosée directement.
                  */
                 var head: List<String> = emptyList(), var tail: List<String> = emptyList(),
                 /** Valeur envoyée sur le canal « auto » pour lancer son mode musique (voir la notice : « sound », « son »…). */
                 var autoValue: Int = 255) {
        val channels get() = head.size + layout.size * count + tail.size
        /** L'appareil a un mode musique à lui (canal « auto ») : il peut se débrouiller seul avec « 🎵 Auto ». */
        val hasAuto get() = "auto" in head || "auto" in layout || "auto" in tail
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("kind", kind).put("layout", layout.joinToString(","))
            .put("count", count).put("addr", address).put("auto", auto).put("uni", universe).put("x", x.toDouble()).put("y", y.toDouble())
            .put("head", head.joinToString(",")).put("tail", tail.joinToString(",")).put("autoval", autoValue)
        fun copy() = Device(id, name, kind, layout.toList(), count, address, auto, universe, x, y, head.toList(), tail.toList(), autoValue)
        companion object {
            fun from(o: JSONObject) = Device(o.optString("id"), o.optString("name"), o.optString("kind", KIND_PAR).takeIf { it in KINDS } ?: KIND_OTHER,
                parseLayout(o.optString("layout", "r,g,b")), o.optInt("count", 1).coerceIn(1, 128), o.optInt("addr", 1).coerceIn(1, 512),
                o.optBoolean("auto", true), o.optInt("uni", -1).coerceIn(-1, 32767),
                o.optDouble("x", 0.5).toFloat().coerceIn(0f, 1f), o.optDouble("y", 0.5).toFloat().coerceIn(0f, 1f),
                parseRoles(o.optString("head", "")), parseRoles(o.optString("tail", "")), o.optInt("autoval", 255).coerceIn(0, 255))
        }
    }

    /** Comme [parseLayout], mais une liste vide reste vide (canaux généraux facultatifs). */
    fun parseRoles(s: String): List<String> = if (s.isBlank()) emptyList() else parseLayout(s)

    /**
     * Appareils complets avec canaux généraux : nom, canaux de début, canaux d'un segment, nombre de segments, canaux de fin.
     * Choisis dans « Canaux » d'un appareil ; ils règlent aussi le nombre de segments.
     */
    class DeviceProfile(val label: String, val head: String, val seg: String, val count: Int, val tail: String)
    val DEVICE_PROFILES = listOf(
        DeviceProfile("Stairville CLB5 6P RGB WW — mode 26 canaux (intensité, 6 × RVB+Blanc, strobo)", "dim", "r,g,b,w", 6, "strobe"),
        // notice 460583 v5 : canal 6 de 228 à 255 = mode musique, canal 7 = choix du spectacle, canal 8 = strobo
        DeviceProfile("Stairville CLB5 6P RGB WW — mode 8 canaux (une couleur pour la barre, mode musique « 🤖 Auto »)", "dim", "r,g,b,w", 1, "auto,0,strobe"),
        DeviceProfile("Stairville CLB2.4 Compact LED PAR — mode 14 canaux (intensité, 4 × RVB, strobo)", "dim", "r,g,b", 4, "strobe"),
        DeviceProfile("Stairville CLB2.4 Compact LED PAR — mode 7 canaux (une couleur pour la barre, mode musique « 🎵 Auto »)", "dim", "r,g,b", 1, "auto,0,strobe"),
        DeviceProfile("Barre 6 × RVB avec intensité et strobo (20 canaux)", "dim", "r,g,b", 6, "strobe"),
        DeviceProfile("Barre 8 × RVB avec intensité (25 canaux)", "dim", "r,g,b", 8, ""),
        DeviceProfile("Barre 4 × RVB+Blanc avec intensité et strobo (18 canaux)", "dim", "r,g,b,w", 4, "strobe"),
    )

    /** Sans appareil enregistré : un seul, repris des réglages d'avant (adresse, canaux, nombre). */
    private fun legacyDevices(ctx: Context) = listOf(Device("d1", "Projecteurs", KIND_PAR, layout(ctx), count(ctx), address(ctx), auto = false, x = 0.5f, y = 0.5f))

    fun devices(ctx: Context): MutableList<Device> {
        val raw = prefs(ctx).getString("dmx_devices", null) ?: return legacyDevices(ctx).toMutableList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { Device.from(a.getJSONObject(it)) }.filter { it.id.isNotEmpty() }.toMutableList()
        } catch (e: Exception) { legacyDevices(ctx).toMutableList() }
    }

    fun saveDevices(ctx: Context, list: List<Device>) {
        prefs(ctx).edit().putString("dmx_devices", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()
        Output.reconfigure(ctx)
    }

    fun newDeviceId() = "d" + System.currentTimeMillis().toString(36)

    /** Un appareil à sa place : univers et adresse DMX calculés, [first] = rang de son premier projecteur dans tout le montage. */
    class Patch(val device: Device, val universe: Int, val address: Int, val first: Int,
                /** Rang dans le montage complet (différent de [first] quand l'appareil est joué seul, voir [alone]). */
                val at: Int = first) {
        val last get() = address + device.channels - 1
        /** Cet appareil comme s'il était le seul du montage : un enchaînement ou un scénario ne joue que sur lui. */
        fun alone() = Rig(listOf(Patch(device, universe, address, 0, at)), device.count, setOf(universe))
    }

    /** Le montage complet : appareils placés, nombre total de projecteurs / segments, univers utilisés. */
    class Rig(val patches: List<Patch>, val units: Int, val universes: Set<Int>) {
        fun blank(): HashMap<Int, ByteArray> = HashMap<Int, ByteArray>().apply { universes.forEach { put(it, ByteArray(512)) } }
        /** Canaux « auto » (univers à canal) : une valeur entre deux y lancerait un autre programme de l'appareil. */
        private val autoChannels: Set<Pair<Int, Int>> by lazy {
            patches.flatMap { p -> val d = p.device
                val roles = d.head + List(d.count) { d.layout }.flatten() + d.tail
                roles.indices.filter { roles[it] == "auto" }.map { p.universe to p.address - 1 + it } }.toSet()
        }
        /** Fondu : [out] arrive ([m] de 0 à 1) pendant que [from] s'efface. Les canaux « auto » changent d'un coup. */
        fun fade(from: Map<Int, ByteArray>, out: Map<Int, ByteArray>, m: Double) {
            for ((u, f) in out) {
                val o = from[u] ?: continue
                for (k in f.indices) if (autoChannels.isEmpty() || (u to k) !in autoChannels)
                    f[k] = Math.round((o[k].toInt() and 0xFF) * (1 - m) + (f[k].toInt() and 0xFF) * m).toInt().toByte()
            }
        }
    }

    fun buildRig(devices: List<Device>, defaultUniverse: Int): Rig {
        val next = HashMap<Int, Int>()
        val out = ArrayList<Patch>()
        var units = 0
        for (d in devices) {
            val u = if (d.universe >= 0) d.universe else defaultUniverse
            val a = if (d.auto) (next[u] ?: 1) else d.address
            next[u] = maxOf(next[u] ?: 1, a + d.channels)
            out.add(Patch(d, u, a, units))
            units += d.count
        }
        return Rig(out, units, out.map { it.universe }.toSet() + defaultUniverse)
    }

    fun rig(ctx: Context) = buildRig(devices(ctx), universe(ctx))

    /** Appareils qui se chevauchent (mêmes adresses DMX sur le même univers). */
    fun overlaps(r: Rig): List<Pair<Patch, Patch>> {
        val res = ArrayList<Pair<Patch, Patch>>()
        for (i in r.patches.indices) for (j in i + 1 until r.patches.size) {
            val a = r.patches[i]; val b = r.patches[j]
            if (a.universe == b.universe && a.address <= b.last && b.address <= a.last) res.add(a to b)
        }
        return res
    }

    // ---------- Configurations enregistrées (boîtier + appareils) ----------

    /** Une configuration complète gardée sous un nom (ex. « Salle des fêtes », « Boîtier Wi-Fi du groupe »). */
    class Profile(val name: String, val ip: String, val universe: Int, val devices: List<Device>) {
        fun toJson(): JSONObject = JSONObject().put("name", name).put("ip", ip).put("uni", universe)
            .put("devices", JSONArray().apply { devices.forEach { put(it.toJson()) } })
        companion object {
            fun from(o: JSONObject): Profile {
                val a = o.optJSONArray("devices") ?: JSONArray()
                return Profile(o.optString("name"), o.optString("ip", "255.255.255.255"), o.optInt("uni", 0),
                    (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let { d -> Device.from(d) } })
            }
        }
    }

    fun profiles(ctx: Context): MutableList<Profile> = try {
        val a = JSONArray(prefs(ctx).getString("dmx_profiles", "[]"))
        (0 until a.length()).map { Profile.from(a.getJSONObject(it)) }.filter { it.name.isNotEmpty() }.toMutableList()
    } catch (e: Exception) { ArrayList() }

    fun saveProfiles(ctx: Context, list: List<Profile>) =
        prefs(ctx).edit().putString("dmx_profiles", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()

    /** Garde la configuration actuelle sous [name] (remplace celle du même nom). */
    fun saveCurrentAsProfile(ctx: Context, name: String) {
        val list = profiles(ctx).filter { !it.name.equals(name, true) }.toMutableList()
        list.add(Profile(name, ip(ctx), universe(ctx), devices(ctx)))
        saveProfiles(ctx, list.sortedBy { it.name.lowercase() })
    }

    /** Reprend une configuration enregistrée (boîtier, univers et appareils). */
    fun applyProfile(ctx: Context, p: Profile) {
        prefs(ctx).edit().putString("dmx_ip", p.ip).putInt("dmx_universe", p.universe.coerceIn(0, 32767)).apply()
        saveDevices(ctx, p.devices)
    }

    // ---------- Ambiances ----------

    /** Ce que les lumières jouent : une ambiance, un scénario ou un enchaînement. */
    interface Look {
        val id: String
        val name: String
        /** True si ça change dans le temps (il faut envoyer souvent). */
        val animated: Boolean
        /** Les canaux de chaque univers à l'instant [t] (secondes depuis le début). */
        fun frame(t: Double, rig: Rig, master: Int): HashMap<Int, ByteArray>
        /** Identique = même contenu (l'effet continue sans recommencer). */
        fun signature(): String
        /** True si un effet « Suit la musique » est dedans (il faut écouter le micro). */
        val listens: Boolean get() = false
        /** True s'il y a un flash dedans : plus d'images par seconde, pour n'en manquer aucun. */
        val flashes: Boolean get() = false
    }

    /** Réglages de l'effet musique : [gate] = seuil (0 = tous les sons … 9 = les plus gros coups), [fall] = retombée (1 sèche … 10 longue). */
    data class Mic(val gate: Int = 0, val fall: Int = Sound.FALL) {
        fun toJson(): JSONArray = JSONArray().put(gate).put(fall)
        companion object {
            fun from(a: JSONArray?) = if (a == null) Mic() else Mic(a.optInt(0, 0).coerceIn(0, Sound.MAX_GATE), a.optInt(1, Sound.FALL).coerceIn(1, Sound.MAX_FALL))
        }
    }

    /**
     * Une ambiance : couleur (0..255), blanc, intensité (0..100 %), effet et vitesse (1 lent … 10 rapide).
     * [dot] : pastille dans le lecteur, pour la lancer d'un appui.
     */
    class Scene(override var id: String, override var name: String, var r: Int, var g: Int, var b: Int, var w: Int = 0,
                var dim: Int = 100, var effect: String = FX_FIXED, var speed: Int = 5, var dot: Boolean = true,
                /** Motif LED par LED (couleurs 0xRRGGBB, 0 = éteinte), répété le long de chaque appareil ; vide = une seule couleur. */
                var pattern: List<Int> = emptyList(),
                /** LED du motif qui restent fixes (sans l'effet), par rang dans le motif ; vide = toutes suivent l'effet. */
                var still: Set<Int> = emptySet(),
                /** Clignotement / flash réglés à la main : durée allumée et éteinte en millisecondes (0 = selon la vitesse). */
                var onMs: Int = 0, var offMs: Int = 0,
                /** Motif « à la suite » : il continue d'un appareil au suivant (barre de 6 puis 2 PAR = LED 1 à 8) au lieu de se répéter sur chacun. */
                var chain: Boolean = false,
                /** Effet propre à certaines LED du motif (rang → effet), choisi dans l'atelier ; prioritaire sur [effect] et [still]. */
                var ledFx: Map<Int, String> = emptyMap(),
                /** Vitesse propre à certaines LED du motif (rang → 1..10), choisie dans l'atelier ; sinon [speed]. */
                var ledSpeed: Map<Int, Int> = emptyMap(),
                /** Les appareils qui ont un mode musique (canal « auto ») se débrouillent seuls ; les autres suivent l'ambiance. */
                var auto: Boolean = false,
                /** Effet musique : seuil et retombée (la sensibilité est [speed]), et ceux propres à certaines LED du motif. */
                var mic: Mic = Mic(), var ledMic: Map<Int, Mic> = emptyMap()) : Look {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("r", r).put("g", g).put("b", b)
            .put("w", w).put("dim", dim).put("fx", effect).put("speed", speed).put("dot", dot)
            .apply { if (pattern.isNotEmpty()) put("pat", JSONArray().apply { pattern.forEach { put(it) } }) }
            .apply { if (pattern.isNotEmpty() && still.isNotEmpty()) put("still", JSONArray().apply { still.sorted().forEach { put(it) } }) }
            .apply { if (onMs > 0 && offMs > 0) put("on_ms", onMs).put("off_ms", offMs) }
            .apply { if (chain) put("chain", true) }
            .apply { if (pattern.isNotEmpty() && ledFx.isNotEmpty()) put("ledfx", JSONObject().apply { ledFx.forEach { (k, v) -> put(k.toString(), v) } }) }
            .apply { if (pattern.isNotEmpty() && ledSpeed.isNotEmpty()) put("ledspeed", JSONObject().apply { ledSpeed.forEach { (k, v) -> put(k.toString(), v) } }) }
            .apply { if (auto) put("auto", true) }
            .apply { if (mic != Mic()) put("mic", mic.toJson()) }
            .apply { if (pattern.isNotEmpty() && ledMic.isNotEmpty()) put("ledmic", JSONObject().apply { ledMic.forEach { (k, v) -> put(k.toString(), v.toJson()) } }) }
        fun copy() = Scene(id, name, r, g, b, w, dim, effect, speed, dot, pattern.toList(), still.toSet(), onMs, offMs, chain, ledFx.toMap(), ledSpeed.toMap(), auto, mic, ledMic.toMap())
        /** Vitesse de la LED de rang [k]. */
        fun speedAt(k: Int): Int = if (pattern.isEmpty()) speed else ledSpeed[k % pattern.size] ?: speed
        /** Seuil et retombée de la LED de rang [k]. */
        fun micAt(k: Int): Mic = if (pattern.isEmpty()) mic else ledMic[k % pattern.size] ?: mic
        /** Effet de la LED de rang [k] (dans le motif). */
        fun effectAt(k: Int): String {
            if (pattern.isEmpty()) return effect
            ledFx[k % pattern.size]?.let { return it }
            return if (moves(k)) effect else FX_FIXED
        }
        /** Rangs du motif en chenillard, dans l'ordre (le chenillard passe de l'une à l'autre). */
        fun chaseGroup(): List<Int> = pattern.indices.filter { effectAt(it) == FX_CHASE }
        /** Durées réglées à la main ? (sinon la vitesse décide) */
        val timed get() = onMs > 0 && offMs > 0
        /** La LED de rang [k] (dans le motif) suit-elle l'effet ? */
        fun moves(k: Int) = pattern.isEmpty() || (k % pattern.size) !in still
        val color get() = android.graphics.Color.rgb(r, g, b)
        override val animated get() = effect != FX_FIXED || ledFx.values.any { it != FX_FIXED }
        override val listens get() = effect == FX_MUSIC || FX_MUSIC in ledFx.values
        override val flashes get() = effect == FX_STROBE || FX_STROBE in ledFx.values
        override fun frame(t: Double, rig: Rig, master: Int): HashMap<Int, ByteArray> {
            val out = rig.blank()
            for (p in rig.patches) render(this, t, p, out[p.universe]!!, p.first, rig.units, master)
            return out
        }
        override fun signature() = toJson().toString()
        companion object {
            fun from(o: JSONObject) = Scene(o.optString("id"), o.optString("name"), o.optInt("r"), o.optInt("g"), o.optInt("b"),
                o.optInt("w"), o.optInt("dim", 100), o.optString("fx", FX_FIXED).takeIf { it in EFFECTS } ?: FX_FIXED,
                o.optInt("speed", 5).coerceIn(1, 10), o.optBoolean("dot", true),
                o.optJSONArray("pat")?.let { a -> (0 until a.length()).map { a.optInt(it) and 0xFFFFFF } }.orEmpty().take(64),
                o.optJSONArray("still")?.let { a -> (0 until a.length()).map { a.optInt(it) }.toSet() }.orEmpty(),
                o.optInt("on_ms", 0).coerceIn(0, 60000), o.optInt("off_ms", 0).coerceIn(0, 60000), o.optBoolean("chain", false),
                o.optJSONObject("ledfx")?.let { j -> j.keys().asSequence().mapNotNull { key -> key.toIntOrNull()?.let { it to j.optString(key) } }
                    .filter { it.second in EFFECTS }.toMap() }.orEmpty(),
                o.optJSONObject("ledspeed")?.let { j -> j.keys().asSequence().mapNotNull { key -> key.toIntOrNull()?.let { it to j.optInt(key, 5).coerceIn(1, 10) } }.toMap() }.orEmpty(),
                o.optBoolean("auto", false), Mic.from(o.optJSONArray("mic")),
                o.optJSONObject("ledmic")?.let { j -> j.keys().asSequence().mapNotNull { key -> key.toIntOrNull()?.let { it to Mic.from(j.optJSONArray(key)) } }.toMap() }.orEmpty())
        }
    }

    // ---------- Enchaînements ----------

    /** Une étape : une ambiance pendant [sec] secondes. */
    /**
     * Étape d'un enchaînement : [sec] secondes, ou [laps] tours de l'effet de l'ambiance (ex. 2 tours de chenillard),
     * ou [end] : elle reste jusqu'à la fin du morceau (les étapes suivantes ne jouent pas).
     */
    class Step(var scene: String, var sec: Float, var laps: Int = 0, var end: Boolean = false,
               /** Arrivée de l'étape : -1 = fondu de l'enchaînement, 0 = d'un coup, n = fondu de n dixièmes de s, FADE_WHOLE = sur toute l'étape. */
               var fadeIn: Int = -1)
    const val FADE_WHOLE = 100000

    /**
     * Enchaînement programmé : des ambiances l'une après l'autre, chacune pendant sa durée,
     * avec un fondu de [fade] dixièmes de seconde entre deux étapes, en boucle ou non (la dernière reste alors).
     */
    class Sequence(var id: String, var name: String, var loop: Boolean = true, var fade: Int = 0,
                   val steps: MutableList<Step> = ArrayList(), var dot: Boolean = true) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("loop", loop).put("fade", fade).put("dot", dot)
            .put("steps", JSONArray().apply { steps.forEach { put(JSONObject().put("scene", it.scene).put("sec", it.sec.toDouble())
                .apply { if (it.laps > 0) put("laps", it.laps); if (it.end) put("end", true); if (it.fadeIn >= 0) put("fadein", it.fadeIn) }) } })
        fun copy() = Sequence(id, name, loop, fade, steps.map { Step(it.scene, it.sec, it.laps, it.end, it.fadeIn) }.toMutableList(), dot)
        companion object {
            fun from(o: JSONObject): Sequence {
                val q = Sequence(o.optString("id"), o.optString("name"), o.optBoolean("loop", true), o.optInt("fade", 0).coerceIn(0, 100),
                    dot = o.optBoolean("dot", true))
                o.optJSONArray("steps")?.let { a ->
                    for (i in 0 until a.length()) a.optJSONObject(i)?.let {
                        q.steps.add(Step(it.optString("scene"), it.optDouble("sec", 2.0).toFloat().coerceIn(0.1f, 3600f),
                            it.optInt("laps", 0).coerceIn(0, 999), it.optBoolean("end", false), it.optInt("fadein", -1).coerceIn(-1, FADE_WHOLE)))
                    }
                }
                return q
            }
        }
    }

    // ---------- Scénarios (chaque appareil sa propre ambiance) ----------

    /** Clé d'un segment (une LED d'une barre, un projecteur d'un groupe) dans un scénario : « idAppareil#rang ». */
    fun segKey(deviceId: String, seg: Int) = "$deviceId#$seg"

    /**
     * Scénario : pour chaque appareil, son ambiance (ex. module 1 rouge, module 2 bleu qui clignote, module 3 éteint).
     * [parts] : id de l'appareil → id de l'ambiance ; un appareil absent reste éteint.
     * Fait dans l'atelier, il a aussi un dessin LED par LED ([base]) là où rien n'est choisi, et une partie peut être
     * un autre scénario ou un enchaînement, joué sur cet appareil seulement.
     */
    class Scenario(var id: String, var name: String, val parts: MutableMap<String, String> = LinkedHashMap(), var dot: Boolean = true,
                   var base: Scene? = null) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("dot", dot)
            .put("parts", JSONObject().apply { parts.forEach { (k, v) -> put(k, v) } })
            .apply { base?.let { put("base", it.toJson()) } }
        fun copy() = Scenario(id, name, LinkedHashMap(parts), dot, base?.copy())
        /** Ce qui est choisi pour la LED [k] de l'appareil [d] (null : le dessin, ou éteint). */
        fun partOf(d: Device, k: Int): String? = parts[segKey(d.id, k)] ?: parts[d.id]
        companion object {
            fun from(o: JSONObject): Scenario {
                val s = Scenario(o.optString("id"), o.optString("name"), dot = o.optBoolean("dot", true), base = o.optJSONObject("base")?.let { Scene.from(it) })
                o.optJSONObject("parts")?.let { p -> val k = p.keys(); while (k.hasNext()) { val d = k.next(); s.parts[d] = p.optString(d) } }
                return s
            }
        }
    }

    /**
     * Un scénario prêt à jouer : chaque appareil reçoit son ambiance (les effets tournent à l'intérieur de l'appareil),
     * ou le scénario / l'enchaînement choisi pour lui. [base] : dessin de l'atelier, pour les LED sans choix.
     */
    class ScenarioLook(override val id: String, override val name: String, private val parts: Map<String, Look>, private val base: Scene? = null) : Look {
        fun scenes(): Collection<Scene> = parts.values.filterIsInstance<Scene>() + listOfNotNull(base)
        override val animated get() = parts.values.any { it.animated } || base?.animated == true
        override val listens get() = parts.values.any { it.listens } || base?.listens == true
        override val flashes get() = parts.values.any { it.flashes } || base?.flashes == true
        override fun signature() = id + name + parts.entries.sortedBy { it.key }.joinToString { it.key + it.value.signature() } + base?.signature().orEmpty()
        /** Joue [l] sur l'appareil [p] seulement, ou sur sa LED [only]. */
        private fun put(l: Look, t: Double, p: Patch, out: ByteArray, master: Int, only: Int, done: HashMap<Look, ByteArray>) {
            if (l is Scene) { render(l, t, p, out, 0, p.device.count, master, only); return }
            val f = done.getOrPut(l) { l.frame(t, p.alone(), master)[p.universe]!! }
            val d = p.device; val start = p.address - 1; val segs = start + d.head.size; val n = d.layout.size
            fun copy(r: IntRange) { for (c in r) if (c in 0..511) out[c] = f[c] }
            if (only < 0) copy(start until start + d.channels)
            else { copy(start until segs); copy(segs + only * n until segs + (only + 1) * n); copy(segs + d.count * n until start + d.channels) }
        }
        override fun frame(t: Double, rig: Rig, master: Int): HashMap<Int, ByteArray> {
            val out = rig.blank()
            for (p in rig.patches) {
                val whole = parts[p.device.id]
                val done = HashMap<Look, ByteArray>()
                // le dessin d'abord, à la place de l'appareil dans le montage complet ; les choix passent par-dessus
                if (base != null && whole == null) render(base, t, p, out[p.universe]!!, p.at, maxOf(rig.units, base.pattern.size), master)
                // LED par LED : un segment réglé à part prend son ambiance, les autres celle de l'appareil
                val segs = (0 until p.device.count).map { parts[segKey(p.device.id, it)] }
                if (segs.all { it == null }) { whole?.let { put(it, t, p, out[p.universe]!!, master, -1, done) }; continue }
                for (k in segs.indices) (segs[k] ?: whole)?.let { put(it, t, p, out[p.universe]!!, master, k, done) }
            }
            return out
        }
    }

    fun scenarios(ctx: Context): MutableList<Scenario> = try {
        val a = JSONArray(prefs(ctx).getString("dmx_tabs", "[]"))
        (0 until a.length()).map { Scenario.from(a.getJSONObject(it)) }.filter { it.id.isNotEmpty() }.toMutableList()
    } catch (e: Exception) { ArrayList() }

    fun saveScenarios(ctx: Context, list: List<Scenario>) {
        prefs(ctx).edit().putString("dmx_tabs", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()
        Output.reconfigure(ctx)
    }

    fun newScenarioId() = "t" + System.currentTimeMillis().toString(36)

    /** [seen] : ce qu'on est déjà en train d'ouvrir ; un scénario qui se contiendrait lui-même est sauté. */
    fun resolve(ctx: Context, sc: Scenario, seen: Set<String> = emptySet()): ScenarioLook {
        val looks = HashMap<String, Look?>()
        for (sid in sc.parts.values.toSet()) if (sid != sc.id && sid !in seen) looks[sid] = look(ctx, sid, seen + sc.id).let { if (it is LightsFx.FxLook) it.inScenario(sc.base) else it }
        val m = HashMap<String, Look>()
        val noAuto = devices(ctx).filter { !it.hasAuto }.map { it.id }.toSet()
        for ((d, sid) in sc.parts) {
            // « Auto » sur un appareil sans mode musique : le dessin du scénario continue, s'il y en a un
            if (sid == AUTO_ID && sc.base != null && d.substringBefore('#') in noAuto) continue
            looks[sid]?.let { m[d] = it }
        }
        return ScenarioLook(sc.id, sc.name, m, sc.base)
    }

    /** [id] est-il [target], ou l'utilise-t-il (étape, partie d'un scénario), de proche en proche ? */
    fun uses(ctx: Context, id: String, target: String): Boolean {
        val tabs = scenarios(ctx).associateBy { it.id }; val seqs = sequences(ctx).associateBy { it.id }; val fx = LightsFx.list(ctx).associateBy { it.id }
        val seen = HashSet<String>()
        fun go(x: String): Boolean = x == target || (seen.add(x) &&
            ((tabs[x]?.parts?.values.orEmpty()).any { go(it) } || (seqs[x]?.steps.orEmpty()).any { go(it.scene) } || fx[x]?.let { go(it.look) || go(it.after) } == true))
        return go(id)
    }

    fun isScenario(ctx: Context, id: String?) = id != null && scenarios(ctx).any { it.id == id }

    /** Repérage : l'appareil [deviceId] clignote en blanc, les autres sont éteints. */
    fun identify(ctx: Context, deviceId: String) {
        if (!enabled(ctx)) return
        Output.play(ctx, ScenarioLook("identify", "Repérage d'un appareil",
            mapOf(deviceId to Scene("identify", "Repérage", 255, 255, 255, 255, effect = FX_BLINK, speed = 7))))
    }

    /** Un enchaînement prêt à jouer (ambiances retrouvées ; les étapes d'une ambiance supprimée sont sautées). */
    class SequenceLook(private val q: Sequence, private val scenes: List<Look>, private val durs: List<Double>,
                       /** Fondu d'arrivée de chaque étape (secondes) ; null = celui de l'enchaînement. */
                       private val fades: List<Double>? = null) : Look {
        override val id get() = q.id
        override val name get() = q.name
        override val animated get() = true
        override val listens get() = scenes.any { it.listens }
        override val flashes get() = scenes.any { it.flashes }
        override fun signature() = q.toJson().toString() + scenes.joinToString { it.signature() }
        override fun frame(t: Double, rig: Rig, master: Int): HashMap<Int, ByteArray> {
            if (scenes.isEmpty()) return rig.blank()
            val total = durs.sum()
            val n = scenes.size
            var i: Int; var local: Double
            val wrapped = q.loop && t >= total
            if (!q.loop && t >= total) { i = n - 1; local = t - (total - durs[i]) }
            else {
                var tt = if (q.loop) t % total else t
                i = 0
                while (i < n - 1 && tt >= durs[i]) { tt -= durs[i]; i++ }
                local = tt
            }
            val out = scenes[i].frame(local, rig, master)
            val fade = minOf(fades?.getOrNull(i) ?: (q.fade / 10.0), durs[i])
            if (fade > 0 && local < fade && n > 1 && (i > 0 || wrapped)) {
                val p = if (i > 0) i - 1 else n - 1
                val prev = scenes[p].frame(durs[p] + local, rig, master)
                val m = local / fade
                rig.fade(prev, out, m)
            }
            return out
        }
    }

    private fun defaultSequences() = listOf(
        Sequence("q_bluered", "Bleu / rouge (fondu)", loop = true, fade = 15, steps = mutableListOf(Step("blue", 3f), Step("red", 3f))),
        Sequence("q_intro", "Montée : bleu › violet › blanc", loop = false, fade = 20,
            steps = mutableListOf(Step("blue", 4f), Step("purple", 4f), Step("white", 4f)), dot = false),
    )

    fun sequences(ctx: Context): MutableList<Sequence> {
        val raw = prefs(ctx).getString("dmx_seqs", null) ?: return defaultSequences().toMutableList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { Sequence.from(a.getJSONObject(it)) }.filter { it.id.isNotEmpty() }.toMutableList()
        } catch (e: Exception) { defaultSequences().toMutableList() }
    }

    fun saveSequences(ctx: Context, list: List<Sequence>) {
        prefs(ctx).edit().putString("dmx_seqs", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()
        Output.reconfigure(ctx)
    }

    fun newSequenceId() = "q" + System.currentTimeMillis().toString(36)

    fun resolve(ctx: Context, q: Sequence, seen: Set<String> = emptySet()): SequenceLook {
        val all = scenes(ctx)
        val tabs = scenarios(ctx)
        val units = rig(ctx).units
        val ok = ArrayList<Pair<Look, Double>>()
        val fades = ArrayList<Double>()
        var endAt = false
        for (st in q.steps) {
            val before = ok.lastOrNull()
            val l: Look = (if (LightsFx.isFx(st.scene)) (LightsFx.look(ctx, st.scene, seen + q.id) as? LightsFx.FxLook)?.on(before?.first, before?.second ?: 0.0) else if (isDark(st.scene)) darkScene(st.scene) else if (st.scene == AUTO_ID) AutoLook.over(ok.lastOrNull()?.first, ok.lastOrNull()?.second ?: 0.0) else all.firstOrNull { it.id == st.scene } ?: tabs.firstOrNull { it.id == st.scene && it.id !in seen }?.let { resolve(ctx, it, seen + q.id) })
                ?: continue
            val dur = stepSeconds(st, l, units)
            ok.add(l to dur)
            fades.add(when { l is LightsFx.FxLook && l.brief && st.fadeIn < 0 -> 0.0; st.fadeIn < 0 -> FADE_OUTS[st.scene]?.let { it / 1000.0 } ?: (q.fade / 10.0); st.fadeIn >= FADE_WHOLE -> dur; else -> st.fadeIn / 10.0 })
            // « jusqu'à la fin » : on s'arrête sur elle
            if (st.end) { endAt = true; break }
        }
        val qq = q.copy().apply { if (endAt) loop = false }
        return SequenceLook(qq, ok.map { it.first }, ok.map { it.second }, fades)
    }

    /** Durée d'une étape : ses secondes, ou ses tours d'effet. */
    fun stepSeconds(st: Step, l: Look, units: Int): Double =
        if (st.laps > 0) (lapSeconds(l, units) * st.laps).coerceIn(0.1, 3600.0) else st.sec.toDouble().coerceAtLeast(0.1)

    /**
     * Durée d'un « tour » de l'effet : un clignotement (allumé + éteint), une respiration, un tour d'arc-en-ciel,
     * un passage du chenillard sur toutes ses LED. Effet fixe ou musique : 1 s.
     * Quand le titre a un tempo, l'effet le suit ([ledState]) : ses tours aussi.
     */
    fun lapSeconds(l: Look, units: Int): Double = when (l) {
        is Scene -> lapOf(l, units)
        is ScenarioLook -> l.scenes().maxOfOrNull { lapOf(it, units) } ?: 1.0
        else -> 1.0
    }

    private fun lapOf(s: Scene, units: Int): Double {
        val e = if (s.effect != FX_FIXED) s.effect else s.ledFx.values.firstOrNull { it != FX_FIXED } ?: FX_FIXED
        val beat = Output.bpm.let { if (it > 0) 60.0 / it else 0.0 }
        return when {
            beat > 0 && !s.timed && (e == FX_BLINK || e == FX_PULSE) -> beat
            beat > 0 && !s.timed && e == FX_STROBE -> beat / 4
            beat > 0 && e == FX_CHASE -> beat * chaseSteps(s, units)
            else -> when (e) {
            FX_BLINK -> if (s.timed) (s.onMs + s.offMs) / 1000.0 else 1.0 / hz(s.speed, 0.5f, 6f)
            FX_STROBE -> if (s.timed) (s.onMs + s.offMs) / 1000.0 else 1.0 / hz(s.speed, 2f, 16f)
            FX_PULSE -> 1.0 / hz(s.speed, 0.1f, 1.5f)
            FX_RAINBOW -> 1.0 / hz(s.speed, 0.02f, 0.5f)
            FX_CHASE -> chaseSteps(s, units) / hz(s.speed, 0.5f, 10f).toDouble()
            else -> 1.0
            }
        }
    }
    /** Nombre de pas d'un tour de chenillard. */
    private fun chaseSteps(s: Scene, units: Int) =
        maxOf(2, if (s.ledFx.isNotEmpty() || (s.pattern.isNotEmpty() && s.still.isNotEmpty())) s.chaseGroup().size else units)

    /** Ce qui correspond à [id] : ambiance, enchaînement, « Éteint » ; null pour « ne rien changer » ou supprimé. */
    fun look(ctx: Context, id: String?, seen: Set<String> = emptySet()): Look? = when (id) {
        null, KEEP -> null
        OFF, in FADE_OUTS -> darkScene(id)
        AUTO_ID -> AutoLook(null)
        else -> if (LightsFx.isFx(id)) LightsFx.look(ctx, id, seen) else scenes(ctx).firstOrNull { it.id == id } ?: sequences(ctx).firstOrNull { it.id == id }?.let { resolve(ctx, it, seen) }
            ?: scenarios(ctx).firstOrNull { it.id == id }?.let { resolve(ctx, it, seen) }
    }

    /** Les sortes de lumières, en onglets : écran des lumières et menu du lecteur. */
    val TABS = listOf(TabItem("Ambiances", R.drawable.ic_bulb_line, 0xFFFFC46B.toInt()), TabItem("Scénarios", R.drawable.ic_scenario, 0xFFC084FC.toInt()),
        TabItem("Enchaînements", R.drawable.ic_sequence, 0xFF2DD4BF.toInt()),
        TabItem("Effets", R.drawable.ic_flash, 0xFFFACC15.toInt()))

    // ---------- Pastilles dans le lecteur ----------

    const val DOTS_TOP = "top"
    const val DOTS_BOTTOM = "bottom"
    const val DOTS_OFF = "off"
    val DOTS_MODES = listOf(DOTS_TOP, DOTS_BOTTOM, DOTS_OFF)
    val DOTS_LABELS = listOf("En haut", "En bas", "Masquées")
    fun dotsMode(ctx: Context): String = prefs(ctx).getString("dmx_dots", DOTS_TOP).takeIf { it in DOTS_MODES } ?: DOTS_TOP
    fun setDotsMode(ctx: Context, m: String) = prefs(ctx).edit().putString("dmx_dots", m).apply()

    /**
     * Les pastilles du lecteur (celles qui sont cochées), rangées comme dans l'écran des lumières. Un élément par onglet :
     * ambiances (par couleur, puis avec effets), scénarios, enchaînements, effets. Dans chaque onglet : titre du groupe (vide s'il n'y en a qu'un) et ses pastilles.
     */
    fun dotTabs(ctx: Context): List<List<Pair<String, List<String>>>> = listOf(
        byColor(scenes(ctx).filter { it.dot }).map { (t, l) -> t to l.map { it.id } },
        listOf("" to scenarios(ctx).filter { it.dot }.map { it.id }).filter { it.second.isNotEmpty() },
        listOf("" to sequences(ctx).filter { it.dot }.map { it.id }).filter { it.second.isNotEmpty() },
        listOf("" to LightsFx.list(ctx).filter { it.dot }.map { it.id }).filter { it.second.isNotEmpty() })

    /** Pour l'onglet [tab] (ordre de [TABS]) : chaque lumière est-elle dans le lecteur ? */
    fun dotStates(ctx: Context, tab: Int): List<Boolean> = when (tab) { 0 -> scenes(ctx).map { it.dot }; 1 -> scenarios(ctx).map { it.dot }; 2 -> sequences(ctx).map { it.dot }; else -> LightsFx.list(ctx).map { it.dot } }

    /** Met [id] (null : toutes celles de l'onglet [tab]) dans le lecteur, ou l'en retire. */
    fun setDots(ctx: Context, tab: Int, on: Boolean, id: String? = null) = when (tab) {
        0 -> saveScenes(ctx, scenes(ctx).onEach { if (id == null || it.id == id) it.dot = on })
        1 -> saveScenarios(ctx, scenarios(ctx).onEach { if (id == null || it.id == id) it.dot = on })
        2 -> saveSequences(ctx, sequences(ctx).onEach { if (id == null || it.id == id) it.dot = on })
        else -> LightsFx.save(ctx, LightsFx.list(ctx).onEach { if (id == null || it.id == id) it.dot = on })
    }

    /** Rond ou carré de couleur qui représente [id] (dégradé des étapes pour un enchaînement). */
    fun swatch(ctx: Context, id: String?, radiusDp: Int = 8, ring: Int = 0xFF777777.toInt(), ringDp: Int = 1): android.graphics.drawable.Drawable =
        android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
            swatchColors(ctx, id) ?: intArrayOf(0, 0)).apply {
            cornerRadius = ctx.dpf(radiusDp.toFloat())
            setStroke(ctx.dp(ringDp), ring)
        }

    /** Les couleurs de [swatch] (au moins deux), ou null si [id] ne change rien ou n'existe plus. */
    fun swatchColors(ctx: Context, id: String?): IntArray? {
        val all = scenes(ctx)
        fun colorsOf(s: Scene): IntArray = if (s.effect == FX_RAINBOW)
            intArrayOf(android.graphics.Color.RED, android.graphics.Color.GREEN, android.graphics.Color.BLUE, android.graphics.Color.MAGENTA)
            else if (s.pattern.size >= 2) s.pattern.map { it or 0xFF000000.toInt() }.toIntArray()
            else intArrayOf(s.color, s.color)
        val tabs = scenarios(ctx)
        fun pair(c: IntArray) = if (c.size >= 2) c else if (c.size == 1) intArrayOf(c[0], c[0]) else null
        /** Couleurs d'un scénario : celles des appareils, dans l'ordre du branchement. */
        val black = android.graphics.Color.BLACK
        val seqs = sequences(ctx)
        /** Couleur d'une partie : celle de l'ambiance, ou la première d'un enchaînement ou d'un scénario ([depth] : pas de boucle sans fin). */
        fun colorOfPart(sid: String?, depth: Int = 0): Int {
            if (sid == null || depth > 4) return black
            LightsFx.get(ctx, sid)?.let { return colorOfPart(it.look, depth + 1) }
            all.firstOrNull { it.id == sid }?.let { return it.color }
            val inside = seqs.firstOrNull { it.id == sid }?.steps?.map { it.scene } ?: tabs.firstOrNull { it.id == sid }?.parts?.values.orEmpty()
            return inside.firstNotNullOfOrNull { x -> colorOfPart(x, depth + 1).takeIf { it != black } } ?: black
        }
        fun tabColors(sc: Scenario): IntArray {
            var first = 0
            return devices(ctx).flatMap { d ->
                val at = first; first += d.count
                val pat = sc.base?.pattern.orEmpty()
                val whole = sc.parts[d.id]
                if ((0 until d.count).none { sc.parts.containsKey(segKey(d.id, it)) } && (whole != null || pat.isEmpty())) listOf(colorOfPart(whole))
                else (0 until minOf(d.count, 6)).map { k -> sc.partOf(d, k)?.let { colorOfPart(it) }
                    ?: if (pat.isEmpty()) black else pat[(at + k) % pat.size] or 0xFF000000.toInt() }
            }.toIntArray()
        }
        return when (id) {
            null, KEEP -> null
            in FADE_OUTS -> intArrayOf(0xFFBBBBBB.toInt(), android.graphics.Color.BLACK)
            OFF -> intArrayOf(android.graphics.Color.BLACK, android.graphics.Color.BLACK)
            AUTO_ID -> intArrayOf(0xFF8C00FF.toInt(), 0xFF00DCFF.toInt())
            else -> if (LightsFx.isFx(id)) LightsFx.get(ctx, id)?.let { e -> if (LightsFx.isFx(e.look)) null else swatchColors(ctx, e.look) ?: builtinScene(e.look)?.let { colorsOf(it) } } else all.firstOrNull { it.id == id }?.let { colorsOf(it) }
                ?: tabs.firstOrNull { it.id == id }?.let { pair(tabColors(it)) }
                ?: sequences(ctx).firstOrNull { it.id == id }?.let { q ->
                    pair(q.steps.mapNotNull { st ->
                        if (LightsFx.isFx(st.scene)) colorOfPart(st.scene) else if (isDark(st.scene)) android.graphics.Color.BLACK else if (st.scene == AUTO_ID) 0xFF8C00FF.toInt() else all.firstOrNull { it.id == st.scene }?.color
                            ?: tabs.firstOrNull { it.id == st.scene }?.let { tabColors(it).firstOrNull { c -> c != android.graphics.Color.BLACK } ?: android.graphics.Color.BLACK }
                    }.toIntArray())
                }
        }
    }

    fun isSequence(ctx: Context, id: String?) = id != null && sequences(ctx).any { it.id == id }

    private fun defaultScenes() = listOf(
        Scene("blue", "Bleu", 0, 40, 255),
        Scene("red", "Rouge", 255, 0, 0),
        Scene("pink", "Rose", 255, 30, 120),
        Scene("purple", "Violet", 140, 0, 255),
        Scene("green", "Vert", 0, 255, 30),
        Scene("amber", "Ambre (chaud)", 255, 110, 0),
        Scene("white", "Blanc", 255, 255, 255, 255),
        Scene("blue_blink", "Bleu qui clignote", 0, 40, 255, effect = FX_BLINK, speed = 4),
        Scene("red_blink", "Rouge qui clignote", 255, 0, 0, effect = FX_BLINK, speed = 6, dot = false),
        Scene("flash", "Flash blanc", 255, 255, 255, 255, effect = FX_STROBE, speed = 8),
        Scene("blue_pulse", "Respiration bleue", 0, 40, 255, effect = FX_PULSE, speed = 3, dot = false),
        Scene("rainbow", "Arc-en-ciel", 255, 0, 0, effect = FX_RAINBOW, speed = 3, dot = false),
        Scene("chase", "Chenillard rouge", 255, 0, 0, effect = FX_CHASE, speed = 6, dot = false),
    )

    internal fun builtinScene(id: String): Scene? = defaultScenes().firstOrNull { it.id == id }

    /** Listes fournies avec l'app, en vigueur tant que l'utilisateur ne les a pas modifiées (import d'une sauvegarde). */
    fun defaultLooks(): Map<String, String> = mapOf(
        SettingsMerge.SCENES to JSONArray().apply { defaultScenes().forEach { put(it.toJson()) } }.toString(),
        SettingsMerge.SEQS to JSONArray().apply { defaultSequences().forEach { put(it.toJson()) } }.toString(),
        LightsFx.KEY to JSONArray().apply { LightsFx.defaults().forEach { put(it.toJson()) } }.toString())

    private val offScene = Scene(OFF, "Éteint (noir)", 0, 0, 0, dim = 0)
    internal val darkLook: Look get() = offScene
    private val fadeScenes = FADE_OUTS.map { (id, ms) -> Scene(id, "🌘 Fondu au noir (${ms / 1000} s)", 0, 0, 0, dim = 0) }
    private fun darkScene(id: String) = fadeScenes.firstOrNull { it.id == id } ?: offScene
    /** Lumière toute prête : les appareils à mode musique jouent seuls, les autres continuent ce qu'ils jouaient (voir [AutoLook]). */
    const val AUTO_ID = "auto_bars"
    private val autoScene = Scene(AUTO_ID, "🤖 Auto : les appareils jouent seuls au rythme", 0, 0, 0, dim = 0, auto = true)
    /** « Auto » alors que rien ne jouait et qu'aucun appareil n'a de mode musique : des couleurs qui défilent, plutôt que rien. */
    private val autoFallback = Scene("auto_none", "Arc-en-ciel", 255, 0, 0, effect = FX_RAINBOW, speed = 5)

    /**
     * « 🤖 Auto » prêt à jouer : chaque appareil à mode musique se débrouille, les autres continuent [base], ce qui jouait avant,
     * commencé [offset] secondes plus tôt. Sans [base] : éteints, sauf si aucun appareil n'a de mode musique ([autoFallback]).
     */
    class AutoLook(val base: Look?, val offset: Double = 0.0) : Look {
        override val id get() = AUTO_ID
        override val name get() = autoScene.name
        override val animated get() = base?.animated ?: true
        override val listens get() = base?.listens == true
        override val flashes get() = base?.flashes == true
        override fun signature() = AUTO_ID + offset + base?.signature().orEmpty()
        override fun frame(t: Double, rig: Rig, master: Int): HashMap<Int, ByteArray> {
            val b = base ?: autoFallback.takeIf { rig.patches.none { it.device.hasAuto } }
            val out = b?.frame(t + offset, rig, master) ?: rig.blank()
            // un fondu au noir est en cours : l'appareil suit les autres et baisse avec eux
            if (!noAuto) for (p in rig.patches) if (p.device.hasAuto) render(autoScene, t, p, out[p.universe]!!, p.first, rig.units, master)
            return out
        }
        companion object {
            /** « Auto » après [before], qui a joué [sec] secondes. */
            fun over(before: Look?, sec: Double) = when {
                before is AutoLook -> AutoLook(before.base, before.offset + sec)
                before == null || isDark(before.id) -> AutoLook(null)
                else -> AutoLook(before, sec)
            }
        }
    }

    const val AUTO_HOW = "Pour qu'un appareil joue seul, il doit avoir un mode musique commandé par DMX : réglez-le sur ce mode (CLB5 : 8 canaux, CLB2.4 : 7 canaux), puis Éclairage › Appareils › votre appareil › « Canaux », et choisissez le même. En échange, la barre n'a plus qu'une couleur à la fois."

    /** Ce que fait « 🤖 Auto » avec les appareils de ce montage, en clair. */
    fun autoHelp(ctx: Context): String {
        val (can, not) = devices(ctx).partition { it.hasAuto }
        fun names(l: List<Device>) = l.joinToString(", ") { it.name.ifEmpty { "appareil sans nom" } }
        return if (can.isEmpty()) "Aucun appareil n'est déclaré avec un mode musique : vos lumières continuent ce qu'elles jouent."
            else "Jouent seuls au rythme : ${names(can)}." + if (not.isEmpty()) "" else "\nContinuent ce qu'ils jouent : ${names(not)}."
    }

    /** Les ambiances modifiables (sans « Éteint », toujours disponible). */
    fun scenes(ctx: Context): MutableList<Scene> {
        val raw = prefs(ctx).getString("dmx_scenes", null) ?: return defaultScenes().toMutableList()
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { Scene.from(a.getJSONObject(it)) }.filter { it.id.isNotEmpty() && !isDark(it.id) && it.id != KEEP }.toMutableList()
        } catch (e: Exception) { defaultScenes().toMutableList() }
    }

    /**
     * Ambiances rangées pour l'écran : couleurs fixes, puis plusieurs couleurs (LED par LED), puis avec effets.
     * Dans chaque groupe : les blancs, puis l'arc-en-ciel du rouge au rose, du plus clair au plus sombre. L'ordre enregistré ne change pas.
     */
    fun byColor(list: List<Scene>): List<Pair<String, List<Scene>>> {
        fun moving(s: Scene) = s.effect != FX_FIXED || s.auto || s.ledFx.values.any { it != FX_FIXED }
        fun rank(s: Scene): Int {
            if (s.effect == FX_RAINBOW) return 1_000_000 // toutes les couleurs : à la fin
            val lit = s.pattern.filter { it and 0xFFFFFF != 0 }
            // couleur dominante : celle de la plupart des LED allumées
            val c = if (lit.isEmpty()) (s.r shl 16) or (s.g shl 8) or s.b else lit.groupingBy { it }.eachCount().maxByOrNull { it.value }!!.key
            val white = if (lit.isEmpty()) s.w else 0
            val hsv = FloatArray(3)
            android.graphics.Color.RGBToHSV(minOf(255, (c shr 16 and 255) + white), minOf(255, (c shr 8 and 255) + white), minOf(255, (c and 255) + white), hsv)
            val dark = ((1 - hsv[2]) * 99).toInt()
            return when {
                hsv[2] < 0.02f -> 900_000 // éteinte
                hsv[1] < 0.2f -> dark
                else -> 1000 * (1 + (((hsv[0] + 15) % 360) / 15).toInt()) + dark // teintes voisines ensemble, le rouge d'un seul tenant
            }
        }
        val (fx, still) = list.partition { moving(it) }
        val (multi, plain) = still.partition { s -> s.pattern.filter { it and 0xFFFFFF != 0 }.distinct().size > 1 }
        return listOf("Couleurs fixes" to plain, "Plusieurs couleurs" to multi, "Avec effets" to fx)
            .filter { it.second.isNotEmpty() }.map { (t, l) -> t to l.sortedWith(compareBy({ rank(it) }, { it.name.lowercase() })) }
    }

    fun saveScenes(ctx: Context, list: List<Scene>) {
        prefs(ctx).edit().putString("dmx_scenes", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()
        Output.reconfigure(ctx)
    }

    fun newSceneId() = "s" + System.currentTimeMillis().toString(36)

    /** L'ambiance [id] (null pour « ne rien changer » ou une ambiance supprimée). */
    fun scene(ctx: Context, id: String?): Scene? = when (id) {
        null, KEEP -> null
        OFF, in FADE_OUTS -> darkScene(id)
        AUTO_ID -> autoScene
        else -> scenes(ctx).firstOrNull { it.id == id }
    }

    fun sceneLabel(ctx: Context, id: String?): String = when (id) {
        null, KEEP -> "Ne rien changer"
        OFF -> offScene.name
        else -> if (LightsFx.isFx(id)) LightsFx.get(ctx, id)?.let { "⚡ " + it.name } ?: "Effet supprimé" else scene(ctx, id)?.name ?: sequences(ctx).firstOrNull { it.id == id }?.let { "🔁 " + it.name }
            ?: scenarios(ctx).firstOrNull { it.id == id }?.let { "🎛 " + it.name } ?: "Ambiance supprimée"
    }

    /** Ambiance par défaut des titres sans réglage : « Ne rien changer » au départ. */
    fun defaultScene(ctx: Context): String = prefs(ctx).getString("dmx_default", KEEP) ?: KEEP
    fun setDefaultScene(ctx: Context, id: String) = prefs(ctx).edit().putString("dmx_default", id).apply()

    // ---------- Réglages d'un titre ----------

    /** song = null : ambiance par défaut. pages : ambiance à partir de cette page. */
    class Config(var song: String? = null) {
        val pages = HashMap<Int, String>()
        fun isEmpty() = song == null && pages.isEmpty()
    }

    fun config(ctx: Context, songId: String): Config = parseConfig(prefs(ctx).getString("dmx_song_$songId", null))

    private fun parseConfig(raw: String?): Config {
        val c = Config()
        if (raw == null) return c
        try {
            val o = JSONObject(raw)
            c.song = o.optString("scene", "").takeIf { it.isNotEmpty() }
            o.optJSONObject("pages")?.let { p ->
                val keys = p.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val i = k.toIntOrNull() ?: continue
                    c.pages[i] = p.getString(k)
                }
            }
        } catch (e: Exception) {}
        return c
    }

    private fun configJson(c: Config): String {
        val o = JSONObject()
        c.song?.let { o.put("scene", it) }
        if (c.pages.isNotEmpty()) o.put("pages", JSONObject().apply { c.pages.toSortedMap().forEach { (k, v) -> put(k.toString(), v) } })
        return o.toString()
    }

    fun save(ctx: Context, songId: String, c: Config) {
        val key = "dmx_song_$songId"
        // vide mais écrit : une version de setlist ne doit pas reprendre les lumières de l'original
        if (c.isEmpty() && Store.song(songId)?.origin == null) { prefs(ctx).edit().remove(key).apply(); return }
        prefs(ctx).edit().putString(key, configJson(c)).apply()
    }

    /** Réglages à utiliser pour [s] : ceux du titre, sinon ceux du document d'origine (version de setlist). */
    fun configFor(ctx: Context, s: Song): Config =
        config(ctx, s.origin?.takeIf { !prefs(ctx).contains("dmx_song_${s.id}") } ?: s.id)

    // ---------- Barre des pastilles et boutons d'effet du lecteur ----------

    /** Barre des pastilles dépliée ou repliée (repliée au départ : juste une poignée ≡). */
    fun barOpen(ctx: Context) = prefs(ctx).getBoolean("dmx_bar_open", false)
    fun setBarOpen(ctx: Context, open: Boolean) = prefs(ctx).edit().putBoolean("dmx_bar_open", open).apply()

    private fun fxKey(setlistId: String?) = "dmx_fx_" + (setlistId ?: "_lib")

    /** Boutons d'effet toujours visibles en bas du lecteur, pour une setlist (null : lecture depuis la bibliothèque). */
    fun fxButtons(ctx: Context, setlistId: String?): List<String> = try {
        val a = JSONArray(prefs(ctx).getString(fxKey(setlistId), "[]"))
        (0 until a.length()).map { a.getString(it) }.filter { it == OFF || look(ctx, it) != null }
    } catch (e: Exception) { emptyList() }

    fun setFxButtons(ctx: Context, setlistId: String?, ids: List<String>) =
        prefs(ctx).edit().putString(fxKey(setlistId), JSONArray().apply { ids.forEach { put(it) } }.toString()).apply()

    // ---------- Lumières propres à une setlist ----------
    // Modifiées depuis une setlist, les lumières d'un titre ne valent que pour elle (clé dmx_sl_<setlist>_<titre>),
    // jusqu'à ce qu'on choisisse « Appliquer aussi à la bibliothèque ».

    internal fun slKey(setlistId: String, songId: String) = "dmx_sl_${setlistId}_$songId"

    fun hasSetlistConfig(ctx: Context, setlistId: String, songId: String) = prefs(ctx).contains(slKey(setlistId, songId))

    /** Réglages de [s] dans la setlist [setlistId] : ceux propres à la setlist, sinon ceux du titre. */
    fun configFor(ctx: Context, s: Song, setlistId: String?): Config {
        if (setlistId != null) prefs(ctx).getString(slKey(setlistId, s.id), null)?.let { return parseConfig(it) }
        return configFor(ctx, s)
    }

    /** Enregistre pour la setlist [setlistId] seulement (ou pour le titre si [setlistId] est null). */
    fun saveFor(ctx: Context, s: Song, setlistId: String?, c: Config) {
        if (setlistId == null) save(ctx, s.id, c)
        else prefs(ctx).edit().putString(slKey(setlistId, s.id), configJson(c)).apply()
    }

    /** Les lumières propres à la setlist deviennent celles du titre (bibliothèque et toutes les setlists). */
    fun applyToLibrary(ctx: Context, s: Song, setlistId: String) {
        val raw = prefs(ctx).getString(slKey(setlistId, s.id), null) ?: return
        save(ctx, s.id, parseConfig(raw))
        prefs(ctx).edit().remove(slKey(setlistId, s.id)).apply()
    }

    /** Oublie les lumières propres à la setlist : le titre reprend celles de la bibliothèque. */
    fun dropSetlistConfig(ctx: Context, setlistId: String, songId: String) =
        prefs(ctx).edit().remove(slKey(setlistId, songId)).apply()

    /** Dans [setlistId], le titre [from] est remplacé par sa copie [to] : elle part des mêmes lumières. */
    fun copySetlistConfig(ctx: Context, setlistId: String, from: String, to: String) {
        prefs(ctx).getString(slKey(setlistId, from), null)?.let { prefs(ctx).edit().putString(slKey(setlistId, to), it).apply() }
    }

    /** Duplication d'une setlist : ses lumières propres passent au double ([ids] : ancien id du titre → id dans le double). */
    fun copySetlistConfigs(ctx: Context, fromSetlist: String, toSetlist: String, ids: List<Pair<String, String>>) {
        val p = prefs(ctx); val e = p.edit()
        for ((from, to) in ids) p.getString(slKey(fromSetlist, from), null)?.let { e.putString(slKey(toSetlist, to), it) }
        p.getString(fxKey(fromSetlist), null)?.let { e.putString(fxKey(toSetlist), it) }
        e.apply()
    }

    /**
     * Fenêtre « Appliquer aussi à la bibliothèque ? » pour les titres de [songs] dont les lumières ont été modifiées
     * dans la setlist [setlistId]. [then] est appelé une fois la fenêtre fermée (quel que soit le choix).
     */
    fun askApplyToLibrary(a: android.app.Activity, setlistId: String, songs: List<Song>, then: () -> Unit) {
        val list = songs.filter { hasSetlistConfig(a, setlistId, it.id) }.distinctBy { it.id }
        if (list.isEmpty()) { then(); return }
        val name = Store.setlist(setlistId)?.name ?: "cette setlist"
        val box = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(4)) }
        box.addView(android.widget.TextView(a).apply {
            setTextColor(TEXT_COLOR); textSize = 15f
            text = "Vous avez modifié les lumières " + (if (list.size == 1) "de ce titre" else "de ces titres") +
                " dans « $name ». Pour l'instant, elles ne valent que pour cette setlist.\n\nLes appliquer aussi à la bibliothèque (et donc aux autres setlists) ?"
        })
        val checks = list.map { s ->
            android.widget.CheckBox(a).apply { text = s.title; isChecked = true; setTextColor(TEXT_COLOR) }.also { box.addView(it) }
        }
        var done = false
        fun finish() { if (!done) { done = true; then() } }
        android.app.AlertDialog.Builder(a).setTitle("💡 Lumières modifiées")
            .setView(android.widget.ScrollView(a).apply { addView(box) })
            .setPositiveButton("Appliquer à la bibliothèque") { _, _ ->
                var n = 0
                list.forEachIndexed { i, s -> if (checks[i].isChecked) { applyToLibrary(a, s, setlistId); n++ } }
                if (n > 0) a.toast(if (n == 1) "Lumières appliquées à la bibliothèque." else "Lumières de $n titres appliquées à la bibliothèque.")
                finish()
            }
            .setNegativeButton("Pour cette setlist seulement") { _, _ -> finish() }
            .setOnCancelListener { finish() }
            .show()
    }

    /** Lumières choisies jusqu'à la page [page], la plus proche d'abord (page où elle commence, identifiant) : pages, titre, réglage par défaut. */
    private fun chosen(ctx: Context, c: Config, page: Int): List<Pair<Int, String>> =
        c.pages.filterKeys { it <= page }.toSortedMap(reverseOrder()).map { it.key to it.value } + listOfNotNull(c.song?.let { 0 to it }, 0 to defaultScene(ctx))

    /**
     * Ambiance de la page [page] : la dernière page ≤ [page] qui en a choisi une, sinon celle du titre, sinon celle par défaut.
     * Un effet bref (éclat, flash) ne vaut que pour sa page : ensuite, c'est la lumière d'avant.
     */
    fun sceneIdFor(ctx: Context, c: Config, page: Int, /** Compte aussi l'effet bref de cette page-là. */ brief: Boolean = true): String =
        chosen(ctx, c, page).firstOrNull { (from, id) -> (brief && from == page) || !LightsFx.isBrief(ctx, id) }?.second ?: KEEP

    /** Ce que joue la page [page] : un effet est posé sur la lumière que les pages d'avant ont choisie, même en arrivant directement ici. */
    fun lookFor(ctx: Context, c: Config, page: Int): Look? {
        val all = chosen(ctx, c, page)
        val first = all.indexOfFirst { (from, id) -> from == page || !LightsFx.isBrief(ctx, id) }
        if (first < 0 || all[first].second == KEEP) return null
        fun under(i: Int): Look? {
            val (from, id) = all.getOrNull(i) ?: return null
            // « ne rien changer » dès le début du titre : la lumière du titre d'avant, pas celle par défaut
            if (id == KEEP) return if (from == 0) null else under(i + 1)
            if (id == AUTO_ID) return AutoLook.over(under(i + 1), 0.0)
            val l = look(ctx, id) ?: return under(i + 1)
            if (l !is LightsFx.FxLook || (l.fx.after.isNotEmpty() && !l.brief)) return l
            if (l.brief) return l.base ?: under(i + 1)
            return l.on(under(i + 1), 0.0)
        }
        val l = look(ctx, all[first].second)
        return if (l is LightsFx.FxLook && l.fx.after.isEmpty()) l.on(under(first + 1), 0.0) else l
    }

    /** Envoie la lumière de la page [page] ([lookFor]). [again] : on vient d'y arriver, son effet bref part même si c'est celui de la page d'avant. */
    fun playFor(ctx: Context, c: Config, page: Int, instant: Boolean = false, since: Long? = null, again: Boolean = false) {
        if (active(ctx)) Output.play(ctx, lookFor(ctx, c, page) ?: return, instant, since, again)
    }

    /** [setlistId] : ouvert depuis une setlist (les changements ne valent que pour elle). */
    fun openEditor(a: android.app.Activity, s: Song, setlistId: String? = null) {
        a.startActivity(android.content.Intent(a, LightsEditorActivity::class.java).putExtra(LightsEditorActivity.EXTRA_ID, s.id)
            .putExtra(LightsEditorActivity.EXTRA_SETLIST, setlistId))
    }

    /**
     * Fenêtre de choix d'une ambiance : [extra] (ex. « Comme la page d'avant »), « Ne rien changer »,
     * « Éteint », puis les ambiances.
     */
    fun chooseScene(a: android.app.Activity, title: String, current: String?, extra: Pair<String, String>?,
                    scenesOnly: Boolean = false, step: Boolean = false, /** Propose « Ne rien changer ». */ keep: Boolean = true, /** Propose les effets. */ fx: Boolean = true, onPicked: (String) -> Unit) {
        fun column() = android.widget.LinearLayout(a).apply { orientation = android.widget.LinearLayout.VERTICAL }
        val list = column().apply { setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8)) }
        val scroll = android.widget.ScrollView(a).apply { addView(list) }
        val dialog = android.app.AlertDialog.Builder(a).setTitle(title).setIcon(a.icon(R.drawable.ic_bulb_line, TABS[0].tint)).setView(scroll)
            .setNegativeButton("Annuler", null).create()
        var chosen: android.view.View? = null
        fun row(to: android.widget.LinearLayout, id: String, label: String, s: Scene? = null) = to.addView(android.widget.LinearLayout(a).apply {
            orientation = android.widget.LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8))
            background = if (id == current) a.roundRect(RED_TINT, RED, 10, 2) else a.roundRect(0xFF1E1E1E.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
            if (id == current) chosen = this
            addView(android.view.View(a).apply { background = swatch(a, id) }, android.widget.LinearLayout.LayoutParams(a.dp(30), a.dp(30)))
            addView(android.widget.TextView(a).apply {
                text = label + if (s != null && s.effect != FX_FIXED) "  ·  " + EFFECT_LABELS[EFFECTS.indexOf(s.effect).coerceAtLeast(0)].substringBefore(" (").lowercase() else ""
                setTextColor(TEXT_COLOR); textSize = 16f; setPadding(a.dp(12), 0, 0, 0)
            })
            setOnClickListener { dialog.dismiss(); onPicked(id) }
        }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(6) })

        // toujours visibles : les choix sans couleur
        extra?.let { row(list, it.first, it.second) }
        if (keep && !scenesOnly && !step) row(list, KEEP, "Ne rien changer (garder l'ambiance précédente)")
        row(list, OFF, offScene.name)
        if (!scenesOnly) for (f in fadeScenes) row(list, f.id, f.name)
        row(list, AUTO_ID, autoScene.name)

        // puis rangé comme l'écran des lumières : couleurs fixes, avec effets ; scénarios ; enchaînements
        val looks = column()
        for ((group, l) in byColor(scenes(a))) {
            looks.addView(a.subText().apply { text = "$group (${l.size})"; setPadding(a.dp(4), a.dp(8), 0, a.dp(6)) })
            for (s in l) row(looks, s.id, s.name, s)
        }
        val effects = if (fx) LightsFx.list(a) else emptyList()
        if (scenesOnly) {
            if (effects.isNotEmpty()) looks.addView(a.subText().apply { text = "Effets (${effects.size})"; setPadding(a.dp(4), a.dp(8), 0, a.dp(6)) })
            for (e in effects) row(looks, e.id, "⚡ " + e.name)
            list.addView(looks)
        } else {
            fun page(items: List<Pair<String, String>>, none: String) = column().apply {
                for ((id, name) in items) row(this, id, name)
                if (items.isEmpty()) addView(a.subText().apply { text = none; setPadding(a.dp(4), a.dp(8), 0, a.dp(8)) })
            }
            val tabs = scenarios(a); val seqs = sequences(a)
            val pages = listOfNotNull(TABS[0] to looks, TABS[1] to page(tabs.map { it.id to it.name }, "Aucun scénario pour l'instant."),
                if (step) null else TABS[2] to page(seqs.map { it.id to it.name }, "Aucun enchaînement pour l'instant."),
                if (fx) TABS[3] to page(effects.map { it.id to it.name }, "Aucun effet pour l'instant.") else null)
            list.addView(FolderTabs(a, pages.map { it.first }, pages.map { it.second }).apply {
                select(if (tabs.any { it.id == current }) 1 else if (!step && seqs.any { it.id == current }) 2 else if (effects.any { it.id == current }) pages.size - 1 else 0)
            }, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(6) })
        }
        dialog.show()
        // ouvre sur le choix actuel, même loin dans la liste
        scroll.post { chosen?.let { it.requestRectangleOnScreen(android.graphics.Rect(0, 0, it.width, it.height), true) } }
    }

    /** Envoie l'ambiance [id] (rien pour « ne rien changer » ou si les lumières sont désactivées ; sans boîtier, la démo la joue à l'écran). */
    /** [instant] : sans fondu (bouton Noir, extinction). [since] : reprise d'une ambiance commencée à cet instant (elapsedRealtime). */
    fun play(ctx: Context, id: String?, instant: Boolean = false, since: Long? = null) {
        if (!active(ctx)) return
        val l = look(ctx, id) ?: return
        Output.play(ctx, l, instant, since)
    }

    // ---------- Calcul des valeurs DMX ----------

    private fun hsv(h: Float): IntArray {
        val c = android.graphics.Color.HSVToColor(floatArrayOf((h % 1f) * 360f, 1f, 1f))
        return intArrayOf(android.graphics.Color.red(c), android.graphics.Color.green(c), android.graphics.Color.blue(c))
    }

    /** Lumière donnée par le micro, selon la sensibilité ([speed] 1 = peu de lumière, 10 = pleine lumière au moindre son qui compte) et [mic]. */
    fun music(speed: Int, mic: Mic = Mic()): Float {
        val gain = 0.6f + (speed.coerceIn(1, 10) - 1) * 0.18f
        return (Sound.level(mic.gate, mic.fall) * gain).coerceIn(0f, 1f)
    }

    /**
     * Temps écoulés depuis le début du titre au tempo choisi (« 🥁 Tempo »), ou -1 sans tempo.
     * Mis à jour par l'envoi juste avant chaque trame ; modifiable dans les tests.
     */
    @Volatile var beats: Double = -1.0

    /** « 🎵 Auto » du lecteur : tous les appareils à mode musique se débrouillent seuls, par-dessus l'ambiance. */
    @Volatile var autoAll: Boolean = false
    /** Vrai le temps de calculer ce qui s'éteint en fondu : une barre en mode musique ne sait pas baisser, elle prend la couleur des autres et baisse avec. */
    @Volatile private var noAuto = false
    /** Appareils à qui on a laissé la main un par un (id), depuis le lecteur. */
    @Volatile var autoDevices: Set<String> = emptySet()
    fun setAuto(ctx: Context, on: Boolean) { autoAll = on; if (!on) autoDevices = emptySet(); Output.reconfigure(ctx) }
    fun setAutoDevices(ctx: Context, ids: Set<String>) { autoDevices = ids; autoAll = false; Output.reconfigure(ctx) }
    /** Au moins un appareil du montage a un mode musique à lui. */
    fun hasAutoDevice(ctx: Context) = devices(ctx).any { it.hasAuto }

    /** Tempo d'un titre en BPM (0 = aucun) ; une version de setlist sans tempo à elle a celui du document d'origine. */
    fun bpm(ctx: Context, songId: String): Int = prefs(ctx).let { p ->
        p.getString("dmx_bpm_$songId", null) ?: Store.song(songId)?.origin?.let { p.getString("dmx_bpm_$it", null) } }?.toIntOrNull() ?: 0
    fun setBpm(ctx: Context, songId: String, bpm: Int) {
        // « sans tempo » s'écrit pour une version de setlist : elle ne doit pas reprendre celui de l'original
        prefs(ctx).edit().apply { if (bpm > 0 || Store.song(songId)?.origin != null) putString("dmx_bpm_$songId", bpm.toString()) else remove("dmx_bpm_$songId") }.apply()
    }

    /** Durées (allumé, éteint) en ms du clignotement ou du flash : choisies à la main, sinon d'après la vitesse. */
    fun blinkMs(s: Scene): Pair<Int, Int> = when {
        s.timed -> s.onMs to s.offMs
        s.effect == FX_STROBE -> hz(s.speed, 2f, 16f).let { val on = flashPart(it.toDouble()).toFloat(); Math.round(1000 * on / it) to Math.round(1000 * (1 - on) / it) }
        else -> hz(s.speed, 0.5f, 6f).let { Math.round(500 / it) to Math.round(500 / it) }
    }

    /** Fréquence de l'effet (Hz) selon la vitesse 1..10. */
    private fun hz(speed: Int, slow: Float, fast: Float): Float {
        val t = (speed.coerceIn(1, 10) - 1) / 9f
        return (slow * Math.pow((fast / slow).toDouble(), t.toDouble())).toFloat()
    }

    /** Envoi pendant un flash (ms) : 40 images par seconde, ce qu'accepte encore un boîtier DMX. */
    private const val FLASH_TICK = 25L
    /**
     * Part allumée d'un flash répété [hz] fois par seconde : [part], mais jamais plus court que l'écart entre deux envois,
     * sinon des flashs se perdent au hasard. Toujours un peu de noir entre deux.
     */
    fun flashPart(hz: Double, part: Double = 0.25): Double = maxOf(part, minOf(0.034 * hz, 0.55))

    /** Couleur, blanc et intensité (0–1) d'une LED à l'instant [t] : [k] rang dans le motif, [g] rang dans le montage. */
    class LedState(val rgb: IntArray, val white: Int, val level: Float)
    fun ledState(s: Scene, t: Double, k: Int, g: Int, total: Int, master: Int): LedState {
        var rgb = intArrayOf(s.r, s.g, s.b)
        var white = s.w
        if (s.pattern.isNotEmpty()) {
            // motif LED par LED : la couleur dépend du rang du segment
            val c = s.pattern[k % s.pattern.size]
            rgb = intArrayOf((c shr 16) and 0xFF, (c shr 8) and 0xFF, c and 0xFF)
            white = if (c == 0xFFFFFF) s.w else 0
        }
        var level = s.dim / 100f * master / 100f
        // LED laissée fixe dans le motif : pas d'effet pour elle
        val bt = beats
        // effet de cette LED : le sien (atelier), sinon celui de l'ambiance, sauf LED laissée fixe
        val eff = s.effectAt(k)
        val sp = s.speedAt(k)
        when (eff) {
            // tempo du titre : clignotement sur chaque temps, flash en doubles-croches, respiration et chenillard au temps
            // « Auto » sur un appareil sans mode musique : il respire, il ne reste pas fixe
            FX_BLINK, FX_STROBE, FX_PULSE, FX_CHASE, FX_AUTO -> if (bt >= 0 && !s.timed && eff != FX_CHASE) {
                when (eff) {
                    FX_BLINK -> if (bt % 1.0 >= 0.5) level = 0f
                    FX_STROBE -> if ((bt * 4) % 1.0 >= flashPart(Output.bpm / 15.0)) level = 0f
                    else -> level *= (0.5 + 0.5 * Math.cos(2 * Math.PI * bt)).toFloat()
                }
            } else if (eff == FX_CHASE) {
                val step = if (bt >= 0) bt.toLong() else (t * hz(sp, 0.5f, 10f)).toLong()
                if (s.ledFx.isNotEmpty() || (s.pattern.isNotEmpty() && s.still.isNotEmpty())) {
                    // chenillard LED par LED : il passe d'une LED « chenillard » à la suivante ; seule, elle clignote
                    val grp = s.chaseGroup(); val rank = grp.indexOf(k % s.pattern.size)
                    if (grp.size <= 1) { if (step % 2 == 1L) level = 0f } else if ((step % grp.size).toInt() != rank) level = 0f
                } else {
                    val n = maxOf(total, 2)
                    if (total <= 1) { if (step % 2 == 1L) level = 0f } else if ((step % n).toInt() != g) level = 0f
                }
            } else if (eff == FX_PULSE || eff == FX_AUTO) {
                level *= (0.5 - 0.5 * Math.cos(2 * Math.PI * t * hz(sp, 0.1f, 1.5f))).toFloat()
            } else if (s.timed) {
                // durées choisies : allumé onMs, puis éteint offMs
                val all = s.onMs + s.offMs
                if ((t * 1000.0) % all >= if (eff == FX_STROBE) flashPart(1000.0 / all, s.onMs.toDouble() / all) * all else s.onMs.toDouble()) level = 0f
            } else if (eff == FX_BLINK) { if ((t * hz(sp, 0.5f, 6f)) % 1.0 >= 0.5) level = 0f }
            else if ((t * hz(sp, 2f, 16f)) % 1.0 >= flashPart(hz(sp, 2f, 16f).toDouble())) level = 0f
            FX_RAINBOW -> { rgb = hsv((t * hz(sp, 0.02f, 0.5f)).toFloat() + g.toFloat() / maxOf(total, 1) * 0.25f); white = 0 }
            // micro pas autorisé / indisponible : reste allumé fixe
            FX_MUSIC -> if (Sound.available) level *= music(sp, s.micAt(k))
        }
        return LedState(rgb, white, level)
    }

    /**
     * Écrit dans [out] (512 canaux de l'univers de [p]) l'ambiance [s] à l'instant [t] (secondes) pour l'appareil [p].
     * [first] / [total] : rang du premier projecteur de l'appareil et nombre de projecteurs concernés (chenillard, arc-en-ciel).
     * Intensité finale = intensité de l'ambiance × intensité générale ; s'il n'y a pas de canal « intensité »,
     * elle est appliquée directement aux couleurs.
     */
    fun render(s: Scene, t: Double, p: Patch, out: ByteArray, first: Int, total: Int, master: Int, only: Int = -1) {
        val layout = p.device.layout
        val hasDim = "dim" in layout
        // « 🎵 Auto » : l'appareil se débrouille avec son propre mode musique (couleurs à 0, canal « auto » à 255)
        val autoOn = p.device.hasAuto && !isDark(s.id) && !noAuto && (autoAll || s.auto || p.device.id in autoDevices ||
            (0 until p.device.count).any { fx -> s.effectAt(if (s.chain) first + fx else fx) == FX_AUTO })
        for (fx in 0 until p.device.count) {
            if (only >= 0 && fx != only) continue
            val g = first + fx
            val k = if (s.chain) g else fx
            val lc = if (autoOn) LedState(intArrayOf(0, 0, 0), 0, 1f) else ledState(s, t, k, g, total, master)
            val rgb = lc.rgb; val white = lc.white; val level = lc.level
            val base = p.address - 1 + p.device.head.size + fx * layout.size
            layout.forEachIndexed { i, role ->
                val ch = base + i
                if (ch !in 0..511) return@forEachIndexed
                val v = when (role) {
                    "r" -> scale(rgb[0], hasDim, level)
                    "g" -> scale(rgb[1], hasDim, level)
                    "b" -> scale(rgb[2], hasDim, level)
                    "w" -> scale(white, hasDim, level)
                    "a" -> 0
                    "dim" -> Math.round(level * 255)
                    "strobe" -> 0
                    "auto" -> if (autoOn) p.device.autoValue else 0
                    else -> role.toIntOrNull() ?: 0
                }
                out[ch] = v.coerceIn(0, 255).toByte()
            }
        }
        // canaux généraux : intensité générale à fond (la couleur de chaque segment est déjà dosée), strobo à 0
        val d = p.device
        if (d.head.isNotEmpty() || d.tail.isNotEmpty()) {
            fun put(ch: Int, role: String) {
                if (ch !in 0..511) return
                out[ch] = (when (role) { "dim" -> 255; "auto" -> if (autoOn) d.autoValue else 0; in listOf("r", "g", "b", "w", "a", "strobe") -> 0
                    else -> role.toIntOrNull() ?: 0 }).coerceIn(0, 255).toByte()
            }
            d.head.forEachIndexed { i, r -> put(p.address - 1 + i, r) }
            val t0 = p.address - 1 + d.head.size + d.layout.size * d.count
            d.tail.forEachIndexed { i, r -> put(t0 + i, r) }
        }
    }

    private fun scale(v: Int, hasDim: Boolean, level: Float) = if (hasDim) (if (level > 0f) v else 0) else Math.round(v * level)

    // ---------- Paquets Art-Net ----------

    private val HEADER = byteArrayOf('A'.code.toByte(), 'r'.code.toByte(), 't'.code.toByte(), '-'.code.toByte(),
        'N'.code.toByte(), 'e'.code.toByte(), 't'.code.toByte(), 0)

    /** ArtDmx : les 512 canaux d'un univers. */
    fun artDmx(universe: Int, sequence: Int, data: ByteArray): ByteArray {
        val len = 512
        val p = ByteArray(18 + len)
        System.arraycopy(HEADER, 0, p, 0, 8)
        p[8] = 0x00; p[9] = 0x50                 // OpCode 0x5000 (octet faible d'abord)
        p[10] = 0; p[11] = 14                    // version du protocole 14
        p[12] = sequence.toByte()                // 1..255 (0 = pas de séquence)
        p[13] = 0                                // physical
        p[14] = (universe and 0xFF).toByte()     // SubUni
        p[15] = ((universe shr 8) and 0x7F).toByte() // Net
        p[16] = (len shr 8).toByte(); p[17] = (len and 0xFF).toByte()
        System.arraycopy(data, 0, p, 18, minOf(len, data.size))
        return p
    }

    /** ArtPoll : « qui est là ? ». Les boîtiers répondent par un ArtPollReply. */
    fun artPoll(): ByteArray = ByteArray(14).also {
        System.arraycopy(HEADER, 0, it, 0, 8)
        it[8] = 0x00; it[9] = 0x20; it[10] = 0; it[11] = 14; it[12] = 0; it[13] = 0
    }

    /** Ouvre une socket UDP, si possible attachée au Wi-Fi (le boîtier n'a pas Internet : Android pourrait sinon passer par la 4G). */
    fun openSocket(ctx: Context, bindPort: Int = 0): DatagramSocket {
        val sock = DatagramSocket(null)
        sock.reuseAddress = true
        sock.broadcast = true
        sock.bind(InetSocketAddress(bindPort))
        if (Build.VERSION.SDK_INT >= 23) try {
            val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            @Suppress("DEPRECATION")
            cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                ?.bindSocket(sock)
        } catch (e: Exception) {}
        return sock
    }

    /** Boîtier trouvé sur le réseau. */
    class Node(val ip: String, val name: String)

    /** Cherche les boîtiers Art-Net du réseau pendant ~2 s (thread d'arrière-plan). [at] : adresse à interroger aussi directement. */
    fun discover(ctx: Context, at: String? = null): List<Node> {
        val found = LinkedHashMap<String, Node>()
        var sock: DatagramSocket? = null
        try {
            sock = try { openSocket(ctx, PORT) } catch (e: Exception) { openSocket(ctx) }
            sock.soTimeout = 300
            val poll = artPoll()
            val bcast = InetAddress.getByName("255.255.255.255")
            val direct = try { at?.let { InetAddress.getByName(it) }?.takeIf { it != bcast } } catch (e: Exception) { null }
            val end = System.nanoTime() / 1_000_000 + 2200
            var nextPoll = 0L
            val buf = ByteArray(1024)
            while (System.nanoTime() / 1_000_000 < end) {
                val now = System.nanoTime() / 1_000_000
                if (now >= nextPoll) {
                    try { sock.send(DatagramPacket(poll, poll.size, bcast, PORT)) } catch (e: Exception) {}
                    if (direct != null) try { sock.send(DatagramPacket(poll, poll.size, direct, PORT)) } catch (e: Exception) {}
                    nextPoll = now + 700
                }
                val pk = DatagramPacket(buf, buf.size)
                try { sock.receive(pk) } catch (e: java.net.SocketTimeoutException) { continue }
                val d = pk.data
                if (pk.length < 44 || !(0 until 8).all { d[it] == HEADER[it] }) continue
                if (d[8] != 0x00.toByte() || d[9] != 0x21.toByte()) continue // ArtPollReply
                val ip = pk.address.hostAddress ?: continue
                val name = String(d, 26, 18, Charsets.US_ASCII).substringBefore('\u0000').trim()
                found[ip] = Node(ip, name.ifEmpty { "Boîtier Art-Net" })
            }
        } catch (e: Exception) {
        } finally { try { sock?.close() } catch (e: Exception) {} }
        return found.values.toList()
    }

    /**
     * L'envoi : un thread qui renvoie l'ambiance en cours au boîtier, souvent pour les effets
     * (≈ 30 fois par seconde), toutes les secondes sinon (certains boîtiers s'éteignent sans nouvelles).
     */
    object Output {
        private var thread: HandlerThread? = null
        private var handler: Handler? = null
        /** Une socket par thread d'envoi (un thread arrêté ferme la sienne sans toucher au suivant). */
        private val sockets = ThreadLocal<DatagramSocket?>()
        private var appCtx: Context? = null
        @Volatile private var scene: Look? = null
        private var sceneSig: String? = null
        private var start = 0L
        /** Début de l'ambiance en cours (elapsedRealtime). */
        val startedAt: Long get() = start
        private var seq = 0
        // copie des réglages (lus sur le thread principal)
        @Volatile private var target: String = "255.255.255.255"
        @Volatile private var universe = 0
        @Volatile private var rig: Rig = buildRig(emptyList(), 0)
        @Volatile private var master = 100
        /** Faux : tout est calculé pour la démo du lecteur, mais aucun paquet ne part. */
        @Volatile private var sending = false

        /** Ce qui vient d'être calculé pour les projecteurs : le même contenu que les paquets envoyés. */
        class Shown(val look: Look, val rig: Rig, val frames: Map<Int, ByteArray>)
        /** Reçoit chaque trame, sur le fil d'envoi (démo du lecteur). null : personne ne regarde. */
        @Volatile var watcher: ((Shown) -> Unit)? = null
        /** Recalcule tout de suite l'ambiance en cours (une ambiance fixe ne l'est qu'une fois par seconde). */
        @Synchronized fun refresh() { if (scene != null) { handler?.removeCallbacks(tick); handler?.post(tick) } }
        @Volatile var lastError: String? = null; private set
        @Volatile var bpm = 0; private set
        /** Instant d'un temps (elapsedRealtime). */
        @Volatile var beatOrigin = 0L; private set

        /** Tempo en cours (0 = aucun). [origin] : instant d'un temps (dernier appui du « tap »), sinon maintenant si le tempo change. */
        fun setTempo(value: Int, origin: Long = -1L) {
            if (value == bpm && origin < 0) return
            bpm = value.coerceIn(0, 300)
            beatOrigin = if (origin >= 0) origin else SystemClock.elapsedRealtime()
        }
        private var resolved: InetAddress? = null
        private var resolvedFor: String? = null

        /** Nom de l'ambiance en cours (null si rien n'a été envoyé). */
        val currentName: String? get() = scene?.name
        val currentId: String? get() = scene?.id
        val current: Look? get() = scene

        // fondu : l'ambiance d'avant s'efface pendant que la nouvelle arrive
        @Volatile private var prev: Look? = null
        private var prevStart = 0L
        private var fadeStart = 0L
        @Volatile private var fadeMs = 0
        /** Durée du fondu en cours : celle du réglage, ou celle du fondu au noir demandé. */
        @Volatile private var fadeLen = 0

        /** Dernière lumière choisie (ni « Auto », ni bouton Noir ou ⚡, qui passent par-dessus), et son début : « Auto » la continue. */
        private var under: Look? = null
        private var underStart = 0L

        @Synchronized fun play(ctx: Context, look: Look, instant: Boolean = false, since: Long? = null, again: Boolean = false) {
            readSettings(ctx)
            if (scene == null && since == null) under = null // l'envoi était arrêté : rien à continuer
            val auto = look.id == AUTO_ID
            val now = SystemClock.elapsedRealtime()
            // retour à un effet de la page après un bouton ou un noir : il reprend où il en était, il ne repart pas
            val held = (under as? LightsFx.FxLook)?.takeIf { look is LightsFx.FxLook && it.id == look.id && instant && (since == null || since == underStart) }
            val s = if (auto) AutoLook.over(under, 0.0) else held ?: if (look is LightsFx.FxLook) look.on(under, (now - underStart) / 1000.0) else look
            val from = if ((auto && under != null) || held != null) underStart else since
            val sig = s.signature()
            val old = scene
            val changed = sceneSig != sig || (again && s is LightsFx.FxLook && s.brief)
            // l'effet s'en va, et ce qui jouait dessous était déjà la bonne lumière : elle continue ; un éclat en cours finit
            if (changed && !auto && old is LightsFx.FxLook && old.base?.signature() == sig) {
                if (old.brief && !old.over((now - start) / 1000.0))
                    layers = layers + LightsZone.Layer(LightsFx.layerKey(old.id), old.inner, old.fx.zone, start, old.fx.mode == LightsFx.BURST, old.fx.ms)
                scene = old.base; start -= (old.offset * 1000).toLong(); sceneSig = sig; prev = null
                if (!instant) { under = scene; underStart = start }
                ensureThread(); handler?.removeCallbacks(tick); handler?.post(tick)
                return
            }
            // même ambiance : l'effet continue sans recommencer (pas d'à-coup en tournant les pages)
            // une autre (pas une simple retouche de la même) : fondu depuis l'ancienne, si réglé
            // fondu au noir : toujours dans sa durée à lui
            val out = FADE_OUTS[s.id]
            val len = out ?: if (instant || (s is LightsFx.FxLook && s.brief)) 0 else fadeMs
            if (changed && old != null && len > 0 && old.id != s.id) {
                // déjà en train de s'éteindre : on finit ce fondu au lieu de couper
                if (prev == null || !isDark(old.id) || !isDark(s.id)) { prev = old; prevStart = start; fadeStart = SystemClock.elapsedRealtime(); fadeLen = len }
            } else if ((instant && out == null) || (changed && old?.id != s.id)) prev = null // même si l'ambiance est déjà la bonne : un fondu en cours s'arrête net
            // copie : l'ambiance en cours de modification peut encore changer
            if (changed || s !is LightsFx.FxLook) scene = if (s is Scene) s.copy() else s
            if (changed) start = from ?: SystemClock.elapsedRealtime()
            sceneSig = sig
            if (!auto && !instant) { under = scene; underStart = start }
            ensureThread()
            handler?.removeCallbacks(tick)
            handler?.post(tick)
        }

        /** Lumières posées par-dessus, sur une partie des projecteurs (télécommande), de la première à la dernière. Remplacée d'un bloc. */
        @Volatile var layers: List<LightsZone.Layer> = emptyList(); private set
        /** Un noir demandé après elles les couvre ; une lumière posée pendant le noir se voit. */
        private fun covers(l: LightsZone.Layer, look: Look?, since: Long) = look == null || !isDark(look.id) || l.start >= since
        val layersShown: Boolean get() = layers.any { covers(it, scene, start) }

        /** Change les lumières posées par-dessus. Si rien ne jouait : sur fond éteint. */
        @Synchronized fun setLayers(ctx: Context, list: List<LightsZone.Layer>) {
            if (list.isEmpty() && layers.isEmpty()) return
            if (scene == null) { if (list.isEmpty()) { layers = list; return }; play(ctx, darkLook, instant = true) }
            layers = list
            handler?.removeCallbacks(tick); handler?.post(tick)
        }
        @Synchronized private fun dropOver(now: Long) { if (layers.any { it.over(now) }) layers = layers.filter { !it.over(now) } }

        private fun addLayers(out: Map<Int, ByteArray>, look: Look, since: Long, now: Long, rig: Rig) {
            for (l in layers) if (covers(l, look, since)) LightsZone.draw(out, l, maxOf(0L, now - l.start) / 1000.0, rig, master)
        }

        /** Repart du début (enchaînement relancé au moment où l'on commence à jouer). */
        @Synchronized fun restart() {
            if (scene == null) return
            start = SystemClock.elapsedRealtime(); prev = null
            if (scene === under) underStart = start
            handler?.removeCallbacks(tick); handler?.post(tick)
        }

        /** La même lumière, avec ses réglages d'aujourd'hui. */
        private fun again(ctx: Context, l: Look): Look {
            val n = Lights.look(ctx, l.id) ?: return l
            return if (l is LightsFx.FxLook && n is LightsFx.FxLook) LightsFx.FxLook(n.fx, n.inner, if (n.fx.after.isNotEmpty()) n.base else l.base?.let { again(ctx, it) }, l.offset) else n
        }

        /** Réglages ou ambiances modifiés : on renvoie l'ambiance en cours avec les nouvelles valeurs. */
        @Synchronized fun reconfigure(ctx: Context) {
            readSettings(ctx)
            val cur = scene ?: return
            if (!Lights.active(ctx)) { stop(); return }
            val was = under
            if (was != null) under = if (was === cur) null else again(ctx, was)
            scene = if (cur is AutoLook) AutoLook.over(under, 0.0) else again(ctx, cur)
            if (scene is LightsFx.FxLook) sceneSig = scene!!.signature() // le même effet : une page tournée ne le relance pas
            if (was === cur) under = scene
            layers = layers.mapNotNull { l ->
                val fx = l.key.substringBefore('@')
                (if (LightsFx.isFx(fx)) LightsFx.get(ctx, fx)?.let { LightsFx.inner(ctx, it) } else Lights.look(ctx, l.look.id))?.let { l.with(it) }
            }
            handler?.removeCallbacks(tick)
            handler?.post(tick)
        }

        /** Arrête l'envoi (les lumières gardent la dernière valeur reçue). */
        @Synchronized fun stop() {
            scene = null; sceneSig = null; prev = null; layers = emptyList()
            Sound.stop()
            handler?.removeCallbacksAndMessages(null)
            val t = thread; val h = handler
            thread = null; handler = null
            h?.post {
                // cette socket appartient au thread arrêté (un nouvel envoi en ouvrira une autre)
                val sk = sockets.get(); sockets.set(null)
                try { sk?.close() } catch (e: Exception) {}
                if (Build.VERSION.SDK_INT >= 18) t?.quitSafely() else t?.quit()
            }
        }

        private fun readSettings(ctx: Context) {
            appCtx = ctx.applicationContext; sending = Lights.enabled(ctx)
            target = Lights.ip(ctx); universe = Lights.universe(ctx); rig = Lights.rig(ctx); master = Lights.master(ctx); fadeMs = Lights.fadeMs(ctx)
        }

        private fun ensureThread() {
            if (thread != null) return
            thread = HandlerThread("artnet").also { it.start(); handler = Handler(it.looper) }
        }

        private val tick: Runnable = object : Runnable {
            override fun run() {
                val s = scene ?: return
                val h = handler ?: return
                dropOver(SystemClock.elapsedRealtime())
                val on = layers
                val l = (s as? LightsFx.FxLook)?.now((SystemClock.elapsedRealtime() - start) / 1000.0) ?: s // effet fini : rien à envoyer souvent
                if (s.listens || on.any { it.look.listens }) appCtx?.let { Sound.start(it) } else Sound.stop()
                send(s)
                h.postDelayed(this, if (l.flashes || prev?.flashes == true || on.any { it.look.flashes }) FLASH_TICK else if (l.animated || prev != null || on.any { it.animated }) 33L else 1000L)
            }
        }

        private fun send(s: Look) {
            try {
                val ctx = appCtx ?: return
                val rig = rig
                val now = SystemClock.elapsedRealtime()
                val t = (now - start) / 1000.0
                val b = bpm
                beats = if (b > 0) maxOf(0L, now - beatOrigin) / 60000.0 * b else -1.0
                val frames = s.frame(t, rig, master)
                addLayers(frames, s, start, now, rig)
                prev?.let { pl ->
                    val m = if (fadeLen <= 0) 1.0 else (now - fadeStart).toDouble() / fadeLen
                    if (m >= 1.0) prev = null
                    else {
                        noAuto = isDark(s.id)
                        val pf = try { pl.frame((now - prevStart) / 1000.0, rig, master).also { addLayers(it, pl, prevStart, now, rig) } } finally { noAuto = false }
                        rig.fade(pf, frames, m)
                    }
                }
                // la démo ne doit jamais gêner l'envoi
                try { watcher?.invoke(Shown(s, rig, frames)) } catch (e: Exception) {}
                if (!sending) { lastError = null; return }
                val sock = sockets.get() ?: openSocket(ctx).also { sockets.set(it) }
                if (resolvedFor != target) { resolved = InetAddress.getByName(target); resolvedFor = target }
                for ((u, data) in frames.toSortedMap()) {
                    seq = if (seq >= 255) 1 else seq + 1
                    val p = artDmx(u, seq, data)
                    sock.send(DatagramPacket(p, p.size, resolved, PORT))
                }
                lastError = null
            } catch (e: Exception) {
                lastError = e.message ?: e.javaClass.simpleName
                // réseau changé (Wi-Fi reconnecté…) : nouvelle socket au prochain envoi
                try { sockets.get()?.close() } catch (x: Exception) {}
                sockets.set(null); resolvedFor = null
            }
        }
    }
}
