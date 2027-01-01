package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupMenu
import android.widget.TextView

/**
 * Plan lumière d'une setlist : tous les titres avec leur lumière, leur style et leur tempo, à changer sur place,
 * à plusieurs, ou à préremplir d'après leur style. Les lumières ne valent que pour la setlist (question « bibliothèque ? » en sortant).
 */
class SetLightsActivity : Activity() {
    private lateinit var setlist: Setlist
    private lateinit var list: ListView
    private lateinit var adapter: SimpleAdapter<String>
    private lateinit var actions: FrameLayout
    private lateinit var info: TextView
    /** Titres cochés ; null : pas de choix multiple en cours. */
    private var picked: LinkedHashSet<String>? = null
    private val undo = ArrayList<Map<String, String?>>()
    private val changed = LinkedHashSet<String>()
    private var asked = false
    /** Titre dont on essaie la lumière. */
    private var playing: String? = null

    private fun songs() = setlist.songIds.mapNotNull { Store.song(it) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setlist = Store.setlist(intent.getStringExtra(EXTRA_ID)) ?: run { finish(); return }
        LightsPack.installOnce(this)
        setupActionBar(true)
        title = "Lumières du set"
        actionBar?.subtitle = setlist.name
        adapter = SimpleAdapter({ setlist.songIds }) { _, id, pos -> row(id, pos) }
        list = styledList().apply { this.adapter = this@SetLightsActivity.adapter }
        actions = FrameLayout(this)
        info = smallHint("")
        val empty = hint("Aucun titre dans cette setlist.")
        list.emptyView = empty
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(padded(actions))
            addView(info)
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        applyBackground(R.drawable.logo_headless_cross)
        showActions()
    }

    override fun onResume() { super.onResume(); if (::adapter.isInitialized) refresh() }

    private fun refresh() {
        adapter.notifyDataSetChanged()
        val all = songs().distinctBy { it.id }
        val none = all.count { !SetLights.hasLight(Lights.configFor(this, it, setlist.id)) }
        info.text = picked?.let { if (it.isEmpty()) "Touchez les titres à changer ensemble." else pagesLabel(it.size) + if (it.size > 1) " choisis" else " choisi" }
            ?: (pagesLabel(all.size) + "  •  " + (if (none == 0) "tous ont une lumière" else "$none sans lumière") +
                if (Lights.enabled(this)) "" else "  •  envoi aux lumières désactivé")
        invalidateOptionsMenu()
    }

    private fun showActions() {
        actions.removeAllViews()
        val h = if (isPhone) 58 else 60
        actions.addView(if (picked == null) evenRow(listOf(
            iconButton("Préremplir", R.drawable.ic_sparkle, primary = true) { askFill() },
            iconButton("Plusieurs titres", R.drawable.ic_select_all) { select(LinkedHashSet()) }), 48)
        else evenRow(listOf(
            iconButton("Tout", R.drawable.ic_select_all, vertical = true) { picked?.let { p -> val ids = songs().filter { !AmbiancePages.isAmbiance(it) }.map { it.id }; if (p.containsAll(ids)) p.clear() else p.addAll(ids) }; refresh() },
            iconButton("Lumière", R.drawable.ic_bulb_line, 0xFFFFC46B.toInt(), vertical = true) { withPicked { chooseLight(it) } },
            iconButton("Style", R.drawable.ic_tag, 0xFFC4A7FF.toInt(), vertical = true) { withPicked { chooseStyle(it) } },
            iconButton("Effacer", R.drawable.ic_trash, vertical = true) { withPicked { clear(it) } },
            iconButton("Terminé", R.drawable.ic_check, vertical = true, primary = true) { select(null) }), h, 5))
        refresh()
    }

    private fun select(ids: LinkedHashSet<String>?) { picked = ids; showActions() }
    private fun withPicked(then: (List<Song>) -> Unit) {
        val l = picked.orEmpty().mapNotNull { Store.song(it) }
        if (l.isEmpty()) toast("Choisissez d'abord des titres.") else then(l)
    }

