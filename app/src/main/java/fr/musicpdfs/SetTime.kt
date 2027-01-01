package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.NumberPicker

/**
 * Durée des titres, total d'une setlist et saisie.
 * Clé `time_song_<titre>` (secondes), dans les préférences `settings` : elle voyage avec la bibliothèque.
 * La version d'un titre propre à une setlist a la même durée que l'original.
 */
object SetTime {
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun key(s: Song) = "time_song_" + (s.origin ?: s.id)

    /** Durée en secondes ; 0 : pas de durée. */
    fun secs(ctx: Context, s: Song): Int = prefs(ctx).getString(key(s), null)?.toIntOrNull() ?: 0
    fun setSecs(ctx: Context, s: Song, secs: Int) =
        prefs(ctx).edit().apply { if (secs > 0) putString(key(s), secs.toString()) else remove(key(s)) }.apply()

    /** « 3:45 », ou « 1:02:10 » à partir d'une heure. */
    fun clock(secs: Int): String =
        if (secs >= 3600) "%d:%02d:%02d".format(secs / 3600, secs / 60 % 60, secs % 60) else "%d:%02d".format(secs / 60, secs % 60)

    /** Total d'une setlist, « 42:10 » ou « 42:10 + 3 titres » s'il en reste sans durée ; null si aucun titre n'a de durée. */
    fun total(ctx: Context, ids: List<String>): String? {
        val all = ids.mapNotNull { Store.song(it) }.filter { !AmbiancePages.isAmbiance(it) }.map { secs(ctx, it) }
        val sum = all.sum()
        return if (sum == 0) null else clock(sum) + missing(all.count { it == 0 })
    }
    fun missing(n: Int) = if (n == 0) "" else " + " + pagesLabel(n)

    /** Tous les titres de la setlist avec leur durée : un appui la change. [at] : ligne à montrer. */
    fun editAll(a: Activity, sl: Setlist, at: Int = 0, changed: () -> Unit) {
        val songs = sl.songIds.mapNotNull { Store.song(it) }.filter { !AmbiancePages.isAmbiance(it) }.distinctBy { it.id }
        if (songs.isEmpty()) { a.toast("Ajoutez d'abord des titres."); return }
        fun edit(i: Int) {
            ask(a, songs[i], if (i < songs.size - 1) ({ edit(i + 1) }) else null, { editAll(a, sl, i, changed) }, changed)
        }
        AlertDialog.Builder(a).setTitle("⏱  Durées" + (total(a, sl.songIds)?.let { " : $it" } ?: " des titres"))
            .setItems(songs.map { s -> secs(a, s).let { if (it > 0) clock(it) else "–:––" } + "   " + s.title }.toTypedArray()) { _, i -> edit(i) }
            .setPositiveButton("Terminé", null)
            .show().listView.setSelection(at)
    }

    /** Durée de [songs], l'un après l'autre (bibliothèque). [changed] : à chaque enregistrement. */
    fun askAll(a: Activity, songs: List<Song>, changed: () -> Unit) {
        val l = songs.filter { !AmbiancePages.isAmbiance(it) }
        if (l.isEmpty()) { a.toast("Une page d'ambiance n'a pas de durée."); return }
        fun edit(i: Int) { ask(a, l[i], if (i < l.size - 1) ({ edit(i + 1) }) else null, {}, changed) }
        edit(0)
    }

    /** Ligne au-dessus d'une setlist : « Durée du set : 42:10 (3 titres sans durée) ». */
    fun totalLabel(ctx: Context, ids: List<String>): String {
        val t = total(ctx, ids)?.split(" + ") ?: return "Durée du set : à indiquer"
        return "Durée du set : " + t[0] + if (t.size > 1) " (${t[1]} sans durée)" else ""
    }

