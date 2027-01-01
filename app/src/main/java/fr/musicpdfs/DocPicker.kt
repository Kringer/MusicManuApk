package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.text.SpannableStringBuilder
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.LinearLayout
import android.widget.TextView

/** Titre de fenêtre avec une icône au début du texte et une croix pour fermer à droite. */
fun Context.closableTitle(text: String, onClose: () -> Unit): View = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
    setPadding(dp(20), dp(10), dp(8), dp(4))
    addView(iconTitle(19f, text), LinearLayout.LayoutParams(0, -2, 1f))
    addView(iconOnly(R.drawable.ic_close, "Fermer") { onClose() }, LinearLayout.LayoutParams(dp(48), dp(48)))
}

/**
 * « Choisir un document » : la bibliothèque en groupes qu'on déplie et replie, par type ou par tag.
 * Les groupes sont repliés au départ ; ceux qu'on ouvre le restent la fois suivante. Une recherche ouvre tout.
 */
object DocPicker {
    class Group(val id: String, val title: CharSequence, val docs: List<Song>)
    private class Row(val group: Group, val song: Song?)

    private const val OPEN = "picker_open"
    private const val BY_TAG = "picker_by_tag"

    /** Par type : PDF, images, puis les pages d'ambiance selon leur sorte de lumière. Les groupes vides sont absents. */
    fun byType(ctx: Context, docs: List<Song>): List<Group> {
        val scenarios = Lights.scenarios(ctx).map { it.id }.toSet(); val sequences = Lights.sequences(ctx).map { it.id }.toSet()
        val of = docs.groupBy { s ->
            if (!s.isPdf) "image" else if (!AmbiancePages.isAmbiance(s)) "pdf"
            else when (Lights.sceneIdFor(ctx, Lights.configFor(ctx, s), 0)) { in scenarios -> "scenario"; in sequences -> "sequence"; else -> "ambiance" }
        }
        return listOf("pdf" to "📄  PDF", "image" to "📷  Images", "ambiance" to "💡  Pages d'ambiance", "scenario" to "🎛  Pages de scénario", "sequence" to "🔁  Pages d'enchaînement")
            .mapNotNull { (id, t) -> of[id]?.let { Group(id, t, it) } }
    }

    /** Par tag : un document qui en a plusieurs est dans chacun de leurs groupes. */
    fun byTag(ctx: Context, docs: List<Song>): List<Group> =
        Store.tags.map { t -> Group("tag:" + t.id, Tags.text(ctx, t, 17f), docs.filter { t.id in Store.tagIdsOf(it.id) }) }
            .plus(Group("tag:", "Sans tag", docs.filter { Store.tagIdsOf(it.id).isEmpty() })).filter { it.docs.isNotEmpty() }

    fun choose(a: Activity, onPicked: (Song) -> Unit) {
        val all = Store.sortedSongs()
        if (all.isEmpty()) { a.toast("La bibliothèque est vide."); return }
        val prefs = a.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val open = HashSet(prefs.getStringSet(OPEN, emptySet()) ?: emptySet())
        var tagged = Store.tags.isNotEmpty() && prefs.getBoolean(BY_TAG, false)
        var query = ""
        val closed = HashSet<String>() // groupes repliés pendant une recherche
        var rows = emptyList<Row>()
        fun isOpen(g: Group) = if (query.isBlank()) g.id in open else g.id !in closed

        val adapter = object : BaseAdapter() {
            override fun getCount() = rows.size
            override fun getItem(position: Int) = rows[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(position: Int) = if (rows[position].song != null) 0 else 1
            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val r = rows[position]
                if (r.song != null) return a.docRow(convertView, r.song, null, thumbs = true)
                val h = (convertView as? TextView) ?: a.iconTitle(17f, "").apply {
                    gravity = Gravity.CENTER_VERTICAL; minHeight = a.dp(52); setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(8))
                }
                val on = isOpen(r.group)
                h.text = SpannableStringBuilder(if (on) "▾  " else "▸  ").append(r.group.title).append("  (${r.group.docs.size})")
                h.contentDescription = "${r.group.title}, ${r.group.docs.size}, ${if (on) "déplié" else "replié"}"
                return h
            }
        }
        val none = a.hint("Aucun document trouvé.")
        val list = a.styledList().apply { this.adapter = adapter; setPadding(0, a.dp(4), 0, a.dp(8)) }
        fun refresh() {
            val docs = all.filter { s -> matches(s.title + " " + Store.tagsOf(s.id).joinToString(" ") { it.label }, query) }
            val groups = if (tagged) byTag(a, docs) else byType(a, docs)
            rows = groups.flatMap { g -> listOf(Row(g, null)) + if (isOpen(g)) g.docs.map { Row(g, it) } else emptyList() }
            none.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
            adapter.notifyDataSetChanged()
        }

        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true // le clavier attend qu'on touche la recherche
            addView(a.padded(a.searchBox("Rechercher un document…") { query = it; closed.clear(); refresh() }))
            if (Store.tags.isNotEmpty()) addView(a.chips(listOf("Par type", "Par tag"), if (tagged) 1 else 0) {
                tagged = it == 1; prefs.edit().putBoolean(BY_TAG, tagged).apply(); refresh(); list.setSelection(0)
            })
            addView(none, LinearLayout.LayoutParams(-1, -2))
            // hauteur fixe : la fenêtre ne change pas de taille quand on déplie
            addView(list, LinearLayout.LayoutParams(-1, (a.resources.displayMetrics.heightPixels * 0.6f).toInt(), 1f))
        }
        lateinit var dialog: AlertDialog
        dialog = AlertDialog.Builder(a).setCustomTitle(a.closableTitle("📚  Choisir un document") { dialog.dismiss() }).setView(box).create()
        list.setOnItemClickListener { _, _, i, _ ->
            val r = rows[i]
            if (r.song != null) { dialog.dismiss(); onPicked(r.song); return@setOnItemClickListener }
            if (query.isBlank()) {
                if (!open.remove(r.group.id)) open.add(r.group.id)
                prefs.edit().putStringSet(OPEN, HashSet(open)).apply()
            } else if (!closed.remove(r.group.id)) closed.add(r.group.id)
            refresh()
        }
        refresh()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_HIDDEN or WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        dialog.show()
    }
}
