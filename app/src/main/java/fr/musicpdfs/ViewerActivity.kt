package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Point
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.content.res.Configuration
import java.util.concurrent.Executors
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar

/**
 * Lecteur plein écran. Les PDF et images de la setlist sont lus à la suite, comme un seul document.
 *
 * Page suivante : pédale (Page Down, flèche droite/bas, Espace, Entrée, piste suivante, volume -)
 *                 ou appui sur la moitié droite de l'écran.
 * Page précédente : pédale (Page Up, flèche gauche/haut, piste précédente, volume +)
 *                 ou appui sur la moitié gauche de l'écran.
 */
class ViewerActivity : Activity() {
    private class PageRef(val song: Int, val page: Int)

    private val worker = Executors.newSingleThreadExecutor() // PdfRenderer : un seul thread
    private val main = Handler(Looper.getMainLooper())
    private val renderers = ArrayList<PdfRenderer?>()          // accès uniquement depuis worker (null = image)
    private val imageFiles = ArrayList<java.io.File?>()
    private val titles = ArrayList<String>()
    private val songsShown = ArrayList<Song>()
    private val pages = ArrayList<PageRef>()
    private val cache = HashMap<Int, Bitmap>()                 // accès uniquement depuis main
    private var current = 0
    private var generation = 0                                 // invalide le cache (rotation)

    private lateinit var image: ImageView
    /** Second écran (projecteur) : sans effet tant qu'aucun n'est branché. */
    private val projector by lazy { Projector(this) { refreshProjection() } }
    private val projWorker = Executors.newSingleThreadExecutor() // texte des PDF et images du projecteur
    private val projConfigs = HashMap<Int, Projection.Config>()   // par titre de la setlist (main)
    private val projTexts = HashMap<Int, List<String>>()          // texte lu dans le PDF, par titre (main)
    private val projTextPending = HashSet<Int>()
    private var projGen = 0
    private val lightConfigs = HashMap<Int, Lights.Config>()      // ambiances lumière, par titre de la setlist (main)
    /** Ambiance choisie d'un appui sur une pastille : elle reste tant que l'ambiance prévue pour les pages ne change pas. */
    private var lightManual = false
    private var lightAuto: String? = null
    private lateinit var dotsScroll: android.widget.HorizontalScrollView
    private lateinit var dots: LinearLayout
    private lateinit var info: TextView
    private val hideInfo = Runnable { info.animate().alpha(0f).setDuration(400) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)

