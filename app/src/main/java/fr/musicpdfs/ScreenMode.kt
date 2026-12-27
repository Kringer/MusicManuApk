package fr.musicpdfs

import android.app.Activity
import android.app.UiModeManager
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import fr.musicpdfs.screen.ScreenHomeActivity

/**
 * Mode de cet appareil : normal (la tablette, qui commande), ou « mode télé » (l'écran du public, qui reçoit les paroles).
 * En mode télé, l'app n'envoie rien : ni lumières, ni paroles.
 *
 * Gardé dans un fichier de réglages à part : les sauvegardes et transferts ne prennent que « settings », le mode ne passe
 * donc jamais d'un appareil à l'autre (voir aussi res/xml/backup_rules.xml pour la copie automatique d'Android).
 */
object ScreenMode {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("device", Context.MODE_PRIVATE)

    /** Jamais choisi : mode télé sur un Android TV, normal partout ailleurs. */
    fun on(ctx: Context): Boolean = prefs(ctx).let { if (it.contains("screen")) it.getBoolean("screen", false) else isTelevision(ctx) }

    private fun isTelevision(ctx: Context) = ctx.packageManager.hasSystemFeature("android.software.leanback") ||
        (ctx.getSystemService(Context.UI_MODE_SERVICE) as? UiModeManager)?.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION

    /** Change de mode et repart de l'accueil correspondant, sans rien laisser ouvert derrière. */
    fun switch(a: Activity, screen: Boolean) {
        if (screen) { // plus rien ne part de cet appareil
            Lights.Output.stop()
            Tv.client(a).show(null)
        }
        prefs(a).edit().putBoolean("screen", screen).commit()
        a.startActivity(Intent(a, if (screen) ScreenHomeActivity::class.java else HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
    }
}
