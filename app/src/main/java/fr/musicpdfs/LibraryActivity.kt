package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.view.ActionMode
import android.view.View
import android.view.Menu
import android.view.MenuItem
import android.widget.AbsListView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File

/** La bibliothèque : tous les documents (PDF et images) enregistrés dans l'application. */
class LibraryActivity : Activity() {
    private lateinit var adapter: android.widget.BaseAdapter
    private lateinit var list: ListView
    private lateinit var empty: TextView
    private var shown: List<Song> = emptyList()          // documents filtrés
    private var entries: List<Entry> = emptyList()       // lignes affichées (avec titres de groupe)
    private var tagFilter: Set<String> = emptySet()     // vide = tous ; NO_TAG = « sans tag »
    private var grouped = false
    private val collapsed = HashSet<String>()            // groupes repliés (affichage par tag)
    private lateinit var foldChip: TextView
    private lateinit var tagChip: TextView
    private lateinit var viewChip: TextView

    /** Une ligne : un document, ou un titre de groupe (affichage par tag). */
    private class Entry(val song: Song?, val header: CharSequence?, val group: String? = null)
    private var query = ""
    private var filter = KindFilter.ALL
    private var actionMode: ActionMode? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setupActionBar(true)

        grouped = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("library_grouped", false)
        collapsed.addAll(getSharedPreferences("settings", MODE_PRIVATE).getStringSet("library_collapsed", emptySet()) ?: emptySet())
        adapter = object : android.widget.BaseAdapter() {
            override fun getCount() = entries.size
            override fun getItem(position: Int) = entries[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getViewTypeCount() = 2
            override fun getItemViewType(position: Int) = if (entries[position].song != null) 0 else 1
            override fun isEnabled(position: Int) = entries[position].song != null
            override fun getView(position: Int, convertView: android.view.View?, parent: android.view.ViewGroup?): android.view.View {
                val e = entries[position]
                if (e.song != null) return docRow(convertView, e.song, { actions(it) }, thumbs = true)
                // Titre de groupe : appui = replier / déplier
                val h = (convertView as? TextView) ?: titleText(17f).apply {
                    setTextColor(RED); setPadding(dp(16), dp(14), dp(16), dp(8))
                }
                val open = e.group !in collapsed
                h.text = android.text.SpannableStringBuilder(if (open) "▾  " else "▸  ").append(e.header)
                h.setOnClickListener {
                    val g = e.group ?: return@setOnClickListener
                    if (!collapsed.remove(g)) collapsed.add(g)
                    saveCollapsed(); refresh()
                }
                return h
            }
        }
        list = styledList()
        list.adapter = adapter
        enableFastScroll(list)
        list.setOnItemClickListener { _, _, pos, _ -> entries[pos].song?.let { preview(it) } }
        setupMultiSelect()

        empty = hint(NOTHING)
        list.emptyView = empty

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(buttonRow(
                actionButton("＋ Importer", primary = true) { pickDocs() },
                actionButton("✎ Créer une page") { createPage() }
            ))
            addView(padded(searchBox("Rechercher un document…") { q -> query = q; refresh() }, top = 2))
            addView(filterBar())
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(BottomNav.under(this, root, BottomNav.SETLISTS))
        applyBackground(R.drawable.logo_poultries_rooster)
        refresh()
    }

