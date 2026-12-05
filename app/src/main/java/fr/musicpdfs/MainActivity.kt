package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Module Setlists : la liste des setlists. */
class MainActivity : Activity() {
    private lateinit var adapter: SimpleAdapter<Setlist>
    private lateinit var list: ListView
    private lateinit var libraryButton: android.widget.Button
    private var query = ""
    private var shown: List<Setlist> = emptyList()
    private var actionMode: ActionMode? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        TextIndex.indexMissing(this) // PDF importés avant la recherche dans le texte
        title = "Mes setlists"
        actionBar?.subtitle = "MusicManu v" + appVersion().substringBefore(" ")
        setupActionBar(true)

        libraryButton = actionButton("📚 Bibliothèque") { startActivity(Intent(this, LibraryActivity::class.java)) }

        adapter = SimpleAdapter({ shown }) { convert, s, _ -> row(convert, s) }
        list = styledList()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> open(shown[pos]) }
        setupMultiSelect()

        val empty = hint("Aucune setlist.\n\nAjoutez d'abord vos PDF et images dans la Bibliothèque, puis créez une setlist avec « ＋ Nouvelle » en haut.")
        list.emptyView = empty

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(buttonRow(libraryButton))
            addView(padded(searchBox("Rechercher une setlist…") { q -> query = q; actionMode?.finish(); refresh() }))
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_poultries_hand)
        libraryButton.text = "📚 Bibliothèque (${Store.librarySongs().size})"
        refresh()
    }

    private fun refresh() {
        shown = Store.setlists.filter { matches(it.name, query) }
        adapter.notifyDataSetChanged()
    }

    /** ▶ : lance directement la lecture de la setlist (comme « Lire » dans le détail). */
    private fun play(s: Setlist) {
        val ids = s.songIds.filter { Store.song(it) != null }
        if (ids.isEmpty()) { toast("Cette setlist est vide."); return }
        startActivity(Intent(this, ViewerActivity::class.java)
            .putExtra(ViewerActivity.EXTRA_IDS, ids.toTypedArray())
            .putExtra(ViewerActivity.EXTRA_TITLE, s.name))
    }

    private fun row(convert: View?, s: Setlist): View {
        val shell = (convert as? FrameLayout) ?: run {
            val texts = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleText(18f))
                addView(subText().apply { setPadding(0, dp(4), 0, 0) })
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(14), dp(14), dp(10), dp(14))
                val bs = if (isPhone) 46 else 54
                addView(TextView(context).apply {                  // 0 : ▶ lire directement
                    text = "▶"; gravity = Gravity.CENTER; setTextColor(0xFFFFFFFF.toInt())
                    setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, if (isPhone) 20f else 24f)
                    background = roundRect(0xFFD32F2F.toInt(), RED_DARK, bs / 2, 1)
                    isFocusable = false
                    helpTip("Lire la setlist")
                }, LinearLayout.LayoutParams(dp(bs), dp(bs)).apply { rightMargin = dp(14) })
                addView(texts, LinearLayout.LayoutParams(0, -2, 1f))
                addView(thumbStrip()) // début du premier titre / fin du dernier
                addView(TextView(context).apply {
                    text = "›"; textSize = 30f; setTextColor(0xFFD0D0D0.toInt()); setPadding(dp(8), 0, dp(6), dp(4))
                })
            }
            cardShell(card, 5)
        }
        val texts = (shell.getChildAt(0) as LinearLayout).getChildAt(1) as LinearLayout
        (texts.getChildAt(0) as TextView).text = s.name
        val songs = s.songIds.mapNotNull { Store.song(it) }
        fillThumbStrip((shell.getChildAt(0) as LinearLayout).getChildAt(2) as LinearLayout, songs.firstOrNull(), songs.lastOrNull())
        (shell.getChildAt(0) as LinearLayout).getChildAt(0).setOnClickListener { play(s) }
        (texts.getChildAt(1) as TextView).text = pagesLabel(s.songIds.size) + "  •  " + kindsSummary(s.songIds) + "  •  " + setlistSize(s.songIds)
        return shell
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        addNewAndHelpMenu(menu, if (isPhone) "＋ Nouvelle" else "＋ Nouvelle setlist")
        addSettingsMenu(menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (handleSettingsMenu(item)) return true
        if (item.itemId == MENU_NEW) { createSetlist(); return true }
        if (item.itemId == MENU_HELP) { showHelp("Setlists", listOf(
            "« ＋ Nouvelle » en haut : créer une setlist, puis y ajouter des titres de la bibliothèque.",
            "« 📚 Bibliothèque » : tous vos PDF et images (import, tags, pages, compression…).",
            "▶ au début d'une ligne : lancer directement la lecture de la setlist.",
            "Appui sur une setlist : ouvrir le détail (ordre, 3 affichages ▦, export PDF, lecture).",
            "Appui long : sélection multiple pour renommer, dupliquer, partager ou supprimer.")); return true }
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun open(s: Setlist) {
        startActivity(Intent(this, SetlistActivity::class.java).putExtra(SetlistActivity.EXTRA_ID, s.id))
    }

    private fun createSetlist() {
        val today = SimpleDateFormat("d MMMM yyyy", Locale.FRENCH).format(Date())
        askText("Nouvelle setlist", "Setlist du $today", "Créer") { name ->
            open(Store.createSetlist(name))
        }
    }

    // ---------- Sélection multiple ----------

    private fun selected(): List<Setlist> {
        val checked = list.checkedItemPositions
        return (0 until shown.size).filter { checked.get(it) }.map { shown[it] }
    }

    private fun setupMultiSelect() {
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE_MODAL
        list.setMultiChoiceModeListener(object : AbsListView.MultiChoiceModeListener {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                actionMode = mode
                menu.add(0, 1, 0, "Tout").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
                menu.add(0, 2, 0, "Renommer").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                menu.add(0, 3, 0, "Dupliquer").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                menu.add(0, 5, 0, "Partager").setIcon(ShareIconDrawable(this@MainActivity)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 4, 0, "🗑 Supprimer").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                val one = list.checkedItemCount == 1
                menu.findItem(2).isVisible = one
                menu.findItem(3).isVisible = one
                menu.findItem(5).isVisible = one
                return true
            }

            override fun onItemCheckedStateChanged(mode: ActionMode, position: Int, id: Long, checked: Boolean) {
                mode.title = "${list.checkedItemCount} sélectionnée(s)"
                mode.invalidate()
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val sel = selected()
                when (item.itemId) {
                    1 -> for (i in 0 until shown.size) list.setItemChecked(i, true)
                    2 -> sel.firstOrNull()?.let { s ->
                        mode.finish()
                        askText("Renommer", s.name, "OK") { s.name = it; Store.saveSetlist(s); refresh() }
                    }
                    5 -> sel.firstOrNull()?.let { s -> mode.finish(); Sharing.shareSetlist(this@MainActivity, s) }
                    3 -> sel.firstOrNull()?.let { s ->
                        mode.finish()
                        askText("Dupliquer", s.name + " (copie)", "OK") { Store.duplicateSetlist(s, it); refresh() }
                    }
                    4 -> if (sel.isNotEmpty()) {
                        val names = sel.take(8).joinToString("\n") { "• " + it.name } + if (sel.size > 8) "\n…" else ""
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle("Supprimer ${sel.size} setlist(s) ?")
                            .setMessage("$names\n\nLes PDF et images restent dans la bibliothèque. Les versions modifiées pour ces setlists seront supprimées.")
                            .setPositiveButton("Supprimer") { _, _ ->
                                sel.forEach { Store.deleteSetlist(it.id) }
                                mode.finish(); refresh()
                            }
                            .setNegativeButton("Annuler", null)
                            .show()
                    }
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) { actionMode = null }
        })
    }
}
