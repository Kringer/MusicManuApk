package fr.musicpdfs.screen

import android.app.Activity
import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * La réception, tant qu'un écran de l'application est ouvert (accueil, configuration ou Show) : la tablette peut
 * ainsi vérifier la liaison et démarrer le Show à distance. Tout se passe sur le thread principal, sauf le réseau.
 */
object Receiver {
    private val main = Handler(Looper.getMainLooper())
    private var server: TvServer? = null
    private var locks: List<() -> Unit> = emptyList()
    private var owner: Activity? = null
    private var onShow: (Show, Long) -> Unit = { _, _ -> }
    private var onScreen: (Boolean) -> Unit = {}
    private var onTurn: () -> Unit = {}
    @Volatile private var where = "home"
    /** Faux : écran noir demandé par la tablette. */
    @Volatile var on = true
    var error: String? = null
        private set
    /** Dernière page reçue et son début (horloge elapsedRealtime). */
    var current: Pair<Show, Long>? = null
        private set

    fun image(id: String): ByteArray? = server?.image(id)

    /** [a] passe au premier plan. */
    fun enter(a: Activity, state: String, onShow: (Show, Long) -> Unit, onScreen: (Boolean) -> Unit, onTurn: () -> Unit = {}) {
        main.removeCallbacks(close)
        owner = a; where = state; this.onShow = onShow; this.onScreen = onScreen; this.onTurn = onTurn
        if (server == null) open(a.applicationContext)
    }

    /** [a] n'est plus visible ; on ferme un peu après, sauf si un autre écran de l'application a pris la suite. */
    fun leave(a: Activity) {
        if (owner !== a) return
        owner = null; onShow = { _, _ -> }; onScreen = {}; onTurn = {}; where = "home"
        main.postDelayed(close, 1500)
    }

    private val close = Runnable {
        server?.stop(); server = null; current = null
        release()
    }

    private fun release() {
        locks.forEach { try { it() } catch (e: Exception) {} }
        locks = emptyList()
    }

    private fun open(app: Context) {
        holdWifi(app)
        val s = TvServer(Build.MODEL ?: "Android", replySocket = { socketTowards(app, it) },
            state = { if (where == "show" && !on) "black" else where },
            onScreen = { v -> main.post { on = v; onScreen(v) } },
            onTurn = { Settings(app).turnNext().also { main.post { onTurn() } } }
        ) { show, elapsed ->
            val start = SystemClock.elapsedRealtime() - elapsed
            main.post { current = show to start; onShow(show, start) }
        }
        try { s.start(); server = s; error = null } catch (e: Exception) { s.stop(); error = e.message ?: "réseau indisponible"; release() }
    }

    // ---------- Réseau ----------

    /** Adresses sur le Wi-Fi ou le câble réseau (pas la 4G). */
    fun addresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback && Regex("(wlan|eth|ap|swlan|en|wl).*").matches(it.name) }
            .flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && it.isSiteLocalAddress }.mapNotNull { it.hostAddress }
    } catch (e: Exception) { emptyList() }

    /** Garde le Wi-Fi allumé, réactif, et connecté même s'il n'a pas Internet (celui du boîtier des lumières). */
    @Suppress("DEPRECATION")
    private fun holdWifi(app: Context) {
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val keepWifi = object : ConnectivityManager.NetworkCallback() {}
        val out = ArrayList<() -> Unit>()
        try {
            connectivity.requestNetwork(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), keepWifi)
            out.add { connectivity.unregisterNetworkCallback(keepWifi) }
        } catch (e: Exception) {}
        try {
            val wm = app.getSystemService(Context.WIFI_SERVICE) as WifiManager
            val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
            val l = wm.createWifiLock(mode, "musicmanu-tv").apply { setReferenceCounted(false); acquire() }
            out.add { l.release() }
            val m = wm.createMulticastLock("musicmanu-tv").apply { setReferenceCounted(false); acquire() } // recherche par la tablette
            out.add { m.release() }
        } catch (e: Exception) {}
        locks = out
    }

    /** Réponse à [to] par le réseau où il se trouve : sans Internet sur le Wi-Fi, Android passerait sinon par la 4G. */
    @Suppress("DEPRECATION")
    private fun socketTowards(app: Context, to: InetAddress): DatagramSocket {
        val s = DatagramSocket()
        val connectivity = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        if (Build.VERSION.SDK_INT >= 22) try {
            val n: Network? = connectivity.allNetworks.firstOrNull { n ->
                connectivity.getLinkProperties(n)?.routes?.any { !it.isDefaultRoute && it.matches(to) } == true
            }
            n?.bindSocket(s)
        } catch (e: Exception) {}
        return s
    }
}