    override fun onNavigateUp(): Boolean { finish(); return true }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        addNewAndHelpMenu(menu, null)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_HELP) { showHelp("Bibliothèque", listOf(
            "« ＋ Importer » : ajouter des PDF ou des images (plusieurs à la fois).  « ✎ Créer une page » : une page de texte (fond de couleur, image), ou une page d'ambiance qui change l'éclairage quand on y arrive. « Toutes mes lumières » en crée une pour chaque lumière enregistrée.",
            "Appui sur un document : aperçu.",
            "⋮ sur une ligne : tags, modifier les pages, compresser, partager, noter, renommer, supprimer.",
            "Appui long : sélection multiple (durée, tags, renommer, supprimer…). « ⏱ » en haut : la durée du titre, ou de chaque titre coché, l'un après l'autre.",
            "Filtres sous la recherche : type (PDF / images / pages d'ambiance), tags, regroupement et affichage.")); return true }
        return super.onOptionsItemSelected(item)
    }

    override fun onResume() {
        super.onResume()
        refresh() // une copie a pu être créée par l'éditeur de pages
    }

    private fun refresh() {
        actionMode?.finish()
        empty.text = if (filter == KindFilter.LIGHT && query.isBlank() && tagFilter.isEmpty()) "Aucune page d'ambiance.\n\n« Créer une page » › « Toutes mes lumières » en fait une pour chaque ambiance, scénario et enchaînement." else NOTHING
        // tags supprimés entre-temps dans les Réglages
        val groups = Store.tags.map { it.id } + NO_TAG
        tagFilter = tagFilter.intersect(groups.toSet()); collapsed.retainAll(groups.toSet())
        val all = Store.sortedSongs()
        shown = all.filter { s ->
            val tags = Store.tagIdsOf(s.id)
            filter.accepts(s) &&
                matches(s.title + " " + Store.tagsOf(s.id).joinToString(" ") { it.label }, query) &&
                (tagFilter.isEmpty() || tags.any { it in tagFilter } || (NO_TAG in tagFilter && tags.isEmpty()))
        }
        entries = if (!grouped) shown.map { Entry(it, null) } else {
            val out = ArrayList<Entry>()
            for (t in Store.tags) {
                if (tagFilter.isNotEmpty() && t.id !in tagFilter) continue
                val inTag = shown.filter { t.id in Store.tagIdsOf(it.id) }
                if (inTag.isEmpty()) continue
                out.add(Entry(null, android.text.SpannableStringBuilder(Tags.text(this, t, 17f)).append("  (${inTag.size})"), t.id))
                if (t.id !in collapsed) inTag.forEach { out.add(Entry(it, null)) }
            }
            val none = shown.filter { Store.tagIdsOf(it.id).isEmpty() }
            if (none.isNotEmpty()) {
                out.add(Entry(null, "Sans tag  (${none.size})", NO_TAG))
                if (NO_TAG !in collapsed) none.forEach { out.add(Entry(it, null)) }
            }
            out
        }
        styleChip(tagChip, tagFilter.isNotEmpty())
        tagChip.text = if (isPhone) (if (tagFilter.isEmpty()) "🏷 ▾" else "🏷 ${tagFilter.size} ▾")
                       else (if (tagFilter.isEmpty()) "🏷 Tags ▾" else "🏷 Tags (${tagFilter.size}) ▾")
        viewChip.text = if (isPhone) (if (grouped) "▤" else "☰") else (if (grouped) "▤ Par tag" else "☰ Liste")
        foldChip.visibility = if (grouped) View.VISIBLE else View.GONE
        val allFolded = collapsed.size >= Store.tags.size + 1
        foldChip.text = if (allFolded) "⊞" else "⊟"
        foldChip.helpTip(if (allFolded) "Tout déplier" else "Tout replier")
        title = "Bibliothèque (${all.size})"
        actionBar?.subtitle = if (shown.size == all.size) kindsSummary(all.map { it.id })
                              else "${shown.size} affiché(s) sur ${all.size}"
        adapter.notifyDataSetChanged()
    }

    /**
     * Barre sous la recherche :
     *  [Tous | PDF | Images]  ┆  [🏷 Tags ▾]  ……  [☰ Liste]
     *  filtres de type groupés, filtre de tags à part, mode d'affichage tout à droite.
     */
    private fun filterBar(): LinearLayout {
        val filters = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(android.view.Gravity.CENTER_VERTICAL)
            // groupe « type de document » dans un cadre commun
            addView(kindChips { filter = it; refresh() }.apply {
                setPadding(dp(4), dp(4), dp(0), dp(4))
                setGravity(android.view.Gravity.CENTER_VERTICAL)
                background = panel(20)
            })
            // séparateur
            addView(View(context).apply { setBackgroundColor(0xFF555555.toInt()) },
                LinearLayout.LayoutParams(dp(1), dp(26)).apply { val m = if (isPhone) 6 else 10; leftMargin = dp(m); rightMargin = dp(m) })
            tagChip = filterChip("🏷 Tags ▾") { chooseTags() }.apply { if (isPhone) setPadding(dp(10), dp(6), dp(10), dp(6)) }
            addView(tagChip)
        }
        viewChip = IconText(this).apply {
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
            setTextColor(TEXT_COLOR)
            setPadding(dp(if (isPhone) 9 else 12), dp(6), dp(if (isPhone) 9 else 12), dp(6))
            background = buttonBackground(false)
            setOnClickListener { grouped = !grouped; saveGrouped(); refresh() }
            helpTip("Affichage : liste simple ou groupé par tag")
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(android.view.Gravity.CENTER_VERTICAL)
            setPadding(dp(if (isPhone) 6 else 10), dp(4), dp(if (isPhone) 6 else 10), dp(4))
            addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(filters)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            foldChip = IconText(context).apply {
                setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17f)
                setTextColor(TEXT_COLOR)
                setPadding(dp(10), dp(2), dp(10), dp(2))
                background = buttonBackground(false)
                setOnClickListener {
                    val groups = Store.tags.map { it.id } + NO_TAG
                    if (collapsed.size >= groups.size) collapsed.clear() else collapsed.addAll(groups)
                    saveCollapsed(); refresh()
                }
            }
            addView(foldChip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            if (!isPhone) addView(smallHint("Affichage").apply { setPadding(dp(8), 0, dp(6), 0) })
            addView(viewChip, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(if (isPhone) 6 else 0) })
        }
    }

    private fun saveCollapsed() =
        getSharedPreferences("settings", MODE_PRIVATE).edit().putStringSet("library_collapsed", HashSet(collapsed)).apply()

    private fun saveGrouped() =
        getSharedPreferences("settings", MODE_PRIVATE).edit().putBoolean("library_grouped", grouped).apply()

    private fun filterChip(label: String, onClick: () -> Unit) = IconText(this).apply {
        text = label
        setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14f)
        setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
        setPadding(dp(14), dp(6), dp(14), dp(6))
        setOnClickListener { onClick() }
    }

    private fun styleChip(c: TextView, active: Boolean) {
        c.setTextColor(if (active) TEXT_COLOR else SUB_COLOR)
        c.background = chipBackground(active)
    }

    /** Choix des tags à afficher (plusieurs possibles), + « Sans tag ». */
    private fun chooseTags() {
        if (Store.tags.isEmpty()) {
            AlertDialog.Builder(this)
                .setMessage("Aucun tag pour l'instant. Créez vos tags dans les Réglages (section « Tags »), puis attribuez-les avec ⋮ sur chaque document.")
                .setPositiveButton("Ouvrir les Réglages") { _, _ -> startActivity(Intent(this, SettingsActivity::class.java)) }
                .setNegativeButton("Annuler", null).show()
            return
        }
        val ids = Store.tags.map { it.id } + NO_TAG
        val labels: List<CharSequence> = Store.tags.map { Tags.text(this, it) } + "Sans tag"
        val checked = BooleanArray(ids.size) { ids[it] in tagFilter }
        AlertDialog.Builder(this)
            .setTitle("Afficher les tags")
            .setMultiChoiceItems(labels.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("OK") { _, _ -> tagFilter = ids.filterIndexed { i, _ -> checked[i] }.toSet(); refresh() }
            .setNeutralButton("Tous") { _, _ -> tagFilter = emptySet(); refresh() }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun createPage() {
        AlertDialog.Builder(this).setTitle("Créer une page")
            .setItems(arrayOf("💡  Page d'ambiance : change l'éclairage quand on y arrive", "✨  Toutes mes lumières : une page pour chaque ambiance, scénario et enchaînement",
                "📝  Page de texte, avec un fond de couleur au choix")) { _, w ->
                if (w == 1) { AmbiancePages.askAll(this) { refresh() }; return@setItems }
                startActivity(Intent(this, PageDesignerActivity::class.java).putExtra(PageDesignerActivity.EXTRA_LIGHT, w == 0))
            }.show()
    }

    private fun preview(s: Song) {
        startActivity(
            Intent(this, ViewerActivity::class.java)
                .putExtra(ViewerActivity.EXTRA_IDS, arrayOf(s.id))
                .putExtra(ViewerActivity.EXTRA_TITLE, s.title)
        )
    }

    private fun actions(s: Song) {
        // En sélection multiple, ⋮ agit sur toutes les lignes cochées (+ celle-ci)
        val mode = actionMode
        if (mode != null) {
            val idx = entries.indexOfFirst { it.song?.id == s.id }
            if (idx >= 0 && !list.isItemChecked(idx)) list.setItemChecked(idx, true)
            val sel = selected()
            AlertDialog.Builder(this)
                .setTitle("${sel.size} document(s) sélectionné(s)")
                .setItems(arrayOf("🏷  Tags… (ajouter / retirer)", "🗜  Compresser (réduire la taille)", "🔗  Partager", "★  Noter (appréciation du public)", "🗑  Supprimer", "⏱  Durée…")) { _, w ->
                    when (w) {
                        3 -> rate(sel) { mode.finish(); refresh() }
                        0 -> Tags.assignMany(this, sel) { mode.finish(); refresh() }
                        1 -> compressSongs(sel) { mode.finish(); refresh() }
                        2 -> { Sharing.shareSongs(this, sel); mode.finish() }
                        4 -> deleteSongs(sel) { mode.finish() }
                        5 -> SetTime.askAll(this, sel) { refresh() }
                    }
                }
                .show()
            return
        }
        val items = ArrayList<Pair<String, () -> Unit>>()
        fun add(label: String, action: () -> Unit) { items.add(label to action) }
        add("👁  Aperçu") { preview(s) }
        if (!AmbiancePages.isAmbiance(s)) add("⏱  Durée du titre" + SetTime.secs(this, s).let { if (it > 0) " : " + SetTime.clock(it) else "" } + "…") { SetTime.askAll(this, listOf(s)) { refresh() } }
        add("🏷  Tags…") { Tags.assign(this, s) { refresh() } }
        if (s.isPdf) add("✎  Modifier le PDF (pages)") {
            val used = Store.setlistsLinkedTo(s.id).map { it.name }
            if (used.isEmpty()) editPages(this, s)
            else confirm("Ce document est utilisé dans : " + used.joinToString(", ") + ".\nLa modification s'y verra aussi (sauf pour les versions modifiées pour une setlist).", "Modifier") { editPages(this, s) }
        }
        add("✎  Renommer") { askText("Renommer", s.title, "OK") { s.title = it; Store.saveSong(s); refresh() } }
        add("🗑  Supprimer") { deleteSongs(listOf(s)) }
        add("🗜  Compresser (réduire la taille)") { compressSongs(listOf(s)) { refresh() } }
        add("🔗  Partager") { Sharing.shareSongs(this, listOf(s)) }
        add("★  Noter (appréciation du public)") { rate(listOf(s)) { refresh() } }
        add("📺  Paroles pour la télé…") { Projection.openEditor(this, s) }
        add("💡  Lumières (ambiances DMX)…") { Lights.openEditor(this, s) }
        add(tempoMenuLabel(s)) { tempoFromMenu(s) }
        add("🔊  Pédale de sons (piste à jouer)…") { SoundCue.edit(this, s) { refresh() } }
        add("📻  Ampli (rig à mettre)…") { AmpRig.edit(this, s) { refresh() } }
        add("🎸  Accordage et pédale Drop…") { Tuning.edit(this, s) { refresh() } }
        AlertDialog.Builder(this).setTitle(s.title)
            .setItems(items.map { it.first }.toTypedArray()) { _, w -> items[w].second() }
            .show()
    }

    /** Note de 1 à 5 étoiles (appréciation du public), pour un ou plusieurs titres. */
    private fun rate(songs: List<Song>, after: () -> Unit) {
        var r = if (songs.size == 1) songs[0].rating else 0
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setGravity(android.view.Gravity.CENTER); setPadding(0, dp(16), 0, dp(8)) }
        fun draw() { for (i in 0 until 5) (row.getChildAt(i) as TextView).apply { text = if (i < r) "★" else "☆"; setTextColor(if (i < r) 0xFFFFC107.toInt() else 0xFF888888.toInt()) } }
        for (i in 1..5) row.addView(IconText(this).apply {
            textSize = 40f; setPadding(dp(6), 0, dp(6), 0)
            setOnClickListener { r = if (r == i) 0 else i; draw() }
        })
        draw()
        AlertDialog.Builder(this)
            .setTitle(if (songs.size == 1) songs[0].title else "${songs.size} titres")
            .setMessage("Appréciation du public :")
            .setView(row)
            .setPositiveButton("OK") { _, _ -> songs.forEach { it.rating = r; Store.saveSong(it) }; after() }
            .setNeutralButton("Effacer") { _, _ -> songs.forEach { it.rating = 0; Store.saveSong(it) }; after() }
            .setNegativeButton("Annuler", null).show()
    }

    private fun deleteSongs(songs: List<Song>, after: () -> Unit = {}) {
        val ids = songs.map { it.id }.toSet()
        val used = Store.setlists.filter { sl -> sl.songIds.any { it in ids } }.map { it.name }
        val names = songs.take(8).joinToString("\n") { "• " + it.title } + if (songs.size > 8) "\n…" else ""
        val copies = songs.sumOf { Store.localCopiesOf(it.id).size }
        val extra = (if (used.isEmpty()) "" else "\n\nIls seront aussi retirés de : " + used.joinToString(", ")) +
            (if (copies == 0) "" else "\n\nLes $copies version(s) modifiée(s) pour une setlist sont conservées dans leur setlist.")
        AlertDialog.Builder(this)
            .setTitle("Supprimer ${songs.size} document(s) ?")
            .setMessage(names + extra)
            .setPositiveButton("Supprimer") { _, _ ->
                songs.forEach { Store.deleteSong(it.id) }
                after(); refresh()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    // ---------- Sélection multiple ----------

    private fun selected(): List<Song> {
        val checked = list.checkedItemPositions
        return (0 until entries.size).filter { checked.get(it) }.mapNotNull { entries[it].song }.distinctBy { it.id }
    }

    private fun setupMultiSelect() {
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE_MODAL
        list.setMultiChoiceModeListener(object : AbsListView.MultiChoiceModeListener {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                actionMode = mode
                menu.add(0, 1, 0, "Tout sélectionner").setIcon(icon(R.drawable.ic_select_all)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 5, 0, "Durée").setIcon(icon(R.drawable.ic_timer, 0xFFFB923C.toInt())).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 2, 0, "Renommer").setIcon(icon(R.drawable.ic_pencil)).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
                menu.add(0, 4, 0, "Tags").setIcon(icon(R.drawable.ic_tag)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 3, 0, "Supprimer").setIcon(icon(R.drawable.ic_trash)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                return true
            }

            override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
                menu.findItem(2).isVisible = list.checkedItemCount == 1
                return true
            }

            override fun onItemCheckedStateChanged(mode: ActionMode, position: Int, id: Long, checked: Boolean) {
                mode.title = list.checkedItemCount.let { if (isPhone) "$it" else "$it sélectionné(s)" } // téléphone : la place va aux icônes
                mode.invalidate()
            }

            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val sel = selected()
                when (item.itemId) {
                    1 -> for (i in 0 until entries.size) if (entries[i].song != null) list.setItemChecked(i, true)
                    2 -> sel.firstOrNull()?.let { s ->
                        mode.finish()
                        askText("Renommer", s.title, "OK") { s.title = it; Store.saveSong(s); refresh() }
                    }
                    3 -> if (sel.isNotEmpty()) deleteSongs(sel) { mode.finish() }
                    5 -> if (sel.isNotEmpty()) SetTime.askAll(this@LibraryActivity, sel) { refresh() }
                    4 -> if (sel.isNotEmpty()) Tags.assignMany(this@LibraryActivity, sel) { mode.finish(); refresh() }
                }
                return true
            }

            override fun onDestroyActionMode(mode: ActionMode) { actionMode = null }
        })
    }

    // ---------- Import ----------

    private fun pickDocs() {
        AlertDialog.Builder(this)
            .setTitle("Importer")
            .setItems(arrayOf(
                "📄  Choisir des fichiers (PDF, images)",
                "📁  Importer tout un dossier (ex : Download / paroles)"
            )) { _, which -> if (which == 0) pickFiles() else pickFolder() }
            .show()
    }

    private fun pickFiles() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, Docs.MIME_TYPES)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            .showAllStorage()
        startActivityForResult(i, REQ_IMPORT)
    }

    /** Choix d'un dossier : tous ses PDF et images (sous-dossiers compris) sont importés. */
    private fun pickFolder() {
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).showAllStorage(), REQ_FOLDER)
    }

    private fun importFolder(tree: Uri) {
        val progress = ProgressDialog(this).apply { setMessage("Lecture du dossier…"); setCancelable(false); show() }
        Thread {
            val found = ArrayList<Uri>()
            try {
                listFolder(tree, DocumentsContract.getTreeDocumentId(tree), found, 0)
            } catch (e: Exception) { }
            runOnUiThread {
                progress.dismiss()
                if (found.isEmpty()) {
                    AlertDialog.Builder(this).setTitle("Dossier vide")
                        .setMessage("Aucun PDF ni image (PNG, JPEG, WebP) trouvé dans ce dossier.")
                        .setPositiveButton("OK", null).show()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("Importer ${found.size} fichier(s) ?")
                        .setMessage("Si un document du même nom existe déjà, l'app vous demandera quoi faire.")
                        .setPositiveButton("Importer") { _, _ -> importAll(found) }
                        .setNegativeButton("Annuler", null).show()
                }
            }
        }.start()
    }

    private fun listFolder(tree: Uri, docId: String, out: MutableList<Uri>, depth: Int) {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId)
        val cols = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0); val name = c.getString(1) ?: ""; val mime = c.getString(2)
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    if (depth < 5) listFolder(tree, id, out, depth + 1)
                } else if (Docs.kindFor(mime, name) != null) {
                    out.add(DocumentsContract.buildDocumentUriUsingTree(tree, id))
                }
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_FOLDER && resultCode == RESULT_OK) { data?.data?.let { importFolder(it) }; return }
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK || data == null) return
        val uris = mutableListOf<Uri>()
        val clip = data.clipData
        if (clip != null) for (k in 0 until clip.itemCount) uris.add(clip.getItemAt(k).uri)
        else data.data?.let { uris.add(it) }
        if (uris.isNotEmpty()) importAll(uris)
    }

    private fun importAll(uris: List<Uri>) {
        val progress = ProgressDialog(this).apply {
            setTitle("Import en cours…")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            max = uris.size
            setCancelable(false)
            show()
        }
        Thread {
            var added = 0; var replaced = 0; var skipped = 0
            var savedBytes = 0L
            val compress = Compressor.importEnabled(this)
            var remembered: Choice? = null
            val failed = mutableListOf<String>()
            uris.forEachIndexed { idx, uri ->
                val name = displayName(uri)
                val kind = Docs.kindFor(try { contentResolver.getType(uri) } catch (e: Exception) { null }, name)
                val title = Docs.titleFrom(name)
                val tmp = File(cacheDir, "import.tmp")
                val ok = kind != null && try {
                    contentResolver.openInputStream(uri)!!.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                    if (kind == "pdf") isValidPdf(tmp) else Docs.isValidImage(tmp)
                } catch (e: Exception) { false }
                if (ok && kind != null && compress) {
                    runOnUiThread { progress.setMessage("Compression : $name") }
                    val r = Compressor.compressFile(this, tmp, kind)
                    savedBytes += r.saved
                }
                if (ok && kind != null) {
                    // Même nom et même type : on demande quoi faire
                    var existing = runOnUiThreadBlocking { Store.findSame(title, kind) }
                    var finalTitle = title
                    var skip = false
                    if (existing != null) {
                        val choice = remembered ?: askConflict(title, kind, uris.size > 1)
                        when (choice.action) {
                            Conflict.OVERWRITE -> {}
                            Conflict.SKIP -> skip = true
                            Conflict.RENAME -> {
                                finalTitle = choice.newName ?: runOnUiThreadBlocking { freeName(title, kind) }
                                existing = null
                            }
                        }
                        if (choice.applyToAll) remembered = Choice(choice.action, null, true)
                    }
                    if (skip) {
                        tmp.delete(); skipped++
                    } else {
                        val song = existing ?: Song(Store.newId(), finalTitle, kind)
                        val dest = Store.file(song)
                        dest.delete()
                        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
                        runOnUiThreadBlocking { Store.saveSong(song); Store.clearText(song.id) }
                        if (existing != null) replaced++ else added++
                    }
                } else {
                    tmp.delete(); failed.add(name)
                }
                runOnUiThread { progress.progress = idx + 1 }
            }
            runOnUiThread {
                progress.dismiss()
                refresh()
                TextIndex.indexMissing(this) // lecture du texte des nouveaux PDF, en arrière-plan
                val msg = StringBuilder("$added ajouté(s)")
                if (replaced > 0) msg.append(", $replaced remplacé(s)")
                if (skipped > 0) msg.append(", $skipped ignoré(s)")
                if (savedBytes > 0) msg.append("\n\n🗜 Compression : ${Compressor.mo(savedBytes)} gagnés.")
                if (failed.isNotEmpty()) msg.append("\n\nIgnorés (illisibles ou type non pris en charge) : ").append(failed.joinToString(", "))
                AlertDialog.Builder(this).setTitle("Import terminé").setMessage(msg).setPositiveButton("OK", null).show()
            }
        }.start()
    }

    private enum class Conflict { OVERWRITE, RENAME, SKIP }
    private class Choice(val action: Conflict, val newName: String?, val applyToAll: Boolean)

    /** Premier nom libre : « Titre (2) », « Titre (3) »… */
    private fun freeName(title: String, kind: String): String {
        var n = 2
        while (Store.findSame("$title ($n)", kind) != null) n++
        return "$title ($n)"
    }

    /**
     * Un document du même nom existe déjà : écraser, garder les deux (nouveau nom) ou ignorer.
     * Appelé depuis le thread d'import, qui attend la réponse.
     */
    private fun askConflict(title: String, kind: String, several: Boolean): Choice {
        val lock = Object()
        var result: Choice? = null
        runOnUiThread {
            val nameInput = android.widget.EditText(this).apply {
                setText(freeName(title, kind)); setSingleLine(); selectAll()
            }
            val all = android.widget.CheckBox(this).apply { text = "Faire pareil pour les suivants" }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(8), dp(20), 0)
                addView(smallHint("Nouveau nom (si vous gardez les deux) :").apply { gravity = android.view.Gravity.START })
                addView(nameInput)
                if (several) addView(all)
            }
            fun answer(c: Conflict) {
                val name = nameInput.text.toString().trim()
                val newName = if (c == Conflict.RENAME && name.isNotEmpty() && !all.isChecked) name else null
                synchronized(lock) { result = Choice(c, newName, all.isChecked); lock.notifyAll() }
            }
            AlertDialog.Builder(this)
                .setTitle("« $title » existe déjà (${kind.uppercase()})")
                .setView(box)
                .setCancelable(false)
                .setPositiveButton("Écraser") { _, _ -> answer(Conflict.OVERWRITE) }
                .setNeutralButton("Ignorer") { _, _ -> answer(Conflict.SKIP) }
                .setNegativeButton("Garder les deux") { _, _ -> answer(Conflict.RENAME) }
                .show()
        }
        synchronized(lock) { while (result == null) lock.wait() }
        return result!!
    }

    private fun <T> runOnUiThreadBlocking(block: () -> T): T {
        val lock = Object()
        var result: Any? = null
        var done = false
        runOnUiThread {
            result = block()
            synchronized(lock) { done = true; lock.notifyAll() }
        }
        synchronized(lock) { while (!done) lock.wait() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private fun displayName(uri: Uri): String {
        try {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst() && !c.isNull(0)) return c.getString(0)
            }
        } catch (e: Exception) { }
        return uri.lastPathSegment?.substringAfterLast('/') ?: "Sans titre"
    }

    private fun isValidPdf(f: File): Boolean = try {
        val pfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
        val r = PdfRenderer(pfd)
        val n = r.pageCount
        r.close()
        n > 0
    } catch (e: Exception) { false }

    companion object {
        private const val NOTHING = "Rien à afficher.\n\nAppuyez sur « Importer » pour choisir des PDF ou des images (PNG, JPEG) sur la tablette. Vous pouvez en sélectionner plusieurs à la fois."
        private const val NO_TAG = "__sans_tag__"
        private const val REQ_IMPORT = 1
        private const val REQ_FOLDER = 5
    }
}
