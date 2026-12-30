package fr.musicpdfs.screen

import fr.musicpdfs.TvClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.DatagramSocket
import java.net.InetSocketAddress
import java.net.Socket
import java.util.Collections
import java.util.Random
import java.util.concurrent.ConcurrentHashMap

/** Pages tournées sur un mauvais Wi-Fi (voir BadLink) : la dernière demandée finit toujours par s'afficher, et vite. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BadLinkTest {
    private val complete = ConcurrentHashMap<String, Long>()
    private val received = Collections.synchronizedList(ArrayList<String>())
    private lateinit var server: TvServer

    private fun client(port: Int) = TvClient({ h, p, t -> Socket().apply { connect(InetSocketAddress(h, p), t) } }, { DatagramSocket() }, { "127.0.0.1:$port" })
    private fun img(id: String, size: Int = 60_000) = TvClient.Img(id) { ByteArray(size).also { Random(id.hashCode().toLong()).nextBytes(it) } }

    private fun run(stall: Double, seed: Long, job: (TvClient) -> Unit) {
        server = TvServer("Essai", 0) { s, _ -> received.add(s.key); if (s.page == null || server.image(s.page!!) != null) complete.putIfAbsent(s.key, System.nanoTime()) }
        server.start()
        val link = BadLink(server.localPort, seed, stall); val c = client(link.port)
        try { job(c) } finally { c.show(null); link.close(); server.stop() }
    }

    /** Temps d'arrivée de chaque page, en ms. */
    private fun turn(c: TvClient, name: String, count: Int, pause: Long): List<Long> = (1..count).map { i ->
        val t = System.nanoTime(); val k = "$name$i"
        c.show(TvClient.Frame(k, "Page $i", page = img(k), next = (1..3).map { img("$name${i + it}") }))
        while (complete[k] == null && System.nanoTime() - t < 15e9) Thread.sleep(5)
        val ms = ((complete[k] ?: Long.MAX_VALUE) - t) / 1_000_000
        Thread.sleep(pause); ms
    }

    @Test fun goodLinkPagesAreAlreadyThere() = run(0.0, 1) { c ->
        val l = turn(c, "a", 6, 2500); println("Bonne liaison : $l")
        assertTrue("$l", l.drop(1).all { it < 400 })
        assertEquals(0, c.retries); assertTrue(c.lastPageMs in 0..1000)
    }

    @Test fun lossyLinkEveryPageArrives() = run(0.04, 5) { c ->
        val l = turn(c, "b", 10, 1200); println("Mauvaise liaison : $l, ${c.retries} renvois")
        assertTrue("$l", l.all { it < 12_000 } && l.sorted()[5] < 1500); assertTrue(c.retries > 0)
    }

    @Test fun lossyLinkTextArrivesFast() = run(0.08, 3) { c ->
        val l = (1..20).map { i ->
            val t = System.nanoTime(); c.show(TvClient.Frame("t$i", "Quelques paroles $i"))
            while (complete["t$i"] == null && System.nanoTime() - t < 15e9) Thread.sleep(5)
            val ms = ((complete["t$i"] ?: Long.MAX_VALUE) - t) / 1_000_000; Thread.sleep(300); ms
        }
        println("Texte, mauvaise liaison : $l"); assertTrue("$l", l.all { it < 4000 } && l.sorted()[10] < 300)
    }

    /** Une grosse image en route ne retient pas la page suivante. */
    @Test fun aTurnDoesNotWaitForAnImage() = run(0.0, 1) { c ->
        c.show(TvClient.Frame("lourde", "", page = img("lourde", 900_000))); Thread.sleep(800) // 9 s à cette vitesse
        val t = System.nanoTime(); c.show(TvClient.Frame("suite", "Texte"))
        while (complete["suite"] == null && System.nanoTime() - t < 10e9) Thread.sleep(5)
        val ms = (complete["suite"]!! - t) / 1_000_000; println("Derrière une grosse image : $ms ms")
        assertTrue("$ms", ms < 800); assertEquals("suite", received.last())
    }

    /** Pages tournées en rafale : on finit sur la bonne. */
    @Test fun fastTurnsEndOnTheLastPage() = run(0.04, 9) { c ->
        for (i in 1..15) { c.show(TvClient.Frame("r$i", "", page = img("r$i"))); Thread.sleep(120) }
        val t = System.nanoTime()
        while (complete["r15"] == null && System.nanoTime() - t < 15e9) Thread.sleep(5)
        assertTrue(complete["r15"] != null); Thread.sleep(500); assertEquals("r15", received.last())
    }
}
