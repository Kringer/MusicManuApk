package fr.musicpdfs.screen

import android.app.Activity
import android.content.pm.ActivityInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import fr.musicpdfs.ProjectionView
import fr.musicpdfs.SeeThrough
import java.util.concurrent.Executors

/**
 * L'écran du public : montre en plein écran les paroles envoyées par la tablette (MusicManu en mode normal).
 * Avant, après et derrière : ce qui est choisi dans la Configuration. Marche sur un téléphone ou un boîtier Android TV.
 */
class ShowActivity : Activity() {
    private lateinit var view: ProjectionView
    private lateinit var settings: Settings
    private lateinit var media: MediaLayer
    private lateinit var status: TextView
    private lateinit var frame: TurnedFrame
    /** « Touchez encore pour tourner » : visible quelques secondes. */
    private lateinit var turnHint: TextView
    private val hideHint = Runnable { turnHint.visibility = View.GONE }
    private var opened = 0L
    private val main = Handler(Looper.getMainLooper())
    private val decoder = Executors.newSingleThreadExecutor()
    private var last: Pair<Show, Long>? = null
    private var gen = 0
    /** Dernières images décodées (thread decoder). */
    private val bitmaps = object : LinkedHashMap<String, Bitmap>(4, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Bitmap>) = size > 5
    }
    private val refresh = object : Runnable {
        override fun run() { updateStatus(); main.postDelayed(this, 2000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        if (Build.VERSION.SDK_INT >= 28) window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        settings = Settings(this)
        media = MediaLayer(this, settings)
        view = ProjectionView(this).apply { background = null } // les photos et vidéos passent dessous
        status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 16f; gravity = Gravity.CENTER
            setBackgroundColor(0xB0000000.toInt()); setPadding(dp(18), dp(10), dp(18), dp(10))
        }
        turnHint = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 20f; gravity = Gravity.CENTER; visibility = View.GONE
            setBackgroundColor(0xD0000000.toInt()); setPadding(dp(20), dp(14), dp(20), dp(14))
        }
        frame = TurnedFrame(this)
        frame.setBackgroundColor(Color.BLACK)
        frame.setOnClickListener { tapped() }
        frame.stage.apply {
            addView(media, FrameLayout.LayoutParams(-1, -1))
            addView(view, FrameLayout.LayoutParams(-1, -1))
            addView(status, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(28) })
            addView(turnHint, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
        }
        setContentView(frame)
        applyTurn()
    }

    override fun onStart() {
        super.onStart()
        opened = SystemClock.elapsedRealtime()
        Receiver.on = true // ouvert à la main ou par la tablette : on affiche
        Receiver.enter(this, "show", { show, start -> display(show, start) }, { screen() }, { applyTurn(); showHint() })
        applyTurn()
        val now = Receiver.current // page déjà envoyée (c'est elle qui a pu ouvrir le Show)
        if (now != null && now.first.key.isNotEmpty()) display(now.first, now.second) else { last = null; idle(); refresh.run() }
    }

    override fun onStop() {
        super.onStop()
        Receiver.leave(this)
        main.removeCallbacksAndMessages(null)
        turnHint.visibility = View.GONE
        gen++
        media.stop()
    }

    override fun onDestroy() { super.onDestroy(); media.release(); decoder.shutdownNow() }

    @Suppress("DEPRECATION")
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
    }

    // ---------- Sens de l'écran ----------

    /** Paysage demandé au système, puis tourné par l'application : même résultat sur un téléphone et sur un boîtier. */
    private fun applyTurn() {
        val t = settings.turn.toIntOrNull() // null : automatique
        requestedOrientation = if (t == null) ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR else ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        frame.turn = t
    }

    /** Doigt ou OK : la première fois dit seulement comment faire, pour ne pas tourner l'image par accident. */
    private fun tapped() {
        if (turnHint.visibility == View.VISIBLE) { settings.turnNext(); applyTurn() }
        showHint()
    }

    private fun showHint() {
        turnHint.text = "🔄 ${settings.turnLabel}\nTouchez encore (ou OK) pour tourner"
        turnHint.visibility = View.VISIBLE
        main.removeCallbacks(hideHint); main.postDelayed(hideHint, 5000)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_MENU -> { if (event.repeatCount == 0) tapped(); true }
        else -> super.onKeyDown(keyCode, event)
    }

    // ---------- Affichage ----------

    private fun display(s: Show, start: Long) {
        last = s to start
        if (!Receiver.on) { black(); return }
        val g = ++gen
        main.removeCallbacks(refresh)
        status.visibility = View.GONE
        if (s.key.isEmpty()) { idle(); return } // lecture terminée sur la tablette
        val text = if (settings.lyrics) s.text else ""
        if (s.page != null) { displayPage(s, s.page, g); return }
        val wanted = s.bg
        if (wanted == null) { under(text); view.setContent(null, text, secs = s.secs, start = start); return }
        decoder.execute {
            val bmp = decoded(wanted)
            main.post {
                if (g != gen || isFinishing) return@post
                // les paroles n'attendent pas l'image ; celle de la tablette remplace le fond réglé ici
                if (bmp != null) media.play(Settings.BLACK, 0) else under(text)
                view.setContent(bmp, text, secs = s.secs, start = start)
            }
        }
    }

    /** Image reçue (thread decoder) ; null si elle n'est pas encore arrivée. */
    private fun decoded(id: String): Bitmap? = bitmaps[id] ?: Receiver.image(id)?.let { Pictures.decode(it, 1920) }?.also { bitmaps[id] = it }

    /** Page du PDF, seule sur fond noir, ou sur l'image de la tablette ou le fond réglé ici, vus à travers le papier. */
    private fun displayPage(s: Show, id: String, g: Int) = decoder.execute {
        val bg = s.bg?.let { decoded(it) }
        val over = s.paper != null && (bg != null || settings.behind != Settings.BLACK)
        val dark = s.paper == SeeThrough.BLACK
        val bmp = if (!over) decoded(id) else bitmaps["$id/${s.paper}"] ?: decoded(id)?.let { full ->
            bitmaps.remove(id)
            SeeThrough.cut(full, dark).also { bitmaps["$id/${s.paper}"] = it }
        }
        main.post {
            // page pas encore arrivée : on garde ce qui est à l'écran un court instant
            if (g != gen || isFinishing || bmp == null) return@post
            if (over && bg == null) media.play(settings.behind, 100) else media.play(Settings.BLACK, 0)
            if (over) view.setPageOver(bmp, dark, bg, settings.opacity / 100f) else view.setContent(null, "", bmp)
        }
    }

    /** Ce qui passe sous les paroles, ou à la place quand la page n'en a pas. */
    private fun under(text: String) = when {
        !settings.lyrics -> media.play(settings.behind, 100)
        text.isNotEmpty() || settings.empty == Settings.SAME -> media.play(settings.behind, settings.opacity)
        settings.empty == Settings.AS_IDLE -> media.play(settings.idle, 100)
        else -> media.play(settings.behind, 0) // noir, mais le fond continue : il revient sans repartir du début
    }

    /** Demandé par la tablette : rien à l'écran, jusqu'à « Démarrer ». */
    private fun black() { gen++; main.removeCallbacks(refresh); status.visibility = View.GONE; view.setContent(null, ""); media.stop() }

    private fun screen() {
        if (!Receiver.on) black()
        else last?.let { display(it.first, it.second) } ?: idle()
    }

    private fun idle() { view.setContent(null, ""); media.play(settings.idle, 100) }

    /** Adresse à l'écran quelques secondes seulement : ensuite, le public ne voit que le logo ou les photos. */
    private fun updateStatus() {
        val ips = Receiver.addresses()
        val error = Receiver.error
        val problem = error != null || ips.isEmpty()
        status.text = when {
            error != null -> "⚠ $error : fermez puis rouvrez le Show"
            ips.isEmpty() -> "⚠ Pas de Wi-Fi : connectez cet appareil au même Wi-Fi que la tablette"
            else -> "✅ Prêt, en attente de la tablette  •  ${ips.joinToString(" ou ")}"
        }
        status.visibility = if (problem || SystemClock.elapsedRealtime() - opened < 30_000) View.VISIBLE else View.GONE
    }
}
