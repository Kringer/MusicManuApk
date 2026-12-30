package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** Module Groupes : les groupes dans lesquels on joue (photo, logo, membres, concerts joués). */
class BandsActivity : Activity() {
    private lateinit var adapter: SimpleAdapter<Band>
    private lateinit var list: ListView
    private var shown: List<Band> = emptyList()
    private var query = ""
    private var actionMode: ActionMode? = null
    private var filter = 0 // 0 tous, 1 actifs, 2 inactifs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        title = "Groupes"
        setupActionBar(true)

        adapter = SimpleAdapter({ shown }) { convert, b, _ -> row(convert, b) }
        list = styledList()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> open(shown[pos]) }
        setupMultiSelect()
        val empty = hint("Aucun groupe.\n\nAppuyez sur « ＋ Nouveau » en haut pour ajouter un groupe dans lequel vous jouez : nom, photo, logo, membres…")
        list.emptyView = empty

        setContentView(BottomNav.under(this, LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(padded(searchBox("Rechercher (nom, membre, instrument…)") { q -> query = q; actionMode?.finish(); refresh() }))
            addView(chips(listOf("Tous", "✅ Actifs", "⛔ Inactifs"), filter) { filter = it; refresh() })
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }, BottomNav.MORE))
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_poultries_rooster)
        refresh()
    }

    private fun refresh() {
        shown = Store.bands.filter {
            matches(it.name + " " + it.notes + " " + it.members.joinToString(" ") { m -> m.name + " " + m.instrument }, query)
        }.filter { when (filter) { 1 -> !it.inactive; 2 -> it.inactive; else -> true } }
            .sortedWith(compareBy<Band> { it.inactive }.thenBy { it.name.lowercase() })
        title = "Groupes (${Store.bands.size})"
        adapter.notifyDataSetChanged()
    }

    private fun open(b: Band?) {
        startActivity(Intent(this, BandEditActivity::class.java).putExtra(BandEditActivity.EXTRA_ID, b?.id))
    }

    private fun row(convert: View?, b: Band): View {
        val shell = (convert as? FrameLayout) ?: run {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                val av = if (isPhone) 48 else 56
                addView(FrameLayout(context).apply {                  // 0 : photo (ou initiales)
                    addView(IconText(context).apply {
                        gravity = Gravity.CENTER
                        setTextColor(TEXT_COLOR)
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        background = badgeBackground(10)
                    }, FrameLayout.LayoutParams(-1, -1))
                    addView(android.widget.ImageView(context).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        background = roundRect(0xFF2A2A2A.toInt(), 0, 10, 0); clipToOutline = true
                    }, FrameLayout.LayoutParams(-1, -1))
                }, LinearLayout.LayoutParams(dp(av), dp(av)).apply { rightMargin = dp(10) })
                addView(LinearLayout(context).apply {                // 1 : textes
                    orientation = LinearLayout.VERTICAL
                    addView(titleText(17f))
                    addView(subText())
                    addView(subText().apply { setPadding(0, dp(2), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(android.widget.ImageView(context).apply {    // 2 : logo
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = roundRect(0xFF2A2A2A.toInt(), 0, 8, 0); clipToOutline = true
                }, LinearLayout.LayoutParams(dp(av), dp(av)).apply { leftMargin = dp(6) })
            }
            cardShell(card, 4)
        }
        val card = shell.getChildAt(0) as LinearLayout
        val avatar = card.getChildAt(0) as FrameLayout
        (avatar.getChildAt(0) as TextView).text = ContactsActivity.initials(b.name)
        val photo = ContactImages.thumb(this, Store.bandImage(b.id, "photo"), 56)
        (avatar.getChildAt(1) as android.widget.ImageView).apply {
            setImageBitmap(photo); visibility = if (photo == null) View.GONE else View.VISIBLE
        }
        (avatar.getChildAt(0) as TextView).visibility = if (photo == null) View.VISIBLE else View.INVISIBLE
        val logo = ContactImages.thumb(this, Store.bandImage(b.id, "logo"), 56)
        (card.getChildAt(2) as android.widget.ImageView).apply {
            setImageBitmap(logo); visibility = if (logo == null) View.GONE else View.VISIBLE
        }
        val texts = card.getChildAt(1) as LinearLayout
        (texts.getChildAt(0) as TextView).text = b.name
        val l2 = android.text.SpannableStringBuilder()
        if (b.inactive) l2.append(Concerts.inactiveBadge()).append(if (b.inactiveReason.isNotBlank()) " " + b.inactiveReason + "   " else "   ")
        if (b.rating > 0) l2.append(ContactsActivity.stars(b.rating)).append("   ")
        rateRange(b)?.let { l2.append("💶 ").append(it).append("   ") }
        l2.append(membersSummary(b))
        (texts.getChildAt(1) as TextView).apply {
            text = l2
            visibility = if (l2.isBlank()) View.GONE else View.VISIBLE
        }
        card.alpha = if (b.inactive) 0.5f else 1f
        val ev = Store.eventsOfBand(b.id)
        val total = ev.mapNotNull { it.fee }.sum()
        val line3 = android.text.SpannableStringBuilder(
            (if (ev.isEmpty()) "🎤 Aucun concert" else "🎤 ${ev.size} concert" + (if (ev.size > 1) "s" else "")) +
                (if (total > 0) "  •  💶 " + Concerts.money(total) else "")
        ).apply {
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, length, 0)
            if (ev.isNotEmpty()) {
                setSpan(android.text.style.ForegroundColorSpan(TEXT_COLOR), 0, length, 0)
                val t = Concerts.today()
                val next = ev.filter { it.date >= t }.minByOrNull { it.date }
                val e2 = next ?: ev.first()
                append((if (next != null) " • prochain : " else " • dernier : ") + ContactsActivity.displayDate(e2.date) + " (" + Concerts.title(e2) + ")")
            }
        }
        (texts.getChildAt(2) as TextView).text = line3
        return shell
    }

    private fun selected(): List<Band> {
        val out = ArrayList<Band>()
        val checked = list.checkedItemPositions
        for (i in 0 until checked.size()) if (checked.valueAt(i)) shown.getOrNull(checked.keyAt(i))?.let { out.add(it) }
        return out
    }

    private fun setupMultiSelect() {
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE_MODAL
        list.setMultiChoiceModeListener(object : AbsListView.MultiChoiceModeListener {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                actionMode = mode
                menu.add(0, 1, 0, "Tout sélectionner").setIcon(icon(R.drawable.ic_select_all)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 2, 0, "Supprimer").setIcon(icon(R.drawable.ic_trash)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onItemCheckedStateChanged(mode: ActionMode, position: Int, id: Long, checked: Boolean) {
                mode.title = "${list.checkedItemCount} sélectionné(s)"
            }
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val sel = selected()
                when (item.itemId) {
                    1 -> for (i in shown.indices) list.setItemChecked(i, true)
                    2 -> if (sel.isNotEmpty()) {
                        val names = sel.take(8).joinToString("\n") { "• " + it.name } + if (sel.size > 8) "\n…" else ""
                        AlertDialog.Builder(this@BandsActivity)
                            .setTitle("Supprimer ${sel.size} groupe(s) ?")
                            .setMessage("$names\n\nLes concerts restent dans l'Agenda (sans ce groupe).")
                            .setPositiveButton("Supprimer") { _, _ -> sel.forEach { Store.deleteBand(it.id) }; mode.finish(); refresh() }
                            .setNegativeButton("Annuler", null).show()
                    }
                }
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) { actionMode = null }
        })
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        addNewAndHelpMenu(menu, if (isPhone) "Nouveau" else "Nouveau groupe")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_NEW) { open(null); return true }
        if (item.itemId == MENU_HELP) { showHelp("Groupes", listOf(
            "« ＋ Nouveau » en haut : ajouter un groupe dans lequel vous jouez.",
            "Appui sur un groupe : sa fiche (photo, logo, note, statut, tarifs demandés, membres, concerts joués).",
            "Dans un concert, « 🎸 Groupe(s) » permet de choisir un ou plusieurs groupes ; leurs tarifs sont proposés pour le cachet.",
            "Les groupes inactifs restent visibles, grisés et en bas ; filtre Tous / Actifs / Inactifs.",
            "Appui long : sélection multiple pour supprimer.")); return true }
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        /** « 200 – 450 € » d'après les tarifs du groupe. */
        fun rateRange(b: Band): String? {
            val a = b.rates.mapNotNull { it.amount }
            if (a.isEmpty()) return null
            val lo = a.minOrNull()!!; val hi = a.maxOrNull()!!
            return if (lo == hi) Concerts.money(lo) else Concerts.money(lo).removeSuffix(" €") + " – " + Concerts.money(hi)
        }

        /** « 4 membres : Manu (guitare), Julie (chant)… » */
        fun membersSummary(b: Band): String {
            if (b.members.isEmpty()) return ""
            val n = b.members.size
            return "👥 $n membre" + (if (n > 1) "s" else "") + " : " +
                b.members.take(4).joinToString(", ") { it.name + if (it.instrument.isNotBlank()) " (${it.instrument})" else "" } +
                if (n > 4) "…" else ""
        }
    }
}