        image = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }
        dark = readerDark(this)
        applyDark()
        info = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(0xB0000000.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(dp(14), dp(6), dp(14), dp(6))
            text = "Chargement…"
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(image, FrameLayout.LayoutParams(-1, -1))
            addView(info, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(12)
            })
        }
        // Pastilles de couleur des lumières (visibles seulement si les lumières sont activées)
        dots = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = roundRect(0x99000000.toInt(), 0, 24, 0)
        }
        dotsScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(dots)
            visibility = View.GONE
        }
        root.addView(dotsScroll, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        nav = buildNavPanel()
        root.addView(nav, FrameLayout.LayoutParams(-1, -1))
        setContentView(root)

        // Appui court : page suivante / précédente. Glisser : idem. Appui long : menu de navigation.
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent) = true
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if (e.x > image.width / 2f) next() else previous(); return true
            }
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, vx: Float, vy: Float): Boolean {
                if (Math.abs(vx) < Math.abs(vy) || Math.abs(vx) < dp(300)) return false
                if (vx < 0) next() else previous(); return true
            }
            override fun onLongPress(e: MotionEvent) { openNav() }
        })
        image.setOnTouchListener { _, ev -> gestures.onTouchEvent(ev); true }

        TextIndex.indexMissing(this)
        val ids = intent.getStringArrayExtra(EXTRA_IDS) ?: emptyArray()
        worker.execute {
            val loadedTitles = ArrayList<String>()
            val loadedSongs = ArrayList<Song>()
            val loadedPages = ArrayList<PageRef>()
            for (id in ids) {
                val song = Store.song(id) ?: continue
                val f = Store.file(song)
                if (!f.exists()) continue
                val songIndex = renderers.size
                if (song.isPdf) {
                    val r = try {
                        PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY))
                    } catch (e: Exception) { null } ?: continue
                    renderers.add(r); imageFiles.add(null)
                    for (p in 0 until r.pageCount) loadedPages.add(PageRef(songIndex, p))
                } else {
                    renderers.add(null); imageFiles.add(f)
                    loadedPages.add(PageRef(songIndex, 0))
                }
                loadedTitles.add(song.title)
                loadedSongs.add(song)
            }
            main.post {
                titles.addAll(loadedTitles)
                songsShown.addAll(loadedSongs)
                pages.addAll(loadedPages)
                if (pages.isEmpty()) { toast("Aucune page à afficher."); finish() } else show(0)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive()
    }

    @Suppress("DEPRECATION")
    private fun immersive() {
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
            or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // Rotation : on redessine à la nouvelle taille
        generation++
        cache.clear()
        if (pages.isNotEmpty()) image.post { show(current) }
    }

    // ---------- Navigation ----------

    private fun next() {
        if (pages.isEmpty()) return
        if (current < pages.size - 1) show(current + 1) else flashInfo("Fin de la setlist")
    }

    private fun previous() {
        if (pages.isEmpty()) return
        if (current > 0) show(current - 1) else flashInfo("Début")
    }

    private fun show(index: Int) {
        current = index
        val cached = cache[index]
        if (cached != null) image.setImageBitmap(cached) else request(index)
        // Pré-calcule les pages voisines pour un changement instantané
        if (index + 1 < pages.size) request(index + 1)
        if (index - 1 >= 0) request(index - 1)
        // Libère les pages éloignées
        cache.keys.filter { it < index - 2 || it > index + 2 }.forEach { cache.remove(it) }
        refreshProjection()
        refreshLights()

        val ref = pages[index]
        val songPages = pages.count { it.song == ref.song }
        val pageInfo = if (songPages > 1) "  •  page ${ref.page + 1}/$songPages" else ""
        flashInfo("${ref.song + 1}/${titles.size}  •  ${titles[ref.song]}$pageInfo")
    }

    private val pending = HashSet<Int>()

    private fun request(index: Int) {
        if (cache.containsKey(index) || !pending.add(index)) return
        val gen = generation
        val size = screenSize()
        val ref = pages[index]
        worker.execute {
            val bmp = try { render(ref, size.x, size.y) } catch (e: Throwable) { null }
            main.post {
                pending.remove(index)
                if (bmp == null || gen != generation || isFinishing) return@post
                if (Math.abs(index - current) <= 2) cache[index] = bmp
                if (index == current) image.setImageBitmap(bmp)
            }
        }
    }

    /** Dessine une page à la taille de l'écran (appelé sur le thread worker). */
    private fun render(ref: PageRef, maxW: Int, maxH: Int): Bitmap? {
        imageFiles.getOrNull(ref.song)?.let { return Docs.decodeImage(it, maxW, maxH) }
        val r = renderers.getOrNull(ref.song) ?: return null
        val page = r.openPage(ref.page)
        try {
            val scale = minOf(maxW.toFloat() / page.width, maxH.toFloat() / page.height)
            val w = maxOf(1, (page.width * scale).toInt())
            val h = maxOf(1, (page.height * scale).toInt())
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            return bmp
        } finally {
            page.close()
        }
    }

    private fun screenSize(): Point {
        val p = Point()
        windowManager.defaultDisplay.getRealSize(p)
        return p
    }

    private fun flashInfo(text: String) {
        info.text = text
        info.animate().cancel()
        info.alpha = 1f
        main.removeCallbacks(hideInfo)
        main.postDelayed(hideInfo, 2500)
    }

    // ---------- Pédale Bluetooth / clavier ----------

    private fun isNextKey(code: Int) = code == KeyEvent.KEYCODE_PAGE_DOWN ||
        code == KeyEvent.KEYCODE_DPAD_RIGHT || code == KeyEvent.KEYCODE_DPAD_DOWN ||
        code == KeyEvent.KEYCODE_SPACE || code == KeyEvent.KEYCODE_ENTER ||
        code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_DPAD_CENTER ||
        code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_VOLUME_DOWN

    private fun isPrevKey(code: Int) = code == KeyEvent.KEYCODE_PAGE_UP ||
        code == KeyEvent.KEYCODE_DPAD_LEFT || code == KeyEvent.KEYCODE_DPAD_UP ||
        code == KeyEvent.KEYCODE_MEDIA_PREVIOUS || code == KeyEvent.KEYCODE_VOLUME_UP ||
        code == KeyEvent.KEYCODE_DEL

    /** Touches de la pédale qui ne servent jamais à écrire (utilisables même menu ouvert). */
    private fun isPedalOnly(code: Int) = code == KeyEvent.KEYCODE_PAGE_DOWN || code == KeyEvent.KEYCODE_PAGE_UP ||
        code == KeyEvent.KEYCODE_MEDIA_NEXT || code == KeyEvent.KEYCODE_MEDIA_PREVIOUS ||
        code == KeyEvent.KEYCODE_VOLUME_DOWN || code == KeyEvent.KEYCODE_VOLUME_UP

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (navOpen()) {
            if (keyCode == KeyEvent.KEYCODE_BACK) { closeNav(); return true }
            if (!isPedalOnly(keyCode)) return super.onKeyDown(keyCode, event)
            closeNav()
        }
        val isNext = isNextKey(keyCode)
        val isPrev = isPrevKey(keyCode)
        if (!isNext && !isPrev) return super.onKeyDown(keyCode, event)
        // Pédale maintenue appuyée : on ne tourne qu'une seule page
        if (event.repeatCount == 0) { if (isNext) next() else previous() }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if ((isNextKey(keyCode) || isPrevKey(keyCode)) && (!navOpen() || isPedalOnly(keyCode))) true
        else super.onKeyUp(keyCode, event)

    // ---------- Menu de navigation (appui long) ----------

    private lateinit var nav: FrameLayout
    private lateinit var navSeek: SeekBar
    private lateinit var navSeekLabel: TextView
    private lateinit var navSearch: EditText
    private lateinit var navResultsLabel: TextView
    private lateinit var navThumbs: LinearLayout
    private lateinit var navThumbsScroll: HorizontalScrollView
    private var searchGeneration = 0
    private val runSearch = Runnable { search() }

    private fun navOpen() = ::nav.isInitialized && nav.visibility == View.VISIBLE

    private fun pageLabel(i: Int): String {
        val ref = pages[i]
        return "Page ${i + 1} / ${pages.size}   •   ${ref.song + 1}. ${titles[ref.song]}"
    }

    private var darkButton: android.widget.Button? = null
    /** Mode du moment : part du réglage par défaut (Réglages › Lecteur), bascule rapide ici. */
    private var dark = true

    private fun refreshDarkButton() {
        darkButton?.text = if (dark) "☀ Passer en mode clair (fond blanc)" else "🌙 Passer en mode sombre (fond noir)"
    }

    /** Mode sombre : fond noir, texte blanc ; les couleurs gardent leur teinte (surlignage, logos). */
    private fun applyDark() {
        image.colorFilter = if (dark) darkFilter() else null
    }

    private fun buildNavPanel(): FrameLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            // Assez transparent pour voir la page derrière
            background = roundRect(0xB0101010.toInt(), 0x99E53935.toInt(), 16, 1)
            setPadding(dp(12), dp(8), dp(12), dp(10))
            isClickable = true // les appuis dans le panneau ne le ferment pas
        }
        // Ligne 1 : Début / Fin / fermer
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER_VERTICAL)
            addView(actionButton("⏮ Début") { jump(0) }.apply { minHeight = dp(44) },
                LinearLayout.LayoutParams(0, -2, 1f))
            addView(actionButton("Fin ⏭") { jump(pages.size - 1) }.apply { minHeight = dp(44) },
                LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
            addView(TextView(context).apply {
                text = "✕"; textSize = 22f; setTextColor(TEXT_COLOR); setPadding(dp(16), dp(4), dp(6), dp(4))
                setOnClickListener { closeNav() }
            })
        })
        // Mode sombre (couleurs inversées) / mode clair
        darkButton = actionButton("") { dark = !dark; applyDark(); refreshDarkButton(); refreshProjection() }.apply { minHeight = dp(44) }
        refreshDarkButton()
        panel.addView(darkButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Projecteur (second écran)
        panel.addView(actionButton("📽  Projecteur (paroles et image sur un 2e écran)…") { projectorDialog() }.apply { minHeight = dp(44) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Lumières (ambiances DMX / Art-Net)
        panel.addView(actionButton("💡  Lumières (ambiance de cette page)…") { lightsDialog() }.apply { minHeight = dp(44) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Ligne 2 : curseur rapide
        navSeekLabel = subText().apply { setPadding(dp(4), dp(8), dp(4), 0); setTextColor(TEXT_COLOR) }
        panel.addView(navSeekLabel)
        navSeek = SeekBar(this).apply {
            setPadding(dp(16), dp(10), dp(16), dp(10))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (pages.isNotEmpty()) navSeekLabel.text = pageLabel(p)
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) { show(sb.progress) }
            })
        }
        panel.addView(navSeek)
        // Ligne 3 : recherche dans le texte
        navSearch = searchBox("Chercher un mot dans la setlist (3 lettres min.)") {
            main.removeCallbacks(runSearch)
            main.postDelayed(runSearch, 350)
        }
        panel.addView(navSearch, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        navResultsLabel = subText().apply { setPadding(dp(4), dp(6), dp(4), dp(4)) }
        panel.addView(navResultsLabel)
        // Ligne 4 : miniatures des pages trouvées
        navThumbs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        navThumbsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(navThumbs)
            visibility = View.GONE
        }
        panel.addView(navThumbsScroll, LinearLayout.LayoutParams(-1, -2))

        return FrameLayout(this).apply {
            visibility = View.GONE
            setOnClickListener { closeNav() } // appui en dehors du panneau : fermer
            addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply {
                setMargins(dp(12), dp(12), dp(12), dp(16))
            })
        }
    }

    /** Recherche : titres + texte des PDF de la setlist, 20 pages au maximum. */
    private fun search() {
        val q = TextIndex.normalize(navSearch.text.toString())
        navThumbs.removeAllViews()
        val gen = ++searchGeneration
        if (q.length < 3) {
            navThumbsScroll.visibility = View.GONE
            navResultsLabel.text = if (q.isEmpty()) "" else "Tapez au moins 3 lettres…"
            return
        }
        val found = LinkedHashSet<Int>()
        // 1) titres qui correspondent : première page du titre
        titles.forEachIndexed { i, t -> if (TextIndex.normalize(t).contains(q)) found.add(pages.indexOfFirst { it.song == i }) }
        // 2) pages dont le texte contient la recherche
        var notIndexed = 0
        songsShown.forEachIndexed { i, song ->
            if (!song.isPdf) return@forEachIndexed
            if (!Store.isTextIndexed(song.id)) { notIndexed++; return@forEachIndexed }
            val first = pages.indexOfFirst { it.song == i }
            for (p in Store.searchText(song.id, q)) {
                val g = first + p
                if (first >= 0 && g < pages.size && pages[g].song == i) found.add(g)
            }
        }
        val results = found.filter { it >= 0 }.take(MAX_RESULTS)
        navResultsLabel.text = when {
            results.isEmpty() && notIndexed > 0 -> "Lecture du texte des PDF en cours… réessayez dans un instant."
            results.isEmpty() -> "Aucune page trouvée."
            else -> (if (found.size > MAX_RESULTS) "$MAX_RESULTS premières pages" else "${results.size} page(s) trouvée(s)") +
                " — touchez une miniature pour y aller"
        }
        navThumbsScroll.visibility = if (results.isEmpty()) View.GONE else View.VISIBLE
        val tw = dp(92); val th = dp(130)
        for (index in results) {
            val img = ImageView(this).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                setBackgroundColor(0xFF2A2A2A.toInt())
                if (dark) colorFilter = darkFilter()
            }
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setGravity(Gravity.CENTER_HORIZONTAL)
                setPadding(dp(4), dp(4), dp(4), dp(4))
                background = cardBackground()
                addView(img, LinearLayout.LayoutParams(tw, th))
                addView(subText().apply {
                    text = "p. ${index + 1}"
                    setTextColor(TEXT_COLOR); setTypeface(Typeface.DEFAULT_BOLD); gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(tw, -2))
                addView(subText().apply {
                    text = titles[pages[index].song]; textSize = 11f; gravity = Gravity.CENTER
                    setSingleLine(); ellipsize = android.text.TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(tw, -2))
                setOnClickListener { jump(index); closeNav() }
            }
            navThumbs.addView(cell, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
            // Miniature dessinée en arrière-plan
            val ref = pages[index]
            worker.execute {
                val bmp = try { render(ref, tw, th) } catch (e: Throwable) { null }
                main.post { if (gen == searchGeneration && bmp != null) img.setImageBitmap(bmp) }
            }
        }
    }

    private fun openNav() {
        if (pages.isEmpty()) return
        navSeek.max = pages.size - 1
        navSeek.progress = current
        navSeekLabel.text = pageLabel(current)
        nav.visibility = View.VISIBLE
        info.visibility = View.GONE
    }

    private fun closeNav() {
        nav.visibility = View.GONE
        info.visibility = View.VISIBLE
        navSearch.clearFocus()
        (getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(nav.windowToken, 0)
        immersive()
    }

    private fun jump(index: Int) {
        if (pages.isEmpty()) return
        val i = index.coerceIn(0, pages.size - 1)
        show(i)
        if (navOpen()) navSeek.progress = i
    }

    override fun onStart() {
        super.onStart()
        projector.start()
    }

    override fun onResume() {
        super.onResume()
        // Réglages de projection peut-être modifiés entre-temps (fenêtre « Projection de ce titre »)
        projConfigs.clear()
        refreshProjection()
        lightConfigs.clear()
        refreshLights()
        buildDots()
    }

    override fun onStop() {
        super.onStop()
        projector.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        generation++
        projGen++
        projector.stop()
        main.removeCallbacksAndMessages(null)
        worker.execute { renderers.forEach { it?.close() }; renderers.clear() }
        worker.shutdown()
        projWorker.shutdownNow()
    }

    // ---------- Projecteur (second écran) ----------

    private fun projConfig(songIndex: Int): Projection.Config? {
        val song = songsShown.getOrNull(songIndex) ?: return null
        return projConfigs.getOrPut(songIndex) { Projection.configFor(this, song) }
    }

    /** Met à jour ce que montre le projecteur pour la page en cours. */
    private fun refreshProjection() {
        val v = projector.view ?: return
        val gen = ++projGen
        if (pages.isEmpty() || current >= pages.size) { showBg(v, Projection.defaultBg(this), "", gen); return }
        val ref = pages[current]
        val cfg = projConfig(ref.song) ?: return
        when (Projection.mode(this)) {
            Projection.MODE_PAGE -> {
                val size = projector.size ?: return
                val filter = if (dark) darkFilter() else null
                worker.execute {
                    val bmp = try { render(ref, size.x, size.y) } catch (e: Throwable) { null }
                    main.post { if (gen == projGen && !isFinishing) projector.view?.setContent(null, "", bmp, filter) }
                }
            }
            Projection.MODE_IMAGE -> showBg(v, Projection.bgFor(this, cfg, ref.page), "", gen)
            else -> {
                val custom = cfg.pageText[ref.page]
                val text = custom ?: projTexts[ref.song]?.getOrNull(ref.page)
                if (text == null && custom == null) loadProjText(ref.song)
                showBg(v, Projection.bgFor(this, cfg, ref.page), text ?: "", gen)
            }
        }
    }

    /** Image de fond lue en arrière-plan (la page de la tablette ne doit jamais attendre). */
    private fun showBg(v: ProjectionView, key: String, text: String, gen: Int) {
        if (key == Projection.BG_NONE) { v.setContent(null, text); return }
        projWorker.execute {
            val bmp = Projection.bitmap(this, key)
            main.post { if (gen == projGen && !isFinishing) projector.view?.setContent(bmp, text) }
        }
    }

    /** Lit une fois le texte de chaque page d'un PDF de la setlist (avec casse et retours à la ligne). */
    private fun loadProjText(songIndex: Int) {
        val song = songsShown.getOrNull(songIndex) ?: return
        if (!song.isPdf) { projTexts[songIndex] = emptyList(); return }
        if (!projTextPending.add(songIndex)) return
        val f = Store.file(song)
        projWorker.execute {
            val pagesText = Projection.extractPages(this, f)
            main.post {
                projTextPending.remove(songIndex)
                if (isFinishing) return@post
                projTexts[songIndex] = pagesText
                if (pages.getOrNull(current)?.song == songIndex) refreshProjection()
            }
        }
    }

    /** Fenêtre « Projecteur » (menu de navigation) : état de l'écran, mode, images. */
    private fun projectorDialog() {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val name = projector.displayName
        box.addView(subText().apply {
            setTextColor(TEXT_COLOR)
            text = if (name != null) "✅ Écran détecté : $name" else
                "Aucun projecteur détecté pour l'instant.\nBranchez-le en HDMI (adaptateur USB-C vers HDMI) ou connectez-le " +
                "sans fil (Smart View, Miracast, Cast…) : il est détecté tout seul, même pendant la lecture."
        })
        box.addView(subText().apply { text = "Ce que montre le projecteur :"; setPadding(0, dp(12), 0, dp(4)) })
        var dlg: AlertDialog? = null
        val modeButtons = ArrayList<android.widget.Button>()
        fun refreshModes() {
            val m = Projection.mode(this)
            Projection.MODES.forEachIndexed { i, k -> modeButtons[i].text = (if (k == m) "● " else "○ ") + Projection.MODE_LABELS[i] }
        }
        Projection.MODES.forEachIndexed { i, k ->
            val b = actionButton("") { Projection.setMode(this, k); refreshModes(); projector.update() }.apply { minHeight = dp(44) }
            modeButtons.add(b)
            box.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        refreshModes()
        box.addView(actionButton("🖼  Image par défaut (tous les titres)…") {
            Projection.chooseImage(this, "Image par défaut", Projection.defaultBg(this), null,
                importer = { dlg?.dismiss(); startActivityForResult(Projection.pickIntent(), REQ_PROJ_IMAGE) }) {
                Projection.setDefaultBg(this, it); refreshProjection()
            }
        }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        val song = pages.getOrNull(current)?.let { songsShown.getOrNull(it.song) }
        if (song != null) box.addView(actionButton("📽  Projection de « ${song.title} »…") {
            dlg?.dismiss(); closeNav(); Projection.openEditor(this, song)
        }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        dlg = AlertDialog.Builder(this).setTitle("📽  Projecteur")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK", null).create()
        dlg.setOnDismissListener { immersive() }
        dlg.show()
    }

    // ---------- Lumières (ambiances DMX via Art-Net) ----------

    private fun lightConfig(songIndex: Int): Lights.Config? {
        val song = songsShown.getOrNull(songIndex) ?: return null
        return lightConfigs.getOrPut(songIndex) { Lights.configFor(this, song) }
    }

    /**
     * Envoie l'ambiance de la page en cours (rien si les lumières sont désactivées ou « ne rien changer »).
     * Après un appui sur une pastille, rien n'est renvoyé tant que l'ambiance prévue reste la même.
     */
    private fun refreshLights() {
        if (!Lights.enabled(this) || pages.isEmpty() || current >= pages.size) return
        val ref = pages[current]
        val cfg = lightConfig(ref.song) ?: return
        val id = Lights.sceneIdFor(this, cfg, ref.page)
        if (lightManual && id == lightAuto) return
        lightManual = false
        lightAuto = id
        Lights.play(this, id)
        highlightDots()
    }

    /** Rangée de pastilles (en haut ou en bas, selon les réglages des lumières). */
    private fun buildDots() {
        dots.removeAllViews()
        val mode = Lights.dotsMode(this)
        if (!Lights.enabled(this) || mode == Lights.DOTS_OFF) { dotsScroll.visibility = View.GONE; return }
        val size = dp(if (isPhone) 34 else 42)
        for (id in Lights.dotIds(this)) {
            val v = TextView(this).apply {
                tag = id
                gravity = Gravity.CENTER
                setTextColor(Color.WHITE); textSize = 14f
                text = if (id == Lights.OFF) "⏹" else if (Lights.isSequence(context, id)) "🔁" else if (Lights.isScenario(context, id)) "🎛" else ""
                helpTip(Lights.sceneLabel(context, id))
                setOnClickListener {
                    lightManual = true
                    Lights.play(this@ViewerActivity, id)
                    highlightDots()
                    flashInfo("💡 " + Lights.sceneLabel(this@ViewerActivity, id))
                }
            }
            dots.addView(v, LinearLayout.LayoutParams(size, size).apply { leftMargin = dp(5); rightMargin = dp(5) })
        }
        (dotsScroll.layoutParams as FrameLayout.LayoutParams).apply {
            gravity = (if (mode == Lights.DOTS_BOTTOM) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
            topMargin = if (mode == Lights.DOTS_TOP) dp(10) else 0
            bottomMargin = if (mode == Lights.DOTS_BOTTOM) dp(56) else 0
            dotsScroll.layoutParams = this
        }
        dotsScroll.visibility = View.VISIBLE
        highlightDots()
    }

    /** Entoure la pastille de l'ambiance en cours. */
    private fun highlightDots() {
        if (!::dots.isInitialized) return
        val cur = Lights.Output.currentId
        for (i in 0 until dots.childCount) {
            val v = dots.getChildAt(i)
            val on = v.tag == cur
            v.background = Lights.swatch(this, v.tag as String, 30, if (on) Color.WHITE else 0xFF777777.toInt(), if (on) 3 else 1)
        }
    }

    private fun lightsDialog() {
        val ref = pages.getOrNull(current)
        val song = ref?.let { songsShown.getOrNull(it.song) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        box.addView(subText().apply {
            setTextColor(TEXT_COLOR)
            text = when {
                !Lights.enabled(this@ViewerActivity) -> "Envoi aux lumières désactivé (« ⚙ Réglages des lumières » pour l'activer). Les ambiances choisies sont tout de même enregistrées."
                Lights.Output.lastError != null -> "⚠ Envoi impossible : ${Lights.Output.lastError}\nLa tablette est-elle connectée au Wi-Fi du boîtier ?"
                else -> "✅ Ambiance en cours : " + (Lights.Output.currentName ?: "aucune envoyée")
            }
        })
        var dlg: AlertDialog? = null
        fun add(label: String, action: () -> Unit) = box.addView(actionButton(label) { dlg?.dismiss(); action() }.apply { minHeight = dp(44) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        if (ref != null && song != null) {
            val cfg = lightConfig(ref.song)!!
            val here = cfg.pages[ref.page]
            add("💡  Ambiance à partir de cette page (p. ${ref.page + 1}) : " +
                (if (here != null) Lights.sceneLabel(this, here) else "comme avant") + "…") {
                Lights.chooseScene(this, "Ambiance à partir de la page ${ref.page + 1}", here ?: SAME_LIGHT, SAME_LIGHT to "Comme avant") { id ->
                    if (id == SAME_LIGHT) cfg.pages.remove(ref.page) else cfg.pages[ref.page] = id
                    Lights.save(this, song.id, cfg)
                    lightManual = false
                    refreshLights()
                    immersive()
                }
            }
            add("💡  Lumières de « ${song.title} » (toutes les pages)…") { closeNav(); Lights.openEditor(this, song) }
        }
        add("⏹  Éteindre les lumières maintenant") { lightManual = true; Lights.play(this, Lights.OFF); highlightDots() }
        add("⚙  Réglages des lumières (boîtier, ambiances)…") { closeNav(); startActivity(Intent(this, LightsActivity::class.java)) }
        dlg = AlertDialog.Builder(this).setTitle("💡  Lumières")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK", null).create()
        dlg.setOnDismissListener { immersive() }
        dlg.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_PROJ_IMAGE || resultCode != RESULT_OK || uri == null) return
        val key = Projection.importImage(this, uri)
        if (key == null) { toast("Image illisible."); return }
        Projection.setDefaultBg(this, key)
        refreshProjection()
    }

    companion object {
        const val EXTRA_IDS = "song_ids"
        const val EXTRA_TITLE = "title"
        private const val MAX_RESULTS = 20
        private const val REQ_PROJ_IMAGE = 41
        private const val SAME_LIGHT = "__same"
    }
}
