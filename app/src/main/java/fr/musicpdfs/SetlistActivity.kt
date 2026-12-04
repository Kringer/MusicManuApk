package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.graphics.drawable.GradientDrawable
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Une setlist : choix des titres, ordre par glisser-déposer, lecture et export. */
class SetlistActivity : Activity() {
    private lateinit var setlist: Setlist
    private lateinit var list: DragListView
    private lateinit var adapter: SimpleAdapter<String>

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setlist = Store.setlist(intent.getStringExtra(EXTRA_ID)) ?: run { finish(); return }
        setupActionBar(true)

        list = DragListView(this).apply { styleList(this) }
        adapter = SimpleAdapter({ setlist.songIds }) { convert, songId, pos -> row(convert, songId, pos) }
        list.adapter = adapter
        list.onMove = { from, to ->
            val id = setlist.songIds.removeAt(from)
            setlist.songIds.add(to, id)
            adapter.notifyDataSetChanged()
        }
        list.onDrop = { Store.saveSetlist(setlist) }

        val empty = hint("Aucun titre.\n\nAppuyez sur « Ajouter » pour choisir des PDF ou des images de la bibliothèque.")
        list.emptyView = empty

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(buttonRow(
                actionButton("＋ Ajouter") { addSongs() },
                actionButton("▶ Lire") { play(0) },
                actionButton("📄 Exporter PDF", primary = true) { pickExport() }
            ))
            addView(smallHint("⇅  Glissez ≡ pour changer l'ordre  •  appui : lire à partir de ce titre  •  appui long : aperçu / modifier le PDF"))
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
        list.setOnItemClickListener { _, _, pos, _ -> play(pos) }
        list.setOnItemLongClickListener { _, _, pos, _ -> rowMenu(pos); true }
        refreshTitle()
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_headless_cross)
        // Un titre a pu être supprimé de la bibliothèque entre-temps
        adapter.notifyDataSetChanged()
        refreshTitle()
    }

    private fun refreshTitle() {
        title = setlist.name
        actionBar?.subtitle = pagesLabel(setlist.songIds.size) + "  •  " + kindsSummary(setlist.songIds) + "  •  " + setlistSize(setlist.songIds)
    }

    private fun row(convert: View?, songId: String, pos: Int): View {
        val shell = (convert as? FrameLayout) ?: run {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                addView(TextView(context).apply {             // 0 : numéro, bloc rouge à gauche
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(TEXT_COLOR)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(RED_TINT)
                        val r = dpf(12f)
                        setCornerRadii(floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r))
                    }
                }, LinearLayout.LayoutParams(dp(46), -1).apply { rightMargin = dp(12) })
                addView(ImageView(context), LinearLayout.LayoutParams(dp(22), dp(28)).apply { rightMargin = dp(12) }) // 1 : type
                addView(titleText(17f).apply { setPadding(0, dp(16), 0, dp(16)) }, LinearLayout.LayoutParams(0, -2, 1f)) // 2 : titre
                addView(thumbStrip())                         // 3 : miniatures
                addView(TextView(context).apply {             // 4 : retirer
                    text = "✕"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setPadding(dp(12), dp(12), dp(12), dp(12))
                    setTextColor(0xFFBDBDBD.toInt())
                })
                addView(TextView(context).apply {             // 5 : poignée
                    text = "≡"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                    setPadding(dp(14), dp(2), dp(16), dp(4))
                    setTextColor(0xFFD0D0D0.toInt())
                })
            }
            cardShell(card, 4)
        }
        val card = shell.getChildAt(0) as LinearLayout
        val song = Store.song(songId)
        (card.getChildAt(0) as TextView).text = "${pos + 1}."
        (card.getChildAt(1) as ImageView).setImageDrawable(song?.let { DocIconDrawable(this, it.kind) })
        (card.getChildAt(2) as TextView).text = when {
            song == null -> "(document supprimé)"
            song.owner == setlist.id -> android.text.SpannableStringBuilder(titleWithSize(song.title, song)).apply {
                val st = length
                append("\n✎ modifié pour cette setlist")
                setSpan(android.text.style.RelativeSizeSpan(0.75f), st, length, 0)
                setSpan(android.text.style.ForegroundColorSpan(0xFFE0503C.toInt()), st, length, 0)
            }
            else -> titleWithSize(song.title, song)
        }
        fillThumbStrip(card.getChildAt(3) as LinearLayout, song, song)
        card.getChildAt(4).setOnClickListener {
            if (pos < setlist.songIds.size) {
                Store.removeFromSetlist(setlist, pos)
                adapter.notifyDataSetChanged()
                refreshTitle()
            }
        }
        card.getChildAt(5).setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) list.startDrag(pos)
            true
        }
        shell.isActivated = pos == list.dragPosition
        return shell
    }

    /** Appui long sur un titre : aperçu, modifier les pages, retirer. */
    private fun rowMenu(pos: Int) {
        val song = Store.song(setlist.songIds.getOrNull(pos) ?: return) ?: return
        val local = song.owner == setlist.id
        val origin = song.origin?.let { Store.song(it) }
        val labels = mutableListOf("👁  Aperçu", "▶  Lire à partir d'ici")
        val EDIT_HERE = "✎  Modifier pour cette setlist seulement"
        val EDIT_LOCAL = "✎  Modifier (version de cette setlist)"
        val EDIT_ALL = "✎  Modifier l'original (bibliothèque et toutes les setlists)"
        val REVERT = "↺  Revenir à la version de la bibliothèque"
        if (song.isPdf) {
            if (local) labels.add(EDIT_LOCAL) else { labels.add(EDIT_HERE); labels.add(EDIT_ALL) }
        }
        if (local && origin != null) labels.add(REVERT)
        val SHARE = "🔗  Partager ce titre"
        labels.add(SHARE)
        labels.add("✕  Retirer de la setlist")
        AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(labels.toTypedArray()) { _, w ->
                when (labels[w]) {
                    labels[0] -> startActivity(Intent(this, ViewerActivity::class.java)
                        .putExtra(ViewerActivity.EXTRA_IDS, arrayOf(song.id)).putExtra(ViewerActivity.EXTRA_TITLE, song.title))
                    labels[1] -> play(pos)
                    SHARE -> Sharing.shareSongs(this, listOf(song))
                    EDIT_LOCAL -> editPages(this, song)
                    EDIT_HERE -> Store.detach(setlist, pos)?.let { adapter.notifyDataSetChanged(); editPages(this, it) }
                    EDIT_ALL -> {
                        val others = Store.setlistsLinkedTo(song.id).filter { it.id != setlist.id }.map { it.name }
                        if (others.isEmpty()) editPages(this, song)
                        else confirm("La modification se verra aussi dans la bibliothèque et dans : " + others.joinToString(", ") + ".", "Modifier l'original") { editPages(this, song) }
                    }
                    REVERT -> confirm("Abandonner la version modifiée pour cette setlist et reprendre « ${origin?.title} » de la bibliothèque ?", "Revenir") {
                        Store.reattach(setlist, pos); adapter.notifyDataSetChanged()
                    }
                    else -> {
                        if (local) confirm("Retirer ce titre ? Sa version modifiée pour cette setlist sera supprimée.", "Retirer") {
                            Store.removeFromSetlist(setlist, pos); adapter.notifyDataSetChanged(); refreshTitle()
                        } else { Store.removeFromSetlist(setlist, pos); adapter.notifyDataSetChanged(); refreshTitle() }
                    }
                }
            }
            .show()
    }

    /** Fenêtre « Ajouter » : recherche + filtre PDF / images + cases à cocher. */
    private fun addSongs() {
        val usedOrigins = setlist.songIds.mapNotNull { Store.song(it)?.origin }.toSet()
        val available = Store.sortedSongs().filter { it.id !in setlist.songIds && it.id !in usedOrigins }
        if (available.isEmpty()) {
            toast(if (Store.songs.isEmpty()) "La bibliothèque est vide : importez d'abord des PDF ou des images." else "Tous les documents sont déjà dans cette setlist.")
            return
        }
        val chosen = LinkedHashSet<String>()
        var shown = available
        var query = ""
        var filter = KindFilter.ALL
        lateinit var counter: TextView
        val pickAdapter = SimpleAdapter({ shown }) { convert, s, _ ->
            docRow(convert, s, null, thumbs = true).apply { isActivated = s.id in chosen }
        }
        val pickList = styledList().apply {
            setPadding(0, dp(4), 0, dp(8))
            adapter = pickAdapter
            setOnItemClickListener { _, _, pos, _ ->
                val id = shown[pos].id
                if (!chosen.remove(id)) chosen.add(id)
                counter.text = "${chosen.size} sélectionné(s)"
                pickAdapter.notifyDataSetChanged()
            }
        }
        fun refilter() {
            shown = available.filter { filter.accepts(it) && matches(it.title + " " + Store.tagsOf(it.id).joinToString(" ") { t -> t.label }, query) }
            pickAdapter.notifyDataSetChanged()
        }
        counter = smallHint("0 sélectionné(s)  •  touchez les documents à ajouter")
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(BG_COLOR)
            addView(padded(searchBox("Rechercher un document…") { query = it; refilter() }, top = 8))
            addView(kindChips { filter = it; refilter() })
            addView(counter)
            addView(pickList, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.5f).toInt()))
        }
        AlertDialog.Builder(this)
            .setTitle("Ajouter à la setlist")
            .setView(content)
            .setPositiveButton("Ajouter") { _, _ ->
                // Dans l'ordre alphabétique de la bibliothèque
                available.filter { it.id in chosen }.forEach { setlist.songIds.add(it.id) }
                Store.saveSetlist(setlist)
                adapter.notifyDataSetChanged()
                refreshTitle()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun validIds() = setlist.songIds.filter { Store.song(it) != null }

    private fun play(fromIndex: Int) {
        val ids = setlist.songIds.drop(fromIndex).filter { Store.song(it) != null }
        if (ids.isEmpty()) { toast("Ajoutez d'abord des titres."); return }
        startActivity(
            Intent(this, ViewerActivity::class.java)
                .putExtra(ViewerActivity.EXTRA_IDS, ids.toTypedArray())
                .putExtra(ViewerActivity.EXTRA_TITLE, setlist.name)
        )
    }

    // ---------- Export d'un PDF unique ----------

    private fun pickExport() {
        if (validIds().isEmpty()) { toast("Ajoutez d'abord des titres."); return }
        val safe = setlist.name.replace(Regex("[\\\\/:*?\"<>|]"), "-")
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/pdf")
            .putExtra(Intent.EXTRA_TITLE, "$safe.pdf")
            .showAllStorage()
        startActivityForResult(i, REQ_EXPORT)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_EXPORT || resultCode != RESULT_OK || uri == null) return
        val progress = ProgressDialog(this).apply {
            setTitle("Fusion des documents…")
            setProgressStyle(ProgressDialog.STYLE_HORIZONTAL)
            setCancelable(false)
            show()
        }
        val ids = validIds()
        Thread {
            val result = try {
                val pages = PdfExport.merge(this, ids, uri) { done, total ->
                    runOnUiThread { progress.max = total; progress.progress = done }
                }
                "PDF fusionné créé ($pages pages)."
            } catch (e: Throwable) {
                "Échec de l'export : ${e.message}"
            }
            runOnUiThread { progress.dismiss(); toast(result) }
        }.start()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 2, 0, "Partager").setIcon(ShareIconDrawable(this)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 1, 0, "✎ Renommer").setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { finish(); return true }
            2 -> { Sharing.shareSetlist(this, setlist); return true }
            1 -> { askText("Renommer", setlist.name, "OK") { setlist.name = it; Store.saveSetlist(setlist); refreshTitle() }; return true }
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_ID = "setlist_id"
        private const val REQ_EXPORT = 2
    }
}
