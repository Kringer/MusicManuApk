package fr.musicpdfs

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.URL

/**
 * Envoi des paroles à l'écran du public (autre appareil Android, MusicManu en mode télé : screen/TvServer.kt), sur le Wi-Fi local.
 *
 * L'éclairage et la lecture passent avant tout : un seul thread à part, de priorité basse, des délais courts,
 * et seule la dernière page compte (les pages tournées entre-temps sont oubliées). Écran absent ou en panne :
 * on réessaie de loin en loin, sans rien bloquer.
 *
 * Échange (HTTP, port 8765) :
 *  - POST /show {key, text, secs, elapsed, bg, page, next} → {missing: [images à envoyer]}
 *    key change à chaque page tournée ; secs = durée du défilement (0 : fixe) ; elapsed = ms déjà écoulées ;
 *    bg = image de fond ; page = image montrée telle quelle à la place du texte ; next = images de la page suivante ;
 *    paper (v9.6) = "white" ou "black" : papier de « page » à rendre transparent sur bg, ou sur le fond réglé sur l'écran.
 *    Compressé (gzip) dès que c'est plus court.
 *  - PUT /img/<id> : envoyée une seule fois ; POST /clear : lecture terminée ;
 *  - GET /beat/<key> → {same} : toutes les 5 s, l'écran montre-t-il toujours cette page (sinon on la renvoie) ;
 *  - POST /screen {on} : démarrer l'affichage, ou écran noir ; POST /turn → {turn} : tourner l'image (v9.5) ; GET /ping → {app, name, state}.
 *  - Recherche : datagramme « MUSICMANU-TV? » sur le port UDP 8766, réponse {app, name, port}.
 * Évolution : les deux appareils ne sont pas toujours à la même version. Un champ inconnu est ignoré, un champ absent prend sa valeur
 * par défaut, une commande inconnue répond 404 sans gêner la suite ; on ajoute des champs, on ne change jamais le sens d'un
 * champ existant. « v » (version de l'échange, 1) ne sert qu'à signaler un jour une rupture. Le point d'accès n'en sait rien.
 * C'est l'écran qui met en page et fait défiler : la tablette n'envoie que le texte et la durée.
 */