    /** Une modification que l'on peut annuler. [lights] : elle change la lumière de ces titres (et pas seulement leur style ou leur tempo). */
    private fun change(l: List<Song>, lights: Boolean, what: () -> Unit) {
        val before = SetLights.snapshot(this, setlist.id, setlist.songIds)
        what()
        if (SetLights.snapshot(this, setlist.id, setlist.songIds) != before) { undo.add(before); if (lights) changed.addAll(l.map { it.id }) }
        refresh()
    }

    // ---------- une ligne ----------

    private fun pill(label: String, color: Int, help: String, onClick: () -> Unit) = TextView(this).apply {
        text = label; textSize = 13f; setTextColor(color); setSingleLine(); gravity = Gravity.CENTER
        setPadding(dp(12), 0, dp(12), 0); minWidth = dp(64)
        background = roundRect(0xFF232833.toInt(), withAlpha(color, 150), 16, 1)
        isFocusable = true; helpTip(help); setOnClickListener { onClick() }
    }

    private fun row(id: String, pos: Int): View {
        val s = Store.song(id) ?: return cardShell(subText().apply { text = "${pos + 1}. (document supprimé)"; setPadding(dp(14), dp(14), dp(14), dp(14)) })
        val c = Lights.configFor(this, s, setlist.id)
        val first = Lights.sceneIdFor(this, c, 0); val some = SetLights.hasLight(c)
        val later = c.pages.keys.count { it > 0 }
        val on = picked?.contains(id) == true
        val st = SetLights.style(this, id); val bpm = Lights.bpm(this, id)
        val pills = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            if (picked == null) {
                addView(pill(st?.label ?: "Style", st?.color ?: SUB_COLOR, "Style de « ${s.title} »") { chooseStyle(listOf(s)) }, LinearLayout.LayoutParams(-2, dp(34)))
                addView(pill(if (bpm > 0) "$bpm BPM" else "Tempo", if (bpm > 0) TEXT_COLOR else SUB_COLOR, "Tempo de « ${s.title} »") { tempo(s) },
                    LinearLayout.LayoutParams(-2, dp(34)).apply { leftMargin = dp(8) })
            }
        }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(9), dp(4), dp(9))
            if (on) background = roundRect(RED_TINT, RED, 12, 2)
            addView(titleText(15f).apply { text = if (picked == null) "${pos + 1}." else if (on) "☑" else "☐"; if (picked == null) setTextColor(RED) else textSize = 20f },
                LinearLayout.LayoutParams(dp(32), -2))
            addView(FrameLayout(context).apply {
                background = if (some) Lights.swatch(context, first) else roundRect(0, 0xFFFFB300.toInt(), 8, 2)
                if (!some) addView(titleText(17f).apply { text = "?"; gravity = Gravity.CENTER; setTextColor(0xFFFFB300.toInt()) }, FrameLayout.LayoutParams(-1, -1))
            }, LinearLayout.LayoutParams(dp(38), dp(38)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, dp(6), 0)
                addView(titleText(16f).apply { text = s.title; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(subText().apply {
                    text = if (!some) (if (first == Lights.KEEP) "Aucune lumière" else "Par défaut : " + Lights.sceneLabel(context, first))
                        else Lights.sceneLabel(context, first) + if (later > 0) "  •  $later changement" + (if (later > 1) "s" else "") + " ensuite" else ""
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                    if (!some) setTextColor(0xFFFFC46B.toInt())
                })
                if (Lights.hasSetlistConfig(context, setlist.id, id)) addView(subText().apply { text = "✎ propres à ce set"; setTextColor(0xFFE0503C.toInt()) })
                if (isPhone && picked == null) addView(pills, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(7) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (!isPhone) addView(pills)
            if (picked == null) {
                val live = playing == id
                addView(iconOnly(if (live) R.drawable.ic_stop else R.drawable.ic_play, (if (live) "Éteindre « " else "Essayer « ") + s.title + " »", framed = true) { tryLight(s, first) },
                    LinearLayout.LayoutParams(dp(46), dp(42)).apply { leftMargin = dp(8) })
                addView(iconOnly(R.drawable.ic_kebab, "Plus d'actions pour « ${s.title} »") { menu(it, s) }, LinearLayout.LayoutParams(dp(36), dp(42)))
            }
        }
        return cardShell(card).apply {
            tag = id; contentDescription = s.title; isClickable = true; isFocusable = true
            setOnClickListener { val p = picked; if (p == null) chooseLight(listOf(s)) else { if (!p.remove(id)) p.add(id); refresh() } }
            setOnLongClickListener { if (picked == null) select(linkedSetOf(id)); true }
        }
    }

    private fun menu(v: View, s: Song) {
        val c = Lights.configFor(this, s, setlist.id)
        val items = listOfNotNull<Pair<String, () -> Unit>>(
            "Lumière du titre…" to { chooseLight(listOf(s)) },
            "Page par page…" to { undo.clear(); Lights.openEditor(this, s, setlist.id) },
            if (SetLights.hasLight(c)) "Effacer ses lumières" to { clear(listOf(s)) } else null,
            if (Lights.hasSetlistConfig(this, setlist.id, s.id)) "Reprendre celles de la bibliothèque" to { change(listOf(s), false) { Lights.dropSetlistConfig(this, setlist.id, s.id) } } else null)
        PopupMenu(this, v).apply {
            items.forEachIndexed { i, (t, _) -> menu.add(0, i, i, t) }
            setOnMenuItemClickListener { items[it.itemId].second(); true }
        }.show()
    }

    // ---------- actions ----------

    private fun what(l: List<Song>) = if (l.size == 1) "« ${l[0].title} »" else pagesLabel(l.size)

    private fun chooseLight(l: List<Song>) {
        val cur = l.map { val c = Lights.configFor(this, it, setlist.id); if (SetLights.hasLight(c)) Lights.sceneIdFor(this, c, 0) else null }.distinct().singleOrNull()
        Lights.chooseScene(this, "Lumière : " + what(l), cur, null) { id -> change(l, true) { l.forEach { SetLights.setTitleLight(this, it, setlist.id, id) } } }
    }

    private fun chooseStyle(l: List<Song>) {
        val labels = SetLights.STYLES.map { it.label } + "Aucun (ne pas préremplir)"
        AlertDialog.Builder(this).setTitle("Style : " + what(l)).setItems(labels.toTypedArray()) { _, i ->
            change(l, false) { l.forEach { SetLights.setStyle(this, it.id, SetLights.STYLES.getOrNull(i)) } }
        }.setNegativeButton("Annuler", null).show()
    }

    private fun clear(l: List<Song>) {
        val with = l.filter { SetLights.hasLight(Lights.configFor(this, it, setlist.id)) }
        if (with.isEmpty()) { toast("Aucune lumière à effacer."); return }
        change(with, true) { with.forEach { Lights.saveFor(this, it, setlist.id, Lights.Config()) } }
        toast("Lumières effacées, pages comprises, pour ${what(with)}. ↶ en haut pour annuler.")
    }

    private fun tempo(s: Song) {
        val before = SetLights.snapshot(this, setlist.id, setlist.songIds)
        askTempo(s) { saved ->
            Lights.Output.setTempo(playing?.let { Lights.bpm(this, it) } ?: 0)
            if (saved != null && SetLights.snapshot(this, setlist.id, setlist.songIds) != before) undo.add(before)
            refresh()
        }
    }

    private fun tryLight(s: Song, id: String) {
        if (!Lights.enabled(this)) { toast("Activez d'abord l'envoi aux lumières (écran Lumières)."); return }
        if (playing == s.id) stopTrying()
        else if (id == Lights.KEEP) { toast("Ce titre garde la lumière du titre d'avant."); return }
        else { playing = s.id; Lights.Output.setTempo(0); Lights.Output.setTempo(Lights.bpm(this, s.id)); Lights.play(this, id) }
        refresh()
    }
    private fun stopTrying() { if (playing != null) { playing = null; Lights.Output.setTempo(0); Lights.play(this, Lights.OFF, instant = true) } }

    private fun askFill() {
        val all = songs().distinctBy { it.id }
        val styled = all.filter { SetLights.style(this, it.id) != null }
        if (styled.isEmpty()) {
            AlertDialog.Builder(this).setTitle("Préremplir le set")
                .setMessage("Donnez d'abord un style aux titres (ballade, rock, blues, pop, solo, final) : bouton « Style » sur chaque ligne, ou plusieurs titres à la fois. " +
                    "L'application choisit ensuite une lumière pour chacun, sans mettre deux fois la même à la suite.")
                .setPositiveButton("Choisir des titres") { _, _ -> select(LinkedHashSet()) }.setNegativeButton("Fermer", null).show()
            return
        }
        val empty = styled.filter { !SetLights.hasLight(Lights.configFor(this, it, setlist.id)) }
        val options = ArrayList<Pair<String, Boolean>>()
        if (empty.isNotEmpty()) options.add("Seulement ceux sans lumière (${empty.size})" to false)
        if (empty.size < styled.size) options.add("Tous ceux qui ont un style (${styled.size}), en remplaçant leur lumière" to true)
        val skipped = all.size - styled.size
        AlertDialog.Builder(this).setTitle("Préremplir" + if (skipped > 0) " ($skipped sans style, ignorés)" else "")
            .setItems(options.map { it.first }.toTypedArray()) { _, i ->
                var n = 0
                change(styled, true) { n = SetLights.fill(this, all, setlist.id, options[i].second).size }
                toast(if (n == 0) "Rien à changer." else "${pagesLabel(n)} : lumière choisie. Retouchez ce que vous voulez, ou ↶ en haut pour annuler.")
            }.setNegativeButton("Annuler", null).show()
    }

    // ---------- barre du haut, sortie ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (undo.isNotEmpty()) menu.add(0, 1, 0, "Annuler la dernière modification").setIcon(icon(R.drawable.ic_undo)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 2, 1, "Aide").setIcon(icon(R.drawable.ic_help)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> finish()
            1 -> if (undo.isNotEmpty()) { SetLights.restore(this, undo.removeAt(undo.size - 1)); refresh() }
            2 -> showHelp("Lumières du set", listOf(
                "Touchez un titre pour choisir sa lumière. Un « ? » orange : le titre n'en a pas.",
                "« Plusieurs titres », ou un appui long : cochez des titres, puis donnez-leur la même lumière ou le même style.",
                "« Préremplir » : donnez un style aux titres, l'application choisit une lumière pour chacun, à retoucher ensuite.",
                "⋮ › « Page par page… » : changer de lumière au milieu d'un titre. Changer la lumière du titre garde ces changements.",
                "Les lumières choisies ici ne valent que pour cette setlist ; en sortant, vous pouvez les appliquer aussi à la bibliothèque. « ✎ propres à ce set » : ce titre ne suit plus la bibliothèque ; ⋮ › « Reprendre celles de la bibliothèque » pour y revenir. Le style et le tempo d'un titre sont les mêmes partout.",
                "↶ en haut annule la dernière modification."))
            else -> return super.onOptionsItemSelected(item)
        }
        return true
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() { if (picked != null) select(null) else @Suppress("DEPRECATION") super.onBackPressed() }

    override fun finish() {
        if (!::setlist.isInitialized || changed.isEmpty() || asked || isChangingConfigurations) { super.finish(); return }
        asked = true
        Lights.askApplyToLibrary(this, setlist.id, changed.mapNotNull { Store.song(it) }) { super.finish() }
    }

    override fun onDestroy() { stopTrying(); super.onDestroy() }

    companion object { const val EXTRA_ID = "setlist_id" }
}
