package fr.musicpdfs

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.Socket

/**
 * Envoi des paroles à l'écran du public (autre appareil Android, MusicManu en mode télé : screen/TvServer.kt), sur le Wi-Fi local.
 *
 * L'éclairage et la lecture passent avant tout : deux threads à part, de priorité basse, et seule la dernière page compte
 * (les pages tournées entre-temps sont oubliées). Un Wi-Fi qui perd des paquets est le cas normal, pas l'exception :
 *  - la page part sur sa propre connexion, sans attendre une image en cours ;
 *  - pas de réponse dans le délai habituel (0,6 à 2 s) : on coupe et on recommence aussitôt, sur une connexion neuve ;
 *  - une image qui n'avance plus, ou dont on n'a plus besoin, est coupée ;
 *  - les pages suivantes sont envoyées d'avance, pour s'afficher dès qu'on les tourne.
 *
 * Échange (HTTP, port 8765) :
 *  - POST /show {key, text, secs, elapsed, bg, page, next} → {missing: [images à envoyer]}
 *    key change à chaque page tournée ; secs = durée du défilement (0 : fixe) ; elapsed = ms déjà écoulées ;
 *    bg = image de fond ; page = image montrée telle quelle à la place du texte ; next = images de la page suivante ;
 *    paper (v9.6) = "white" ou "black" : papier de « page » à rendre transparent sur bg, ou sur le fond réglé sur l'écran.
 *    Compressé (gzip) dès que c'est plus court.
 *  - PUT /img/<id> : envoyée une seule fois ; PUT /part/<id>/<début>/<total> → {have} (v9.7) : la même, par morceaux confirmés
 *    un à un (have : octets reçus d'affilée) ; POST /clear : lecture terminée ;
 *  - GET /beat/<key> → {same} : toutes les 5 s, l'écran montre-t-il toujours cette page (sinon on la renvoie) ;
 *  - POST /screen {on} : démarrer l'affichage, ou écran noir ; POST /turn → {turn} : tourner l'image (v9.5) ; GET /ping → {app, name, state}.
 *  - Recherche : datagramme « MUSICMANU-TV? » sur le port UDP 8766, réponse {app, name, port}.
 * Évolution : les deux appareils ne sont pas toujours à la même version. Un champ inconnu est ignoré, un champ absent prend sa valeur
 * par défaut, une commande inconnue répond 404 sans gêner la suite ; on ajoute des champs, on ne change jamais le sens d'un
 * champ existant. « v » (version de l'échange, 1) ne sert qu'à signaler un jour une rupture. Le point d'accès n'en sait rien.
 * C'est l'écran qui met en page et fait défiler : la tablette n'envoie que le texte et la durée.
 */
