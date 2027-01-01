package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.File
import java.util.concurrent.Executors

/**
 * « Modifier le PDF » : les pages en miniatures.
 *  - ✕ sur une miniature : supprimer la page ;
 *  - ✂ : couper la page en deux, le bas va sur une nouvelle page juste après ([PageCut]) ;
 *  - appui long puis glisser : déplacer la page ;
 *  - « Ajouter des pages » : une page de texte créée sur place, ou un PDF / une image de la bibliothèque ou de la tablette.
 * Rien n'est modifié tant qu'on n'a pas appuyé sur « Enregistrer ».
 */
class PageEditorActivity : Activity() {
    /** Une page : page [page] du PDF [file], ou une image entière si [isImage]. [from] : son document dans la bibliothèque. [part] : morceau d'une page coupée. */
    private class PageItem(val file: File, val page: Int, val isImage: Boolean, val from: Song? = null, val part: PageCut.Part? = null) {
        val key = "${file.path}#$page" + (part?.key ?: "")
    }

    private lateinit var song: Song
    private val items = ArrayList<PageItem>()
    private lateinit var grid: DragGridView
    private lateinit var adapter: SimpleAdapter<PageItem>
    private var modified = false
    /** Pages créées ici : fichiers provisoires, effacés en sortant. */
    private val created = ArrayList<File>()

    private val worker = Executors.newSingleThreadExecutor()          // rendu des miniatures
    private val main = Handler(Looper.getMainLooper())
    private val renderers = HashMap<String, PdfRenderer>()             // worker uniquement
    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val loading = HashSet<String>()
    private var thumbW = 0
    private var thumbH = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        song = Store.song(intent.getStringExtra(EXTRA_ID) ?: "")?.takeIf { it.isPdf } ?: run { finish(); return }
        setupActionBar(true)
        title = song.title

