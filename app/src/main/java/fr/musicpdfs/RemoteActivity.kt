package fr.musicpdfs

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Télécommande des lumières en plein écran, à confier à quelqu'un pendant le concert : l'écran reste allumé, et 🔒 cache la sortie
 * jusqu'à un appui long. Fond transparent pour Android : ouverte depuis le lecteur, celui-ci continue d'envoyer les paroles au public.
 */
class RemoteActivity : Activity() {
    private lateinit var remote: RemoteView
    private lateinit var lock: ImageView
    private lateinit var close: View
    private var locked = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        locked = savedInstanceState?.getBoolean("locked") ?: false
        remote = RemoteView(this)
        lock = iconOnly(R.drawable.ic_unlock, "Verrouiller la télécommande", framed = true) {
            if (locked) toast("Appui long sur 🔒 pour déverrouiller.") else setLocked(true)
        }
        lock.setOnLongClickListener { setLocked(!locked); true }
        close = iconOnly(R.drawable.ic_close, "Fermer la télécommande", framed = true) { finish() }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(BG_COLOR); setPadding(dp(10), dp(8), dp(10), dp(10))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_bulb_line, 0xFFFFC46B.toInt())) }, LinearLayout.LayoutParams(dp(26), dp(26)))
                addView(titleText(19f).apply { text = "Télécommande" }, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
                addView(lock, LinearLayout.LayoutParams(dp(50), dp(44)))
                addView(close, LinearLayout.LayoutParams(dp(50), dp(44)).apply { leftMargin = dp(8) })
            }, LinearLayout.LayoutParams(-1, -2))
            addView(remote, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        setLocked(locked)
    }

    private fun setLocked(on: Boolean) {
        locked = on
        lock.setImageDrawable(icon(if (on) R.drawable.ic_lock else R.drawable.ic_unlock, if (on) 0xFFFFC107.toInt() else TEXT_COLOR))
        lock.contentDescription = if (on) "Appui long pour déverrouiller la télécommande" else "Verrouiller la télécommande"
        close.visibility = if (on) View.GONE else View.VISIBLE
    }

    override fun onSaveInstanceState(out: Bundle) { super.onSaveInstanceState(out); out.putBoolean("locked", locked) }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (locked) toast("Appui long sur 🔒 pour déverrouiller.") else @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onResume() { super.onResume(); remote.start() }
    override fun onPause() { super.onPause(); remote.stop() }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        @Suppress("DEPRECATION")
        if (hasFocus) window.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == RemoteView.MIC) Lights.Output.reconfigure(this)
    }
}
