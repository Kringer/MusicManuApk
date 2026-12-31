package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/**
 * Lumières de tout un set : style des titres, préremplissage, et de quoi annuler (écran [SetLightsActivity]).
 * Le style d'un titre (clé dmx_style_<titre>) est le même partout, comme son tempo ; sa lumière, choisie ici, ne vaut que pour la setlist.
 */
object SetLights {
    class Style(val key: String, val label: String, val color: Int)
    val STYLES = listOf(
        Style("ballad", "Ballade", 0xFF64B5F6.toInt()), Style("rock", "Rock", 0xFFFF6B60.toInt()), Style("blues", "Blues", 0xFFFFB74D.toInt()),
        Style("pop", "Pop / danse", 0xFFFF80C0.toInt()), Style("solo", "Solo", 0xFFFFF0A8.toInt()), Style("final", "Final", 0xFFC4A7FF.toInt()))

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private fun styleKey(songId: String) = "dmx_style_$songId"
    fun style(ctx: Context, songId: String): Style? = prefs(ctx).getString(styleKey(songId), null)?.let { k -> STYLES.firstOrNull { it.key == k } }
    fun setStyle(ctx: Context, songId: String, s: Style?) =
        prefs(ctx).edit().apply { if (s == null) remove(styleKey(songId)) else putString(styleKey(songId), s.key) }.apply()

    /** Une lumière a été choisie pour ce titre (tout le titre ou au moins une page). */
    fun hasLight(c: Lights.Config) = !c.isEmpty()

    /** Lumière de tout le titre, dès sa première page ; les changements des pages suivantes restent. null : aucune. */
    fun setTitleLight(ctx: Context, s: Song, setlistId: String?, id: String?) {
        val c = Lights.configFor(ctx, s, setlistId)
        c.song = id; c.pages.remove(0)
        Lights.saveFor(ctx, s, setlistId, c)
    }

    /**
     * Une lumière par titre à remplir, d'après son style ; null pour les autres. [kept] : lumière des titres auxquels on ne touche pas.
     * Les lumières d'un style tournent, et deux titres voisins n'ont pas la même (sauf s'il n'y en a qu'une).
     */
    fun pick(styles: List<String?>, kept: List<String?>, choices: Map<String, List<String>>): List<String?> {
        val next = HashMap<String, Int>(); val out = ArrayList<String?>()
        for (i in styles.indices) {
            val list = choices[styles[i]].orEmpty()
            if (kept[i] != null || list.isEmpty()) { out.add(null); continue }
            val near = listOf(out.getOrNull(i - 1), kept.getOrNull(i - 1), kept.getOrNull(i + 1))
            val from = next[styles[i]!!] ?: 0
            val at = (from until from + list.size).firstOrNull { list[it % list.size] !in near } ?: from
            next[styles[i]!!] = at + 1
            out.add(list[at % list.size])
        }
        return out
    }

    /** Préremplit les titres qui ont un style ; [all] : même ceux qui ont déjà une lumière. Renvoie les titres changés. */
    fun fill(ctx: Context, songs: List<Song>, setlistId: String, all: Boolean): List<Song> {
        val list = songs.distinctBy { it.id }
        val styles = list.map { style(ctx, it.id)?.key }
        val kept = list.mapIndexed { i, s -> val c = Lights.configFor(ctx, s, setlistId)
            if (hasLight(c) && !(all && styles[i] != null)) Lights.sceneIdFor(ctx, c, 0) else null }
        val got = LightsPack.provide(ctx, pick(styles, kept, LightsPack.choices(ctx)))
        return list.filterIndexed { i, s -> got[i]?.let { setTitleLight(ctx, s, setlistId, it) } != null }
    }

    /** Lumières (de la setlist), tempo et style des titres, pour pouvoir revenir en arrière. */
    fun snapshot(ctx: Context, setlistId: String, songIds: List<String>): Map<String, String?> =
        songIds.distinct().flatMap { listOf(Lights.slKey(setlistId, it), "dmx_bpm_$it", styleKey(it)) }.associateWith { prefs(ctx).getString(it, null) }
    fun restore(ctx: Context, snap: Map<String, String?>) =
        prefs(ctx).edit().apply { for ((k, v) in snap) if (v == null) remove(k) else putString(k, v) }.apply()
}

/** Zone « TAP » : le tempo tapé du doigt s'écrit dans [bpmE]. [onTap] : BPM et instant de l'appui (elapsedRealtime), dès le 2e. */
fun Activity.tapPad(bpmE: EditText, onTap: (Int, Long) -> Unit): TextView {
    val taps = ArrayList<Long>()
    return TextView(this).apply {
        text = "TAP\ntapez le rythme ici"; gravity = Gravity.CENTER; textSize = 22f
        setTypeface(null, android.graphics.Typeface.BOLD); setTextColor(Color.WHITE)
        background = roundRect(0xFF333333.toInt(), 0xFF999999.toInt(), 16, 2)
        setOnClickListener {
            val now = android.os.SystemClock.elapsedRealtime()
            if (taps.isNotEmpty() && now - taps.last() > 2500) taps.clear()  // pause : on recommence
            taps.add(now); while (taps.size > 8) taps.removeAt(0)
            if (taps.size >= 2) {
                val bpm = Math.round(60000.0 * (taps.size - 1) / (taps.last() - taps.first())).toInt().coerceIn(30, 300)
                bpmE.setText(bpm.toString())
                onTap(bpm, now)
            }
        }
    }
}

