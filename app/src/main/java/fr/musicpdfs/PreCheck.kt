package fr.musicpdfs

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.BatteryManager
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.graphics.pdf.PdfRenderer
import java.io.File
import java.net.InetAddress

/**
 * Contrôle avant concert : ce qu'il faut regarder avant de monter sur scène, en vert ou en rouge.
 * Rien n'est modifié, sauf l'adresse de la télé si elle a changé ; aucune lumière ne s'allume toute seule.
 * Les fonctions [lights], [tv] et [files] attendent le réseau ou les fichiers : thread d'arrière-plan.
 */
object PreCheck {
    enum class State { OK, BAD, /** Pas utilisé : ne compte pas. */ UNUSED }

    /** De quoi réparer, sur un bouton. */
    class Fix(val label: String, val act: (Activity) -> Unit)
    class Result(val state: State, val text: String, val fix: Fix? = null)

    private fun ok(t: String) = Result(State.OK, t)
    private fun bad(t: String, fix: Fix? = null) = Result(State.BAD, t, fix)
    private fun go(label: String, target: Class<out Activity>) = Fix(label) { it.startActivity(Intent(it, target)) }

    const val MIN_BATTERY = 50
    const val MIN_PLUGGED = 20
    private const val MIN_PEDAL = 20

    /** La setlist du prochain concert, sinon la plus récente. */
    fun nextSetlist(): Setlist? {
        val t = Concerts.today()
        return Store.contactEvents.filter { it.date >= t && Store.setlist(it.setlistId) != null }
            .minWithOrNull(compareBy({ it.date }, { it.time }))?.let { Store.setlist(it.setlistId) } ?: Store.setlists.firstOrNull()
    }

    // ---------- Boîtier lumière ----------

    private val lightsPage get() = go("Ouvrir Éclairage", LightsActivity::class.java)
    private const val NO_WIFI = "Cette tablette n'est pas en Wi-Fi."
    private val wifiPage get() = Fix("Réglages Wi-Fi") { a ->
        try { a.startActivity(Intent(android.provider.Settings.ACTION_WIFI_SETTINGS)) } catch (e: Exception) { a.toast("Ouvrez les paramètres Wi-Fi d'Android.") }
    }

    /** Titres de [songs] qui ont une lumière choisie. */
    private fun lit(ctx: Context, songs: List<Song>, setlistId: String?) = songs.count { !Lights.configFor(ctx, it, setlistId).isEmpty() }

    fun lights(ctx: Context, songs: List<Song>, setlistId: String?): Result {
        if (!Lights.enabled(ctx)) {
            val n = lit(ctx, songs, setlistId)
            return if (n == 0) Result(State.UNUSED, "Non utilisé : l'envoi des lumières est désactivé.")
                else bad("L'envoi est désactivé, alors que ${pagesLabel(n)} de la setlist ${if (n > 1) "ont" else "a"} des lumières.", lightsPage)
        }
        val rig = Lights.rig(ctx)
        if (rig.patches.isEmpty()) return bad("Aucun appareil d'éclairage n'est réglé.", lightsPage)
        Lights.overlaps(rig).firstOrNull()?.let { (a, b) ->
            return bad("« ${a.device.name} » et « ${b.device.name} » utilisent les mêmes adresses DMX.", lightsPage)
        }
        val mine = Tv.localAddresses()
        if (mine.isEmpty()) return bad(NO_WIFI, wifiPage)
        val ip = Lights.ip(ctx)
        return box(ip, mine[0], Lights.discover(ctx, ip)) { answers(ctx, it) }
    }

    /** [ip] : adresse réglée ; [mine] : celle de la tablette ; [found] : boîtiers qui se sont annoncés ; [there] : quelqu'un à cette adresse ? */
    fun box(ip: String, mine: String, found: List<Lights.Node>, there: (String) -> Boolean): Result {
        val everyone = ip.endsWith(".255")
        val end = "\nSes projecteurs ne peuvent pas répondre : essayez-les."
        fun use(a: String) = Fix("Utiliser $a") { Lights.saveBox(it, a, Lights.universe(it)); (it as? CheckActivity)?.run() }
        if (everyone) {
            found.firstOrNull()?.let { return ok("« ${it.name} » répond (${it.ip}).$end") }
            val box = mine.substringBeforeLast('.') + ".1"
            return if (there(box)) bad("Aucun boîtier ne s'est annoncé, mais un appareil répond à l'adresse $box. Si c'est votre boîtier, utilisez cette adresse.", use(box))
                else bad("Aucun boîtier ne répond. Est-il allumé, et la tablette sur son Wi-Fi ?", wifiPage)
        }
        if (found.any { it.ip == ip } || there(ip)) return ok("Le boîtier répond ($ip).$end")
        found.firstOrNull()?.let { return bad("Rien à l'adresse réglée ($ip), mais « ${it.name} » répond à ${it.ip}.", use(it.ip)) }
        return bad("Pas de réponse de $ip. Le boîtier est-il allumé, et la tablette sur son Wi-Fi ?" +
            (if (mine.substringBeforeLast('.') != ip.substringBeforeLast('.')) "\nLa tablette est à l'adresse $mine : sans doute sur un autre Wi-Fi." else ""), wifiPage)
    }

