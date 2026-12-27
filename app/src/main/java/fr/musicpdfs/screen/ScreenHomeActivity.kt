package fr.musicpdfs.screen

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.TextView
import fr.musicpdfs.ScreenMode

/** Accueil du mode télé : Show, Configuration, et retour au mode normal. */
class ScreenHomeActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var status: TextView
    private val refresh = object : Runnable {
        override fun run() {
            val ips = Receiver.addresses()
            status.text = Receiver.error?.let { "⚠ $it : fermez puis rouvrez l'application" }
                ?: if (ips.isEmpty()) "⚠ Pas de Wi-Fi : connectez cet appareil au même Wi-Fi que la tablette"
                else "Adresse de cet écran : ${ips.joinToString(" ou ")}\nSur la tablette : module 📺 Télé › Chercher l'écran"
            main.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val s = Settings(this); s.cleanUp()
        val col = column()
        col.put(label("MusicManu, mode télé", 28f, bold = true))
        col.put(label("version ${packageManager.getPackageInfo(packageName, 0).versionName}", 13f, SUB))
        val show = card("▶  Show", "Plein écran : attend la tablette et affiche les paroles. Toucher l'écran (ou OK) pour le tourner", true) { openShow() }
        col.put(show)
        col.put(card("⚙  Configuration", "Fond derrière les paroles, photos, vidéos et logo avant et après le show", true) {
            startActivity(Intent(this, ConfigActivity::class.java))
        })
        col.put(card("↩  Quitter le mode télé", "Revenir à MusicManu (setlists, lumières…) sur cet appareil") { ScreenMode.switch(this, false) })
        show.requestFocus()
        status = label("", 14f, SUB)
        col.put(status)
    }

    override fun onStart() {
        super.onStart()
        // la tablette lance une setlist, ou touche « Démarrer » : le Show s'ouvre tout seul
        Receiver.enter(this, "home", { s, _ -> if (s.key.isNotEmpty() && Receiver.on) openShow() }, { on -> if (on) openShow() })
        refresh.run()
    }

    override fun onStop() { super.onStop(); Receiver.leave(this); main.removeCallbacks(refresh) }

    private fun openShow() = startActivity(Intent(this, ShowActivity::class.java))
}
