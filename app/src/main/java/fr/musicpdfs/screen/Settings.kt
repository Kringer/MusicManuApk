package fr.musicpdfs.screen

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.OpenableColumns
import fr.musicpdfs.R
import java.io.File

/** Une photo, une vidéo ou un logo montré à l'écran. */
class Media(val key: String, val label: String, val file: File?, val res: Int = 0) {
    val isVideo get() = file?.name?.startsWith("v_") == true
}

/** Réglages de l'écran (module Configuration) et fichiers importés, gardés sur cet appareil (jamais dans les sauvegardes). */
class Settings(private val ctx: Context) {
    private val prefs = ctx.getSharedPreferences("screen", Context.MODE_PRIVATE)

    private fun choice(key: String, default: String, among: List<Pair<String, String>>) =
        prefs.getString(key, default).takeIf { v -> among.any { it.first == v } } ?: default

    fun put(key: String, v: String) = prefs.edit().putString(key, v).apply()
    fun put(key: String, v: Int) = prefs.edit().putInt(key, v).apply()
    fun put(key: String, v: Boolean) = prefs.edit().putBoolean(key, v).apply()

    /** Fond derrière les paroles. */
    val behind get() = choice(BEHIND, BLACK, SOURCES)
    /** Avant et après le show (la tablette n'est pas en lecture). */
    val idle get() = choice(IDLE, LOGO, SOURCES)
    /** Page de la tablette sans paroles. */
    val empty get() = choice(EMPTY, BLACK, EMPTIES)
    /** Visibilité du fond derrière les paroles, en % (100 = photo entière, 0 = noir). */
    val opacity get() = prefs.getInt(OPACITY, 40).coerceIn(0, 100)
    val photoSecs get() = prefs.getInt(PHOTO_SECS, 8).coerceIn(2, 600)
    val zoom get() = prefs.getBoolean(ZOOM, true)
    val sound get() = prefs.getBoolean(SOUND, false)
    val lyrics get() = prefs.getBoolean(LYRICS, true)

