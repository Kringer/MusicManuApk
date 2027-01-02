package fr.musicpdfs

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * « 💡 Lumières » d'un titre : l'ambiance de tout le titre, et pour chaque page « Ambiance à partir d'ici »
 * (elle reste jusqu'à la prochaine page qui en choisit une autre). Tout est enregistré aussitôt.
 */
class LightsEditorActivity : Activity() {
    private lateinit var song: Song
    private lateinit var cfg: Lights.Config
    /** Ouvert depuis une setlist : les changements ne valent que pour elle (question « bibliothèque ? » en sortant). */
    private var setlistId: String? = null
    private var changed = false
    private var asked = false
    private var pageCount = 0
    private val worker = Executors.newSingleThreadExecutor()
    private var renderer: PdfRenderer? = null   // worker uniquement
    private val main = Handler(Looper.getMainLooper())
    private lateinit var list: LinearLayout
    private lateinit var songLabel: TextView
    private lateinit var songSwatch: View
    private val infos = ArrayList<TextView>()
    private val swatches = ArrayList<View>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        song = Store.song(intent.getStringExtra(EXTRA_ID) ?: "") ?: run { finish(); return }
        setupActionBar(true)
        title = "Lumières : " + song.title
        // Une version de setlist sans réglages propres part de ceux du document d'origine
        setlistId = intent.getStringExtra(EXTRA_SETLIST)?.takeIf { Store.setlist(it) != null }
        cfg = Lights.configFor(this, song, setlistId)

        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(40)) }
        list.addView(smallHint("Ambiance des lumières pendant ce titre, page par page. Une ambiance choisie sur une page reste " +
            "jusqu'à la prochaine page qui en choisit une autre." +
            if (!Lights.enabled(this)) "\n⚠ L'envoi aux lumières est désactivé : bouton « ⚙ Lumières » ci-dessous." else ""))
        setlistId?.let { sl ->
            list.addView(smallHint("Setlist « ${Store.setlist(sl)?.name} » : ces lumières ne valent que pour cette setlist. " +
                "En sortant, vous pourrez les appliquer aussi à la bibliothèque.").apply { setTextColor(TEXT_COLOR) })
            if (Lights.hasSetlistConfig(this, sl, song.id)) list.addView(buttonRow(actionButton("↺ Reprendre les lumières de la bibliothèque") {
                confirm("Oublier les lumières propres à cette setlist et reprendre celles de la bibliothèque ?", "Reprendre") {
                    Lights.dropSetlistConfig(this, sl, song.id)
                    changed = false
                    recreate()
                }
            }))
        }

        songSwatch = View(this)
        songLabel = titleText(15f)
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(10), dp(10), dp(10))
            addView(songSwatch, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), 0, 0, 0)
                addView(songLabel)
                addView(subText().apply { text = "Ambiance de tout le titre" })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton("Changer…") { chooseSong() })
        }
        list.addView(cardShell(head))
        list.addView(buttonRow(actionButton("⚙ Lumières (boîtier, ambiances)…") {
            startActivity(android.content.Intent(this, LightsActivity::class.java))
        }))
        setContentView(ScrollView(this).apply { addView(list) })
        applyBackground(R.drawable.logo_poultries_rooster)

        val f = Store.file(song)
        worker.execute {
            val n = if (!song.isPdf) 1 else try {
                PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).also { renderer = it }.pageCount
            } catch (e: Exception) { 0 }
            main.post { if (!isFinishing) { pageCount = n; buildPages() } }
        }
    }

    override fun onResume() {
        super.onResume()
        // ambiances peut-être renommées ou supprimées dans les réglages
        if (::songLabel.isInitialized) refreshAll()
    }

    private fun save() { Lights.saveFor(this, song, setlistId, cfg); changed = true }

    override fun finish() {
        val sl = setlistId
        if (sl == null || !changed || asked || isChangingConfigurations) { super.finish(); return }
        asked = true
        Lights.askApplyToLibrary(this, sl, listOf(song)) { super.finish() }
    }

    private fun paint(v: View, id: String) { v.background = Lights.swatch(this, id) }

    private fun chooseSong() {
        Lights.chooseScene(this, "Ambiance du titre", cfg.song ?: DEFAULT,
            DEFAULT to "Ambiance par défaut (${Lights.sceneLabel(this, Lights.defaultScene(this)).lowercase()})") { id ->
            cfg.song = if (id == DEFAULT) null else id
            save(); refreshAll(); Lights.playFor(this, cfg, 0)
        }
    }

    private fun choosePage(page: Int) {
        Lights.chooseScene(this, "Ambiance à partir de la page ${page + 1}", cfg.pages[page] ?: SAME, SAME to "Comme la page d'avant") { id ->
            if (id == SAME) cfg.pages.remove(page) else cfg.pages[page] = id
            save(); refreshAll(); Lights.playFor(this, cfg, page)
        }
    }

    private fun buildPages() {
        if (pageCount == 0) { list.addView(hint("Document illisible.")); return }
        val thumbW = dp(84); val thumbH = (thumbW * 1.414f).toInt()
        for (p in 0 until pageCount) {
            val thumb = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE) }
            val sw = View(this)
            val info = subText()
            infos.add(info); swatches.add(sw)
            val right = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(10), 0, 0, 0)
                addView(titleText(15f).apply { text = "Page ${p + 1}" })
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(6), 0, dp(4))
                    addView(sw, LinearLayout.LayoutParams(dp(28), dp(28)))
                    addView(info.apply { setPadding(dp(10), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 1f))
                })
                addView(buttonRow(
                    actionButton("💡 Ambiance à partir d'ici…") { choosePage(p) },
                    actionButton("▶ Essayer") {
                        if (!Lights.enabled(this@LightsEditorActivity)) toast("L'envoi aux lumières est désactivé (⚙ Lumières).")
                        else {
                            // déjà en cours : « Essayer » relance l'effet
                            val again = LightsFx.isFx(Lights.Output.currentId) && Lights.Output.currentId == Lights.sceneIdFor(this@LightsEditorActivity, cfg, p)
                            Lights.playFor(this@LightsEditorActivity, cfg, p); if (again) Lights.Output.restart()
                        }
                    }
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
        val songId = cfg.song ?: Lights.defaultScene(this)
        songLabel.text = Lights.sceneLabel(this, songId) + if (cfg.song == null) " (par défaut)" else ""
        paint(songSwatch, songId)
        infos.forEachIndexed { p, info ->
            val id = Lights.sceneIdFor(this, cfg, p)
            info.text = Lights.sceneLabel(this, id) + when {
                cfg.pages.containsKey(p) -> if (LightsFx.isBrief(this, id)) "  •  en arrivant ici" else "  •  à partir d'ici"
                cfg.pages.keys.any { it < p } -> "  •  comme la page d'avant"
                else -> "  •  ambiance du titre"
            }
            paint(swatches[p], id)
        }
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    override fun onDestroy() {
        super.onDestroy()
        main.removeCallbacksAndMessages(null)
        worker.execute { try { renderer?.close() } catch (e: Exception) {}; renderer = null }
        worker.shutdown()
    }

    companion object {
        const val EXTRA_ID = "song_id"
        const val EXTRA_SETLIST = "setlist_id"
        private const val DEFAULT = "__default"
        private const val SAME = "__same"
    }
}
