package fr.musicpdfs

import android.app.Activity
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Réglages « Scène » du lecteur (préférences `settings`, incluses dans les sauvegardes),
 * état local non sauvegardé (préférences `local` : position de reprise, date de la dernière sauvegarde)
 * et lancement d'une setlist.
 */
object Stage {
    private fun settings(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun local(ctx: Context) = ctx.getSharedPreferences("local", Context.MODE_PRIVATE)

    // ---------- Réglages de la scène ----------

    /** Rogner les marges blanches des pages (texte plus gros). */
    fun crop(ctx: Context) = settings(ctx).getBoolean("reader_crop", false)
    fun setCrop(ctx: Context, on: Boolean) = settings(ctx).edit().putBoolean("reader_crop", on).apply()

    /** En paysage : deux pages côte à côte. */
    fun twoPages(ctx: Context) = settings(ctx).getBoolean("reader_two_pages", false)
    fun setTwoPages(ctx: Context, on: Boolean) = settings(ctx).edit().putBoolean("reader_two_pages", on).apply()

    /** « Suivant : … » en haut à droite du lecteur, sur toutes les pages. */
    fun showNext(ctx: Context) = settings(ctx).getBoolean("reader_next_title", true)
    fun setShowNext(ctx: Context, on: Boolean) = settings(ctx).edit().putBoolean("reader_next_title", on).apply()

    /** Pédale maintenue : flash tant que le pied reste posé ; sinon la page tourne dès l'appui. */
    fun pedalFlash(ctx: Context) = settings(ctx).getBoolean("reader_pedal_flash", true)
    fun setPedalFlash(ctx: Context, on: Boolean) = settings(ctx).edit().putBoolean("reader_pedal_flash", on).apply()

    /** Temps restant du set pendant la lecture (si les titres ont une durée). */
    fun showTime(ctx: Context) = settings(ctx).getBoolean("reader_set_time", true)
    fun setShowTime(ctx: Context, on: Boolean) = settings(ctx).edit().putBoolean("reader_set_time", on).apply()

    /** Mode concert : luminosité au maximum pendant la lecture. */
    fun maxBrightness(ctx: Context) = settings(ctx).getBoolean("reader_max_brightness", false)
    fun setMaxBrightness(ctx: Context, on: Boolean) = settings(ctx).edit().putBoolean("reader_max_brightness", on).apply()

    /** Mode concert : « Ne pas déranger » pendant la lecture. */
    fun dnd(ctx: Context) = settings(ctx).getBoolean("reader_dnd", false)
    fun setDnd(ctx: Context, on: Boolean) = settings(ctx).edit().putBoolean("reader_dnd", on).apply()

    /** Durée d'une page pendant la répétition à blanc (secondes). */
    fun rehearsalSeconds(ctx: Context) = settings(ctx).getInt("reader_rehearsal_s", 8)
    fun setRehearsalSeconds(ctx: Context, s: Int) = settings(ctx).edit().putInt("reader_rehearsal_s", s).apply()

    // ---------- Ne pas déranger ----------

    fun dndSupported() = Build.VERSION.SDK_INT >= 23

    fun dndAllowed(ctx: Context): Boolean = dndSupported() &&
        (ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager).isNotificationPolicyAccessGranted

    /** Ouvre l'écran d'Android où l'on autorise MusicManu à activer « Ne pas déranger ». */
    fun askDndAccess(a: Activity) {
        if (!dndSupported()) return
        try { a.startActivity(Intent(android.provider.Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        catch (e: Exception) { a.toast("Ouvrez Paramètres › Notifications › Ne pas déranger › Accès, et autorisez MusicManu.") }
    }

    /** Active « Ne pas déranger » ; renvoie le mode d'avant (à rétablir), ou null si rien n'a été changé. */
    fun dndOn(ctx: Context): Int? {
        if (!dndAllowed(ctx)) return null
        return try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val before = nm.currentInterruptionFilter
            if (before != NotificationManager.INTERRUPTION_FILTER_ALL) return null // déjà en silence : on n'y touche pas
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
            before
        } catch (e: Exception) { null }
    }

    fun dndRestore(ctx: Context, before: Int) {
        if (!dndAllowed(ctx)) return
        try {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            // Seulement si c'est toujours notre « Ne pas déranger » (pas changé à la main entre-temps)
            if (nm.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_PRIORITY) nm.setInterruptionFilter(before)
        } catch (e: Exception) {}
    }

    // ---------- Reprise de la lecture ----------

    class Resume(val songId: String, val page: Int, val time: Long, /** Rang dans la lecture : une page d'ambiance peut revenir plusieurs fois. */ val index: Int = -1)

    /** Position enregistrée pour une lecture (clé : setlist ou liste de titres). */
    fun resume(ctx: Context, key: String): Resume? {
        val p = local(ctx)
        val song = p.getString("resume_song_$key", null) ?: return null
        return Resume(song, p.getInt("resume_page_$key", 0), p.getLong("resume_time_$key", 0), p.getInt("resume_index_$key", -1))
    }

    fun saveResume(ctx: Context, key: String, songId: String, page: Int, index: Int = -1) {
        local(ctx).edit().putString("resume_song_$key", songId).putInt("resume_page_$key", page).putInt("resume_index_$key", index)
            .putLong("resume_time_$key", System.currentTimeMillis()).apply()
    }

    fun clearResume(ctx: Context, key: String) {
        local(ctx).edit().remove("resume_song_$key").remove("resume_page_$key").remove("resume_time_$key").remove("resume_index_$key").apply()
    }

    // ---------- Rappel de sauvegarde ----------

    fun markBackupDone(ctx: Context) = local(ctx).edit().putLong("last_backup", System.currentTimeMillis()).apply()

    /** Nombre de jours depuis la dernière sauvegarde, si un rappel est dû (plus de 30 jours, rappel non repoussé). */
    fun backupReminderDays(ctx: Context): Int? {
        val p = local(ctx)
        val now = System.currentTimeMillis()
        if (!p.contains("first_seen")) p.edit().putLong("first_seen", now).apply()
        if (p.getLong("backup_snooze", 0) > now) return null
        val since = p.getLong("last_backup", 0).takeIf { it > 0 } ?: p.getLong("first_seen", now)
        val days = ((now - since) / 86_400_000L).toInt()
        return if (days >= 30) days else null
    }

    fun hasBackup(ctx: Context) = local(ctx).getLong("last_backup", 0) > 0

    fun lastBackupLabel(ctx: Context): String {
        val t = local(ctx).getLong("last_backup", 0)
        if (t == 0L) return "Dernière sauvegarde complète : aucune sur cet appareil."
        val d = java.text.SimpleDateFormat("d MMMM yyyy", java.util.Locale.FRANCE).format(java.util.Date(t))
        return "Dernière sauvegarde complète : le $d."
    }

    fun snoozeBackup(ctx: Context, days: Int = 7) =
        local(ctx).edit().putLong("backup_snooze", System.currentTimeMillis() + days * 86_400_000L).apply()

    // ---------- Lancer une setlist ----------

    /** Lit toute la setlist, en commençant au titre [fromIndex] (les titres d'avant restent accessibles). */
    fun play(a: Activity, s: Setlist, fromIndex: Int = 0) {
        val valid = s.songIds.withIndex().filter { Store.song(it.value) != null }
        if (valid.isEmpty()) { a.toast("Cette setlist est vide."); return }
        val start = valid.indexOfFirst { it.index >= fromIndex }.coerceAtLeast(0)
        a.startActivity(Intent(a, ViewerActivity::class.java)
            .putExtra(ViewerActivity.EXTRA_IDS, valid.map { it.value }.toTypedArray())
            .putExtra(ViewerActivity.EXTRA_TITLE, s.name)
            .putExtra(ViewerActivity.EXTRA_SETLIST, s.id)
            .putExtra(ViewerActivity.EXTRA_START, start)
            .putExtra(ViewerActivity.EXTRA_KEY, "setlist_" + s.id)
            .putExtra(ViewerActivity.EXTRA_ASK_RESUME, fromIndex == 0))
    }
}
