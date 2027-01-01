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
    private lateinit var grid: DragGridView
    private lateinit var gridAdapter: SimpleAdapter<String>
    private lateinit var hintText: TextView
    private lateinit var emptyHint: View
    /** Total du set ; appui : durée de chaque titre. */
    private lateinit var timeButton: IconButton
    private lateinit var lines: DragListView
    private lateinit var linesAdapter: SimpleAdapter<String>
    private var mode = 0   // 0 détaillé, 1 grille compacte, 2 lignes

    /** Rafraîchit les deux affichages (liste et grille compacte). */
    private fun changed() {
        adapter.notifyDataSetChanged()
        if (::gridAdapter.isInitialized) gridAdapter.notifyDataSetChanged()
        if (::linesAdapter.isInitialized) linesAdapter.notifyDataSetChanged()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setlist = Store.setlist(intent.getStringExtra(EXTRA_ID)) ?: run { finish(); return }
        ambianceAt = savedInstanceState?.getInt("ambiance_at") ?: 0
        setupActionBar(true)

        list = DragListView(this).apply { styleList(this) }
        adapter = SimpleAdapter({ setlist.songIds }) { convert, songId, pos -> row(convert, songId, pos) }
        list.adapter = adapter
        list.onMove = { from, to ->
            val id = setlist.songIds.removeAt(from)
            setlist.songIds.add(to, id)
            changed()
        }
        list.onDrop = { Store.saveSetlist(setlist) }

        // Affichage compact : petites cases (numéro, type, nom), ≡ pour déplacer, ✕ pour retirer
        grid = DragGridView(this).apply {
            numColumns = if (isPhone) 3 else 5
            horizontalSpacing = dp(6); verticalSpacing = dp(6)
            setPadding(dp(8), dp(4), dp(8), dp(8)); clipToPadding = false
            stretchMode = android.widget.GridView.STRETCH_COLUMN_WIDTH
            selector = android.graphics.drawable.ColorDrawable(0)
            cacheColorHint = 0
        }
        gridAdapter = SimpleAdapter({ setlist.songIds }) { convert, songId, pos -> cell(convert, songId, pos) }
        grid.adapter = gridAdapter
        grid.onMove = { from, to ->
            val id = setlist.songIds.removeAt(from)
            setlist.songIds.add(to, id)
            changed()
        }
        grid.onDrop = { Store.saveSetlist(setlist); changed() }
        grid.setOnItemClickListener { _, _, pos, _ -> play(pos) }
        grid.setOnItemLongClickListener { _, _, pos, _ -> rowMenu(pos); true }
        // Affichage en lignes : une ligne fine par titre (numéro, nom), ≡ et ✕
        lines = DragListView(this).apply { styleList(this); dividerHeight = 0 }
        linesAdapter = SimpleAdapter({ setlist.songIds }) { convert, songId, pos -> line(convert, songId, pos) }
        lines.adapter = linesAdapter
        lines.onMove = { from, to ->
            val id = setlist.songIds.removeAt(from)
            setlist.songIds.add(to, id)
            changed()
        }
        lines.onDrop = { Store.saveSetlist(setlist); changed() }
        lines.setOnItemClickListener { _, _, pos, _ -> play(pos) }
        lines.setOnItemLongClickListener { _, _, pos, _ -> rowMenu(pos); true }
        mode = getSharedPreferences("settings", MODE_PRIVATE).getInt("setlist_view", 0).coerceIn(0, 2)

        val empty = hint("Aucun titre.\n\nAppuyez sur « Ajouter » pour choisir des PDF ou des images de la bibliothèque.")
        list.emptyView = empty

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(buttonRow(
                actionButton("＋ Ajouter") { addSongs() },
                actionButton("▶ Lire") { play(0) },
                actionButton(if (isPhone) "📄 Export PDF" else "📄 Exporter PDF", primary = true) { pickExport() }
            ))
            timeButton = iconButton("Durées", R.drawable.ic_timer, 0xFFFB923C.toInt()) { SetTime.editAll(this@SetlistActivity, setlist) { changed(); refreshTitle() } }
            addView(padded(evenRow(listOf(
                iconButton("Lumières du set", R.drawable.ic_bulb_line, 0xFFFFC46B.toInt()) {
                    startActivity(Intent(context, SetLightsActivity::class.java).putExtra(SetLightsActivity.EXTRA_ID, setlist.id))
                },
                iconButton("Contrôle", R.drawable.ic_checkup, 0xFF4ADE80.toInt()) { CheckActivity.open(this@SetlistActivity, setlist.id) }
            ), 44), top = 0))
            addView(padded(timeButton.apply { minimumHeight = dp(40) }, top = 0))
            hintText = smallHint("⇅  Glissez ≡ pour changer l'ordre  •  appui : lire à partir de ce titre  •  appui long : aperçu / modifier le PDF")
            addView(hintText)
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            emptyHint = empty
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(lines, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(BottomNav.under(this, root, BottomNav.SETLISTS))
        list.setOnItemClickListener { _, _, pos, _ -> play(pos) }
        list.setOnItemLongClickListener { _, _, pos, _ -> rowMenu(pos); true }
        refreshTitle()
        applyMode()
    }

    private fun applyMode() {
        val views = listOf(list, grid, lines)
        views.forEachIndexed { i, v -> v.emptyView = null; v.visibility = if (i == mode) View.VISIBLE else View.GONE }
        views[mode].emptyView = emptyHint
        hintText.text = if (mode == 0) "⇅  Glissez ≡ pour changer l'ordre  •  appui : lire à partir de ce titre  •  appui long : aperçu / modifier / déplacer"
            else "⇅  Glissez ≡ pour changer l'ordre  •  ✕ retirer  •  appui : lire d'ici  •  appui long : déplacer à la position…, aperçu…"
    }

    private fun chooseMode() {
        val labels = arrayOf("🖼  Détaillé (miniatures)", "▦  Grille compacte (cases)", "☰  Lignes (une ligne par titre)")
        AlertDialog.Builder(this).setTitle("Affichage de la setlist")
            .setSingleChoiceItems(labels, mode) { d, i ->
                mode = i
                getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("setlist_view", i).apply()
                changed(); applyMode(); d.dismiss()
            }.show()
    }

    /** Déplace le titre [from] à la position [to] (0 = en premier). */
    private fun moveTo(from: Int, to: Int) {
        if (from !in setlist.songIds.indices) return
        val t = to.coerceIn(0, setlist.songIds.size - 1)
        if (t == from) return
        val id = setlist.songIds.removeAt(from)
        setlist.songIds.add(t, id)
        Store.saveSetlist(setlist); changed()
        toast("Déplacé en position ${t + 1}.")
    }

    /** Ligne fine : « 12. » + type + nom (une ligne), ✕ et ≡. */
    private fun line(convert: View?, songId: String, pos: Int): View {
        val row = (convert as? LinearLayout) ?: LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER_VERTICAL)
            background = cardBackground()
            setPadding(dp(8), 0, 0, 0)
            layoutParams = android.widget.AbsListView.LayoutParams(-1, dp(42))
            addView(IconText(context).apply {                  // 0 : numéro
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f); setTypeface(Typeface.DEFAULT_BOLD); setTextColor(RED)
            }, LinearLayout.LayoutParams(dp(38), -2))
            addView(ImageView(context), LinearLayout.LayoutParams(dp(12), dp(16)).apply { rightMargin = dp(8) }) // 1 : type
            addView(TextView(context).apply {                  // 2 : nom
                setTextColor(TEXT_COLOR); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                setSingleLine(true); ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(subText().apply { textSize = 13f; setPadding(dp(6), 0, 0, 0) }) // 3 : durée
            addView(IconText(context).apply {                  // 4 : retirer
                text = "✕"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); setTextColor(0xFFBDBDBD.toInt())
            }, LinearLayout.LayoutParams(dp(40), -1))
            addView(IconText(context).apply {                  // 5 : poignée
                text = "≡"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); setTextColor(0xFFD0D0D0.toInt())
            }, LinearLayout.LayoutParams(dp(48), -1))
        }
        val song = Store.song(songId)
        (row.getChildAt(0) as TextView).text = "${pos + 1}."
        (row.getChildAt(1) as ImageView).setImageDrawable(song?.let { docIcon(it) })
        (row.getChildAt(2) as TextView).text = (song?.title ?: "(document supprimé)") + if (song?.owner == setlist.id) "  ✎" else ""
        (row.getChildAt(3) as TextView).text = song?.let { SetTime.secs(this, it) }?.takeIf { it > 0 }?.let { SetTime.clock(it) } ?: ""
        withTuning(row.getChildAt(2) as TextView, pos, "   ")
        row.getChildAt(4).setOnClickListener {
            if (pos < setlist.songIds.size) { Store.removeFromSetlist(setlist, pos); changed(); refreshTitle() }
        }
        row.getChildAt(5).setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) lines.startDrag(pos)
            true
        }
        row.isActivated = pos == lines.dragPosition
        return row
    }

    /** Case compacte : « 12. » + type, nom du fichier, puis ≡ (déplacer) et ✕ (retirer). */
    private fun cell(convert: View?, songId: String, pos: Int): View {
        val shell = (convert as? LinearLayout) ?: LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = cardBackground()
            setPadding(dp(8), dp(6), dp(4), dp(2))
            addView(LinearLayout(context).apply {               // 0 : numéro + type
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                addView(IconText(context).apply {
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f); setTypeface(Typeface.DEFAULT_BOLD); setTextColor(RED)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(ImageView(context), LinearLayout.LayoutParams(dp(14), dp(18)).apply { rightMargin = dp(4) })
            })
            addView(TextView(context).apply {                  // 1 : nom
                setTextColor(TEXT_COLOR); setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END
                minLines = 2; setPadding(0, dp(2), 0, dp(2))
            })
            addView(LinearLayout(context).apply {               // 2 : ≡ et ✕
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                addView(IconText(context).apply {
                    text = "≡"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f); setTextColor(0xFFD0D0D0.toInt())
                    gravity = Gravity.CENTER; setPadding(dp(4), 0, dp(4), dp(2))
                }, LinearLayout.LayoutParams(0, dp(36), 1f))
                addView(IconText(context).apply {
                    text = "✕"; setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f); setTextColor(0xFFBDBDBD.toInt())
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(dp(36), dp(36)))
            })
        }
        val song = Store.song(songId)
        val head = shell.getChildAt(0) as LinearLayout
        (head.getChildAt(0) as TextView).text = withTime("${pos + 1}." + if (song?.owner == setlist.id) " ✎" else "", song)
        (head.getChildAt(1) as ImageView).setImageDrawable(song?.let { docIcon(it) })
        (shell.getChildAt(1) as TextView).text = song?.title ?: "(document supprimé)"
        val tools = shell.getChildAt(2) as LinearLayout
        tools.getChildAt(0).setOnTouchListener { _, ev ->
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) grid.startDrag(pos)
            true
        }
        tools.getChildAt(1).setOnClickListener {
            if (pos < setlist.songIds.size) { Store.removeFromSetlist(setlist, pos); changed(); refreshTitle() }
        }
        shell.isActivated = pos == grid.dragPosition
        return shell
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_headless_cross)
        // Un titre a pu être supprimé de la bibliothèque entre-temps
        changed()
        refreshTitle()
    }

    private fun refreshTitle() {
        title = setlist.name
        timeButton.text.text = SetTime.totalLabel(this, setlist.songIds)
        actionBar?.subtitle = titlesLabel(setlist.songIds) + "  •  " + kindsSummary(setlist.songIds) + "  •  " + setlistSize(setlist.songIds)
    }

    /** [t] suivi de la durée du titre, en petit. */
    private fun withTime(t: CharSequence, song: Song?): CharSequence {
        val secs = song?.let { SetTime.secs(this, it) } ?: 0
        return if (secs == 0) t else android.text.SpannableStringBuilder(t).apply {
            val st = length
            append("   ").append(SetTime.clock(secs))
            setSpan(android.text.style.RelativeSizeSpan(0.8f), st, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(0xFFFB923C.toInt()), st, length, 0)
        }
    }

    private fun row(convert: View?, songId: String, pos: Int): View {
        val shell = (convert as? FrameLayout) ?: run {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                addView(IconText(context).apply {             // 0 : numéro, bloc rouge à gauche
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                    setTypeface(Typeface.DEFAULT_BOLD)
                    setTextColor(TEXT_COLOR)
                    gravity = Gravity.CENTER
                    background = GradientDrawable().apply {
                        setColor(RED_TINT)
                        val r = dpf(12f)
                        setCornerRadii(floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r))
                    }
                }, LinearLayout.LayoutParams(dp(if (isPhone) 36 else 46), -1).apply { rightMargin = dp(if (isPhone) 9 else 12) })
                addView(ImageView(context), LinearLayout.LayoutParams(dp(22), dp(28)).apply { rightMargin = dp(12) }) // 1 : type
                addView(titleText(17f).apply { setPadding(0, dp(16), 0, dp(16)) }, LinearLayout.LayoutParams(0, -2, 1f)) // 2 : titre
                addView(thumbStrip())                         // 3 : miniatures
                addView(IconText(context).apply {             // 4 : retirer
                    text = "✕"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    setPadding(dp(if (isPhone) 9 else 12), dp(12), dp(if (isPhone) 9 else 12), dp(12))
                    setTextColor(0xFFBDBDBD.toInt())
                })
                addView(IconText(context).apply {             // 5 : poignée
                    text = "≡"
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
                    setPadding(dp(if (isPhone) 5 else 14), dp(2), dp(if (isPhone) 8 else 16), dp(4))
                    setTextColor(0xFFD0D0D0.toInt())
                })
            }
            cardShell(card, 4)
        }
        val card = shell.getChildAt(0) as LinearLayout
        val song = Store.song(songId)
        (card.getChildAt(0) as TextView).text = "${pos + 1}."
        (card.getChildAt(1) as ImageView).setImageDrawable(song?.let { docIcon(it) })
        (card.getChildAt(2) as TextView).text = when {
            song == null -> "(document supprimé)"
            song.owner == setlist.id -> android.text.SpannableStringBuilder(withTime(titleWithSize(song.title, song), song)).apply {
                val st = length
                append("\n✎ modifié pour cette setlist")
                setSpan(android.text.style.RelativeSizeSpan(0.75f), st, length, 0)
                setSpan(android.text.style.ForegroundColorSpan(0xFFE0503C.toInt()), st, length, 0)
            }
            else -> withTime(titleWithSize(song.title, song), song)
        }
        withTuning(card.getChildAt(2) as TextView, pos, "\n")
        fillThumbStrip(card.getChildAt(3) as LinearLayout, song, song)
        card.getChildAt(4).setOnClickListener {
            if (pos < setlist.songIds.size) {
                Store.removeFromSetlist(setlist, pos)
                changed()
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

    /** Ajoute au nom du titre ses pistes, ses rigs et son accordage (ou le retour au standard), s'il y a quelque chose à savoir. */
    private fun withTuning(v: TextView, pos: Int, sep: String) {
        val song = Store.song(setlist.songIds.getOrNull(pos) ?: return)
        val note = listOfNotNull(song?.let { SoundCue.label(it) }, song?.let { AmpRig.label(it) }, Tuning.setlistNote(setlist.songIds, pos))
            .joinToString("  •  ").ifEmpty { return }
        v.text = android.text.SpannableStringBuilder(v.text).apply {
            val st = length
            append(sep).append(note)
            setSpan(android.text.style.RelativeSizeSpan(0.75f), st, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(Tuning.ORANGE), st, length, 0)
        }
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
        val MOVE = "↕  Déplacer à la position…"
        val FIRST = "⤒  Mettre en premier"
        val LAST = "⤓  Mettre en dernier"
        labels.add(MOVE)
        if (pos > 0) labels.add(FIRST)
        if (pos < setlist.songIds.size - 1) labels.add(LAST)
        val AMB_BEFORE = "💡  Page d'ambiance avant ce titre…"
        val AMB_AFTER = "💡  Page d'ambiance après ce titre…"
        labels.add(AMB_BEFORE); labels.add(AMB_AFTER)
        val SHARE = "🔗  Partager ce titre"
        labels.add(SHARE)
        val PROJ = "📺  Paroles pour la télé…"
        labels.add(PROJ)
        val LIGHTS = "💡  Lumières (ambiances DMX) de ce titre…"
        labels.add(LIGHTS)
        val LIGHTS_LIB = "↺  Reprendre les lumières de la bibliothèque"
        if (Lights.hasSetlistConfig(this, setlist.id, song.id)) labels.add(LIGHTS_LIB)
        val TEMPO = tempoMenuLabel(song)
        labels.add(TEMPO)
        val TIME = "⏱  Durée de ce titre…"
        if (!AmbiancePages.isAmbiance(song)) labels.add(TIME)
        val TUNING = "🎸  Accordage et pédale Drop…"
        labels.add(TUNING)
        val CUE = "🔊  Pédale de sons (piste à jouer)…"
        labels.add(CUE)
        val RIG = "📻  Ampli (rig à mettre)…"
        labels.add(RIG)
        labels.add("✕  Retirer de la setlist")
        AlertDialog.Builder(this)
            .setTitle(song.title)
            .setItems(labels.toTypedArray()) { _, w ->
                when (labels[w]) {
                    labels[0] -> startActivity(Intent(this, ViewerActivity::class.java)
                        .putExtra(ViewerActivity.EXTRA_IDS, arrayOf(song.id)).putExtra(ViewerActivity.EXTRA_TITLE, song.title)
                        .putExtra(ViewerActivity.EXTRA_SETLIST, setlist.id))
                    labels[1] -> play(pos)
                    AMB_BEFORE -> addAmbiance(pos)
                    AMB_AFTER -> addAmbiance(pos + 1)
                    SHARE -> Sharing.shareSongs(this, listOf(song))
                    PROJ -> Projection.openEditor(this, song)
                    LIGHTS -> Lights.openEditor(this, song, setlist.id)
                    LIGHTS_LIB -> confirm("Ce titre a ses propres lumières dans cette setlist. Les oublier et reprendre celles de la bibliothèque ?", "Reprendre") {
                        Lights.dropSetlistConfig(this, setlist.id, song.id); toast("« ${song.title} » suit les lumières de la bibliothèque.")
                    }
                    TEMPO -> tempoFromMenu(song)
                    TIME -> SetTime.ask(this, song) { changed(); refreshTitle() }
                    TUNING -> Tuning.edit(this, song) { changed() }
                    CUE -> SoundCue.edit(this, song) { changed() }
                    RIG -> AmpRig.edit(this, song) { changed() }
                    FIRST -> moveTo(pos, 0)
                    LAST -> moveTo(pos, setlist.songIds.size - 1)
                    MOVE -> {
                        val f = android.widget.EditText(this).apply {
                            inputType = android.text.InputType.TYPE_CLASS_NUMBER; setText("${pos + 1}"); selectAll()
                            setTextColor(TEXT_COLOR)
                        }
                        AlertDialog.Builder(this).setTitle("Position (1 à ${setlist.songIds.size})")
                            .setView(FrameLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(f) })
                            .setPositiveButton("Déplacer") { _, _ -> f.text.toString().toIntOrNull()?.let { moveTo(pos, it - 1) } }
                            .setNegativeButton("Annuler", null).show()
                    }
                    EDIT_LOCAL -> editPages(this, song)
                    EDIT_HERE -> Store.detach(setlist, pos)?.let { changed(); editPages(this, it) }
                    EDIT_ALL -> {
                        val others = Store.setlistsLinkedTo(song.id).filter { it.id != setlist.id }.map { it.name }
                        if (others.isEmpty()) editPages(this, song)
                        else confirm("La modification se verra aussi dans la bibliothèque et dans : " + others.joinToString(", ") + ".", "Modifier l'original") { editPages(this, song) }
                    }
                    REVERT -> confirm("Abandonner la version modifiée pour cette setlist et reprendre « ${origin?.title} » de la bibliothèque ?", "Revenir") {
                        Store.reattach(setlist, pos); changed()
                    }
                    else -> {
                        if (local) confirm("Retirer ce titre ? Sa version modifiée pour cette setlist sera supprimée.", "Retirer") {
                            Store.removeFromSetlist(setlist, pos); changed(); refreshTitle()
                        } else { Store.removeFromSetlist(setlist, pos); changed(); refreshTitle() }
                    }
                }
            }
            .show()
    }

    /** Place où poser la page d'ambiance en cours de création (gardée si l'écran est recréé). */
    private var ambianceAt = 0

    private fun addAmbiance(at: Int) {
        ambianceAt = at
        AmbiancePages.choose(this, { AmbiancePages.newPage(this, REQ_AMBIANCE) }) { insertAmbiance(it) }
    }

    private fun insertAmbiance(s: Song) {
        val at = ambianceAt.coerceIn(0, setlist.songIds.size)
        Store.addToSetlist(setlist, listOf(s.id), at); changed(); refreshTitle()
        toast("« ${s.title} » ajoutée en position ${at + 1}.")
    }

    override fun onSaveInstanceState(outState: Bundle) { super.onSaveInstanceState(outState); outState.putInt("ambiance_at", ambianceAt) }

    /** Fenêtre « Ajouter » : recherche + filtre PDF / images + cases à cocher. */
    private fun addSongs() {
        val usedOrigins = setlist.songIds.mapNotNull { Store.song(it)?.origin }.toSet()
        val available = Store.sortedSongs().filter { (it.id !in setlist.songIds && it.id !in usedOrigins) || AmbiancePages.isAmbiance(it) } // une page d'ambiance peut revenir plusieurs fois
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
                Store.addToSetlist(setlist, available.map { it.id }.filter { it in chosen })
                changed()
                refreshTitle()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    private fun validIds() = setlist.songIds.filter { Store.song(it) != null }

    private fun play(fromIndex: Int) {
        if (validIds().isEmpty()) { toast("Ajoutez d'abord des titres."); return }
        Stage.play(this, setlist, fromIndex)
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
        if (requestCode == REQ_AMBIANCE) {
            if (resultCode == RESULT_OK) Store.song(data?.getStringExtra(PageDesignerActivity.EXTRA_CREATED) ?: "")?.let { insertAmbiance(it) }
            return
        }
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
        menu.add(0, 2, 0, "Partager").setIcon(icon(R.drawable.ic_share)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 3, 0, "Affichage").setIcon(icon(R.drawable.ic_grid)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 1, 0, "Renommer").setIcon(icon(R.drawable.ic_pencil)).setShowAsAction(MenuItem.SHOW_AS_ACTION_IF_ROOM)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { finish(); return true }
            2 -> { Sharing.shareSetlist(this, setlist); return true }
            3 -> { chooseMode(); return true }
            1 -> { askText("Renommer", setlist.name, "OK") { setlist.name = it; Store.saveSetlist(setlist); refreshTitle() }; return true }
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        private const val REQ_AMBIANCE = 21
        const val EXTRA_ID = "setlist_id"
        private const val REQ_EXPORT = 2
    }
}
