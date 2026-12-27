package fr.musicpdfs.screen

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import fr.musicpdfs.TvClient
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** L'écran avec le vrai client de la tablette, par le réseau de l'ordinateur. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class TvServerTest {
    private val shows = LinkedBlockingQueue<Pair<Show, Long>>()
    private var server = newServer(0)
    private var host = "127.0.0.1:${server.localPort}"
    private val client = TvClient({ h, p, t -> Socket().apply { connect(java.net.InetSocketAddress(h, p), t) } }, { DatagramSocket().apply { broadcast = true } }, { host }, { host = it })

    private var on = true
    private fun newServer(port: Int) = TvServer("Essai", port, state = { if (on) "show" else "black" }, onScreen = { on = it }, onTurn = { "Portrait" }) { s, e -> shows.add(s to e) }.also { it.start() }
    private fun next() = shows.poll(8, TimeUnit.SECONDS) ?: throw AssertionError("rien reçu")
    private fun img(id: String, made: MutableList<String>) = TvClient.Img(id) { synchronized(made) { made.add(id) }; id.repeat(9000).toByteArray() }

    @After fun end() { client.show(null); server.stop() }

    @Test fun pagesTextAndImages() {
        val made = ArrayList<String>()
        client.show(TvClient.Frame("a", "Été\n« là »", 120, bg = img("fond", made), next = listOf(img("suite", made))))
        val (s, e) = next()
        assertEquals(Show("a", "Été\n« là »", 120, "fond", null), s); assertTrue(e < 2000)
        assertEquals("fond", next().first.bg) // l'image est arrivée
        val end = System.nanoTime() + 5_000_000_000
        while (server.image("suite") == null && System.nanoTime() < end) Thread.sleep(20)
        assertEquals(5 * 9000, server.image("suite")!!.size)
        client.show(TvClient.Frame("b", "", bg = img("suite", made)))
        assertEquals(Show("b", "", 0, "suite", null), next().first)
        client.show(TvClient.Frame("c", "Fin", bg = img("fond", made)))
        assertEquals("c", next().first.key)
        client.show(null)
        assertEquals(Show("", "", 0, null, null), next().first)
        client.show(TvClient.Frame("d", "", bg = img("fond", made), page = img("suite", made), paper = "black"))
        assertEquals(Show("d", "", 0, "fond", "suite", "black"), next().first)
        assertEquals(listOf("fond", "suite"), made) // chacune envoyée une seule fois
        Thread.sleep(300); assertNull(shows.poll())
    }

    /** Écran éteint : la tablette ne l'attend jamais ; rallumé, il reprend la page en cours là où elle en est. */
    @Test fun screenRestartsInTheMiddleOfAPage() {
        val port = server.localPort
        server.stop()
        val t = System.nanoTime()
        for (i in 1..50) client.show(TvClient.Frame("p$i", "page $i", 60, start = System.nanoTime() - 20_000_000_000))
        assertTrue(System.nanoTime() - t < 100_000_000)
        Thread.sleep(500)
        server = newServer(port)
        val (s, e) = next()
        assertEquals("p50", s.key); assertTrue("$e", e in 20_000..40_000)
    }

    /** Le moins d'octets possible par l'ESP32 : paroles compressées, et rien de plus tant que la page ne change pas. */
    @Test fun fewBytes() {
        val text = (1..8).joinToString("\n\n") { "Couplet $it\nQuelques paroles qui se ressemblent un peu\nEt le refrain qui revient encore une fois" }
        client.show(TvClient.Frame("x", text, 60)); assertEquals(text, next().first.text)
        val sent = client.sentBytes
        assertTrue("$sent sur ${text.length}", sent in 1..text.length / 2L)
        Thread.sleep(5500); assertEquals(sent, client.sentBytes); assertTrue(client.connected); assertNull(shows.poll())
    }

    @Test fun foundOnTheNetwork() {
        val a = client.ping(host)
        assertEquals("Essai", a.name); assertEquals("show", a.state); assertTrue(client.ping("127.0.0.1:1").refused)
        assertTrue(client.screen(false)); assertEquals("black", client.ping(host).state); assertTrue(client.screen(true)); assertTrue(on)
        assertEquals("Portrait", client.turn())
        val port = server.localPort
        val found = client.discover(true)
        assertTrue(found.map { it.host + it.name }.toString(), found.any { it.host.endsWith(":$port") && it.name == "Essai" })
    }

    /** Une tablette plus récente ou plus ancienne que l'écran : champs en plus, champs en moins, commandes inconnues. */
    @Test fun otherVersionsStillWork() {
        fun post(path: String, body: String): Int = (java.net.URL("http://$host$path").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).run {
            doOutput = true; outputStream.use { it.write(body.toByteArray()) }; responseCode
        }
        assertEquals(200, post("/show", """{"v":7,"key":"n","text":"Oui","couleur":"rouge","tempo":{"bpm":120},"next":[{"x":1}]}"""))
        assertEquals(Show("n", "Oui", 0, null, null), next().first)
        assertEquals(200, post("/show", """{"key":"m","paper":"rose"}""")); assertEquals(Show("m", "", 0, null, null), next().first)
        assertEquals(404, post("/confettis", "{}")); assertEquals("Essai", client.ping(host).name)
    }

    /** Morceaux d'image : dans l'ordre, en double, après un trou, et une image déjà là. */
    @Test fun imagePartsCanBeResentAndResumed() {
        fun part(at: Int, total: Int, s: String): String = (java.net.URL("http://$host/part/img/$at/$total").openConnection(java.net.Proxy.NO_PROXY) as HttpURLConnection).run {
            requestMethod = "PUT"; doOutput = true; outputStream.use { it.write(s.toByteArray()) }
            if (responseCode == 200) inputStream.use { String(it.readBytes()) } else "$responseCode"
        }
        assertEquals("""{"have":3}""", part(0, 8, "abc")); assertEquals("""{"have":3}""", part(0, 8, "abc"))
        assertEquals("""{"have":3}""", part(5, 8, "fgh")); assertNull(server.image("img"))
        assertEquals("""{"have":5}""", part(2, 8, "cde")); assertEquals("""{"have":5}""", part(5, 8, "fghi"))
        assertEquals("""{"have":8}""", part(5, 8, "fgh")); assertEquals("abcdefgh", String(server.image("img")!!))
        assertEquals("""{"have":8}""", part(0, 8, "xyz")); assertEquals("400", part(0, 99999999, "a")); assertEquals("400", part(-1, 5, "a"))
    }

    @Test fun badRequestsDoNoHarm() {
        fun raw(s: String): String = Socket("127.0.0.1", server.localPort).use { c ->
            c.soTimeout = 3000; c.getOutputStream().write(s.toByteArray()); c.shutdownOutput(); String(c.getInputStream().readBytes())
        }
        assertTrue(raw("POST /show HTTP/1.1\r\nContent-Length: 3\r\n\r\nabc").startsWith("HTTP/1.1 400"))
        assertTrue(raw("PUT /img/../x HTTP/1.1\r\nContent-Length: 0\r\n\r\n").startsWith("HTTP/1.1 404"))
        assertTrue(raw("PUT /img/x HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n").startsWith("HTTP/1.1 413"))
        raw("n'importe quoi\r\n\r\n"); raw("")
        assertTrue(raw("POST /show HTTP/1.1\r\nContent-Encoding: gzip\r\nContent-Length: 3\r\n\r\nabc").startsWith("HTTP/1.1 400"))
        assertEquals("Essai", client.ping(host).name); assertNull(shows.poll())
    }
}
