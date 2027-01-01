package fr.musicpdfs

import android.app.Activity
import android.text.InputFilter
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject

/**
 * Son de l'ampli (« rig » d'un Kemper) demandé par un titre, dès le début et/ou à partir d'une page.
 * Contrairement à une piste ([SoundCue]), un rig reste en place : il vaut jusqu'à la page qui en demande un autre, et un titre sans rig garde celui d'avant.
 * Clé `rig_song_<titre>` : {"start": {"n": "12", "name": "Crunch"}, "pages": {"rang de la page": {"n": "12-3"}}}. Rappel seulement : l'app ne commande pas l'ampli.
 */
object AmpRig {
    private const val KEY = "rig_song_"
    private val NUMBER = Regex("""0*(\d{1,3})(?:\s*[-./ ]\s*(\d{1,2}))?""")

    /** [number] : « 12 », ou « 12-3 » (performance 12, emplacement 3). [name] : facultatif. */
    data class Rig(val number: String, val name: String = "") {
        val label get() = "Rig $number" + if (name.isEmpty()) "" else " ($name)"
    }
    /** [start] : rig du début du titre. [pages] : rang de la page (0 = première) → rig à partir d'elle. */
    data class Rigs(val start: Rig? = null, val pages: Map<Int, Rig> = emptyMap()) {
        val isEmpty get() = start == null && pages.isEmpty()
    }

    /** Numéro tapé, remis au propre (« 12 / 3 » → « 12-3 ») ; null : ce n'en est pas un. */
    fun number(typed: String): String? = NUMBER.matchEntire(typed.trim())?.let { m ->
        val a = m.groupValues[1].toInt(); val b = m.groupValues[2]
        if (a == 0 || (b.isNotEmpty() && b.toInt() == 0)) null else if (b.isEmpty()) "$a" else "$a-${b.toInt()}"
    }

    private fun raw(s: Song): String? = Store.settings()?.let { p -> p.getString(KEY + s.id, null) ?: s.origin?.let { p.getString(KEY + it, null) } }
    private fun rig(o: JSONObject?): Rig? = o?.let { number(it.optString("n")) }?.let { Rig(it, o.optString("name")) }
    private fun json(r: Rig) = JSONObject().put("n", r.number).apply { if (r.name.isNotEmpty()) put("name", r.name) }

    /** Rigs de [s] ; une version de setlist jamais modifiée a ceux du document d'origine. */
    fun of(s: Song): Rigs = raw(s)?.let { r ->
        try {
            val o = JSONObject(r); val p = o.optJSONObject("pages")
            Rigs(rig(o.optJSONObject("start")), p?.keys()?.asSequence()?.mapNotNull { k ->
                k.toIntOrNull()?.let { i -> rig(p.optJSONObject(k))?.let { i to it } } }?.toMap() ?: emptyMap())
        } catch (e: Exception) { null }
    } ?: Rigs()

    fun save(s: Song, c: Rigs) {
        val e = Store.settings()?.edit() ?: return
        // vide mais écrit : une version de setlist ne doit pas reprendre les rigs de l'original
        if (c.isEmpty && s.origin == null) e.remove(KEY + s.id)
        else e.putString(KEY + s.id, JSONObject().apply { c.start?.let { put("start", json(it)) } }
            .put("pages", JSONObject().apply { c.pages.forEach { (p, r) -> put(p.toString(), json(r)) } }).toString())
        e.apply()
    }

    /** Rig en place sur la page [page] de [s] (null : ce titre n'a encore rien demandé). */
    fun at(s: Song, page: Int): Rig? = of(s).let { c -> c.pages.filterKeys { it <= page }.maxByOrNull { it.key }?.value ?: c.start }

    /** Rig laissé par les titres [before] : le dernier demandé (null : aucun). */
    fun after(before: List<Song?>): Rig? = before.asReversed().firstNotNullOfOrNull { s -> s?.let { at(it, Int.MAX_VALUE) } }

    fun action(r: Rig) = Tuning.Action(Tuning.Gear.AMP, "Mettre le rig ${r.number}" + if (r.name.isEmpty()) "" else "\n« ${r.name} »")

    /** « Rig 12 (Crunch)  •  Page 3 : rig 14 » (null : aucun rig). */
    fun label(s: Song): String? = of(s).takeIf { !it.isEmpty }?.let { c ->
        (listOfNotNull(c.start?.label) + c.pages.toSortedMap().map { (p, r) -> "Page ${p + 1} : " + r.label.replaceFirstChar { it.lowercase() } }).joinToString("  •  ")
    }

    // ---------- Fenêtre de réglage ----------