/**
 * Tempo du titre : saisir le BPM ou le taper du doigt (4 appuis ou plus). Le dernier appui cale le temps :
 * les clignotements, flashs, respirations et chenillards tombent dessus (sauf durées réglées en ms).
 * [after] : tempo enregistré (0 = sans), ou null si la fenêtre est annulée. Le « tap » s'entend aussitôt sur les lumières : à [after] de remettre le bon.
 */
fun Activity.askTempo(song: Song, after: (Int?) -> Unit) {
    val bpmE = EditText(this).apply {
        inputType = android.text.InputType.TYPE_CLASS_NUMBER; setSingleLine()
        Lights.bpm(context, song.id).takeIf { it > 0 }?.let { setText(it.toString()) }
        hint = "BPM (ex. 120)"
    }
    val tap = tapPad(bpmE) { bpm, now -> Lights.Output.setTempo(bpm, now) }
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8))
        addView(subText().apply { setTextColor(TEXT_COLOR); text = "Avec un tempo, les clignotements tombent sur chaque temps, le flash en rapide, " +
            "la respiration et le chenillard au temps. Les clignotements réglés en millisecondes gardent leurs durées." })
        addView(bpmE, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        addView(tap, LinearLayout.LayoutParams(-1, dp(120)).apply { topMargin = dp(10) })
    }
    fun save(bpm: Int) { Lights.setBpm(this, song.id, bpm); after(bpm) }
    AlertDialog.Builder(this).setTitle("🥁 Tempo de « ${song.title} »").setView(box)
        .setPositiveButton("Enregistrer") { _, _ -> save(bpmE.text.toString().toIntOrNull()?.takeIf { it > 0 }?.coerceIn(30, 300) ?: 0) }
        .setNeutralButton("Sans tempo") { _, _ -> save(0) }
        .setNegativeButton("Annuler") { _, _ -> after(null) }
        .setOnCancelListener { after(null) }
        .show()
}

/** « Utiliser sur un titre » : la setlist, le titre puis la page où la lumière [id] doit jouer. */
fun Activity.useLightOnTitle(id: String) {
    val name = Lights.sceneLabel(this, id)
    fun pages(s: Song, sl: Setlist?, n: Int) {
        fun done(page: Int) {
            if (page == 0) SetLights.setTitleLight(this, s, sl?.id, id)
            else Lights.saveFor(this, s, sl?.id, Lights.configFor(this, s, sl?.id).apply { pages[page] = id })
            toast("$name : « ${s.title} »" + (if (page > 0) ", à partir de la page ${page + 1}" else "") +
                if (sl != null) ", dans « ${sl.name} » seulement." else ", dans la bibliothèque.")
        }
        if (n <= 1) { done(0); return }
        val c = Lights.configFor(this, s, sl?.id)
        AlertDialog.Builder(this).setTitle(s.title).setItems(Array(n) { p ->
            (if (p == 0) "Tout le titre" else "À partir de la page ${p + 1}") + "\n" + Lights.sceneLabel(this, Lights.sceneIdFor(this, c, p)) + " pour l'instant"
        }) { _, p -> done(p) }.setNegativeButton("Annuler", null).show()
    }
    fun titles(sl: Setlist?) {
        val songs = if (sl != null) sl.songIds.distinct().mapNotNull { Store.song(it) } else Store.songs.filter { it.owner == null }.sortedBy { it.title.lowercase() }
        if (songs.isEmpty()) { toast("Aucun titre ici."); return }
        var shown = songs
        val adapter = SimpleAdapter({ shown }) { convert, s, _ ->
            ((convert as? LinearLayout) ?: LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(9), dp(14), dp(9)); background = cardBackground()
                addView(titleText(16f)); addView(subText())
            }).apply {
                contentDescription = s.title
                (getChildAt(0) as TextView).text = s.title
                val c = Lights.configFor(context, s, sl?.id)
                (getChildAt(1) as TextView).text = if (SetLights.hasLight(c)) Lights.sceneLabel(context, Lights.sceneIdFor(context, c, 0)) else "Aucune lumière"
            }
        }
        val list = styledList().apply { this.adapter = adapter }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(8), dp(4), dp(8), 0)
            if (songs.size > 12) addView(searchBox("Rechercher un titre") { q -> shown = songs.filter { matches(it.title, q) }; adapter.notifyDataSetChanged() })
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f)) }
        val d = AlertDialog.Builder(this).setTitle(sl?.name ?: "Bibliothèque").setView(box).setNegativeButton("Annuler", null).create()
        list.setOnItemClickListener { _, _, i, _ ->
            val s = shown.getOrNull(i) ?: return@setOnItemClickListener
            d.dismiss()
            if (!s.isPdf) { pages(s, sl, 1); return@setOnItemClickListener }
            Thread {
                val n = try { ParcelFileDescriptor.open(Store.file(s), ParcelFileDescriptor.MODE_READ_ONLY).use { f -> PdfRenderer(f).use { it.pageCount } } } catch (e: Exception) { 1 }
                runOnUiThread { if (!isFinishing) pages(s, sl, n) }
            }.start()
        }
        d.show()
    }
    if (Store.songs.isEmpty()) { toast("Ajoutez d'abord des titres dans la bibliothèque."); return }
    val sets = Store.setlists.toList()
    AlertDialog.Builder(this).setTitle("Utiliser « ${name.removePrefix("🎛 ").removePrefix("🔁 ")} » dans…")
        .setItems((sets.map { it.name + "\n" + pagesLabel(it.songIds.size) } + "Bibliothèque\nvaut pour toutes les setlists").toTypedArray()) { _, i -> titles(sets.getOrNull(i)) }
        .setNegativeButton("Annuler", null).show()
}
