package fr.musicpdfs

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.ParcelFileDescriptor
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.Socket

/** L'écran du public (un autre appareil, MusicManu en mode télé) : réglages, images envoyées, fenêtre de réglage. Désactivé par défaut : l'app n'envoie alors rien. */
object Tv {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = prefs(ctx).getBoolean("tv_on", false) && !ScreenMode.on(ctx)
    fun host(ctx: Context): String = prefs(ctx).getString("tv_host", "") ?: ""
    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean("tv_on", on).apply(); if (!on) client(ctx).show(null) }
    fun setHost(ctx: Context, h: String) = prefs(ctx).edit().putString("tv_host", h.trim()).apply()

    private var client: TvClient? = null

    @Synchronized fun client(ctx: Context): TvClient = client ?: ctx.applicationContext.let { app ->
        TvClient({ h, p, t -> open(app, h, p, t) }, { Lights.openSocket(app) }, { host(app) }, { setHost(app, it) }).also { client = it }
    }

    /** Par le Wi-Fi s'il est là : sans Internet, Android enverrait sinon la demande en 4G. */
    @Suppress("DEPRECATION")
    internal fun open(ctx: Context, host: String, port: Int, timeout: Int): Socket {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wifi = try {
            cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        } catch (e: Exception) { null }
        val s = wifi?.socketFactory?.createSocket() ?: Socket()
        try { s.connect(InetSocketAddress(host, port), timeout) } catch (e: Exception) { try { s.close() } catch (x: Exception) {}; throw e }
        return s
    }

    /** Adresses de cet appareil sur le Wi-Fi (ou un câble réseau) ; vide s'il n'y est pas. */
    fun localAddresses(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && Regex("(wlan|swlan|ap|eth).*").matches(it.name) }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
    } catch (e: Exception) { emptyList() }

    private var awake: WifiManager.WifiLock? = null

    /** Pendant la lecture : le Wi-Fi de la tablette ne s'endort pas entre deux pages (en veille, il rate ou retarde des réponses). */
    @Suppress("DEPRECATION")
    fun keepWifiAwake(ctx: Context, on: Boolean) {
        try {
            if (!on) { awake?.release(); awake = null } else if (awake == null) {
                val mode = if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF
                awake = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                    .createWifiLock(mode, "musicmanu-envoi").apply { setReferenceCounted(false); acquire() }
            }
        } catch (e: Exception) {}
    }

    // ---------- Images ----------

    private const val W = 1280
    private const val H = 720

    /** Lettres et chiffres seulement ; change si le fichier change. */
    private fun id(s: String): String = java.security.MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }.take(24)

    /** WebP : nettement plus léger que le JPEG, et lu par tous les Android. */
    @Suppress("DEPRECATION")
    private fun pack(b: Bitmap) = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.WEBP, 75, it) }.toByteArray()

    /** Image de fond, recadrée à la taille de l'écran. */
    fun background(ctx: Context, key: String): TvClient.Img? {
        if (key == Projection.BG_NONE) return null
        val f = if (key.startsWith("file:")) File(Backgrounds.dir(ctx), key.removePrefix("file:")) else null
        if (f != null && !f.exists()) return null
        val app = ctx.applicationContext
        return TvClient.Img(id("bg|$key|${f?.lastModified()}|${f?.length()}")) {
            Projection.bitmap(app, key)?.let { src ->
                val s = maxOf(W.toFloat() / src.width, H.toFloat() / src.height)
                draw { c -> c.drawBitmap(src, null, centered(src.width * s, src.height * s), Paint(Paint.FILTER_BITMAP_FLAG)) }
            }
        }
    }

    /** Une page du document de la tablette, telle quelle, sans bords ajoutés : l'écran sait où elle s'arrête. */
    fun page(song: Song, page: Int, dark: Boolean): TvClient.Img {
        val f = Store.file(song); val pdf = song.isPdf
        return TvClient.Img(id("page3|${song.id}|$page|${f.lastModified()}|${f.length()}|$dark")) {
            val bmp = if (!pdf) Docs.decodeImage(f, W, H) else ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                val r = PdfRenderer(fd)
                try {
                    val p = r.openPage(page)
                    try {
                        val s = minOf(W.toFloat() / p.width, H.toFloat() / p.height)
                        Bitmap.createBitmap(maxOf(1, (p.width * s).toInt()), maxOf(1, (p.height * s).toInt()), Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            p.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    } finally { p.close() }
                } finally { r.close() }
            }
            bmp?.let { b ->
                val s = minOf(1f, W.toFloat() / b.width, H.toFloat() / b.height)
                val out = Bitmap.createBitmap(maxOf(1, (b.width * s).toInt()), maxOf(1, (b.height * s).toInt()), Bitmap.Config.ARGB_8888)
                out.eraseColor(Color.WHITE)
                Canvas(out).drawBitmap(b, null, RectF(0f, 0f, out.width.toFloat(), out.height.toFloat()),
                    Paint(Paint.FILTER_BITMAP_FLAG).apply { if (dark && !(pdf && AmbiancePages.ownPaper(b))) colorFilter = darkFilter() })
                b.recycle()
                pack(out).also { out.recycle() }
            }
        }
    }

    private fun centered(w: Float, h: Float) = RectF((W - w) / 2, (H - h) / 2, (W + w) / 2, (H + h) / 2)

    private fun draw(paint: (Canvas) -> Unit): ByteArray {
        val out = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888)
        out.eraseColor(Color.BLACK)
        paint(Canvas(out))
        return pack(out).also { out.recycle() }
    }

    /** Module « Télé » : activer, chercher l'écran, l'essayer. */
    fun open(a: Activity) = a.startActivity(Intent(a, TvActivity::class.java))
}
