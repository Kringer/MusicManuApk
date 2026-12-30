package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * « Projection » d'un titre : ce que le projecteur montre pour chaque page.
 *  - une image de fond pour tout le titre ;
 *  - sur une page : « Image à partir d'ici » (elle reste jusqu'à la prochaine page qui en change) ;
 *  - sur une page : le texte projeté (par défaut celui lu dans le PDF, modifiable, ou rien) ;
 *  - sur une page : une durée, pendant laquelle le texte défile doucement de bas en haut.
 * Les paroles de tout le titre peuvent venir d'un autre fichier (PDF ou texte), ou se modifier d'un seul bloc.
 * Chaque page montre un aperçu de ce que verra le public. Tout est enregistré aussitôt.
 */
class ProjectionEditorActivity : Activity() {
    private lateinit var song: Song
    private lateinit var cfg: Projection.Config
    private var pageCount = 0
    private var pdfTexts: List<String> = emptyList()
    private var textsLoaded = false

    private val worker = Executors.newSingleThreadExecutor()
    private var renderer: PdfRenderer? = null   // worker uniquement
    private val textWorker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private lateinit var list: LinearLayout
    private lateinit var songBgThumb: ImageView
    private lateinit var songBgLabel: TextView
    private val previews = ArrayList<ProjectionView>()
    private val infos = ArrayList<TextView>()
    /** Page dont on choisit l'image (-1 = image du titre) quand on importe une nouvelle image. */
    private var importTarget = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        song = Store.song(intent.getStringExtra(EXTRA_ID) ?: "") ?: run { finish(); return }
        setupActionBar(true)
        title = "Paroles télé : " + song.title
        // Une version de setlist sans réglages propres part de ceux du document d'origine
        cfg = Projection.configFor(this, song)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(40)) }
        list.addView(smallHint("Ce que voit le public sur la télé ou le projecteur, page par page. La tablette, elle, ne change pas. " +
            "Avec une durée, le texte monte doucement puis s'arrête sur les dernières lignes ; tourner la page passe toujours à la suite. " +
            "Touchez un aperçu pour voir son défilement en accéléré. " +
            "Une image choisie sur une page reste affichée sur les pages suivantes jusqu'à la prochaine qui en choisit une autre."))

        // Image de fond du titre
        songBgThumb = ImageView(this).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setBackgroundColor(Color.BLACK) }
        songBgLabel = titleText(15f)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER_VERTICAL)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(songBgThumb, LinearLayout.LayoutParams(dp(96), dp(54)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(songBgLabel)
                addView(subText().apply { text = "Image de fond de tout le titre" })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton("Changer…") { chooseSongBg() })
        }
        list.addView(cardShell(head))
        list.addView(buttonRow(
            actionButton(if (isPhone) "📄 Importer…" else "📄 Importer les paroles…") { pickLyrics() },
            actionButton("✎ Tout le texte…") { editAll(null) }
        ))
        setContentView(ScrollView(this).apply { addView(list) })
        applyBackground(R.drawable.logo_poultries_rooster)
        refreshSongBg()

        val f = Store.file(song)
        worker.execute {
            val n = if (!song.isPdf) 1 else try {
                PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).also { renderer = it }.pageCount
            } catch (e: Exception) { 0 }
            main.post { if (!isFinishing) { pageCount = n; buildPages() } }
        }
        textWorker.execute {
            val texts = if (song.isPdf) Projection.extractPages(this, f) else emptyList()
            main.post { if (!isFinishing) { pdfTexts = texts; textsLoaded = true; refreshAll() } }
        }
    }

    private fun bgLabel(key: String?): String = when {
        key == null -> "Image par défaut"
        key == Projection.BG_NONE -> "Aucune (fond noir)"
        key.startsWith("res:") -> Backgrounds.builtins.firstOrNull { it.key == key.removePrefix("res:") }?.label ?: "Logo"
        else -> "Image importée"
    }

    private fun refreshSongBg() {
        songBgLabel.text = bgLabel(cfg.bg) + if (cfg.bg == null) " (${bgLabel(Projection.defaultBg(this)).lowercase()})" else ""
        songBgThumb.setImageBitmap(Projection.bitmap(this, cfg.bg ?: Projection.defaultBg(this)))
    }

    private fun save() {
        Projection.save(this, song.id, cfg)
    }

    private fun chooseSongBg() {
        Projection.chooseImage(this, "Image de fond du titre", cfg.bg ?: DEFAULT, DEFAULT to "Image\npar défaut",
            importer = { importTarget = -1; startActivityForResult(Projection.pickIntent(), REQ_IMAGE) }) { key ->
            cfg.bg = if (key == DEFAULT) null else key
            save(); refreshSongBg(); refreshAll()
        }
    }

    private fun choosePageBg(page: Int) {
        Projection.chooseImage(this, "Image à partir de la page ${page + 1}", cfg.pageBg[page] ?: SAME, SAME to "Comme la\npage d'avant",
            importer = { importTarget = page; startActivityForResult(Projection.pickIntent(), REQ_IMAGE) }) { key ->
            if (key == SAME) cfg.pageBg.remove(page) else cfg.pageBg[page] = key
            save(); refreshAll()
        }
    }

    private fun editText(page: Int) {
        val custom = cfg.pageText[page]
        val auto = pdfTexts.getOrNull(page) ?: ""
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(false); minLines = 5; maxLines = 14; gravity = Gravity.TOP
            setTextColor(TEXT_COLOR)
            setText(custom ?: auto)
            hint = "Texte projeté sur cette page"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(subText().apply {
                text = if (custom == null) "Texte lu dans le PDF (corrigez-le, raccourcissez-le…)." else "Texte saisi pour cette page."
            })
            addView(field, LinearLayout.LayoutParams(-1, -2))
        }
        val b = AlertDialog.Builder(this).setTitle("Texte projeté — page ${page + 1}").setView(box)
            .setPositiveButton("Enregistrer") { _, _ ->
                val t = field.text.toString()
                setText(page, t)
                save(); refreshAll()
            }
            .setNegativeButton("Annuler", null)
        if (custom == null) b.setNeutralButton("Rien sur cette page") { _, _ -> cfg.pageText[page] = ""; save(); refreshAll() }
        else b.setNeutralButton("Revenir au texte du PDF") { _, _ -> cfg.pageText.remove(page); save(); refreshAll() }
        b.show()
    }

    /** Texte montré sur la page [p] : celui saisi, sinon celui du PDF. */
    private fun textOf(p: Int) = cfg.pageText[p] ?: pdfTexts.getOrNull(p) ?: ""

    private fun setText(p: Int, t: String) {
        if (t.trim() == (pdfTexts.getOrNull(p) ?: "").trim()) cfg.pageText.remove(p) else cfg.pageText[p] = t.trim()
    }

    private fun ready(): Boolean {
        if (pageCount > 0 && textsLoaded) return true
        toast("Lecture du document en cours, réessayez dans un instant."); return false
    }

    private fun pickLyrics() {
        if (!ready()) return
        startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/pdf", "text/*")).showAllStorage(), REQ_LYRICS)
    }

    private fun importLyrics(uri: android.net.Uri) {
        textWorker.execute {
            val parts = Projection.readLyrics(this, uri)
            main.post {
                if (isFinishing) return@post
                if (parts.isEmpty()) toast("Aucun texte lisible dans ce fichier. Il faut un PDF avec du vrai texte (pas une photo) ou un fichier .txt.")
                else editAll(Projection.spreadParts(parts, pageCount))
            }
        }
    }

    /** Toutes les pages dans un seul texte. [imported] : paroles venues d'un fichier, à vérifier avant d'enregistrer. */
    private fun editAll(imported: List<String>?) {
        if (!ready()) return
        val field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(false); minLines = 8; gravity = Gravity.TOP
            setTextColor(TEXT_COLOR)
            setText(Projection.joinPages(imported ?: (0 until pageCount).map { textOf(it) }))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(subText().apply {
                text = "Ce qui suit « --- page 2 --- » s'affiche quand la tablette montre la page 2. Déplacez les paragraphes d'une page à l'autre ; une page laissée vide n'affiche rien."
            })
            addView(field, LinearLayout.LayoutParams(-1, -2))
        }
        val dlg = AlertDialog.Builder(this).setTitle(if (imported != null) "Paroles importées : vérifiez les pages" else "Paroles pour la télé")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("Enregistrer") { _, _ ->
                Projection.splitPages(field.text.toString(), pageCount).forEachIndexed { p, t -> setText(p, t) }
                save(); refreshAll()
            }
            .setNegativeButton("Annuler", null).create()
        dlg.setCanceledOnTouchOutside(false)
        dlg.show()
    }

    /** Durée pendant laquelle le texte de la page défile. */
    private fun chooseSecs(page: Int) {
        val values = listOf(0, 20, 30, 45, 60, 90, 120, 150, 180, 240, 300)
        val cur = cfg.pageSecs[page] ?: 0
        fun set(s: Int) { if (s > 0) cfg.pageSecs[page] = s else cfg.pageSecs.remove(page); save(); refreshAll() }
        val labels = values.map { if (it == 0) "Texte fixe (pas de défilement)" else Projection.secsLabel(it) } +
            ("Autre durée…" + if (cur !in values) " (${Projection.secsLabel(cur)})" else "")
        val sel = values.indexOf(cur).let { if (it < 0) values.size else it }
        AlertDialog.Builder(this).setTitle("Page ${page + 1} : le texte défile en…")
            .setSingleChoiceItems(labels.toTypedArray(), sel) { d, i ->
                d.dismiss()
                if (i < values.size) set(values[i])
                else askText("Durée en secondes", if (cur > 0) cur.toString() else "", "OK") { t ->
                    val s = t.trim().toIntOrNull()
                    if (s == null || s !in 0..3600) toast("Tapez un nombre de secondes, de 0 à 3600.") else set(s)
                }
            }.setNegativeButton("Annuler", null).show()
    }

    private fun buildPages() {
        if (pageCount == 0) { list.addView(hint("Document illisible.")); return }
        val thumbW = dp(84); val thumbH = (thumbW * 1.414f).toInt()
        for (p in 0 until pageCount) {
            val thumb = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE) }
            val preview = ProjectionView(this)
            val info = subText()
            previews.add(preview); infos.add(info)
            preview.setOnClickListener { showPreview(p, play = true) }
            val previewFrame = object : FrameLayout(this) {
                override fun onMeasure(w: Int, h: Int) {
                    val width = MeasureSpec.getSize(w)
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(width * 9 / 16, MeasureSpec.EXACTLY))
                }
            }.apply { addView(preview, FrameLayout.LayoutParams(-1, -1)) }
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                addView(titleText(15f).apply { text = "Page ${p + 1}" })
                addView(previewFrame, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
                addView(info.apply { setPadding(0, dp(4), 0, dp(4)) })
                addView(buttonRow(
                    actionButton("🖼 Image à partir d'ici…") { choosePageBg(p) },
                    actionButton("✎ Texte…") { editText(p) }
                ))
                addView(buttonRow(
                    actionButton("⏱ Durée…") { chooseSecs(p) },
                    actionButton("🚫 Rien") { cfg.pageText[p] = ""; save(); refreshAll() }
                ))
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(10), dp(10), dp(10), dp(10))
                addView(thumb, LinearLayout.LayoutParams(thumbW, thumbH))
                addView(right, LinearLayout.LayoutParams(0, -2, 1f))
            }
            list.addView(cardShell(row))
            loadThumb(p, thumb, thumbW, thumbH)
        }
        refreshAll()
    }

    private fun loadThumb(p: Int, view: ImageView, w: Int, h: Int) {
        val f = Store.file(song)
        worker.execute {
            val bmp = try {
                if (!song.isPdf) Docs.decodeImage(f, w, h) else renderer?.let { r ->
                    val page = r.openPage(p)
                    try {
                        val s = minOf(w.toFloat() / page.width, h.toFloat() / page.height)
                        Bitmap.createBitmap(maxOf(1, (page.width * s).toInt()), maxOf(1, (page.height * s).toInt()), Bitmap.Config.ARGB_8888).also {
                            it.eraseColor(Color.WHITE)
                            page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        }
                    } finally { page.close() }
                }
            } catch (e: Throwable) { null }
            main.post { if (bmp != null && !isFinishing) view.setImageBitmap(bmp) }
        }
    }

    /** Aperçu d'une page ; [play] : le défilement en accéléré (6 s). */
    private fun showPreview(p: Int, play: Boolean = false) {
        val secs = cfg.pageSecs[p] ?: 0
        previews[p].setContent(Projection.bitmap(this, Projection.bgFor(this, cfg, p)), textOf(p),
            secs = if (play && secs > 0) 6 else secs, start = if (play) android.os.SystemClock.elapsedRealtime() else 0L)
    }

    private fun refreshAll() {
        previews.indices.forEach { p ->
            val key = Projection.bgFor(this, cfg, p)
            val custom = cfg.pageText[p]
            val text = custom ?: pdfTexts.getOrNull(p) ?: ""
            showPreview(p)
            val imgPart = if (cfg.pageBg.containsKey(p)) "🖼 nouvelle image : ${bgLabel(key).lowercase()}" else "🖼 ${bgLabel(key).lowercase()}"
            val textPart = when {
                custom == "" -> "rien"
                custom != null -> "texte saisi"
                !song.isPdf -> "pas de texte (image)"
                !textsLoaded -> "lecture du texte…"
                text.isBlank() -> "pas de texte lisible dans le PDF"
                else -> "texte du PDF"
            }
            val secs = cfg.pageSecs[p] ?: 0
            infos[p].text = "$imgPart  •  ✎ $textPart" + if (secs > 0) "  •  ⏱ défile en ${Projection.secsLabel(secs)}" else ""
        }
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode == REQ_LYRICS && resultCode == RESULT_OK && uri != null) { importLyrics(uri); return }
        if (requestCode != REQ_IMAGE || resultCode != RESULT_OK || uri == null) return
        val key = Projection.importImage(this, uri) ?: run { toast("Image illisible."); return }
        if (importTarget < 0) { cfg.bg = key; refreshSongBg() } else cfg.pageBg[importTarget] = key
        save(); refreshAll()
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        worker.execute { try { renderer?.close() } catch (e: Exception) {}; renderer = null }
        worker.shutdown()
        textWorker.shutdown()
    }

    companion object {
        const val EXTRA_ID = "song_id"
        private const val REQ_IMAGE = 1
        private const val REQ_LYRICS = 2
        private const val DEFAULT = "__default"
        private const val SAME = "__same"
    }
}
