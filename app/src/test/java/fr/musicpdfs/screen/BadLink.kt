package fr.musicpdfs.screen

import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.Collections
import java.util.Random
import kotlin.concurrent.thread

/**
 * Mauvais Wi-Fi entre la tablette et l'écran : lent, en retard, et [stall] % des paquets d'octets se perdent pour de bon
 * (la connexion reste ouverte mais plus rien ne passe, comme quand un appareil n'entend plus l'autre).
 */
class BadLink(private val to: Int, seed: Long, private val stall: Double, private val bytesPerSec: Int = 100_000, private val lateMs: Long = 40) {
    private val server = ServerSocket(0)
    private val rnd = Random(seed)
    private val all = Collections.synchronizedList(ArrayList<Socket>())
    val port get() = server.localPort

    init {
        thread(isDaemon = true) {
            while (!server.isClosed) try {
                val a = server.accept().apply { receiveBufferSize = 8192 }
                val b = Socket().apply { connect(InetSocketAddress("127.0.0.1", to), 1000) }
                all.add(a); all.add(b)
                val dead = booleanArrayOf(false)
                pump(a, b, dead); pump(b, a, dead)
            } catch (e: IOException) {}
        }
    }

    private fun pump(a: Socket, b: Socket, dead: BooleanArray) = thread(isDaemon = true) {
        val buf = ByteArray(4096)
        try {
            while (true) {
                if (dead[0]) { Thread.sleep(50); if (a.isClosed) break; continue }
                val n = a.getInputStream().read(buf)
                if (n < 0) break
                Thread.sleep(lateMs / 2 + n * 1000L / bytesPerSec)
                if (synchronized(rnd) { rnd.nextDouble() } < stall) { dead[0] = true; continue }
                b.getOutputStream().write(buf, 0, n)
            }
        } catch (e: IOException) {}
        if (!dead[0]) { try { a.close() } catch (e: IOException) {}; try { b.close() } catch (e: IOException) {} }
    }

    fun close() { server.close(); synchronized(all) { all.toList() }.forEach { try { it.close() } catch (e: IOException) {} } }
}
