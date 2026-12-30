package fr.musicpdfs.screen

import fr.musicpdfs.SeeThrough
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.Semaphore

/** Ce que la tablette demande de montrer. */
data class Show(
    /** Change à chaque page tournée : le défilement repart du début. */
    val key: String,
    val text: String,
    /** Durée du défilement en secondes (0 = texte fixe). */
    val secs: Int,
    /** Image de fond, et image montrée telle quelle à la place du texte (identifiants). */
    val bg: String?, val page: String?,
    /** Papier de la page à rendre transparent : SeeThrough.WHITE ou BLACK ; null : page telle quelle. */
    val paper: String? = null
)

/**
 * Reçoit les paroles de la tablette (MusicManu en mode normal) sur le réseau local, en HTTP sur le port [port] :
 *  - POST /show {key, text, secs, elapsed, bg, page, paper, next} → {missing: [images à envoyer]}
 *    (compressé en gzip ou non) ;
 *  - PUT /img/<id> : une image (gardée en mémoire), ou PUT /part/<id>/<début>/<total> → {have} : par morceaux ; POST /clear : lecture terminée ;
 *  - GET /beat/<key> → {same} : cette page est-elle toujours celle en cours ;
 *  - POST /screen {on} : démarrer l'affichage, ou écran noir ; POST /turn → {turn} : sens suivant ; GET /ping → {app, name, state}.
 * Évolution : champ inconnu ignoré, champ absent = valeur par défaut, commande inconnue = 404 ; on ajoute des champs sans
 * jamais changer le sens d'un champ existant (règle détaillée dans TvClient.kt).
 * Et répond à la recherche « MUSICMANU-TV? » (UDP 8766). Rien n'est enregistré sur l'appareil.
 */
