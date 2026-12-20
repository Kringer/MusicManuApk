package fr.musicpdfs

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Drawable
import java.io.File

/**
 * Fonds d'écran personnalisables (Réglages).
 * Choix enregistré dans les préférences :
 *  - "default"     : un logo différent par écran (réglage d'origine)
 *  - "none"        : fond noir uni
 *  - "res:<nom>"   : un des logos fournis avec l'application
 *  - "file:<nom>"  : une image importée par l'utilisateur (dossier files/backgrounds)
 */
object Backgrounds {
    class Builtin(val key: String, val res: Int, val label: String)

    val builtins = listOf(
        Builtin("poultries_hand", R.drawable.logo_poultries_hand, "The Poultries (main)"),
        Builtin("poultries_red", R.drawable.logo_poultries_red, "The Poultries (rouge)"),
        Builtin("poultries_rooster", R.drawable.logo_poultries_rooster, "The Poultries (coq)"),
        Builtin("fireking", R.drawable.logo_fireking, "Fire King"),
        Builtin("headless_cross", R.drawable.logo_headless_cross, "Headless Cross"),
    )

    val SIZE_LABELS = listOf("Petit, en bas", "Grand, au centre", "Plein écran")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun choice(ctx: Context): String = prefs(ctx).getString("bg", "default") ?: "default"
    fun setChoice(ctx: Context, v: String) = prefs(ctx).edit().putString("bg", v).apply()

    fun size(ctx: Context): Int = prefs(ctx).getInt("bg_size", 0)
    fun setSize(ctx: Context, v: Int) = prefs(ctx).edit().putInt("bg_size", v).apply()

    /** Opacité de l'image, de 5 (à peine visible) à 160. */
    fun intensity(ctx: Context): Int = prefs(ctx).getInt("bg_alpha", 40)
    fun setIntensity(ctx: Context, v: Int) = prefs(ctx).edit().putInt("bg_alpha", v).apply()

    fun dir(ctx: Context) = File(ctx.filesDir, "backgrounds").apply { mkdirs() }
    fun customFiles(ctx: Context): List<File> = dir(ctx).listFiles()?.sortedBy { it.lastModified() } ?: emptyList()

    private val cache = HashMap<String, Bitmap?>()

    @Synchronized fun bitmapFor(ctx: Context, key: String): Bitmap? = cache.getOrPut(key) {
        try {
            when {
                key.startsWith("res:") -> builtins.firstOrNull { it.key == key.removePrefix("res:") }
                    ?.let { BitmapFactory.decodeResource(ctx.resources, it.res) }
                key.startsWith("file:") -> {
                    val dm = ctx.resources.displayMetrics
                    Docs.decodeImage(File(dir(ctx), key.removePrefix("file:")), dm.widthPixels, dm.heightPixels)
                }
                else -> null
            }
        } catch (e: Throwable) { null }
    }

    @Synchronized fun forget(key: String) { cache.remove(key) }
    @Synchronized fun clearCache() = cache.clear()

    fun drawable(ctx: Context, defaultLogoRes: Int): Drawable {
        val c = choice(ctx)
        val bmp = when (c) {
            "none" -> null
            "default" -> bitmapFor(ctx, "res:" + (builtins.firstOrNull { it.res == defaultLogoRes }?.key ?: ""))
            else -> bitmapFor(ctx, c)
        }
        return WatermarkDrawable(bmp, intensity(ctx), size(ctx))
    }
}
