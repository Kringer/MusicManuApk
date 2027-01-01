package fr.musicpdfs

import android.app.Activity
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import org.json.JSONObject

/**
 * Tempo affiché sur une page du lecteur (forme et clignotement : [TempoStyle]), quelques secondes ou tant que la page est là.
 * Clé `tempo_pages_<titre>` : {"rang de la page": {"bpm": 150, "secs": 10}}. Affichage seulement : les lumières suivent le tempo du titre.
 */
object PageTempo {
    private const val KEY = "tempo_pages_"
    const val ALWAYS = 0
    val DURATIONS = listOf(10, 20, 30, ALWAYS)

    /** [bpm] : 0 = celui du titre, même s'il change plus tard. [secs] : durée d'affichage, [ALWAYS] = tant que la page est affichée. */
    data class Mark(val bpm: Int, val secs: Int)

    private fun parse(raw: String): Map<Int, Mark> = try {
        val o = JSONObject(raw)
        o.keys().asSequence().mapNotNull { k ->
            val p = o.optJSONObject(k) ?: return@mapNotNull null
            k.toIntOrNull()?.let { it to Mark(p.optInt("bpm").coerceIn(0, 300), p.optInt("secs").coerceAtLeast(0)) }
        }.toMap()
    } catch (e: Exception) { emptyMap() }

    /** Pages de [s] qui montrent le tempo ; une version de setlist jamais modifiée a celles du document d'origine. */
    fun of(s: Song): Map<Int, Mark> {
        val p = Store.settings() ?: return emptyMap()
        return (p.getString(KEY + s.id, null) ?: s.origin?.let { p.getString(KEY + it, null) })?.let { parse(it) } ?: emptyMap()
    }

    fun save(s: Song, pages: Map<Int, Mark>) {
        val e = Store.settings()?.edit() ?: return
        // vide mais écrit : une version de setlist ne doit pas reprendre les pages de l'original
        if (pages.isEmpty() && s.origin == null) e.remove(KEY + s.id)
        else e.putString(KEY + s.id, JSONObject().apply {
            for ((p, m) in pages) put(p.toString(), JSONObject().put("bpm", m.bpm).put("secs", m.secs))
        }.toString())
        e.apply()
    }

    fun titleBpm(ctx: Context, s: Song): Int = Lights.bpm(ctx, s.id).takeIf { it > 0 } ?: s.origin?.let { Lights.bpm(ctx, it) } ?: 0

    /** BPM à montrer pour [m] (0 : le tempo du titre a été enlevé, il n'y a plus rien à montrer). */
    fun bpm(ctx: Context, s: Song, m: Mark): Int = if (m.bpm > 0) m.bpm else titleBpm(ctx, s)

    /**
     * Fenêtre « Tempo sur cette page ». [after] : appelé après un changement, avec l'instant du dernier « tap »
     * (elapsedRealtime) pour caler le clignotement, ou -1.
     */
    fun edit(a: Activity, s: Song, page: Int, after: (Long) -> Unit) {
        val pages = of(s); val cur = pages[page]
        val title = titleBpm(a, s)
        var secs = cur?.secs ?: DURATIONS[0]
        var tapped = -1L
        // déjà réglé, sinon le tempo du titre, sinon celui de la page d'avant qui en a un
        val start = cur?.let { bpm(a, s, it) }?.takeIf { it > 0 } ?: title.takeIf { it > 0 }
            ?: pages.filterKeys { it < page }.maxByOrNull { it.key }?.value?.bpm ?: 0
        val bpmE = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(); hint = "BPM (ex. 120)"
            if (start > 0) setText(start.toString())
        }
        val durations = if (secs in DURATIONS) DURATIONS else listOf(secs) + DURATIONS
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(8))
            addView(a.subText().apply {
                setTextColor(TEXT_COLOR)
                text = "Le tempo s'affiche sur la page et bat la mesure." + if (title > 0) " Tempo du titre : $title BPM." else ""
            })
            addView(bpmE, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
            addView(a.tapPad(bpmE) { _, now -> tapped = now }, LinearLayout.LayoutParams(-1, a.dp(96)).apply { topMargin = a.dp(8) })
            addView(a.subText().apply { text = "Afficher pendant :"; setPadding(0, a.dp(12), 0, 0) })
            addView(a.chips(durations.map { if (it == ALWAYS) "Toujours" else "$it s" }, durations.indexOf(secs)) { secs = durations[it] }.apply { setPadding(0, a.dp(6), 0, a.dp(4)) })
            addView(a.actionButton("🎨 Style : ${TempoStyle.label(a)}…") {}.apply {
                minHeight = a.dp(44)
                setOnClickListener { TempoStyle.choose(a) { text = "🎨 Style : ${TempoStyle.label(a)}…" } }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
        }
        a.formDialog("🥁 Tempo sur la page ${page + 1}", box, onDelete = if (cur == null) null else ({ save(s, pages - page); after(-1L) })) {
            val v = bpmE.text.toString().toIntOrNull() ?: 0
            if (v !in 30..300) { a.toast("Indiquez un tempo entre 30 et 300 BPM."); false }
            else { save(s, pages + (page to Mark(if (v == title) 0 else v, secs))); after(tapped); true }
        }
    }
}