class TvServer(
    private val name: String,
    private val port: Int = PORT,
    /** Socket de réponse à la recherche, attachée au réseau de celui qui demande. */
    private val replySocket: (InetAddress) -> DatagramSocket = { DatagramSocket() },
    /** "home", "show" ou "black". */
    private val state: () -> String = { "show" },
    /** Affichage démarré ou mis au noir depuis la tablette (sur un thread du réseau). */
    private val onScreen: (Boolean) -> Unit = {},
    /** Tourner l'image d'un cran ; renvoie le nom du nouveau sens (sur un thread du réseau). */
    private val onTurn: () -> String = { "" },
    /** Nouveau contenu ou image arrivée (sur un thread du réseau). [elapsedMs] : temps déjà passé sur cette page. */
    private val onShow: (Show, elapsedMs: Long) -> Unit
) {
    private var server: ServerSocket? = null
    private var udp: DatagramSocket? = null
    private val pool = Executors.newCachedThreadPool { r -> Thread(r, "tv-net").apply { isDaemon = true } }
    private val slots = Semaphore(8)
    private val clients = LinkedHashSet<Socket>()

    private val lock = Any()
    private var show: Show? = null
    private var start = 0L // System.nanoTime du début de la page
    private val images = LinkedHashMap<String, ByteArray>(16, 0.75f, true)

    val localPort: Int get() = server?.localPort ?: 0

    fun image(id: String): ByteArray? = synchronized(lock) { images[id] }

    @Throws(IOException::class)
    fun start() {
        val s = ServerSocket()
        s.reuseAddress = true
        s.bind(InetSocketAddress(port))
        server = s
        pool.execute {
            while (!s.isClosed) try {
                val c = s.accept()
                if (!slots.tryAcquire()) {
                    // trop de connexions : la plus ancienne est sans doute morte (coupée côté tablette sans que ça se sache ici)
                    synchronized(clients) { clients.firstOrNull() }?.let { try { it.close() } catch (e: IOException) {} }
                    if (!slots.tryAcquire(300, java.util.concurrent.TimeUnit.MILLISECONDS)) { c.close(); continue }
                }
                synchronized(clients) { clients.add(c) }
                try {
                    pool.execute { try { serve(c) } finally { release(c) } }
                } catch (e: RejectedExecutionException) { release(c) }
            } catch (e: IOException) { if (!s.isClosed) Thread.sleep(200) }
        }
        pool.execute { answerSearch() }
    }

    fun stop() {
        try { server?.close() } catch (e: IOException) {}
        udp?.close()
        synchronized(clients) { clients.toList() }.forEach { try { it.close() } catch (e: IOException) {} }
        pool.shutdownNow()
    }

    private fun release(c: Socket) {
        try { c.close() } catch (e: IOException) {}
        synchronized(clients) { clients.remove(c) }
        slots.release()
    }

    private fun answerSearch() {
        val s = try { DatagramSocket(null).apply { reuseAddress = true; broadcast = true; bind(InetSocketAddress(UDP_PORT)) } } catch (e: IOException) { return }
        udp = s
        if (server?.isClosed != false) { s.close(); return }
        val answer = JSONObject().put("app", APP).put("name", name).put("port", localPort).toString().toByteArray()
        val buf = ByteArray(256)
        while (!s.isClosed) try {
            val p = DatagramPacket(buf, buf.size)
            s.receive(p)
            if (String(p.data, 0, p.length, Charsets.UTF_8).startsWith("MUSICMANU-TV?"))
                replySocket(p.address).use { it.send(DatagramPacket(answer, answer.size, p.address, p.port)) }
        } catch (e: IOException) { if (!s.isClosed) try { Thread.sleep(200) } catch (x: InterruptedException) { return } }
    }

    // ---------- HTTP ----------

    private class Bad(val code: Int) : IOException()

    private fun serve(c: Socket) {
        try {
            c.soTimeout = 30_000
            c.tcpNoDelay = true
            val input = BufferedInputStream(c.getInputStream(), 16 * 1024)
            while (true) {
                val first = line(input) ?: return
                val req = first.split(' ')
                var length = 0L; var close = false; var expect = false; var zipped = false
                var n = 0
                while (true) {
                    val h = line(input) ?: return
                    if (h.isEmpty()) break
                    if (++n > 60) return
                    val k = h.substringBefore(':').trim().lowercase(); val v = h.substringAfter(':', "").trim()
                    when (k) {
                        "content-length" -> length = v.toLongOrNull() ?: -1
                        "transfer-encoding" -> length = -1 // non utilisé par l'app
                        "connection" -> close = v.equals("close", true)
                        "expect" -> expect = true
                        "content-encoding" -> zipped = v.equals("gzip", true)
                    }
                }
                val reply = try {
                    if (req.size < 3) throw Bad(400)
                    if (length < 0 || length > (if (req[0] == "PUT") MAX_IMAGE else MAX_TEXT)) { close = true; throw Bad(413) }
                    if (expect) c.getOutputStream().write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray())
                    val b = body(input, length.toInt())
                    200 to handle(req[0], req[1], if (zipped) unzip(b) else b)
                } catch (e: Bad) { e.code to "{}" }
                val b = reply.second.toByteArray()
                c.getOutputStream().apply {
                    write(("HTTP/1.1 ${reply.first} ${if (reply.first == 200) "OK" else "Error"}\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${b.size}\r\n" + (if (close) "Connection: close\r\n" else "") + "\r\n").toByteArray() + b)
                    flush()
                }
                if (close) return
            }
        } catch (e: IOException) {} // tablette partie ou page suivante arrivée : sans importance
    }

    private fun line(i: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = i.read()
            if (b < 0) return null
            if (b == '\n'.code) return sb.toString().trimEnd('\r')
            if (sb.length > 4096) return null
            sb.append(b.toChar())
        }
    }

    private fun body(i: InputStream, n: Int): ByteArray {
        val b = ByteArray(n); var p = 0
        while (p < n) { val r = i.read(b, p, n - p); if (r < 0) throw IOException("coupé"); p += r }
        return b
    }

    private fun unzip(b: ByteArray): ByteArray = try {
        val out = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
        java.util.zip.GZIPInputStream(b.inputStream()).use { z ->
            while (true) { val n = z.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > MAX_TEXT) throw Bad(413) }
        }
        out.toByteArray()
    } catch (e: Bad) { throw e } catch (e: IOException) { throw Bad(400) }

    private fun json(b: ByteArray) = try { JSONObject(String(b, Charsets.UTF_8)) } catch (e: org.json.JSONException) { throw Bad(400) }

    private fun handle(method: String, path: String, body: ByteArray): String = when {
        method == "GET" && path == "/ping" -> JSONObject().put("app", APP).put("name", name).put("version", 1).put("state", state()).toString()
        method == "GET" && path.startsWith("/beat/") -> JSONObject().put("same", synchronized(lock) { show?.key == path.drop(6) }).toString()
        method == "POST" && path == "/screen" -> { onScreen(json(body).optBoolean("on", true)); "{}" }
        method == "POST" && path == "/turn" -> JSONObject().put("turn", onTurn()).toString()
        method == "POST" && path == "/clear" -> { apply(Show("", "", 0, null, null), 0); "{}" }
        method == "POST" && path == "/show" -> {
            val o = json(body)
            val s = Show(o.optString("key"), o.optString("text").trim(), o.optInt("secs").coerceIn(0, 7200), id(o, "bg"), id(o, "page"),
                o.optString("paper").takeIf { it == SeeThrough.WHITE || it == SeeThrough.BLACK })
            apply(s, maxOf(0L, o.optLong("elapsed")))
            val next = o.optJSONArray("next") ?: JSONArray()
            val wanted = listOfNotNull(s.page, s.bg) + (0 until minOf(next.length(), 4)).map { next.optString(it) }.filter { ID.matches(it) }
            val missing = synchronized(lock) { wanted.distinct().filter { images[it] == null } }
            JSONObject().put("missing", JSONArray(missing)).toString()
        }
        method == "PUT" && path.startsWith("/img/") && ID.matches(path.drop(5)) -> { addImage(path.drop(5), body); "{}" }
        method == "PUT" && path.startsWith("/part/") -> {
            val p = path.split('/')
            val at = p.getOrNull(3)?.toIntOrNull() ?: -1; val total = p.getOrNull(4)?.toIntOrNull() ?: -1
            if (p.size != 5 || !ID.matches(p[2]) || at < 0 || total !in 1..MAX_IMAGE.toInt()) throw Bad(400)
            JSONObject().put("have", addPart(p[2], at, total, body)).toString()
        }
        else -> throw Bad(404)
    }

    private fun id(o: JSONObject, k: String): String? = o.optString(k).takeIf { ID.matches(it) }

    /** Le même message revient toutes les quelques secondes (au cas où l'app aurait redémarré) : rien à refaire. */
    private fun apply(s: Show, elapsed: Long) = synchronized(lock) {
        val old = show
        if (s == old) return@synchronized
        if (old == null || old.key != s.key) start = System.nanoTime() - elapsed * 1_000_000
        show = s
        notifyShow(s)
    }

    private fun notifyShow(s: Show) = onShow(s, (System.nanoTime() - start) / 1_000_000)

    /** Images en cours d'arrivée : les morceaux reçus d'affilée. */
    private val parts = object : LinkedHashMap<String, java.io.ByteArrayOutputStream>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, java.io.ByteArrayOutputStream>) = size > 6
    }

    /** Ajoute un morceau s'il fait suite aux précédents (un morceau déjà reçu est ignoré). Renvoie le nombre d'octets reçus d'affilée. */
    private fun addPart(id: String, at: Int, total: Int, data: ByteArray): Int = synchronized(lock) {
        if (images[id] != null) return@synchronized total
        val b = parts.getOrPut(id) { java.io.ByteArrayOutputStream() }
        if (at <= b.size() && at + data.size > b.size() && at + data.size <= total) b.write(data, b.size() - at, at + data.size - b.size())
        if (b.size() < total) return@synchronized b.size()
        parts.remove(id); addImage(id, b.toByteArray())
        total
    }

    private fun addImage(id: String, data: ByteArray) = synchronized(lock) {
        images[id] = data
        val s = show
        var total = images.values.sumOf { it.size }
        val it = images.entries.iterator() // les plus anciennes d'abord
        while (total > MAX_CACHE && it.hasNext()) {
            val e = it.next()
            if (e.key != id && e.key != s?.bg && e.key != s?.page) { total -= e.value.size; it.remove() }
        }
        if (s != null && (s.bg == id || s.page == id)) notifyShow(s)
    }

    companion object {
        const val PORT = 8765
        const val UDP_PORT = 8766
        const val APP = "musicmanu-tv"
        private const val MAX_TEXT = 256L * 1024
        private const val MAX_IMAGE = 6L * 1024 * 1024
        private const val MAX_CACHE = 16 * 1024 * 1024
        private val ID = Regex("[A-Za-z0-9]{1,64}")
    }
}