        thumbW = dp(120); thumbH = (thumbW * 1.414f).toInt()
        grid = DragGridView(this).apply {
            numColumns = GridView.AUTO_FIT
            columnWidth = dp(140)
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            verticalSpacing = dp(10)
            horizontalSpacing = dp(10)
            setPadding(dp(10), dp(6), dp(10), dp(100))
            clipToPadding = false
            selector = android.graphics.drawable.ColorDrawable(0)
            cacheColorHint = 0
        }
        adapter = SimpleAdapter({ items }) { convert, item, pos -> cell(convert, item, pos) }
        grid.adapter = adapter
        grid.setOnItemLongClickListener { _, _, pos, _ -> grid.startDrag(pos); true }
        grid.onMove = { from, to ->
            val it = items.removeAt(from); items.add(to, it)
            modified = true
            adapter.notifyDataSetChanged()
            refreshTitle()
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(buttonRow(
                actionButton("＋ Ajouter des pages") { addPages() },
                actionButton("💾 Enregistrer", primary = true) { save(asCopy = false) }
            ))
            addView(smallHint("✂ : couper la page en deux  •  ✕ : supprimer la page  •  appui long puis glisser : déplacer la page"))
            addView(grid, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        setContentView(root)
        applyBackground(R.drawable.logo_poultries_rooster)

        // Pages du PDF d'origine
        worker.execute {
            val n = renderer(Store.file(song))?.pageCount ?: 0
            main.post {
                for (i in 0 until n) items.add(PageItem(Store.file(song), i, false, song))
                adapter.notifyDataSetChanged()
                refreshTitle()
                if (n == 0) toast("Impossible de lire ce PDF.")
            }
        }
    }

    private fun refreshTitle() {
        actionBar?.subtitle = "${items.size} page(s)" + if (modified) "  •  non enregistré" else ""
    }

    // ---------- Miniatures ----------

    private fun cell(convert: View?, item: PageItem, pos: Int): View {
        val shell = (convert as? FrameLayout) ?: run {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setGravity(Gravity.CENTER_HORIZONTAL)
                setPadding(dp(6), dp(6), dp(6), dp(4))
                background = cardBackground()
                isDuplicateParentStateEnabled = true
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(0xFF262626.toInt())
                }, LinearLayout.LayoutParams(-1, thumbH))
                addView(IconText(context).apply {
                    setTextColor(TEXT_COLOR); setTypeface(Typeface.DEFAULT_BOLD)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    gravity = Gravity.CENTER
                    setPadding(0, dp(4), 0, 0)
                })
            }
            fun badge(t: String, fill: Int, name: String) = IconText(this).apply {
                text = t; contentDescription = name
                setTextColor(Color.WHITE)
                setTypeface(Typeface.DEFAULT_BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                gravity = Gravity.CENTER
                background = android.graphics.drawable.GradientDrawable().apply {
                    setShape(android.graphics.drawable.GradientDrawable.OVAL)
                    setColor(fill); setStroke(dp(2), Color.WHITE)
                }
            }
            FrameLayout(this).apply {
                addView(col, FrameLayout.LayoutParams(-1, -2))
                addView(badge("✕", RED, "Supprimer la page"), FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP or Gravity.END).apply {
                    topMargin = dp(2); rightMargin = dp(2)
                })
                addView(badge("✂", 0xFF1F6FD0.toInt(), "Couper la page en deux"), FrameLayout.LayoutParams(dp(32), dp(32), Gravity.TOP or Gravity.START).apply {
                    topMargin = dp(2); leftMargin = dp(2)
                })
            }
        }
        val col = shell.getChildAt(0) as LinearLayout
        val img = col.getChildAt(0) as ImageView
        (col.getChildAt(1) as TextView).text = "Page ${pos + 1}" + (if (isLight(item)) "  💡" else "") + if (item.file != Store.file(song)) "  ＋" else ""
        shell.getChildAt(1).setOnClickListener { deletePage(pos) }
        shell.getChildAt(2).apply { visibility = if (isLight(item)) View.GONE else View.VISIBLE; setOnClickListener { cutPage(item) } }
        shell.isActivated = pos == grid.dragPosition
        img.tag = item.key
        val bmp = thumbs.get(item.key)
        if (bmp != null) img.setImageBitmap(bmp) else { img.setImageDrawable(null); loadThumb(item) }
        return shell
    }

    private fun isLight(item: PageItem) = item.from?.let { item.page in AmbiancePages.of(it) } == true

    private fun loadThumb(item: PageItem) {
        if (!loading.add(item.key)) return
        worker.execute {
            val bmp = try {
                render(item, thumbW, thumbH)
            } catch (e: Throwable) { null }
            main.post {
                loading.remove(item.key)
                if (bmp != null && !isFinishing) {
                    thumbs.put(item.key, bmp)
                    // met à jour la case si elle est visible
                    for (i in 0 until grid.childCount) {
                        val v = grid.getChildAt(i) as? FrameLayout ?: continue
                        val iv = (v.getChildAt(0) as LinearLayout).getChildAt(0) as ImageView
                        if (iv.tag == item.key) iv.setImageBitmap(bmp)
                    }
                }
            }
        }
    }

    /** La page telle qu'elle sera, coupe comprise (thread worker uniquement). */
    private fun render(item: PageItem, maxW: Int, maxH: Int): Bitmap? {
        if (!item.isImage) return renderer(item.file)?.openPage(item.page)?.let { p -> try { PageCut.render(p, item.part, maxW, maxH) } finally { p.close() } }
        val part = item.part ?: return Docs.decodeImage(item.file, maxW, maxH)
        return Docs.decodeImage(item.file, (maxW / part.view.width()).toInt(), (maxH / part.view.height()).toInt())?.let { b -> PageCut.draw(b, part, maxW, maxH).also { b.recycle() } }
    }

    /** Un PdfRenderer par fichier source (thread worker uniquement). */
    private fun renderer(f: File): PdfRenderer? = renderers[f.path] ?: try {
        PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).also { renderers[f.path] = it }
    } catch (e: Exception) { null }

    // ---------- Couper en deux ----------

    private var cutting = false

    private fun cutPage(item: PageItem) {
        if (cutting) return
        cutting = true
        worker.execute {
            val page = try { render(item, 1000, 1400)?.let { it to PageCut.Ink(it) } } catch (e: Throwable) { null }
            main.post {
                cutting = false
                val pos = items.indexOf(item)
                if (isFinishing || pos < 0) return@post
                if (page == null) { toast("Impossible de lire cette page."); return@post }
                PageCut.ask(this, "Couper la page ${pos + 1}", page.first, page.second) { top, bottom -> split(item, top, bottom) }
            }
        }
    }

    private fun split(item: PageItem, top: PageCut.Part, bottom: PageCut.Part) {
        val at = items.indexOf(item)
        if (at < 0) return
        fun piece(p: PageCut.Part) = PageItem(item.file, item.page, item.isImage, item.from, item.part?.nest(p) ?: p)
        items[at] = piece(top); items.add(at + 1, piece(bottom))
        modified = true
        adapter.notifyDataSetChanged(); refreshTitle()
        toast("Page coupée en deux. N'oubliez pas d'enregistrer.")
    }

    // ---------- Supprimer ----------

    private fun deletePage(pos: Int) {
        if (pos >= items.size) return
        if (items.size == 1) { toast("Un PDF doit garder au moins une page."); return }
        items.removeAt(pos)
        modified = true
        adapter.notifyDataSetChanged()
        refreshTitle()
    }

    // ---------- Ajouter ----------

    private fun addPages() {
        lateinit var dialog: AlertDialog
        dialog = AlertDialog.Builder(this)
            .setCustomTitle(closableTitle("Ajouter des pages") { dialog.dismiss() })
            .setItems(arrayOf("📝  Créer une page de texte", "📚  Depuis la bibliothèque", "📁  Depuis la tablette (PDF ou image)", "💡  Une page d'ambiance lumière")) { _, which ->
                when (which) { 0 -> createPage(); 1 -> pickFromLibrary(); 2 -> pickFromDevice(); else -> addAmbiance() }
            }
            .show()
    }

    /** Une page écrite pour ce document seulement : elle n'entre pas dans la bibliothèque. */
    private fun createPage() =
        startActivityForResult(Intent(this, PageDesignerActivity::class.java).putExtra(PageDesignerActivity.EXTRA_INSERT, true), REQ_PAGE)

    private fun pickFromLibrary() = DocPicker.choose(this) { append(Store.file(it), !it.isPdf, it) }

    private fun addAmbiance() = AmbiancePages.choose(this, { AmbiancePages.newPage(this, REQ_AMBIANCE) }) { placeAmbiance(it) }

    /** Où poser la page d'ambiance [s] : sa lumière part quand on y arrive et reste sur les pages suivantes. */
    private fun placeAmbiance(s: Song) = place("« ${s.title} »", PageItem(Store.file(s), 0, false, s), "Page d'ambiance ajoutée.")

    /** Demande où insérer [item]. [endFirst] : « À la fin » est proposé en premier. */
    private fun place(name: String, item: PageItem, done: String, endFirst: Boolean = false) {
        val spots = (0..items.size).map { at ->
            at to if (at == 0) "Au début" else if (at == items.size) "À la fin (après la page $at)" else "Entre les pages $at et ${at + 1}"
        }.let { if (endFirst) listOf(it.last()) + it.dropLast(1) else it }
        AlertDialog.Builder(this).setTitle("Où mettre $name ?")
            .setItems(spots.map { it.second }.toTypedArray()) { _, i ->
                val at = spots[i].first
                items.add(at.coerceAtMost(items.size), item)
                modified = true
                adapter.notifyDataSetChanged(); refreshTitle()
                grid.post { grid.smoothScrollToPosition(at) }
                toast("$done N'oubliez pas d'enregistrer.")
            }.setNegativeButton("Annuler", null).show()
    }

    private fun pickFromDevice() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, Docs.MIME_TYPES)
            .showAllStorage()
        startActivityForResult(i, REQ_ADD)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_AMBIANCE) {
            if (resultCode == RESULT_OK) Store.song(data?.getStringExtra(PageDesignerActivity.EXTRA_CREATED) ?: "")?.let { placeAmbiance(it) }
            return
        }
        if (requestCode == REQ_PAGE) {
            val f = File(data?.getStringExtra(PageDesignerActivity.EXTRA_FILE) ?: return)
            if (resultCode != RESULT_OK) return
            created.add(f)
            place("cette page", PageItem(f, 0, false), "Page ajoutée.", endFirst = true)
            return
        }
        val uri: Uri = data?.data ?: return
        if (requestCode != REQ_ADD || resultCode != RESULT_OK) return
        try {
            val kind = Docs.kindFor(contentResolver.getType(uri), uri.lastPathSegment ?: "") ?: "pdf"
            val f = File(cacheDir, "add_${System.currentTimeMillis()}.$kind")
            contentResolver.openInputStream(uri)!!.use { input -> f.outputStream().use { input.copyTo(it) } }
            append(f, kind != "pdf")
        } catch (e: Exception) {
            toast("Fichier illisible.")
        }
    }

    /** Ajoute à la fin toutes les pages d'un PDF, ou une image (= une page). */
    private fun append(f: File, isImage: Boolean, from: Song? = null) {
        if (isImage) {
            if (!Docs.isValidImage(f)) { toast("Image illisible."); return }
            items.add(PageItem(f, 0, true, from)); afterAdd(1); return
        }
        worker.execute {
            val n = renderer(f)?.pageCount ?: 0
            main.post {
                if (n == 0) { toast("PDF illisible."); return@post }
                for (i in 0 until n) items.add(PageItem(f, i, false, from))
                afterAdd(n)
            }
        }
    }

    private fun afterAdd(n: Int) {
        modified = true
        adapter.notifyDataSetChanged()
        refreshTitle()
        grid.post { grid.smoothScrollToPosition(items.size - 1) }
        toast("$n page(s) ajoutée(s) à la fin. Appui long pour les déplacer.")
    }

    // ---------- Enregistrer ----------

    private fun save(asCopy: Boolean) {
        if (items.isEmpty()) return
        if (!modified && !asCopy) { toast("Aucune modification."); return }
        if (asCopy) {
            askText("Nom de la copie", song.title + " (modifié)", "Enregistrer") { doSave(it) }
        } else {
            doSave(null)
        }
    }

    private fun doSave(copyTitle: String?) {
        val progress = ProgressDialog(this).apply {
            setMessage("Enregistrement du PDF…"); setCancelable(false); show()
        }
        val snapshot = ArrayList(items)
        val target = if (copyTitle != null) Song(Store.newId(), copyTitle, "pdf") else song
        Thread {
            val tmp = File(cacheDir, "edit_${System.currentTimeMillis()}.pdf")
            val error = try {
                writePdf(snapshot, tmp); null
            } catch (e: Throwable) { e.message ?: e.toString() }
            main.post {
                progress.dismiss()
                if (error != null) { tmp.delete(); toast("Échec de l'enregistrement : $error"); return@post }
                // Les miniatures et lecteurs ouverts sur l'ancien fichier sont fermés avant de le remplacer
                worker.execute {
                    renderers.values.forEach { it.close() }; renderers.clear()
                    main.post {
                        val dest = Store.file(target)
                        dest.delete()
                        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
                        Store.saveSong(target)
                        AmbiancePages.afterEdit(this, song, target, snapshot.map { it.from to it.page })
                        Store.clearText(target.id)
                        TextIndex.indexMissing(this)
                        modified = false
                        toast(if (copyTitle != null) "Copie « $copyTitle » ajoutée à la bibliothèque." else "PDF enregistré.")
                        finish()
                    }
                }
            }
        }.start()
    }

    /** Construit le nouveau PDF avec PdfBox : pages copiées telles quelles (texte conservé), images ajoutées. */
    private fun writePdf(pages: List<PageItem>, out: File) {
        TextIndex.ensureInit(this)
        val sources = HashMap<String, PDDocument>()
        val doc = PDDocument()
        try {
            for (item in pages) {
                if (item.isImage) {
                    val bmp = render(item, 2000, 2000) ?: continue
                    val w = 595f
                    val h = w * bmp.height / bmp.width
                    val page = PDPage(PDRectangle(w, h))
                    doc.addPage(page)
                    val img = JPEGFactory.createFromImage(doc, bmp, 0.9f)
                    PDPageContentStream(doc, page).use { cs -> cs.drawImage(img, 0f, 0f, w, h) }
                    bmp.recycle()
                } else {
                    val src = sources.getOrPut(item.file.path) { PDDocument.load(item.file) }
                    val from = src.getPage(item.page)
                    val page = doc.importPage(from)
                    // polices et images héritées du document : la copie ne les prend pas d'elle-même
                    if (!from.cosObject.containsKey(COSName.RESOURCES)) from.resources?.let { page.resources = it }
                    item.part?.let { PageCut.apply(doc, page, it) }
                }
            }
            doc.save(out)
        } finally {
            doc.close()
            sources.values.forEach { it.close() }
        }
    }

    // ---------- Menu / retour ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 1, 0, "Enregistrer une copie").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { onBackPressed(); return true }
            1 -> { save(asCopy = true); return true }
        }
        return super.onOptionsItemSelected(item)
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!modified) { super.onBackPressed(); return }
        AlertDialog.Builder(this)
            .setMessage("Enregistrer les modifications du PDF ?")
            .setPositiveButton("Enregistrer") { _, _ -> save(asCopy = false) }
            .setNegativeButton("Abandonner") { _, _ -> modified = false; finish() }
            .setNeutralButton("Annuler", null)
            .show()
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        worker.execute { renderers.values.forEach { it.close() }; renderers.clear(); created.forEach { it.delete() } }
        worker.shutdown()
    }

    companion object {
        const val EXTRA_ID = "song_id"
        private const val REQ_ADD = 4
        private const val REQ_AMBIANCE = 5
        private const val REQ_PAGE = 6
    }
}
