package fr.musicpdfs

import android.app.Activity
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Pistes à lancer à la pédale de sons (intro, bruitage… envoyés en façade) : au début d'un titre ou en arrivant sur une page.
 * Clé `cue_song_<titre>` : {"start": 13, "pages": {"rang de la page": 12}}. Rappel seulement : l'app ne commande pas la pédale.
 */
object SoundCue {
    private const val KEY = "cue_song_"
    val TRACKS = 1..999

    /** [start] : piste du début du titre (0 : aucune). [pages] : rang de la page (0 = première) → piste. */
    data class Cues(val start: Int = 0, val pages: Map<Int, Int> = emptyMap()) {
        val isEmpty get() = start == 0 && pages.isEmpty()
    }

    private fun raw(s: Song): String? = Store.settings()?.let { p -> p.getString(KEY + s.id, null) ?: s.origin?.let { p.getString(KEY + it, null) } }

    /** Pistes de [s] ; une version de setlist jamais modifiée a celles du document d'origine. */
    fun of(s: Song): Cues = raw(s)?.let { r ->
        try {
            val o = JSONObject(r); val p = o.optJSONObject("pages")
            Cues(o.optInt("start").takeIf { it in TRACKS } ?: 0, p?.keys()?.asSequence()?.mapNotNull { k ->
                k.toIntOrNull()?.takeIf { p.optInt(k) in TRACKS }?.let { it to p.optInt(k) } }?.toMap() ?: emptyMap())
        } catch (e: Exception) { null }
    } ?: Cues()

    fun save(s: Song, c: Cues) {
        val e = Store.settings()?.edit() ?: return
        // vide mais écrit : une version de setlist ne doit pas reprendre les pistes de l'original
        if (c.isEmpty && s.origin == null) e.remove(KEY + s.id)
        else e.putString(KEY + s.id, JSONObject().put("start", c.start)
            .put("pages", JSONObject().apply { c.pages.forEach { (p, t) -> put(p.toString(), t) } }).toString())
        e.apply()
    }

    /** L'original [from] va disparaître : sa version [to] garde ses pistes. */
    fun inherit(from: Song, to: Song) {
        val p = Store.settings() ?: return
        if (!p.contains(KEY + to.id)) raw(from)?.let { p.edit().putString(KEY + to.id, it).apply() }
    }

    /** Pistes à lancer en arrivant sur la page [page] de [s]. */
    fun at(s: Song, page: Int): List<Int> = of(s).let { c -> listOfNotNull(c.start.takeIf { it > 0 && page == 0 }, c.pages[page]).distinct() }

    fun action(track: Int) = Tuning.Action(Tuning.Gear.SOUND, "JOUER la piste $track")

    /** « Piste 13  •  Page 3 : piste 12 » (null : aucune piste). */
    fun label(s: Song): String? = of(s).takeIf { !it.isEmpty }?.let { c ->
        (listOfNotNull(c.start.takeIf { it > 0 }?.let { "Piste $it" }) + c.pages.toSortedMap().map { (p, t) -> "Page ${p + 1} : piste $t" }).joinToString("  •  ")
    }

    // ---------- Fenêtre de réglage ----------

    /** [page] : page ouverte dans le lecteur, proposée d'office si ce n'est pas la première (-1 : réglage hors du lecteur). */
    fun edit(a: Activity, s: Song, page: Int = -1, after: () -> Unit) {
        val cur = of(s); val count = s.pageCount()
        fun number(v: Int, what: String) = EditText(a).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(); hint = "n°"; gravity = Gravity.CENTER
            setTextColor(TEXT_COLOR); setHintTextColor(0xFF8A8A8A.toInt()); contentDescription = what
            background = a.roundRect(0xFF0B0B0D.toInt(), 0xFF777777.toInt(), 8, 1); setPadding(a.dp(8), a.dp(10), a.dp(8), a.dp(10))
            if (v > 0) setText(v.toString())
        }
        fun label(t: String) = TextView(a).apply { text = t; textSize = 16f; setTextColor(TEXT_COLOR) }
        fun line(vararg v: Pair<View, LinearLayout.LayoutParams>) = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; v.forEach { (x, lp) -> addView(x, lp) }
        }
        val start = number(cur.start, "Piste du début du titre")
        val rows = ArrayList<Pair<EditText, EditText>>()
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun add(p: Int, track: Int): EditText {
            val pe = number(p + 1, "Page"); val te = number(track, "Piste de la page")
            val row = pe to te
            lateinit var view: View
            view = line(label("Page ") to LinearLayout.LayoutParams(-2, -2), pe to LinearLayout.LayoutParams(0, -2, 1f),
                label("  piste ") to LinearLayout.LayoutParams(-2, -2), te to LinearLayout.LayoutParams(0, -2, 1f),
                IconText(a).apply {
                    text = "✕"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(0xFFBDBDBD.toInt()); contentDescription = "Enlever cette page"
                    setOnClickListener { rows.remove(row); list.removeView(view) }
                } to LinearLayout.LayoutParams(a.dp(44), a.dp(44)))
            rows.add(row); list.addView(view)
            return te
        }
        cur.pages.toSortedMap().forEach { (p, t) -> add(p, t) }
        // page ouverte dans le lecteur : il ne reste que le numéro de piste à taper (laissée vide, elle est ignorée)
        if (page > 0 && page !in cur.pages) add(page, 0)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(8))
            addView(a.subText().apply { text = "Piste à lancer à la pédale de sons. Le lecteur vous le rappelle en premier, et la miniature clignote jusqu'à ce que vous la touchiez ou tourniez la page." })
            addView(line(label("🔊 Au début du titre : piste ").also { it.text = Glyphs.of(a, it.text) } to LinearLayout.LayoutParams(0, -2, 1f),
                start to LinearLayout.LayoutParams(a.dp(90), -2)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(10) })
            if (count > 1 || rows.isNotEmpty()) {
                addView(a.subText().apply { text = "En arrivant sur une page précise :"; setTextColor(TEXT_COLOR); setPadding(0, a.dp(14), 0, a.dp(4)) })
                addView(list)
                addView(a.actionButton("＋ Ajouter une page") { add(-1, 0) }.apply { minHeight = a.dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
            }
        }
        a.formDialog("🔊 Pédale de sons : « ${s.title} »", box) {
            fun v(e: EditText) = e.text.toString().trim().let { if (it.isEmpty()) 0 else it.toIntOrNull() ?: -1 }
            val first = v(start); val pages = LinkedHashMap<Int, Int>()
            for ((pe, te) in rows) {
                val p = v(pe); val t = v(te)
                if (t == 0) continue
                if (p < 1 || (count > 0 && p > count)) { // 0 : document illisible, on ne peut pas vérifier
                    a.toast("Ce titre a $count page(s) : vérifiez le numéro de page."); return@formDialog false }
                if (t !in TRACKS) { a.toast("Numéro de piste entre 1 et 999."); return@formDialog false }
                if (pages.put(p - 1, t) != null) { a.toast("La page $p est indiquée deux fois."); return@formDialog false }
            }
            if (first != 0 && first !in TRACKS) { a.toast("Numéro de piste entre 1 et 999."); return@formDialog false }
            save(s, Cues(first, pages)); after(); true
        }
    }
}