    /** Sens de l'écran. Automatique : seulement si l'appareil sent comment il est tenu (pas un boîtier). */
    val turns: List<Pair<String, String>> = TURNS + (if (ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_SENSOR_ACCELEROMETER)) listOf(AUTO to "Automatique (suit l'appareil)") else emptyList())
    val turn get() = choice(TURN, "0", turns)
    val turnLabel get() = turns.first { it.first == turn }.second
    /** Passe au sens suivant ; renvoie son nom. */
    fun turnNext(): String { put(TURN, turns[(turns.indexOfFirst { it.first == turn } + 1) % turns.size].first); return turnLabel }

    val dir: File get() = File(ctx.filesDir, "screen_media").apply { mkdirs() }

    /** Fichiers importés, dans l'ordre d'import ; [prefix] : p_ photos, v_ vidéos, l_ logos. */
    private fun files(prefix: String) = dir.listFiles().orEmpty().filter { it.name.startsWith(prefix) && !it.name.endsWith(TMP) }.sortedBy { it.name }
        .map { Media("file:" + it.name, it.name.split("_", limit = 3).getOrElse(2) { "" }.ifBlank { "Sans nom" }, it) }

    val photos get() = files("p_")
    val videos get() = files("v_")
    val logos get() = BUILTIN + files("l_")
    val logo: Media get() = prefs.getString(LOGO_KEY, null).let { k -> logos.firstOrNull { it.key == k } } ?: BUILTIN[0]

    /** Ce que montre [source], dans l'ordre. Vide : écran noir. */
    fun playlist(source: String): List<Media> = when (source) {
        LOGO -> listOf(logo)
        PHOTOS -> photos
        VIDEOS -> videos
        MIX -> { // une photo, une vidéo, une photo…
            val p = photos; val v = videos
            (0 until maxOf(p.size, v.size)).flatMap { listOfNotNull(p.getOrNull(it), v.getOrNull(it)) }
        }
        else -> emptyList()
    }

    /** Copie [uri] dans l'application (thread d'arrière-plan). Renvoie null si tout va bien, sinon pourquoi. */
    fun import(uri: Uri, logo: Boolean): String? {
        var name = "fichier"; var size = 0L
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { c ->
                if (c.moveToFirst()) { name = c.getString(0) ?: name; size = c.getLong(1) }
            }
        } catch (e: Exception) {}
        val type = try { ctx.contentResolver.getType(uri) } catch (e: Exception) { null } ?: ""
        val ext = name.substringAfterLast('.', "").lowercase()
        val video = type.startsWith("video/") || (!type.startsWith("image/") && ext in VIDEO_EXT)
        if (video && logo) return "« $name » est une vidéo : il faut une image."
        if (size > dir.usableSpace - 200_000_000L) return "Pas assez de place pour « $name »."
        val safe = name.replace(Regex("[/\\\\_\\p{Cntrl}]"), " ").trim().takeLast(60)
        val dest = File(dir, (if (logo) "l_" else if (video) "v_" else "p_") + "%013d%03d".format(System.currentTimeMillis(), counter++ % 1000) + "_" + safe)
        val tmp = File(dir, dest.name + TMP)
        return try {
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it, 256 * 1024) } }
            if (!video && !Pictures.isImage(tmp)) { tmp.delete(); return "« $name » n'est ni une photo ni une vidéo lisible." }
            if (!tmp.renameTo(dest)) throw java.io.IOException()
            if (logo) put(LOGO_KEY, "file:" + dest.name)
            null
        } catch (e: Exception) { tmp.delete(); "« $name » n'a pas pu être copié." }
    }

    /** Copies interrompues (application fermée pendant un import). */
    fun cleanUp() { dir.listFiles().orEmpty().filter { it.name.endsWith(TMP) }.forEach { it.delete() } }

    companion object {
        const val BEHIND = "behind"; const val IDLE = "idle"; const val EMPTY = "empty"; const val OPACITY = "opacity"
        const val PHOTO_SECS = "photo_secs"; const val ZOOM = "zoom"; const val SOUND = "sound"; const val LYRICS = "lyrics"
        const val LOGO_KEY = "logo"; const val TURN = "turn"; const val AUTO = "auto"
        /** En quarts de tour, voir TurnedFrame. */
        val TURNS = listOf("0" to "Paysage", "1" to "Portrait", "2" to "Paysage, à l'envers", "3" to "Portrait, à l'envers")
        const val BLACK = "black"; const val LOGO = "logo"; const val PHOTOS = "photos"; const val VIDEOS = "videos"; const val MIX = "mix"
        const val SAME = "behind"; const val AS_IDLE = "idle"
        val SOURCES = listOf(BLACK to "Écran noir", LOGO to "Logo", PHOTOS to "Photos qui défilent", VIDEOS to "Vidéos", MIX to "Photos et vidéos")
        val EMPTIES = listOf(BLACK to "Écran noir", SAME to "Le fond des paroles", AS_IDLE to "Comme avant et après le show")
        private const val TMP = ".tmp"
        private val VIDEO_EXT = setOf("mp4", "m4v", "mkv", "webm", "3gp", "mov")
        private var counter = 0
        val BUILTIN = listOf(
            Media("res:app", "MusicManu", null, R.drawable.logo_app),
            Media("res:poultries_red", "The Poultries (rouge)", null, R.drawable.logo_poultries_red),
            Media("res:poultries_hand", "The Poultries (main)", null, R.drawable.logo_poultries_hand),
            Media("res:poultries_rooster", "The Poultries (coq)", null, R.drawable.logo_poultries_rooster),
            Media("res:headless_cross", "Headless Cross", null, R.drawable.logo_headless_cross),
            Media("res:fireking", "Fire King", null, R.drawable.logo_fireking)
        )
    }
}