    /** [page] : page ouverte dans le lecteur, proposée d'office si ce n'est pas la première (-1 : réglage hors du lecteur). */
    fun edit(a: Activity, s: Song, page: Int = -1, after: () -> Unit) {
        val cur = of(s); val count = s.pageCount()
        fun field(v: String, type: Int, hintText: String, what: String) = EditText(a).apply {
            inputType = type; setSingleLine(); hint = hintText
            setTextColor(TEXT_COLOR); setHintTextColor(0xFF8A8A8A.toInt()); contentDescription = what
            background = a.roundRect(0xFF0B0B0D.toInt(), 0xFF777777.toInt(), 8, 1); setPadding(a.dp(8), a.dp(10), a.dp(8), a.dp(10))
            setText(v)
        }
        // clavier « téléphone » : les chiffres et le tiret
        fun number(r: Rig?, what: String) = field(r?.number.orEmpty(), InputType.TYPE_CLASS_PHONE, "n°", what).apply { gravity = Gravity.CENTER }
        fun name(r: Rig?, what: String) = field(r?.name.orEmpty(), InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, "Nom du son (facultatif)", what)
            .apply { filters = arrayOf(InputFilter.LengthFilter(30)) }
        fun label(t: String) = TextView(a).apply { text = Glyphs.of(a, t); textSize = 16f; setTextColor(TEXT_COLOR) }
        fun line(vararg v: Pair<View, LinearLayout.LayoutParams>) = LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; v.forEach { (x, lp) -> addView(x, lp) }
        }
        class Row(val page: EditText, val number: EditText, val name: EditText)
        val start = number(cur.start, "Rig du début du titre"); val startName = name(cur.start, "Nom du rig du début")
        val rows = ArrayList<Row>()
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        fun add(p: Int, r: Rig?) {
            val pe = field(if (p >= 0) "${p + 1}" else "", InputType.TYPE_CLASS_NUMBER, "n°", "Page").apply { gravity = Gravity.CENTER }
            val row = Row(pe, number(r, "Rig de la page"), name(r, "Nom du rig de la page"))
            lateinit var view: View
            view = LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; setPadding(0, a.dp(6), 0, a.dp(6))
                addView(line(label("Page ") to LinearLayout.LayoutParams(-2, -2), pe to LinearLayout.LayoutParams(0, -2, 1f),
                    label("  rig ") to LinearLayout.LayoutParams(-2, -2), row.number to LinearLayout.LayoutParams(0, -2, 1f),
                    IconText(a).apply {
                        text = "✕"; textSize = 18f; gravity = Gravity.CENTER; setTextColor(0xFFBDBDBD.toInt()); contentDescription = "Enlever cette page"
                        setOnClickListener { rows.remove(row); list.removeView(view) }
                    } to LinearLayout.LayoutParams(a.dp(44), a.dp(44))))
                addView(row.name, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(4); rightMargin = a.dp(44) })
            }
            rows.add(row); list.addView(view)
        }
        cur.pages.toSortedMap().forEach { (p, r) -> add(p, r) }
        // page ouverte dans le lecteur : il ne reste que le numéro à taper (laissée vide, elle est ignorée)
        if (page > 0 && page !in cur.pages) add(page, null)
        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(8))
            addView(a.subText().apply { text = "Numéro du son à mettre sur l'ampli : 12, ou 12-3 pour la performance 12, son 3. Il reste en place jusqu'au prochain changement. Le lecteur vous le rappelle quand il faut en changer." })
            addView(line(label("📻 Au début du titre : rig ") to LinearLayout.LayoutParams(0, -2, 1f),
                start to LinearLayout.LayoutParams(a.dp(90), -2)), LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(10) })
            addView(startName, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(4) })
            if (count > 1 || rows.isNotEmpty()) {
                addView(a.subText().apply { text = "À partir d'une page précise :"; setTextColor(TEXT_COLOR); setPadding(0, a.dp(14), 0, a.dp(4)) })
                addView(list)
                addView(a.actionButton("＋ Ajouter une page") { add(-1, null) }.apply { minHeight = a.dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(8) })
            }
        }
        a.formDialog("📻 Ampli : « ${s.title} »", box) {
            fun t(e: EditText) = e.text.toString().trim()
            val bad = "Numéro de rig : 12 par exemple, ou 12-3."
            /** false : numéro refusé ou oublié. */
            fun read(n: EditText, name: EditText, put: (Rig) -> Unit): Boolean {
                if (t(n).isEmpty()) return t(name).isEmpty()
                put(Rig(number(t(n)) ?: return false, t(name))); return true
            }
            var first: Rig? = null; val pages = LinkedHashMap<Int, Rig>()
            if (!read(start, startName) { first = it }) { a.toast(bad); return@formDialog false }
            for (row in rows) {
                var r: Rig? = null
                if (!read(row.number, row.name) { r = it }) { a.toast(bad); return@formDialog false }
                val rig = r ?: continue
                val p = t(row.page).toIntOrNull() ?: 0
                if (p < 1 || (count > 0 && p > count)) { // 0 : document illisible, on ne peut pas vérifier
                    a.toast("Ce titre a $count page(s) : vérifiez le numéro de page."); return@formDialog false }
                if (p == 1 && first != null) { a.toast("La page 1, c'est le début du titre : un seul rig."); return@formDialog false }
                if (pages.put(p - 1, rig) != null) { a.toast("La page $p est indiquée deux fois."); return@formDialog false }
            }
            save(s, Rigs(first ?: pages.remove(0), pages)); after(); true
        }
    }
}
