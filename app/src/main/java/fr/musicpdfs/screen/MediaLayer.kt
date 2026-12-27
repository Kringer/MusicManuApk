package fr.musicpdfs.screen

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Surface
import android.view.TextureView
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import java.util.concurrent.Executors

/** Photos, vidéos ou logo en boucle, sur tout l'écran ; se place sous les paroles, plus ou moins transparent. */
class MediaLayer(ctx: Context, private val settings: Settings) : FrameLayout(ctx) {
    private val main = Handler(Looper.getMainLooper())
    private val loader = Executors.newSingleThreadExecutor()
    private val texture = TextureView(ctx).apply { visibility = View.INVISIBLE }
    private var pictures = listOf(ImageView(ctx), ImageView(ctx)) // [0] : à l'écran ; [1] : la suivante
    private var player: MediaPlayer? = null
    private var list: List<Media> = emptyList()
    private var source: String? = null
    private var index = 0
    private var failures = 0
    private var gen = 0
    private var opacity = 100

    init {
        addView(texture, LayoutParams(-1, -1))
        pictures.forEach { it.alpha = 0f; addView(it, LayoutParams(-1, -1)) }
    }

    /** Montre [src] (voir Settings.SOURCES) avec cette visibilité ; déjà en cours : continue sans repartir du début. */
    fun play(src: String, opacity: Int) {
        this.opacity = opacity
        animate().alpha(opacity / 100f).setDuration(FADE).start()
        if (src == source) return
        source = src
        halt()
        list = settings.playlist(src); index = 0; failures = 0
        if (list.isEmpty()) hidePictures() else next()
    }

    /** Écran tourné : photos et vidéos se recadrent, en repartant du début. */
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val src = source ?: return
        if (oldw > 0 && (w > h) != (oldw > oldh)) post { if (source == src) { source = null; play(src, opacity) } }
    }

    /** Tout arrêter (écran quitté) : le prochain play() repart du début. */
    fun stop() { source = null; halt(); pictures.forEach { it.animate().cancel(); it.alpha = 0f; it.setImageDrawable(null) } }

    fun release() { stop(); loader.shutdownNow() }

    private fun halt() {
        gen++
        main.removeCallbacksAndMessages(null)
        stopVideo()
    }

    private fun stopVideo() {
        player?.let { try { it.release() } catch (e: Exception) {} }
        player = null
        texture.surfaceTextureListener = null
        texture.visibility = View.INVISIBLE
    }

    private fun hidePictures() = pictures.forEach { it.animate().alpha(0f).setDuration(FADE).start() }

    private fun next() {
        val m = list[index % list.size]; index++
        if (m.isVideo) video(m) else picture(m)
    }

    /** Fichier illisible : le suivant ; s'ils le sont tous, on arrête d'essayer (écran noir). */
    private fun failed() {
        if (++failures >= list.size) { stopVideo(); hidePictures() } else next()
    }

    private fun picture(m: Media) {
        val g = gen
        val size = maxOf(resources.displayMetrics.widthPixels, resources.displayMetrics.heightPixels)
        try {
            loader.execute {
                val b = Pictures.load(resources, m, size)
                main.post { if (g == gen) { if (b == null) failed() else showPicture(m, b) } }
            }
        } catch (e: java.util.concurrent.RejectedExecutionException) {}
    }

    private fun showPicture(m: Media, b: Bitmap) {
        failures = 0
        val g = gen
        val logo = m.key.startsWith("res:") || m.file?.name?.startsWith("l_") == true
        val (old, new) = pictures
        pictures = listOf(new, old)
        val pad = if (logo) minOf(width, height) / 8 else 0
        new.animate().cancel()
        new.setPadding(pad, pad, pad, pad)
        // photo en hauteur sur un écran en largeur, ou l'inverse : entière, plutôt que coupée
        new.scaleType = if (logo || (b.height > b.width) != (height > width)) ImageView.ScaleType.FIT_CENTER else ImageView.ScaleType.CENTER_CROP
        new.setImageBitmap(b)
        new.bringToFront()
        new.alpha = 0f; new.scaleX = 1f; new.scaleY = 1f
        val ms = settings.photoSecs * 1000L
        new.animate().alpha(1f).setDuration(FADE).withEndAction {
            if (g != gen) return@withEndAction
            stopVideo()
            if (settings.zoom && !logo) new.animate().scaleX(1.12f).scaleY(1.12f).setDuration(ms + FADE).setInterpolator(LinearInterpolator()).start()
        }.start()
        old.animate().alpha(0f).setDuration(FADE).withEndAction { old.setImageDrawable(null) }.start()
        if (list.size > 1) main.postDelayed({ if (g == gen) next() }, ms + FADE)
    }

    private fun video(m: Media) {
        stopVideo()
        val g = gen
        texture.visibility = View.VISIBLE
        val open = { st: SurfaceTexture ->
            val p = MediaPlayer(); player = p
            try {
                p.setDataSource(m.file!!.path)
                p.setSurface(Surface(st))
                val v = if (settings.sound) 1f else 0f
                p.setVolume(v, v)
                p.isLooping = list.size == 1
                p.setOnPreparedListener { if (g == gen && player === p) { fit(p.videoWidth, p.videoHeight); p.start(); failures = 0; hidePictures() } }
                p.setOnCompletionListener { if (g == gen && player === p) next() }
                p.setOnErrorListener { _, _, _ -> if (g == gen && player === p) { stopVideo(); failed() }; true }
                p.prepareAsync()
            } catch (e: Exception) { stopVideo(); failed() }
        }
        val ready = texture.surfaceTexture
        if (texture.isAvailable && ready != null) open(ready)
        else texture.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { if (g == gen && player == null) open(st) }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
    }

    /** La vidéo garde ses proportions : dans le même sens que l'écran elle le remplit, sinon elle est entière. */
    private fun fit(vw: Int, vh: Int) {
        if (vw <= 0 || vh <= 0 || width == 0 || height == 0) return
        val sx = width.toFloat() / vw; val sy = height.toFloat() / vh
        val s = if ((vh > vw) != (height > width)) minOf(sx, sy) else maxOf(sx, sy)
        texture.setTransform(Matrix().apply { setScale(vw * s / width, vh * s / height, width / 2f, height / 2f) })
    }

    private companion object { const val FADE = 700L }
}