    /** Durée d'un titre. [next] : « Suivant » enregistre et passe au titre d'après. [back] : où revenir une fois la fenêtre fermée. */
    fun ask(a: Activity, s: Song, next: (() -> Unit)? = null, back: () -> Unit = {}, changed: () -> Unit) {
        val cur = secs(a, s)
        fun wheel(v: Int, name: String) = NumberPicker(a).apply {
            minValue = 0; maxValue = 59; value = v; contentDescription = name
            setFormatter { "%02d".format(it) }
        }
        val min = wheel((cur / 60).coerceAtMost(59), "Minutes"); val sec = wheel(cur % 60, "Secondes")
        fun save() {
            min.clearFocus(); sec.clearFocus() // un chiffre tapé au clavier n'est pris en compte qu'à ce moment
            setSecs(a, s, min.value * 60 + sec.value); changed()
        }
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            addView(LinearLayout(a).apply {
                gravity = Gravity.CENTER
                addView(min); addView(a.subText().apply { text = "min"; setPadding(a.dp(6), 0, a.dp(18), 0) })
                addView(sec); addView(a.subText().apply { text = "s"; setPadding(a.dp(6), 0, 0, 0) })
            })
            addView(a.smallHint("00 min 00 s : pas de durée."))
        }
        AlertDialog.Builder(a).setTitle("⏱  " + s.title).setView(box)
            .setPositiveButton("Enregistrer") { _, _ -> save(); back() }
            .setNegativeButton("Annuler") { _, _ -> back() }
            .apply { if (next != null) setNeutralButton("Suivant ›") { _, _ -> save(); next() } }
            .show()
    }
}

/**
 * Chrono d'une setlist (calcul pur ; les instants sont en ms). [secs] : durée de chaque titre, 0 si inconnue, -1 pour une
 * page d'ambiance. Chaque titre garde le temps déjà joué : revenir en arrière par erreur ne fausse pas le compte.
 */
class SetClock(private val secs: List<Int>) {
    private val played = LongArray(secs.size)
    private var song = 0
    private var since = -1L
    /** Déjà lancé une fois (même s'il est en pause). */
    var started = false; private set
    val running get() = since >= 0
    /** Au moins un titre a une durée. */
    val useful get() = secs.any { it > 0 }

    private fun bank(now: Long) { if (running) { played[song] += now - since; since = now } }
    fun start(now: Long) { if (!running) since = now; started = true }
    fun pause(now: Long) { bank(now); since = -1 }
    fun reset() { played.fill(0); since = -1; started = false }
    fun move(to: Int, now: Long) { if (to != song && to in secs.indices) { bank(now); song = to } }

    /** Temps restant du titre en cours, négatif s'il est dépassé ; null s'il n'a pas de durée. */
    fun titleLeft(now: Long): Long? = secs.getOrNull(song)?.takeIf { it > 0 }
        ?.let { it * 1000L - played[song] - if (running) now - since else 0 }
    /** Temps restant du set : la fin du titre en cours et tous les suivants. */
    fun setLeft(now: Long): Long = maxOf(0L, titleLeft(now) ?: 0L) + secs.drop(song + 1).sumOf { maxOf(0, it) * 1000L }
    /** Titres sans durée à partir de celui en cours : le temps affiché ne les compte pas. */
    fun missing() = secs.drop(song).count { it == 0 }
}

/** Temps restant affiché dans le lecteur : le set en gros, le titre en cours dessous. */
class SetTimeView(ctx: Context) : LinearLayout(ctx) {
    private val big = ctx.iconTitle(if (ctx.isPhone) 20f else 30f, "")
    private val small = ctx.subText().apply { textSize = if (ctx.isPhone) 12f else 16f }

    init {
        orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        setPadding(ctx.dp(10), ctx.dp(4), ctx.dp(10), ctx.dp(5))
        background = ctx.roundRect(0xC0000000.toInt(), 0xFF777777.toInt(), 10, 1)
        addView(big); addView(small)
        visibility = View.GONE
    }

    fun show(c: SetClock, now: Long) {
        val title = c.titleLeft(now)
        val late = title != null && title <= -1000
        big.text = (if (c.running) "" else "▶ ") + SetTime.clock(up(c.setLeft(now)))
        small.text = listOfNotNull(title?.let { if (late) "titre +" + SetTime.clock((-it / 1000).toInt()) else "titre " + SetTime.clock(up(it)) },
            SetTime.missing(c.missing()).trim().ifEmpty { null }).joinToString("\n")
        small.visibility = if (small.text.isEmpty()) View.GONE else View.VISIBLE
        small.setTextColor(if (late) 0xFFFFC107.toInt() else 0xFFBBBBBB.toInt())
        contentDescription = "Temps restant du set"
    }
    private fun up(ms: Long) = ((maxOf(0L, ms) + 999) / 1000).toInt()
}