class TvClient(
    /** Ouvre une connexion (par le Wi-Fi, même sans Internet) ; délai en ms. */
    private val connect: (host: String, port: Int, timeout: Int) -> Socket,
    private val udp: () -> DatagramSocket,
    private val getHost: () -> String,
    /** L'écran a changé d'adresse (retrouvé par la recherche). */
    private val onFound: (String) -> Unit = {}
) {
    /** Une image : préparée seulement si l'écran ne l'a pas déjà. */
    class Img(val id: String, val make: () -> ByteArray?)

    class Frame(val key: String, val text: String, val secs: Int = 0, /** Début de la page (System.nanoTime). */ val start: Long = System.nanoTime(),
                val bg: Img? = null, val page: Img? = null, /** Papier à rendre transparent (SeeThrough.WHITE ou BLACK) ; null : page telle quelle. */ val paper: String? = null,
                val next: List<Img> = emptyList()) {
        /** Du plus pressé au moins pressé. */
        val images = (listOfNotNull(page, bg) + next).distinctBy { it.id }
    }

    class Node(val host: String, val name: String)

    /** Tout ce qui suit se lit et se change sous ce verrou. */
    private val lock = Object()
    private var frame: Frame? = null
    private var dirty = false
    private var started = false
    private var todo: List<Img> = emptyList()   // images que l'écran attend encore
    private var sending: Img? = null            // image en route
    private var imageLink: Link? = null
    private var movedAt = 0L                    // dernier morceau d'image parti

    @Volatile var connected = false
        private set
    /** Octets de contenu envoyés depuis l'ouverture de l'app (paroles et images). */
    @Volatile var sentBytes = 0L
        private set
    @Volatile var lastError: String? = null
        private set
    /** Temps mis par la dernière page pour arriver, images comprises (ms ; -1 : aucune encore). */
    @Volatile var lastPageMs = -1L
        private set
    /** Envois à refaire depuis l'ouverture de l'app : la liaison a eu un raté. */
    @Volatile var retries = 0
        private set

    /** Montre [f] (null : écran noir, puis plus aucun envoi). Rend la main tout de suite. */
    fun show(f: Frame?) {
        synchronized(lock) {
            if (f == null && frame == null) return
            frame = f; dirty = true
            // on ne garde que ce qui sert à la nouvelle page ; la liste exacte vient avec la réponse de l'écran
            todo = f?.images.orEmpty().filter { i -> todo.any { it.id == i.id } }
            if (!started) { started = true; thread("tv") { control() }; thread("tv-images") { images() } }
            lock.notifyAll()
        }
    }

    private fun thread(name: String, job: () -> Unit) = Thread({ job() }, name).apply { isDaemon = true; priority = 3; start() }

    private fun now() = System.nanoTime() / 1_000_000

    // ---------- Pages : une connexion à part, jamais retenue par une image ----------

    private fun control() {
        var link: Link? = null
        var known: Frame? = null // page que l'écran a confirmée
        var next = 0L            // prochaine vérification, ou prochain essai
        var failures = 0
        while (true) {
            var f: Frame? = null
            var stuck: Link? = null
            val go = synchronized(lock) {
                if (!dirty && (frame == null && failures == 0 || now() < next)) {
                    val wait = if (frame == null && failures == 0) 0L else maxOf(1L, next - now())
                    lock.wait(if (sending == null) wait else if (wait == 0L) 500L else minOf(500L, wait))
                }
                // image dont on ne veut plus, ou qui n'avance plus : on coupe, l'autre thread repart avec la bonne
                val s = sending
                if (s != null && (now() - movedAt > (if (wholeOnly == getHost()) STALL_MS + 500 else partPace.limit() + 500L) || (frame?.images.orEmpty().none { it.id == s.id }))) stuck = imageLink
                val ready = dirty || (frame != null || failures > 0) && now() >= next
                if (ready) { f = frame; dirty = false }
                ready
            }
            stuck?.close()
            if (!go) continue
            try {
                val host = getHost()
                if (host.isBlank()) throw IOException("écran non trouvé")
                if (link == null || link.host != host) { link?.close(); link = Link(host, pagePace) }
                val shown = f
                if (shown == null) { known = null; link.call("POST", "/clear", ByteArray(0)) }
                else if (shown !== known || !same(link, shown)) {
                    val o = JSONObject().put("v", VERSION).put("key", shown.key).put("text", shown.text).put("secs", shown.secs)
                        .put("elapsed", maxOf(0L, (System.nanoTime() - shown.start) / 1_000_000))
                    shown.bg?.let { o.put("bg", it.id) }
                    shown.page?.let { o.put("page", it.id) }
                    shown.paper?.let { o.put("paper", it) }
                    if (shown.next.isNotEmpty()) o.put("next", JSONArray(shown.next.map { it.id }))
                    val list = JSONObject(link.call("POST", "/show", o.toString().toByteArray())).optJSONArray("missing") ?: JSONArray()
                    val missing = (0 until list.length()).map { list.getString(it) }
                    known = shown
                    synchronized(lock) {
                        if (frame === shown) { todo = shown.images.filter { it.id in missing }; lock.notifyAll(); arrived(shown) }
                    }
                }
                connected = true; lastError = null; failures = 0
                next = now() + BEAT_MS
            } catch (e: Exception) {
                link?.close(); link = null
                known = null
                connected = false; lastError = e.message ?: e.javaClass.simpleName
                failures++; if (f != null) retries++
                // tout de suite la première fois (connexion usée), puis un peu moins souvent si l'écran est éteint
                next = now() + RETRY_MS[minOf(failures, RETRY_MS.size) - 1]
                if (f == null && failures >= 8) failures = 0 // lecture finie et écran parti : on n'insiste pas
                // l'adresse a pu changer : on cherche l'écran, à côté, sans retarder les essais
                if (f != null && failures % 6 == 4) thread("tv-search") {
                    try {
                        val found = discover(false)
                        if (found.isNotEmpty() && found.none { it.host == getHost() }) onFound(found[0].host)
                    } catch (x: Exception) {}
                }
            }
        }
    }

    private fun same(link: Link, f: Frame) = try { JSONObject(link.call("GET", "/beat/" + f.key, null)).optBoolean("same") } catch (e: Refused) { false }

    private var timed: Frame? = null

    /** Sous le verrou : la page [f] est complète à l'écran (paroles, et image de la page s'il y en a une). */
    private fun arrived(f: Frame) {
        if (timed === f || todo.any { it === f.page || it === f.bg }) return
        timed = f; lastPageMs = (System.nanoTime() - f.start) / 1_000_000
    }

    // ---------- Images : une à la fois, coupées net si la page change ----------

    /** Dernières images préparées : un renvoi ne refait pas le travail. */
    private val made = object : LinkedHashMap<String, ByteArray>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ByteArray>) = size > 6
    }

    private fun images() {
        var link: Link? = null
        var failures = 0
        while (true) {
            var img: Img? = null
            synchronized(lock) {
                while (todo.isEmpty()) {
                    if (link != null) { lock.wait(IDLE_MS); if (todo.isEmpty()) { link?.close(); link = null } } else lock.wait()
                }
                img = todo[0]
            }
            val i = img ?: continue
            val data = made[i.id] ?: (try { i.make() } catch (e: Throwable) { null })?.also { made[i.id] = it }
            if (data == null) { done(i); continue }
            try {
                val host = getHost()
                val l = link?.takeIf { it.host == host } ?: Link(host, partPace).also { link?.close(); link = it }
                val wanted = synchronized(lock) {
                    // préparée trop tard ? la page a pu changer entre-temps
                    (todo.any { it.id == i.id }).also { if (it) { sending = i; imageLink = l; movedAt = now(); lock.notifyAll() } }
                }
                if (!wanted) continue
                try { upload(l, i.id, data) } catch (e: Refused) {} // les paroles passent quand même
                failures = 0
                done(i)
            } catch (e: Exception) {
                link?.close(); link = null
                val wanted = synchronized(lock) { sending = null; imageLink = null; todo.any { it.id == i.id } }
                if (wanted) { failures++; retries++; Thread.sleep(minOf(1500L, 100L * (failures - 1))) }
            } finally { synchronized(lock) { sending = null; imageLink = null } }
        }
    }

    @Volatile private var wholeOnly: String? = null // écran d'avant la 9.7 : ne connaît pas les morceaux

    /** Par morceaux confirmés un à un : après une coupure, on reprend où l'on en était au lieu de tout renvoyer. */
    private fun upload(l: Link, id: String, data: ByteArray) {
        if (wholeOnly != l.host) try {
            var at = resume[id] ?: 0
            while (at < data.size) {
                val n = minOf(PART, data.size - at)
                val have = JSONObject(l.call("PUT", "/part/$id/$at/${data.size}", data.copyOfRange(at, at + n)) { movedAt = now() }).optInt("have", -1)
                if (have < 0 || have > data.size) throw IOException("réponse illisible")
                at = have; resume[id] = at; movedAt = now()
                if (at < data.size) Thread.sleep(15) // les lumières passent entre deux
            }
            resume.remove(id)
            return
        } catch (e: Refused) { wholeOnly = l.host }
        l.call("PUT", "/img/$id", data) { movedAt = now() }
    }

    /** Octets déjà confirmés des images commencées (thread des images). */
    private val resume = HashMap<String, Int>()

    private fun done(i: Img) = synchronized(lock) {
        todo = todo.filter { it.id != i.id }
        frame?.let { f -> if (f.images.any { it.id == i.id }) arrived(f) }
    }

    // ---------- HTTP, sur une connexion que l'on peut couper à tout moment ----------

    /** L'écran est là, mais ne veut pas de cette demande. */
    private class Refused(code: Int) : IOException("réponse $code")

    private fun gzip(b: ByteArray): ByteArray = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    /** Délai habituel d'une réponse : on n'attend pas beaucoup plus avant de recommencer. Une mesure par sorte d'envoi. */
    private class Pace(private val most: Int) {
        private var usual = most / 8.0
        private var misses = 0
        @Synchronized fun limit(): Int = ((usual * 4).toInt() shl minOf(misses / 2, 2)).coerceIn(LEAST_MS, most)
        @Synchronized fun ok(ms: Long) { misses = 0; usual += (ms - usual) / 3 }
        @Synchronized fun missed() { misses++ }
    }
    private val pagePace = Pace(2000)
    private val partPace = Pace(3000)

    private inner class Link(val host: String, private val pace: Pace? = null, private val connectMs: Int = 1200, private val replyMs: Int = 1500) {
        private var socket: Socket? = null
        private var input: java.io.InputStream? = null
        @Volatile private var closed = false

        fun close() { closed = true; try { socket?.close() } catch (e: Exception) {} }

        private fun open(): Socket = socket ?: connect(host.substringBefore(':'), host.substringAfter(':', "").toIntOrNull() ?: PORT, connectMs).also {
            socket = it
            it.tcpNoDelay = true
            it.sendBufferSize = 32 * 1024 // peu d'avance : on sait vite si ça n'avance plus
            input = java.io.BufferedInputStream(it.getInputStream(), 2048)
            if (closed) { it.close(); throw IOException("coupé") }
        }

        fun call(method: String, path: String, content: ByteArray?, moved: () -> Unit = {}): String {
            val t = now()
            return try { exchange(method, path, content, moved).also { pace?.ok(now() - t) } }
            catch (e: java.net.SocketTimeoutException) { pace?.missed(); throw e }
        }

        private fun exchange(method: String, path: String, content: ByteArray?, moved: () -> Unit): String {
            // les images sont déjà compressées ; un texte de quelques mots ne gagnerait rien
            val zipped = if (content != null && method == "POST" && content.size > 120) gzip(content).takeIf { it.size + 24 < content.size } else null
            val body = zipped ?: content ?: ByteArray(0)
            val s = open()
            val head = "$method $path HTTP/1.1\r\nHost: $host\r\n" + (if (zipped != null) "Content-Encoding: gzip\r\n" else "") + "Content-Length: ${body.size}\r\n\r\n"
            val out = s.getOutputStream()
            if (body.size <= CHUNK) out.write(head.toByteArray() + body) else {
                out.write(head.toByteArray())
                // par petits morceaux espacés : les lumières passent entre deux
                var i = 0
                while (i < body.size) {
                    val n = minOf(CHUNK, body.size - i)
                    out.write(body, i, n); i += n; moved()
                    if (i < body.size) Thread.sleep(15)
                }
            }
            sentBytes += body.size
            s.soTimeout = if (body.size <= PART) pace?.limit() ?: replyMs else STALL_MS.toInt()
            val code = line().split(' ').getOrNull(1)?.toIntOrNull() ?: throw IOException("réponse illisible")
            var length = 0; var last = false
            while (true) {
                val h = line(); if (h.isEmpty()) break
                val v = h.substringAfter(':', "").trim()
                when (h.substringBefore(':').lowercase()) { "content-length" -> length = v.toIntOrNull() ?: 0; "connection" -> last = v.equals("close", true) }
            }
            if (length !in 0..1_000_000) throw IOException("réponse illisible")
            val b = ByteArray(length); var p = 0
            while (p < length) { val r = input!!.read(b, p, length - p); if (r < 0) throw IOException("coupé"); p += r }
            if (last) { s.close(); socket = null }
            if (code != 200) throw Refused(code)
            return String(b, Charsets.UTF_8)
        }

        private fun line(): String {
            val sb = StringBuilder()
            while (true) {
                val c = input!!.read()
                if (c < 0) throw IOException("coupé")
                if (c == 10) return sb.toString().trimEnd('\r')
                if (sb.length > 4096) throw IOException("réponse illisible")
                sb.append(c.toChar())
            }
        }
    }

    /** Une demande isolée (thread d'arrière-plan). */
    private fun request(host: String, method: String, path: String, content: ByteArray?): String {
        val l = Link(host, null, 1500, 2500)
        try { return l.call(method, path, content) } finally { l.close() }
    }

    /** Ce que répond une adresse (thread d'arrière-plan). */
    class Answer(/** Nom de l'écran, null s'il ne répond pas. */ val name: String?, /** "show", "black" ou "home". */ val state: String,
                 val ms: Long, /** L'appareil est là, mais MusicManu n'y est pas ouvert en mode télé. */ val refused: Boolean)

    fun ping(host: String): Answer {
        val t = now()
        return try {
            val o = JSONObject(request(host, "GET", "/ping", null))
            Answer(if (o.optString("app") == APP) o.optString("name") else null, o.optString("state"), now() - t, false)
        } catch (e: java.net.ConnectException) {
            // Un refus vient de l'appareil lui-même, tout de suite ; un appareil absent fait attendre ou n'a pas de route
            val why = generateSequence<Throwable>(e) { it.cause }.take(5).joinToString { it.toString() }.lowercase()
            val ms = now() - t
            Answer(null, "", ms, "refused" in why || (ms < 1000 && "unreach" !in why && "route" !in why && "timed" !in why))
        } catch (e: Exception) { Answer(null, "", now() - t, false) }
    }

    /** Démarre l'affichage sur l'écran, ou le met au noir (thread d'arrière-plan). Faux s'il ne répond pas. */
    fun screen(on: Boolean): Boolean = try {
        request(getHost(), "POST", "/screen", JSONObject().put("on", on).toString().toByteArray()); true
    } catch (e: Exception) { false }

    /** Tourne l'image d'un cran (thread d'arrière-plan). Nom du nouveau sens, "" si l'écran a une version trop ancienne, null s'il ne répond pas. */
    fun turn(): String? = try {
        JSONObject(request(getHost(), "POST", "/turn", "{}".toByteArray())).optString("turn")
    } catch (e: Refused) { "" } catch (e: Exception) { null }

    /** Qualité de la liaison : [n] questions de suite. Temps de chaque réponse en ms, null si perdue (thread d'arrière-plan). */
    fun measure(n: Int = 20): List<Long?> {
        val host = getHost(); var l = Link(host, null, 1500, 1500)
        val out = (1..n).map {
            val t = now()
            try { l.call("GET", "/ping", null); now() - t } catch (e: Exception) { l.close(); l = Link(host, null, 1500, 1500); null }.also { Thread.sleep(50) }
        }
        l.close()
        return out
    }

    /** Cherche les écrans du réseau (thread d'arrière-plan). [full] : toutes les adresses du réseau, une par une. */
    fun discover(full: Boolean): List<Node> {
        val found = LinkedHashMap<String, Node>()
        val s = udp()
        try {
            s.soTimeout = 200
            val ask = "MUSICMANU-TV?".toByteArray()
            fun send(a: String) = try { s.send(DatagramPacket(ask, ask.size, InetAddress.getByName(a), UDP_PORT)) } catch (e: Exception) {}
            // la diffusion ne passe pas toujours d'un appareil à l'autre : on demande aussi une par une
            val targets = listOf("255.255.255.255") + subnets().flatMap { p -> (1..(if (full) 254 else 20)).map { "$p.$it" } }
            val end = now() + (if (full) 4000 else 1500)
            var sent = 0
            val buf = ByteArray(1024)
            while (now() < end) {
                repeat(16) { if (sent < targets.size) send(targets[sent++]) }
                val pk = DatagramPacket(buf, buf.size)
                s.soTimeout = if (sent < targets.size) 30 else 200
                try { s.receive(pk) } catch (e: java.net.SocketTimeoutException) { continue }
                val o = try { JSONObject(String(pk.data, 0, pk.length, Charsets.UTF_8)) } catch (e: Exception) { continue }
                if (o.optString("app") != APP) continue
                val ip = pk.address.hostAddress ?: continue
                val port = o.optInt("port", PORT)
                val host = if (port == PORT) ip else "$ip:$port"
                found[host] = Node(host, o.optString("name").ifBlank { "Écran" })
                if (!full) break
            }
        } finally { s.close() }
        return found.values.toList()
    }

    /** Débuts d'adresse des réseaux locaux de cet appareil (« 192.168.4 »). */
    private fun subnets(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress?.substringBeforeLast('.') }.distinct()
    } catch (e: Exception) { emptyList() }

    companion object {
        const val VERSION = 1
        /** Attente avant de réessayer, selon le nombre d'échecs de suite. */
        private val RETRY_MS = longArrayOf(0, 100, 300, 600, 1000, 1500, 2000, 3000)
        private const val LEAST_MS = 600
        private const val PART = 16 * 1024
        private const val STALL_MS = 2500L
        private const val IDLE_MS = 10_000L
        const val PORT = 8765
        const val UDP_PORT = 8766
        const val APP = "musicmanu-tv"
        private const val BEAT_MS = 5000L
        private const val CHUNK = 8 * 1024
    }
}