    /** Quelqu'un à cette adresse ? (page web du boîtier, connexion refusée par lui, ou écho) */
    private fun answers(ctx: Context, ip: String): Boolean =
        try { Tv.open(ctx, ip, 80, 1500).close(); true } catch (e: Exception) { false } ||
            Tv.client(ctx).ping(ip).let { it.refused || it.name != null } ||
            try { InetAddress.getByName(ip).isReachable(1000) } catch (e: Exception) { false }

    // ---------- Télé ----------

    private val tvPage get() = go("Ouvrir Télé", TvActivity::class.java)

    /** [display] : nom du projecteur branché, s'il y en a un. */
    fun tv(ctx: Context, display: String?): Result {
        val plugged = display?.let { "Projecteur branché : $it." }
        if (!Tv.enabled(ctx)) return if (plugged != null) ok(plugged) else Result(State.UNUSED, "Non utilisé : l'envoi des paroles est désactivé.")
        if (Tv.localAddresses().isEmpty()) return bad(NO_WIFI, wifiPage)
        return screen(Tv.client(ctx), Tv.host(ctx)) { Tv.setHost(ctx, it) }.let { r -> if (plugged == null) r else Result(r.state, r.text + "\n" + plugged, r.fix) }
    }

    fun screen(client: TvClient, host: String, moved: (String) -> Unit): Result {
        var a = if (host.isEmpty()) null else client.ping(host)
        var note = ""
        if (a?.name == null) {
            if (a?.refused == true) return bad("L'appareil $host est là, mais MusicManu n'y est pas ouvert en mode télé.", tvPage)
            // l'adresse a pu changer : même recherche que pendant la lecture
            val l = try { client.discover(true) } catch (e: Exception) { emptyList() }
            val n = l.singleOrNull() ?: return bad(if (l.size > 1) "${l.size} écrans répondent : choisissez le bon." else
                "La télé ne répond pas. MusicManu y est-il ouvert en mode télé, sur le même Wi-Fi ?", tvPage)
            moved(n.host); note = "\nNouvelle adresse retenue : ${n.host}."
            a = client.ping(n.host)
            if (a.name == null) return bad("« ${n.name} » a été trouvé, puis n'a plus répondu : la liaison est mauvaise.", tvPage)
        }
        val times = client.measure(10); val got = times.filterNotNull()
        if (got.size < times.size || got.any { it >= 400 }) return bad("« ${a.name} » répond, mais le Wi-Fi perd ou retarde des messages : ${got.size} réponses sur ${times.size}" +
            (got.maxOrNull()?.let { ", $it ms au pire" } ?: "") + "." + note, tvPage)
        return ok("« ${a.name} » répond bien (${got.sorted()[got.size / 2]} ms)." + (if (a.state == "show") "" else " L'affichage démarrera avec la setlist.") + note)
    }

    // ---------- Pédale ----------

