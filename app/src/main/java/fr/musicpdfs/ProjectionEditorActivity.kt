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
 *  - sur une page : le texte projeté (par défaut celui lu dans le PDF, modifiable, ou aucun texte).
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
        title = "📽 " + song.title
        // Une version de setlist sans réglages propres part de ceux du document d'origine
        cfg = Projection.configFor(this, song)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(40)) }
        list.addView(smallHint("Ce que voit le public sur le projecteur, page par page. La tablette, elle, garde la partition. " +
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
                if (t.trim() == auto.trim()) cfg.pageText.remove(page) else cfg.pageText[page] = t
                save(); refreshAll()
            }
            .setNegativeButton("Annuler", null)
        if (custom == null) b.setNeutralButton("Aucun texte") { _, _ -> cfg.pageText[page] = ""; save(); refreshAll() }
        else b.setNeutralButton("Revenir au texte du PDF") { _, _ -> cfg.pageText.remove(page); save(); refreshAll() }
        b.show()
    }

    private fun buildPages() {
        if (pageCount == 0) { list.addView(hint("Document illisible.")); return }
        val thumbW = dp(84); val thumbH = (thumbW * 1.414f).toInt()
        for (p in 0 until pageCount) {
            val thumb = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE) }
            val preview = ProjectionView(this)
            val info = subText()
            previews.add(preview); infos.add(info)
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

    private fun refreshAll() {
        previews.forEachIndexed { p, v ->
            val key = Projection.bgFor(this, cfg, p)
            val custom = cfg.pageText[p]
            val text = custom ?: pdfTexts.getOrNull(p) ?: ""
            v.setContent(Projection.bitmap(this, key), text)
            val imgPart = if (cfg.pageBg.containsKey(p)) "🖼 nouvelle image : ${bgLabel(key).lowercase()}" else "🖼 ${bgLabel(key).lowercase()}"
            val textPart = when {
                custom == "" -> "aucun texte"
                custom != null -> "texte saisi"
                !song.isPdf -> "pas de texte (image)"
                !textsLoaded -> "lecture du texte…"
                text.isBlank() -> "pas de texte lisible dans le PDF"
                else -> "texte du PDF"
            }
            infos[p].text = "$imgPart  •  ✎ $textPart"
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
        private const val DEFAULT = "__default"
        private const val SAME = "__same"
    }
}