class TvClient(
    /** Ouvre une connexion (par le Wi-Fi, même sans Internet). */
    private val connect: (URL) -> HttpURLConnection,
    private val udp: () -> DatagramSocket,
    private val getHost: () -> String,
    /** L'écran a changé d'adresse (retrouvé par la recherche). */
    private val onFound: (String) -> Unit = {}
) {
    /** Une image : préparée seulement si l'écran ne l'a pas déjà. */
    class Img(val id: String, val make: () -> ByteArray?)

    class Frame(val key: String, val text: String, val secs: Int = 0, /** Début de la page (System.nanoTime). */ val start: Long = System.nanoTime(),
                val bg: Img? = null, val page: Img? = null, /** Papier à rendre transparent (SeeThrough.WHITE ou BLACK) ; null : page telle quelle. */ val paper: String? = null,
                val next: List<Img> = emptyList())

    class Node(val host: String, val name: String)

    private val lock = Object()
    private var frame: Frame? = null
    private var dirty = false
    private var thread: Thread? = null
    @Volatile var connected = false
        private set
    /** Octets de contenu envoyés depuis l'ouverture de l'app (paroles et images). */
    @Volatile var sentBytes = 0L
        private set
    private var delivered: Frame? = null // reçue en entier par l'écran (thread tv)
    @Volatile var lastError: String? = null
        private set

    /** Montre [f] (null : écran noir, puis plus aucun envoi). Rend la main tout de suite. */
    fun show(f: Frame?) {
        synchronized(lock) {
            if (f == null && frame == null) return
            frame = f; dirty = true
            if (thread == null) thread = Thread({ loop() }, "tv").apply { isDaemon = true; priority = Thread.MIN_PRIORITY; start() }
            lock.notifyAll()
        }
    }

    private fun loop() {
        var next = 0L          // prochain renvoi (l'écran a pu redémarrer) ou prochain essai
        var failures = 0
        while (true) {
            var f: Frame? = null
            synchronized(lock) {
                while (!dirty) {
                    val wait = if (frame == null) 0L else maxOf(1L, next - now())
                    if (frame != null && now() >= next) break
                    lock.wait(wait)
                }
                f = frame; dirty = false
            }
            try {
                deliver(f)
                connected = true; lastError = null; failures = 0
                next = now() + BEAT_MS
            } catch (e: Exception) {
                delivered = null
                connected = false; lastError = e.message ?: e.javaClass.simpleName
                failures++
                next = now() + minOf(20_000L, 3_000L * failures)
                // l'adresse a pu changer : on cherche l'écran (pas à chaque essai)
                if (f != null && failures % 3 == 1) try {
                    val found = discover(false)
                    if (found.isNotEmpty() && found.none { it.host == getHost() }) { onFound(found[0].host); next = 0 }
                } catch (x: Exception) {}
            }
        }
    }

    private fun now() = System.nanoTime() / 1_000_000

    private fun outdated() = synchronized(lock) { dirty }

    private fun deliver(f: Frame?) {
        val host = getHost()
        if (host.isBlank()) throw IOException("écran non trouvé")
        if (f == null) { delivered = null; request(host, "POST", "/clear", ByteArray(0)); return }
        if (f === delivered && try { JSONObject(request(host, "GET", "/beat/" + f.key, null)).optBoolean("same") } catch (e: Refused) { false }) return
        delivered = null
        val o = JSONObject().put("v", VERSION).put("key", f.key).put("text", f.text).put("secs", f.secs)
            .put("elapsed", maxOf(0L, (System.nanoTime() - f.start) / 1_000_000))
        f.bg?.let { o.put("bg", it.id) }
        f.page?.let { o.put("page", it.id) }
        f.paper?.let { o.put("paper", it) }
        if (f.next.isNotEmpty()) o.put("next", JSONArray(f.next.map { it.id }))
        val missing = JSONObject(request(host, "POST", "/show", o.toString().toByteArray())).optJSONArray("missing") ?: JSONArray()
        val images = (listOfNotNull(f.page, f.bg) + f.next).associateBy { it.id }
        for (i in 0 until missing.length()) {
            if (outdated()) return // page tournée : la nouvelle passe devant
            val img = images[missing.getString(i)] ?: continue
            val data = try { img.make() } catch (e: Throwable) { null } ?: continue
            try { request(host, "PUT", "/img/" + img.id, data) } catch (e: Refused) {} // les paroles passent quand même
        }
        delivered = f
    }

    /** L'écran est là, mais ne veut pas de cette demande. */
    private class Refused(code: Int) : IOException("réponse $code")

    private fun gzip(b: ByteArray): ByteArray = java.io.ByteArrayOutputStream().also { o -> java.util.zip.GZIPOutputStream(o).use { it.write(b) } }.toByteArray()

    private fun request(host: String, method: String, path: String, content: ByteArray?): String {
        // les images sont déjà compressées ; un texte de quelques mots ne gagnerait rien
        val zipped = if (content != null && method == "POST" && content.size > 120) gzip(content).takeIf { it.size + 24 < content.size } else null
        val body = zipped ?: content
        val c = connect(URL("http://" + (if (':' in host) host else "$host:$PORT") + path))
        try {
            c.requestMethod = method
            c.connectTimeout = 1500; c.readTimeout = 4000
            c.useCaches = false
            if (body != null) {
                c.doOutput = true
                if (zipped != null) c.setRequestProperty("Content-Encoding", "gzip")
                c.setFixedLengthStreamingMode(body.size)
                c.outputStream.use { out ->
                    // par petits morceaux espacés : les lumières passent entre deux
                    var i = 0
                    while (i < body.size) {
                        val n = minOf(CHUNK, body.size - i)
                        out.write(body, i, n); i += n
                        if (i < body.size) { out.flush(); Thread.sleep(15) }
                    }
                }
            }
            sentBytes += body?.size ?: 0
            if (c.responseCode != 200) throw Refused(c.responseCode)
            return c.inputStream.use { it.readBytes() }.toString(Charsets.UTF_8)
        } catch (e: IOException) {
            c.disconnect(); throw e
        }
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
        const val PORT = 8765
        const val UDP_PORT = 8766
        const val APP = "musicmanu-tv"
        private const val BEAT_MS = 5000L
        private const val CHUNK = 8 * 1024
    }
}