    /** [next], [prev] : appuis reçus pendant le contrôle. [held] : a-t-elle transmis un appui maintenu (null : le flash à la pédale ne sert pas). */
    fun pedal(names: List<Pair<String, Int?>>, next: Boolean, prev: Boolean, held: Boolean? = null): Result {
        val tried = when {
            next && prev -> "Page suivante et page précédente reçues."
            next -> "Page suivante reçue. Essayez aussi l'autre côté."
            prev -> "Page précédente reçue. Essayez aussi l'autre côté."
            else -> "Appuyez dessus pour l'essayer."
        } + when {
            held == null || !(next || prev) -> ""
            held -> "\nAppui maintenu reçu : le flash marchera."
            else -> "\nPour le flash : restez appuyé 1 seconde, puis relâchez. Si cette ligne ne change pas, votre pédale ne transmet pas l'appui maintenu ; elle tourne quand même les pages."
        }
        if (names.isEmpty()) return if (next || prev) ok(tried) else bad("Aucune pédale connectée. Allumez-la, puis appuyez dessus.", Fix("Réglages Bluetooth") { a ->
            try { a.startActivity(Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)) } catch (e: Exception) { a.toast("Ouvrez les paramètres Bluetooth d'Android.") }
        })
        val who = names.joinToString { (n, b) -> "« $n »" + (b?.let { " (pile $it %)" } ?: "") }
        val low = names.any { (it.second ?: 100) < MIN_PEDAL }
        return Result(if (low) State.BAD else State.OK, "$who : ${if (names.size > 1) "connectés" else "connecté"}." + (if (low) " Pile faible." else "") + "\n" + tried)
    }

    // ---------- Batterie ----------

    fun battery(ctx: Context, i: Intent?): Result {
        val level = i?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = i?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        if (level < 0 || scale <= 0) return Result(State.UNUSED, "Android ne donne pas la charge de cet appareil.")
        val saving = (ctx.getSystemService(Context.POWER_SERVICE) as PowerManager).isPowerSaveMode
        return battery(level * 100 / scale, (i?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0, saving)
    }

    fun battery(pct: Int, plugged: Boolean, saving: Boolean): Result = when {
        plugged && pct >= MIN_PLUGGED -> ok("$pct %, branchée.")
        plugged -> bad("$pct %, branchée : laissez-la charger.")
        pct < MIN_BATTERY -> bad("$pct % : branchez la tablette (au moins $MIN_BATTERY % conseillés).")
        saving -> bad("$pct %, mais l'économie d'énergie est active : elle peut ralentir le Wi-Fi et baisser l'écran. Désactivez-la.")
        else -> ok("$pct %.")
    }

    // ---------- Fichiers de la setlist ----------

    /** [ids] : les titres dans l'ordre ; [songs] : ceux qui existent encore. */
    fun files(ctx: Context, ids: List<String>, songs: List<Song>, setlistId: String, projected: Boolean): Result {
        val open = Fix("Ouvrir la setlist") { it.startActivity(Intent(it, SetlistActivity::class.java).putExtra(SetlistActivity.EXTRA_ID, setlistId)) }
        if (ids.isEmpty()) return bad("Cette setlist est vide.", open)
        val known = songs.associateBy { it.id }
        val problems = LinkedHashSet<String>()
        var pages = 0
        val count = HashMap<String, Int>()
        val looks = HashMap<String, Boolean>()
        ids.forEachIndexed { i, id ->
            val s = known[id]
            if (s == null) { problems.add("Titre ${i + 1} : document supprimé."); return@forEachIndexed }
            val n = count.getOrPut(id) { readable(s) }
            pages += n
            if (n == 0) problems.add("« ${s.title} » : " + (if (Store.file(s).exists()) "le fichier ne s'ouvre pas." else "le fichier a disparu."))
            if (Lights.enabled(ctx)) {
                val c = Lights.configFor(ctx, s, setlistId)
                if ((c.pages.values + listOfNotNull(c.song)).any { l -> l != Lights.KEEP && !looks.getOrPut(l) { Lights.look(ctx, l) != null } })
                    problems.add("« ${s.title} » : une de ses lumières a été supprimée.")
            }
            if (projected) {
                val c = Projection.configFor(ctx, s)
                if ((c.pageBg.values + listOfNotNull(c.bg)).any { it.startsWith("file:") && !File(Backgrounds.dir(ctx), it.removePrefix("file:")).exists() })
                    problems.add("« ${s.title} » : une image pour le public a été supprimée.")
            }
        }
        if (problems.isEmpty()) return ok("${pagesLabel(ids.size)}, $pages page${if (pages > 1) "s" else ""} : tout s'ouvre.")
        val more = problems.size - 6
        return bad(problems.take(6).joinToString("\n") + (if (more > 0) "\n… et $more autre${if (more > 1) "s" else ""}." else ""), open)
    }

    /** Nombre de pages, toutes ouvertes une à une ; 0 si le fichier est absent ou abîmé. */
    private fun readable(s: Song): Int {
        val f = Store.file(s)
        if (f.length() == 0L) return 0
        return try {
            if (!s.isPdf) (if (Docs.isValidImage(f)) 1 else 0)
            else ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                PdfRenderer(fd).use { r -> for (p in 0 until r.pageCount) r.openPage(p).close(); r.pageCount }
            }
        } catch (e: Throwable) { 0 }
    }
}
