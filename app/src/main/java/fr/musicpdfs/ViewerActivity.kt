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
 * Pédale maintenue : un flash tant que le pied reste posé, sans tourner la page ([PedalHold]).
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
    /** Passage montré au public : il change (et le défilement repart) à chaque page tournée. */
    private val tvSession = System.currentTimeMillis().toString(36)
    private var tvTurn = 0
    private var tvPage = -1
    private var tvStart = 0L                                   // elapsedRealtime
    private var tvVisible = false                              // lecteur au premier plan
    private val lightConfigs = HashMap<Int, Lights.Config>()      // ambiances lumière, par titre de la setlist (main)
    /** Ambiance choisie d'un appui sur une pastille : elle reste tant que l'ambiance prévue pour les pages ne change pas. */
    private var lightManual = false
    private var lightAuto: String? = null
    /** Contenu de la barre : Programmer / Effets / Éteint, puis les onglets Ambiances, Scénarios, Enchaînements. */
    private lateinit var dotsPanel: LinearLayout
    private var dotsTab = -1                                   // onglet ouvert, gardé pendant la lecture
    private var dotsOff: IconButton? = null
    /** Barre repliable des pastilles : la rangée + une poignée ≡ (glisser pour la descendre / remonter). */
    private lateinit var dotsBox: LinearLayout
    private lateinit var dotsHandle: TextView
    private var dotsOpen = false
    /** Boutons d'effet permanents en bas (choisis pour la setlist) ; [fxActive] : effet appliqué par-dessus. */
    private lateinit var fxBar: LinearLayout
    private var fxActive: String? = null
    private var fxBefore: String? = null
    /** « ⬛ Noir » : à part des autres boutons, il ne défile pas avec eux. C'est l'effet [Lights.OFF] ; [fxUnder] : l'effet qu'il a coupé. */
    private lateinit var blackButton: TextView
    /** « 🌘 Fondu » : comme « Noir », mais tout baisse en 1 ou 2 s ([Lights.fadeOut] ; appui long : choisir la durée). */
    private lateinit var fadeButton: TextView
    private var fxUnder: String? = null
    /** Ce qui jouait au moment du noir, et depuis quand : un enchaînement reprend là où il en serait, pas au début. */
    private var blackFrom: Pair<String, Long>? = null
    private val isBlack get() = Lights.isDark(fxActive)
    private val dots = ArrayList<LinearLayout>()               // toutes les pastilles, tous onglets confondus
    /** Repère « 💡 Rouge à partir d'ici » sur les pages qui changent la lumière. */
    private lateinit var lightMark: TextView
    /** Mode « 🎬 Programmer les lumières » (répétition) : un appui sur une pastille s'enregistre sur la page. Jamais gardé d'une lecture à l'autre. */
    private var lightProgram = false
    /** Lecture d'une setlist : les lumières modifiées ne valent que pour elle (question « bibliothèque ? » en sortant). */
    private var setlistId: String? = null
    private val lightChanged = LinkedHashSet<String>()
    private var lightAsked = false
    /** Tempo de la page (« 🥁 Tempo sur cette page »), et la page pour laquelle il a été ouvert. */
    private lateinit var tempoBadge: TempoBadge
    private var tempoPage = -1
    private val hideTempo = Runnable { tempoBadge.close() }
    /** Accordage et pédale Drop : grande alerte en abordant un titre, puis petit rappel en bas à droite. */
    private lateinit var tuneCard: LinearLayout                // une bulle par chose à faire
    /** Page à part (avant ou après un titre), posée sur la page en cours : elle ne fait pas partie du PDF. */
    private lateinit var tuneSheet: LinearLayout
    private var sheet = NO_SHEET
    private var blinking: View? = null
    private var blinkLeft = 0
    private val blinkStep = object : Runnable {
        override fun run() {
            val v = blinking ?: return
            if (blinkLeft <= 0) { v.alpha = 1f; blinking = null; return }
            blinkLeft--
            v.alpha = if (blinkLeft % 2 == 1) 0.1f else 1f
            main.postDelayed(this, 250)
        }
    }
    private lateinit var tunePill: LinearLayout                // miniatures, une par chose aussi
    private var goingBack = false                              // page précédente : pas de page à part en chemin
    private var tuneSong = -1                                  // titre abordé, et la page par laquelle on y est entré
    private var tuneEntry = -1
    private var tunePage = -1
    private var tuneFrom = Tuning.State()                      // état de la guitare avant ce titre, puis pendant
    private var tuneNow = Tuning.State()
    /** Rig de l'ampli avant la page en cours, et pendant (null : pas encore connu). */
    private var rigFrom: AmpRig.Rig? = null
    private var rigNow: AmpRig.Rig? = null
    /** Ce que demande la page en cours : pistes à lancer, rig de l'ampli, puis accordage et pédale Drop. */
    private var alerts: List<Tuning.Action> = emptyList()
    /** Miniatures des pistes pas encore lancées : elles clignotent jusqu'à un appui ou à la page suivante. */
    private val cuePills = ArrayList<TextView>()
    private val cueBlink = object : Runnable {
        private var on = true
        override fun run() {
            if (cuePills.isEmpty()) return
            on = !on
            cuePills.forEach { it.alpha = if (on) 1f else 0.15f }
            main.postDelayed(this, 400)
        }
    }
    private val foldTuning = Runnable { foldTuning() }
    /** « 👁 Démo lumières » : au-dessus de la page, et les lumières derrière les paroles. */
    private lateinit var demoBar: StageDemoBar
    private lateinit var wash: WashView
    /** Sans boîtier : ce que la démo jouait quand on a quitté l'écran, et depuis quand. */
    private var demoHeld: Pair<String, Long>? = null
    private lateinit var info: TextView
    private val hideInfo = Runnable { info.animate().alpha(0f).setDuration(400) }
    /** « Suivant : … », discret sur toutes les pages d'un titre, mis en avant (▶, bord rouge) sur la dernière. */
    private lateinit var nextInfo: TextView
    private lateinit var nextTodo: LinearLayout
    /** Temps restant du set (setlist dont les titres ont une durée) ; null : rien à afficher. */
    private lateinit var timeView: SetTimeView
    private var setClock: SetClock? = null
    private val timeTick = object : Runnable { override fun run() = refreshTime() }
    /** Première page de chaque titre (index global). */
    private val songFirst = ArrayList<Int>()

    // Réglages « Scène » (gardés pour les prochaines lectures quand on les change ici)
    private var crop = false
    private var twoPages = false
    /** Zone utile de chaque page (fractions gauche, haut, droite, bas) : accès uniquement depuis worker. */
    private val cropBoxes = HashMap<Long, FloatArray?>()

    /** Clé de la position de reprise (setlist ou liste de titres). */
    private var resumeKey = ""
    private var backPressedAt = 0L

    // Verrou du tactile : seule la pédale tourne les pages
    private var touchLocked = false
    /** Appareils (pédale, boutons de volume…) qui ont tourné une page pendant cette lecture. */
    private val pedalDevices = HashSet<Int>()
    private var holdDevice = -1
    /** L'effet que tient le pied. */
    private var pedalFx: String? = null
    private val pedalHold = PedalHold(main, { isNext -> if (isNext) next() else previous() },
        { LightsFx.pedalFlash(this).let { pedalFx = it.id; fireFx(it, held = true) } },
        { pedalFx?.let { LightsFx.release(this, it) }; pedalFx = null; paintFxBar() })
    private val unlockByHold = Runnable { unlockTouch("🔓 Tactile déverrouillé") }
    private var holdUnlocked = false
    private val inputListener = object : android.hardware.input.InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(deviceId: Int) {}
        override fun onInputDeviceChanged(deviceId: Int) {}
        override fun onInputDeviceRemoved(deviceId: Int) {
            if (deviceId == holdDevice) pedalHold.cancel()
            if (pedalDevices.remove(deviceId) && touchLocked) unlockTouch("🔓 Pédale déconnectée : tactile déverrouillé")
        }
    }

    // Répétition à blanc : les pages défilent seules (lumières et projecteur suivent)
    private var rehearsing = false
    private val rehearsalStep = object : Runnable {
        override fun run() {
            if (!rehearsing) return
            if (spreadEnd(current) >= pages.size - 1 && sheet != BEFORE_SHEET && (sheet == AFTER_SHEET || undoActions().isEmpty())) { stopRehearsal("Répétition terminée"); return }
            next()
            main.postDelayed(this, Stage.rehearsalSeconds(this@ViewerActivity) * 1000L)
        }
    }

    /** Mode « Ne pas déranger » d'avant la lecture (à rétablir en sortant), null si rien n'a été changé. */
    private var dndBefore: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Glyphs.install(this) // fenêtres : mêmes icônes que le reste de l'application
        Store.init(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        // Mode concert (⚙ Réglages › Scène) : luminosité au maximum, « Ne pas déranger »
        if (Stage.maxBrightness(this)) window.attributes = window.attributes.apply { screenBrightness = 1f }
        if (Stage.dnd(this)) dndBefore = Stage.dndOn(this)
        crop = Stage.crop(this)
        twoPages = Stage.twoPages(this)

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
        nextInfo = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            visibility = View.GONE
        }
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(image, FrameLayout.LayoutParams(-1, -1))
            addView(info, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = dp(12)
            })
            timeView = SetTimeView(context).apply {
                setOnClickListener { toggleTime() }
                setOnLongClickListener { resetTime(); true }
                isFocusable = false // la pédale tourne toujours les pages
            }
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.END
                addView(timeView, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(6) })
                addView(nextInfo, LinearLayout.LayoutParams(-2, -2))
                nextTodo = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; visibility = View.GONE }
                addView(nextTodo, LinearLayout.LayoutParams(-2, -2))
                topRight = this
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = dp(8); rightMargin = dp(8)
            })
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> post { placeTopRight() } }
        }
        tuneCard = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
        // pas cliquable : un appui traverse jusqu'à la page et la tourne
        tuneSheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; visibility = View.GONE
            setPadding(dp(20), dp(20), dp(20), dp(20))
        }
        root.addView(tuneSheet, root.indexOfChild(image) + 1, FrameLayout.LayoutParams(-1, -1))
        wash = WashView(this).apply { visibility = View.GONE }
        root.addView(wash, root.indexOfChild(tuneSheet) + 1, FrameLayout.LayoutParams(-1, -1))
        tunePill = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.END; visibility = View.GONE }
        tempoBadge = TempoBadge(this)
        root.addView(tempoBadge, FrameLayout.LayoutParams(-1, -1))
        // Pastilles de couleur des lumières (visibles seulement si les lumières sont activées)
        dotsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(8), dp(8), dp(8))
            isClickable = true // un appui à côté d'une pastille ne tourne pas la page
        }
        dotsOpen = Lights.barOpen(this)
        dotsHandle = TextView(this).apply {
            text = "≡"; gravity = Gravity.CENTER
            setTextColor(Color.WHITE); textSize = 18f
            background = roundRect(0x99000000.toInt(), 0xFF777777.toInt(), 14, 1)
            contentDescription = "Pastilles des lumières : glisser ou appuyer pour les afficher ou les masquer"
            setOnTouchListener(handleTouch)
        }
        dotsBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            visibility = View.GONE
            // la pédale (clavier Bluetooth) tourne toujours les pages, elle ne se promène pas dans les boutons
            descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS
        }
        root.addView(dotsBox, FrameLayout.LayoutParams(-1, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL))
        fxBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            setPadding(dp(6), dp(4), dp(6), dp(4))
            visibility = View.GONE
        }
        blackButton = fxButton("⬛ Noir") { toggleFx(Lights.OFF) }.apply { visibility = View.GONE }
        fadeButton = fxButton("🌘 Fondu") { toggleFx(fxActive?.takeIf { it in Lights.FADE_OUTS } ?: Lights.fadeOut(this)) }.apply {
            visibility = View.GONE; setOnLongClickListener { chooseFadeOut(); true }
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(blackButton, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
            addView(fadeButton, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(8) })
            addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(fxBar) })
        },
            FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(8) })
        lightMark = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f
            setPadding(dp(10), dp(5), dp(12), dp(5))
            visibility = View.GONE
            setOnClickListener {
                if (lightProgram) removePageLight()
                else flashInfo("Cette page change la lumière. Appui long pour enlever ce changement.")
            }
            setOnLongClickListener { removePageLight(); true }
        }
        root.addView(lightMark, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.START).apply { leftMargin = dp(10); topMargin = dp(10) })
        root.addView(tunePill, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.END).apply { rightMargin = dp(8); leftMargin = dp(8); bottomMargin = dp(52) })
        root.addView(tuneCard, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(64); leftMargin = dp(12); rightMargin = dp(12) })
        nav = buildNavPanel()
        root.addView(nav, FrameLayout.LayoutParams(-1, -1))
        // la démo prend sa place en haut : la page et tout ce qui est posé dessus se réduisent, rien n'est caché
        demoBar = StageDemoBar(this, wash, { applyDark() }) { setDemo(false) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK)
            addView(demoBar, LinearLayout.LayoutParams(-1, -2))
            addView(root, LinearLayout.LayoutParams(-1, 0, 1f))
        })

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
        image.setOnTouchListener { _, ev -> onPageTouch(ev, gestures); true }
        (getSystemService(INPUT_SERVICE) as android.hardware.input.InputManager).registerInputDeviceListener(inputListener, main)

        TextIndex.indexMissing(this)
        val ids = intent.getStringArrayExtra(EXTRA_IDS) ?: emptyArray()
        setlistId = intent.getStringExtra(EXTRA_SETLIST)?.takeIf { Store.setlist(it) != null }
        resumeKey = intent.getStringExtra(EXTRA_KEY) ?: ("ids_" + ids.joinToString(",").hashCode())
        val startSong = intent.getIntExtra(EXTRA_START, 0)
        val askResume = intent.getBooleanExtra(EXTRA_ASK_RESUME, false)
        worker.execute {
            val loadedTitles = ArrayList<String>()
            val loadedSongs = ArrayList<Song>()
            val loadedPages = ArrayList<PageRef>()
            val loadedFrom = ArrayList<Int>() // place de chaque titre chargé dans la liste reçue
            for ((idx, id) in ids.withIndex()) {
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
                loadedFrom.add(idx)
            }
            main.post {
                if (isFinishing) return@post
                titles.addAll(loadedTitles)
                songsShown.addAll(loadedSongs)
                pages.addAll(loadedPages)
                for (i in titles.indices) songFirst.add(pages.indexOfFirst { it.song == i })
                songsShown.forEachIndexed { i, s -> AmbiancePages.of(s).let { if (it.isNotEmpty()) ambiances[i] = it } }
                songsShown.forEachIndexed { i, s -> if (AmbiancePages.isAmbiance(s)) onlyAmbiance.add(i) }
                arrangeSpreads()
                if (pages.isEmpty()) { toast("Aucune page à afficher."); finish(); return@post }
                if (setlistId != null && resumeKey == "setlist_$setlistId" && Stage.showTime(this))
                    setClock = SetClock(songsShown.mapIndexed { i, s -> if (i in onlyAmbiance) -1 else SetTime.secs(this, s) }).takeIf { it.useful }
                // Lecture depuis un titre de la setlist : les titres d'avant restent accessibles
                val startLoaded = loadedFrom.indexOfFirst { it >= startSong }
                val start = songFirst.getOrNull(startLoaded)?.takeIf { it >= 0 } ?: 0
                // Position d'avant lue AVANT d'afficher la 1re page (qui l'écrase)
                val saved = if (askResume) Stage.resume(this, resumeKey) else null
                show(start)
                if (saved != null) offerResume(saved)
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) immersive() else pedalHold.cancel()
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
        // Rotation : on redessine à la nouvelle taille (et 2 pages côte à côte en paysage)
        redraw()
        demoBar.arrange()
        buildDots()
        if (sheet != NO_SHEET) openSheet(sheet, blink = false)
    }

    // ---------- Navigation ----------

    /** Deux pages côte à côte : réglage activé et tablette en paysage. */
    private fun spread() = twoPages && resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** Page de gauche de la double page qui contient [i] (les doubles pages partent du début de chaque titre). */
    private fun spreadStart(i: Int): Int {
        if (!spread() || i !in pages.indices) return i
        return spreads.getOrElse(i) { i }
    }

    /** Dernière page affichée quand [i] est la page de gauche. */
    private fun spreadEnd(i: Int): Int {
        val s = spreadStart(i)
        return if (spread() && spreads.getOrNull(s + 1) == s) s + 1 else s
    }

    /** Page de gauche de chaque double page, et pages d'ambiance de chaque titre. */
    private var spreads = IntArray(0)

    /** Une page qui change la lumière passe toujours à gauche : à droite, sa lumière ne partirait qu'à la double page suivante. Vrai si quelque chose a bougé. */
    private fun arrangeSpreads(): Boolean {
        val lit = Lights.active(this)
        fun changes(i: Int): Boolean {
            val c = if (lit) lightConfig(pages[i].song) else null
            // un effet bref repart à chaque page qui le demande, même si c'est le même
            if (c != null && LightsFx.isBrief(this, c.pages[pages[i].page])) return true
            return c != null && pages[i].page in c.pages && Lights.sceneIdFor(this, c, pages[i].page) != Lights.sceneIdFor(this, c, pages[i].page - 1)
        }
        val now = AmbiancePages.spreadStarts(pages.mapIndexed { i, r -> i == 0 || pages[i - 1].song != r.song || changes(i) }, pages.map { isAmbiance(it) })
        return !now.contentEquals(spreads).also { spreads = now }
    }
    private fun rearrange() { if (pages.isNotEmpty() && arrangeSpreads() && spread()) redraw() }
    private val ambiances = HashMap<Int, Set<Int>>()
    /** Éléments de la setlist qui ne sont qu'une page d'ambiance : pas des titres à annoncer. */
    private val onlyAmbiance = HashSet<Int>()
    private fun isAmbiance(ref: PageRef) = ref.page in ambiances[ref.song].orEmpty()
    /** Pages à montrer avec leurs vraies couleurs, même en mode sombre. */
    private val ownColors = HashSet<Int>()

    private fun next() {
        if (pages.isEmpty()) return
        // mains prises : le chrono part tout seul à la première page tournée
        if (!rehearsing) setClock?.let { if (!it.started) it.start(android.os.SystemClock.elapsedRealtime()) }
        if (sheet == BEFORE_SHEET) { closeSheet(); return }
        if (sheet == NO_SHEET && undoActions().isNotEmpty()) { openSheet(AFTER_SHEET); return }
        val e = spreadEnd(current)
        if (e < pages.size - 1) { leaveSheet(); show(e + 1) } else flashInfo("Fin de la setlist")
    }

    private fun previous() {
        if (pages.isEmpty()) return
        if (sheet == AFTER_SHEET) { closeSheet(); return }
        if (sheet == NO_SHEET && hasSheetBefore()) { openSheet(BEFORE_SHEET); return }
        if (current > 0) { goingBack = true; show(spreadStart(current - 1)); goingBack = false } else flashInfo("Début")
    }

    private fun show(index: Int) {
        if (pages.isEmpty()) return
        current = spreadStart(index.coerceIn(0, pages.size - 1))
        val cached = cache[current]
        if (cached != null) { image.setImageBitmap(cached); applyDark() } else request(current)
        // Pré-calcule les pages voisines pour un changement instantané
        val e = spreadEnd(current)
        if (e + 1 < pages.size) request(spreadStart(e + 1))
        if (current - 1 >= 0) request(spreadStart(current - 1))
        // Libère les pages éloignées
        cache.keys.filter { it < current - 4 || it > current + 4 }.forEach { cache.remove(it) }
        if (current != tvPage) { tvPage = current; tvTurn++; tvStart = android.os.SystemClock.elapsedRealtime() }
        refreshProjection()
        refreshLights()
        refreshLightMark()
        if (current != tempoPage) refreshTempo()

        val ref = pages[current]
        setClock?.move(ref.song, android.os.SystemClock.elapsedRealtime())
        refreshTime()
        val songPages = pages.count { it.song == ref.song }
        val pageInfo = when {
            songPages <= 1 -> ""
            e > current -> "  •  pages ${ref.page + 1}-${pages[e].page + 1}/$songPages"
            else -> "  •  page ${ref.page + 1}/$songPages"
        }
        flashInfo("${ref.song + 1}/${titles.size}  •  ${titles[ref.song]}$pageInfo")
        refreshTuning()
        refreshNext()
        Stage.saveResume(this, resumeKey, songsShown[ref.song].id, ref.page, ref.song)
    }

    /** Le prochain titre à jouer, sur toutes les pages ; sur la dernière, aussi ce qu'il faudra changer sur la guitare et la pédale. */
    private fun refreshNext() {
        val e = spreadEnd(current)
        val nextSong = pages.getOrNull(e + 1)?.song?.takeIf { it != pages[e].song }
        val announced = if (Stage.showNext(this)) (pages[e].song + 1 until titles.size).firstOrNull { it !in onlyAmbiance } else null
        val last = nextSong != null
        // une page d'ambiance ou une pause ne demande rien : on regarde le prochain titre à jouer ;
        // une page « après » va déjà dire ce qu'il faut remettre
        val todo = cuesOn(e + 1) + rigAfter(e + 1) + if (nextSong == null || undoActions().isNotEmpty()) emptyList()
            else nextTuning(nextSong)?.let { Tuning.actions(tuneNow, it) } ?: emptyList()
        nextInfo.text = announced?.let { (if (last) "▶ " else "") + "Suivant : ${it + 1}. ${titles[it]}" } ?: ""
        nextInfo.setTextColor(if (last) Color.WHITE else 0xFFCCCCCC.toInt())
        nextInfo.background = roundRect(0xC0000000.toInt(), if (last) 0xFFE53935.toInt() else 0xFF777777.toInt(), 10, 1)
        // chacun sa moitié d'écran : le repère des lumières, à gauche, passe à la ligne au lieu de se glisser dessous
        val half = resources.displayMetrics.widthPixels / 2
        nextInfo.maxWidth = half
        lightMark.maxWidth = half - dp(24)
        nextInfo.visibility = if (announced == null || sheet != NO_SHEET) View.GONE else View.VISIBLE
        nextTodo.removeAllViews()
        for (x in todo) nextTodo.addView(TextView(this).apply {
            text = Glyphs.of(context, "Ensuite  ${x.gear.title}\n${x.text}", mono = true)
            textSize = 14f; typeface = Typeface.DEFAULT_BOLD; setTextColor(x.gear.color)
            background = roundRect(0xF0000000.toInt(), x.gear.color, 10, 2)
            setPadding(dp(10), dp(5), dp(10), dp(5))
            maxWidth = resources.displayMetrics.widthPixels * 7 / 10
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        nextTodo.visibility = if (todo.isEmpty() || sheet != NO_SHEET) View.GONE else View.VISIBLE
    }

    // ---------- Accordage et pédale Drop ----------

    /**
     * Alerte en abordant un titre qui demande un autre accordage que celui d'où l'on vient (titre quitté, même après un saut ;
     * au lancement, les titres d'avant dans la setlist). Elle reste [Tuning.seconds] en haut, puis passe en miniature ; tourner la page l'enlève.
     * [edited] : l'accordage vient d'être changé, l'alerte est recalculée. Selon le réglage ([Tuning.mode]), elle prend une page à part.
     */
    private fun refreshTuning(edited: Boolean = false) {
        if (current == tunePage && !edited) return // page redessinée
        tunePage = current
        val i = pages[current].song
        val arrived = (i != tuneSong || edited) && !goingBack
        hideSheet()
        if (!edited) rigFrom = if (tuneSong < 0) AmpRig.after(songsShown.take(i)) else rigNow
        if (i != tuneSong) {
            tuneFrom = if (tuneSong < 0) Tuning.after(songsShown.take(i)) else tuneNow
            tuneSong = i; tuneEntry = current
        }
        val wanted = Tuning.of(songsShown[i])
        tuneNow = wanted ?: tuneFrom
        main.removeCallbacks(foldTuning)
        stopBlink()
        tuneCard.visibility = View.GONE; tunePill.visibility = View.GONE
        tunePill.removeAllViews(); stopCues()
        // l'accordage se dit en abordant le titre ; une piste peut se lancer sur n'importe quelle page
        val tuned = wanted != null && (current == tuneEntry || current == songFirst[i])
        val cues = (current..spreadEnd(current)).flatMap { cuesOn(it) }
        // le rig : en abordant le titre, puis là où il change
        val rigs = rigsOn(current..spreadEnd(current), rigFrom)
        rigNow = pages[spreadEnd(current)].let { AmpRig.at(songsShown[it.song], it.page) } ?: rigFrom
        val rigShown = rigNow?.takeIf { rigs.isNotEmpty() || ((current == tuneEntry || current == songFirst[i]) && AmpRig.at(songsShown[i], pages[current].page) != null) }
        val todo = cues + rigs + if (tuned) Tuning.actions(tuneFrom, tuneNow) else emptyList()
        alerts = todo
        if (todo.isEmpty() && rigShown == null && (!tuned || tuneNow.isDefault)) return
        fun pill(t: String, color: Int, changed: Boolean) = TextView(this).apply {
            text = Glyphs.of(context, t, mono = true)
            textSize = 14f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setTextColor(if (changed) Color.BLACK else color)
            background = if (changed) roundRect(color, Color.WHITE, 14, 1) else roundRect(0xD0000000.toInt(), color, 14, 1)
            tunePill.addView(this, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
        }
        for (c in cues) pill("🔊 " + c.text, c.gear.color, true).apply {
            tag = c; textSize = 18f
            setOnClickListener { if (this in cuePills) cueDone(c) else openTuning() }
            cuePills.add(this)
        }
        rigShown?.let { r -> pill("📻 ${r.label}", Tuning.Gear.AMP.color, rigs.isNotEmpty()).setOnClickListener { openTuning() } }
        if (tuned) for (g in listOf(Tuning.Gear.GUITAR, Tuning.Gear.PEDAL)) {
            val changed = todo.any { it.gear == g }
            if (!changed && (if (g == Tuning.Gear.GUITAR) tuneNow.standard else tuneNow.drop == 0)) continue
            pill(Tuning.label(tuneNow, g), g.color, changed).setOnClickListener { openTuning() }
        }
        if (cuePills.isNotEmpty()) main.postDelayed(cueBlink, 400)
        when {
            todo.isEmpty() -> tunePill.visibility = View.VISIBLE
            hasSheetBefore() -> if (arrived) openSheet(BEFORE_SHEET) else tunePill.visibility = View.VISIBLE
            else -> openTuning()
        }
    }

    /** Pistes à lancer en arrivant sur la page [index] de la lecture. */
    private fun cuesOn(index: Int): List<Tuning.Action> = pages.getOrNull(index)?.let { r ->
        SoundCue.at(songsShown[r.song], r.page).map { SoundCue.action(it) } } ?: emptyList()

    /** Rigs à mettre sur les pages [range], en venant de [from] : seulement quand il change. */
    private fun rigsOn(range: IntRange, from: AmpRig.Rig?): List<Tuning.Action> {
        var now = from
        return range.mapNotNull { k ->
            val r = pages.getOrNull(k) ?: return@mapNotNull null
            val want = AmpRig.at(songsShown[r.song], r.page)?.takeIf { it.number != now?.number } ?: return@mapNotNull null
            now = want
            // page de droite : le changement vient en cours de lecture
            AmpRig.action(want).let { if (k == current || k == range.first) it else it.copy(text = it.text + "\nà la page ${r.page + 1}") }
        }
    }

    /** Rig à annoncer pour la page [index], qui vient après celles qu'on voit ; une page d'ambiance ne demande rien, on regarde la suivante. */
    private fun rigAfter(index: Int): List<Tuning.Action> {
        val k = (index until pages.size).firstOrNull { pages[it].song !in onlyAmbiance } ?: return emptyList()
        return rigsOn(k..k, rigNow)
    }

    /** La piste est lancée : sa miniature reste, sans clignoter. */
    private fun cueDone(c: Tuning.Action) {
        cuePills.filter { it.tag == c }.forEach {
            cuePills.remove(it); it.alpha = 1f
            it.setTextColor(c.gear.color); it.background = roundRect(0xD0000000.toInt(), c.gear.color, 14, 1)
        }
    }

    private fun stopCues() { main.removeCallbacks(cueBlink); cuePills.clear() }

    /** Accordage demandé par le premier titre à jouer à partir de [song] (null : plus aucun). */
    private fun nextTuning(song: Int) = (song until songsShown.size).firstNotNullOfOrNull { Tuning.of(songsShown[it]) }

    /** Ce titre a-t-il une page à part avant lui ? (le retour au standard, lui, se dit sur la page du titre) */
    private fun hasSheetBefore() = Tuning.mode() != Tuning.ON_PAGE && tuneSong >= 0 && current == songFirst[tuneSong] &&
        alerts.isNotEmpty() && (!tuneNow.isDefault || alerts.any { it.gear == Tuning.Gear.SOUND || it.gear == Tuning.Gear.AMP })

    /** À remettre sur une page à part après le titre, si on en est à sa dernière page et que le titre d'après ne demande rien de spécial. */
    private fun undoActions(): List<Tuning.Action> {
        if (Tuning.mode() != Tuning.AROUND || tuneSong < 0 || tuneNow.isDefault || Tuning.of(songsShown[tuneSong]) == null) return emptyList()
        if (pages.getOrNull(spreadEnd(current) + 1)?.song == tuneSong || nextTuning(tuneSong + 1)?.isDefault == false) return emptyList()
        return Tuning.actions(tuneNow, Tuning.State())
    }

    private fun bubble(x: Tuning.Action, n: Int, count: Int, big: Boolean) = TextView(this).apply {
        val head = (if (count > 1) "$n / $count   " else "") + x.gear.title
        text = Glyphs.of(context, android.text.SpannableStringBuilder(head).append("\n").append(if (big) x.text.replace("grave : ", "grave :\n").replace("aigu : ", "aigu :\n") else x.text).apply {
            // la même icône que dans la fenêtre de réglage, bien visible
            val icon = head.length - x.gear.title.length
            if (icon > 0) setSpan(android.text.style.RelativeSizeSpan(0.75f), 0, icon, 0)
            setSpan(android.text.style.RelativeSizeSpan(1.4f), icon, icon + 2, 0)
            setSpan(android.text.style.RelativeSizeSpan(0.75f), icon + 2, head.length, 0)
        }, mono = true)
        setTextColor(Color.BLACK); typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        textSize = (if (isPhone) 20f else 26f) * if (big) 1.25f else 1f
        background = roundRect(x.gear.color, Color.WHITE, 16, 3)
        setPadding(dp(18), dp(if (big) 20 else 10), dp(18), dp(if (big) 20 else 10))
    }

    private fun openSheet(which: Int, blink: Boolean = true) {
        val todo = if (which == BEFORE_SHEET) alerts else undoActions()
        if (todo.isEmpty()) return
        sheet = which
        main.removeCallbacks(foldTuning); stopBlink()
        tuneCard.visibility = View.GONE; tunePill.visibility = View.GONE
        main.removeCallbacks(hideTempo); tempoBadge.close()
        val ink = if (dark) Color.WHITE else Color.BLACK
        fun line(t: String, size: Float) = TextView(this).apply { text = t; textSize = size; setTextColor(ink); gravity = Gravity.CENTER }
        tuneSheet.removeAllViews()
        tuneSheet.setBackgroundColor(if (dark) Color.BLACK else Color.WHITE)
        tuneSheet.addView(line((if (which == BEFORE_SHEET) "AVANT DE JOUER\n" else "FIN DU TITRE, À REMETTRE\n") + "« ${titles[tuneSong]} »", if (isPhone) 20f else 26f).apply { typeface = Typeface.DEFAULT_BOLD })
        // en paysage, les bulles côte à côte
        val wide = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val box = LinearLayout(this).apply { orientation = if (wide) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL; gravity = Gravity.CENTER }
        todo.forEachIndexed { i, x ->
            box.addView(bubble(x, i + 1, todo.size, big = true), LinearLayout.LayoutParams(if (wide && todo.size > 1) 0 else -1, -2, if (wide && todo.size > 1) 1f else 0f).apply {
                if (i > 0) { if (wide) leftMargin = dp(20) else topMargin = dp(24) }
            })
        }
        tuneSheet.addView(box, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24); bottomMargin = dp(24) })
        tuneSheet.addView(line(if (which == BEFORE_SHEET) "C'est fait ? Tournez la page : les paroles sont derrière." else "C'est fait ? Tournez la page.", 15f))
        tuneSheet.visibility = View.VISIBLE
        refreshNext()
        if (blink) startBlink(box)
    }

    private fun hideSheet() { sheet = NO_SHEET; stopBlink(); tuneSheet.visibility = View.GONE }

    /** Retour à la page du titre, avec le petit rappel sur sa première page. */
    private fun closeSheet() {
        hideSheet()
        if (current == songFirst[tuneSong]) tunePill.visibility = View.VISIBLE
        refreshTempo(); refreshNext()
    }

    /** On quitte le titre par sa page « après » : la guitare et la pédale sont revenues au standard. */
    private fun leaveSheet() { if (sheet == AFTER_SHEET) tuneNow = Tuning.State() }

    private fun startBlink(v: View) {
        stopBlink()
        if (!Tuning.blink()) return
        blinking = v; blinkLeft = 8 // 4 fois éteint, 4 fois allumé
        main.postDelayed(blinkStep, 250)
    }

    private fun stopBlink() { main.removeCallbacks(blinkStep); blinking?.alpha = 1f; blinking = null }

    private fun openTuning() {
        val todo = alerts
        if (todo.isEmpty()) return // rien à changer : le rappel dit tout
        tuneCard.removeAllViews()
        // un appui sur une bulle : c'est fait, elle s'en va ; après la dernière, il ne reste que le rappel
        todo.forEachIndexed { i, x ->
            tuneCard.addView(bubble(x, i + 1, todo.size, big = false).apply {
                setOnClickListener { tuneCard.removeView(this); if (x.gear == Tuning.Gear.SOUND) cueDone(x); if (tuneCard.childCount == 0) foldTuning() }
            }, LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(12) })
        }
        startBlink(tuneCard)
        tunePill.visibility = View.GONE; tuneCard.visibility = View.VISIBLE
        main.removeCallbacks(foldTuning); main.postDelayed(foldTuning, Tuning.seconds() * 1000L)
    }

    private fun foldTuning() {
        main.removeCallbacks(foldTuning); stopBlink()
        tuneCard.visibility = View.GONE; tunePill.visibility = View.VISIBLE
    }

    private fun cueDialog() {
        val ref = pages.getOrNull(current) ?: return
        val song = songsShown.getOrNull(ref.song) ?: return
        closeNav()
        SoundCue.edit(this, song, ref.page) { refreshTuning(edited = true); refreshNext() }
    }

    private fun rigDialog() {
        val ref = pages.getOrNull(current) ?: return
        val song = songsShown.getOrNull(ref.song) ?: return
        closeNav()
        AmpRig.edit(this, song, ref.page) { refreshTuning(edited = true); refreshNext() }
    }

    private fun tuningDialog() {
        val song = pages.getOrNull(current)?.let { songsShown.getOrNull(it.song) } ?: return
        closeNav()
        Tuning.edit(this, song) { refreshTuning(edited = true); refreshNext() }
    }

    private val pending = HashSet<Int>()

    private fun request(index: Int) {
        if (cache.containsKey(index) || !pending.add(index)) return
        val gen = generation
        val size = screenSize()
        val left = pages[index]
        val right = spreadEnd(index).takeIf { it > index }?.let { pages[it] }
        val cropNow = crop && !isAmbiance(left) // un grand texte au milieu : rogner la zoomerait
        val darkNow = dark
        val isLight = isAmbiance(left)
        worker.execute {
            var own = false
            val bmp = try {
                if (right == null) render(left, size.x, size.y, cropNow)?.also { own = isLight || ownPaper(left, it) }
                else renderSpread(left, right, size.x, size.y, cropNow, darkNow) { own = true }
            } catch (e: Throwable) { null }
            main.post {
                pending.remove(index)
                if (isFinishing) return@post
                // Dessinée avec d'anciens réglages (rotation, marges…) : on la redessine si elle est à l'écran
                if (gen != generation) { if (index == current) request(index); return@post }
                if (bmp == null) return@post
                if (own) ownColors.add(index) else ownColors.remove(index)
                if (Math.abs(index - current) <= 4) cache[index] = bmp
                if (index == current) { image.setImageBitmap(bmp); applyDark() }
            }
        }
    }

    /** Papier de couleur ou sombre : les images importées, elles, suivent toujours le mode du lecteur. */
    private fun ownPaper(ref: PageRef, b: Bitmap) = imageFiles.getOrNull(ref.song) == null && AmbiancePages.ownPaper(b)

    /**
     * Deux pages côte à côte sur une seule image (appelé sur le thread worker). Si l'une a son propre papier, le mode sombre [dark]
     * est appliqué ici à l'autre seulement, et [own] est appelé : l'image est à montrer telle quelle.
     */
    private fun renderSpread(left: PageRef, right: PageRef, maxW: Int, maxH: Int, crop: Boolean, dark: Boolean, own: () -> Unit): Bitmap? {
        val gap = dp(6)
        val half = (maxW - gap) / 2
        val a = render(left, half, maxH, crop) ?: return null
        val b = render(right, half, maxH, crop) ?: return a
        val out = Bitmap.createBitmap(a.width + gap + b.width, maxOf(a.height, b.height), Bitmap.Config.ARGB_8888)
        val oa = ownPaper(left, a); val ob = ownPaper(right, b)
        val mixed = oa || ob
        if (mixed) own()
        out.eraseColor(if (mixed && dark) Color.BLACK else Color.WHITE)
        val c = android.graphics.Canvas(out)
        fun ink(o: Boolean) = if (mixed && dark && !o) android.graphics.Paint().apply { colorFilter = darkFilter() } else null
        c.drawBitmap(a, 0f, ((out.height - a.height) / 2).toFloat(), ink(oa))
        c.drawBitmap(b, (a.width + gap).toFloat(), ((out.height - b.height) / 2).toFloat(), ink(ob))
        a.recycle(); b.recycle()
        return out
    }

    /** Dessine une page à la taille de l'écran, marges blanches rognées si [crop] (appelé sur le thread worker). */
    private fun render(ref: PageRef, maxW: Int, maxH: Int, crop: Boolean = false): Bitmap? {
        imageFiles.getOrNull(ref.song)?.let { f ->
            val bmp = Docs.decodeImage(f, maxW, maxH) ?: return null
            if (!crop) return bmp
            val box = contentBox(bmp) ?: return bmp
            val x = (box[0] * bmp.width).toInt(); val y = (box[1] * bmp.height).toInt()
            val w = ((box[2] - box[0]) * bmp.width).toInt().coerceIn(1, bmp.width - x)
            val h = ((box[3] - box[1]) * bmp.height).toInt().coerceIn(1, bmp.height - y)
            return Bitmap.createBitmap(bmp, x, y, w, h)
        }
        val r = renderers.getOrNull(ref.song) ?: return null
        val page = r.openPage(ref.page)
        try {
            val pw = page.width.toFloat(); val ph = page.height.toFloat()
            val box = if (crop) cropBoxes.getOrPut(ref.song.toLong() shl 32 or ref.page.toLong()) {
                // Petite image d'essai pour trouver où se trouve le texte
                val tw = 300; val th = maxOf(1, (300 * ph / pw).toInt())
                val probe = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
                probe.eraseColor(Color.WHITE)
                page.render(probe, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                contentBox(probe).also { probe.recycle() }
            } else null
            val l = (box?.get(0) ?: 0f) * pw; val t = (box?.get(1) ?: 0f) * ph
            val cw = ((box?.get(2) ?: 1f) - (box?.get(0) ?: 0f)) * pw
            val ch = ((box?.get(3) ?: 1f) - (box?.get(1) ?: 0f)) * ph
            val scale = minOf(maxW / cw, maxH / ch)
            val w = maxOf(1, (cw * scale).toInt())
            val h = maxOf(1, (ch * scale).toInt())
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            bmp.eraseColor(Color.WHITE)
            val m = if (box == null) null else android.graphics.Matrix().apply {
                postScale(scale, scale)
                postTranslate(-l * scale, -t * scale)
            }
            page.render(bmp, null, m, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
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

    private fun isNextKey(code: Int) = Pedal.isNext(code)
    private fun isPrevKey(code: Int) = Pedal.isPrev(code)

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
        // Appareil qui tourne les pages (pédale…) : s'il se déconnecte, le tactile est déverrouillé
        event.device?.let { if (!it.isVirtual) pedalDevices.add(it.id) }
        // Pendant la répétition à blanc : la pédale arrête le défilement
        if (rehearsing) { if (event.repeatCount == 0) stopRehearsal("Répétition arrêtée"); return true }
        // Pédale maintenue appuyée : on ne tourne qu'une seule page
        if (event.repeatCount == 0) {
            holdDevice = event.deviceId
            // sans lumières, rien à lancer : la page tourne dès l'appui
            pedalHold.down(keyCode, isNext, canHold = Stage.pedalFlash(this) && Lights.active(this))
        }
        return true
    }

    /** Retour : il faut appuyer deux fois pour quitter (un appui par erreur en concert ne coupe pas la lecture). */
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (navOpen()) { closeNav(); return }
        if (rehearsing) { stopRehearsal("Répétition arrêtée"); return }
        val now = System.currentTimeMillis()
        if (pages.isEmpty() || now - backPressedAt < 2500) { @Suppress("DEPRECATION") super.onBackPressed(); return }
        backPressedAt = now
        flashInfo("Appuyez encore sur Retour pour quitter la lecture")
    }

    // ---------- Tactile : appuis, verrou ----------

    private fun onPageTouch(ev: MotionEvent, gestures: GestureDetector) {
        if (rehearsing) {
            if (ev.actionMasked == MotionEvent.ACTION_UP) stopRehearsal("Répétition arrêtée")
            return
        }
        if (!touchLocked) { gestures.onTouchEvent(ev); return }
        // Verrouillé : seul un appui maintenu 2 secondes déverrouille
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> { holdUnlocked = false; main.postDelayed(unlockByHold, 2000) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                main.removeCallbacks(unlockByHold)
                if (!holdUnlocked) flashInfo("🔒 Tactile verrouillé : gardez le doigt appuyé 2 s pour déverrouiller")
            }
        }
    }

    /** Pédales et claviers branchés (Bluetooth, USB). */
    private fun externalKeyDevices(): List<Int> = android.view.InputDevice.getDeviceIds().filter { id ->
        val d = android.view.InputDevice.getDevice(id) ?: return@filter false
        !d.isVirtual && d.keyboardType != android.view.InputDevice.KEYBOARD_TYPE_NONE &&
            (android.os.Build.VERSION.SDK_INT < 29 || d.isExternal)
    }

    /** Une pédale (ou un clavier) est-elle connectée ? On retient alors ses appareils pour le déverrouillage automatique. */
    private fun pedalConnected(): Boolean {
        pedalDevices.retainAll { android.view.InputDevice.getDevice(it) != null }
        pedalDevices.addAll(externalKeyDevices())
        return pedalDevices.isNotEmpty()
    }

    private fun lockTouch() {
        if (!pedalConnected()) {
            AlertDialog.Builder(this).setTitle("🔒 Verrouiller le tactile")
                .setMessage("Aucune pédale détectée.\n\nAppuyez une fois sur la pédale pour tourner une page, puis réessayez : " +
                    "le verrou n'est possible que si la pédale répond.")
                .setPositiveButton("OK", null).create().apply { setOnDismissListener { immersive() } }.show()
            return
        }
        touchLocked = true
        refreshLockButton()
        closeNav()
        flashInfo("🔒 Tactile verrouillé : seule la pédale tourne les pages. Doigt appuyé 2 s pour déverrouiller.")
    }

    private fun unlockTouch(msg: String) {
        main.removeCallbacks(unlockByHold)
        if (!touchLocked) return
        touchLocked = false
        holdUnlocked = true
        flashInfo(msg)
        refreshLockButton()
    }

    // ---------- Répétition à blanc ----------

    private fun rehearsalDialog() {
        val secs = listOf(3, 5, 8, 12, 20, 30)
        val cur = Stage.rehearsalSeconds(this)
        AlertDialog.Builder(this).setTitle("⏯  Répétition à blanc")
            .setSingleChoiceItems(secs.map { "$it secondes par page" }.toTypedArray(), secs.indexOf(cur).coerceAtLeast(0)) { d, i ->
                Stage.setRehearsalSeconds(this, secs[i]); d.dismiss(); startRehearsal()
            }
            .setNegativeButton("Annuler", null)
            .create().apply { setOnDismissListener { immersive() } }.show()
    }

    private fun startRehearsal() {
        closeNav()
        rehearsing = true
        flashInfo("⏯ Répétition : les pages défilent seules (lumières et projecteur suivent). Touchez l'écran ou la pédale pour arrêter.")
        main.removeCallbacks(rehearsalStep)
        main.postDelayed(rehearsalStep, Stage.rehearsalSeconds(this) * 1000L)
    }

    private fun stopRehearsal(msg: String) {
        rehearsing = false
        main.removeCallbacks(rehearsalStep)
        flashInfo(msg)
    }

    // ---------- Tempo de la page ----------

    /** Page affichée qui montre le tempo (deux pages côte à côte : la première des deux qui en a un), sinon celle de gauche. */
    private fun tempoRef(): PageRef? = pages.getOrNull(current)?.let { left ->
        (current..spreadEnd(current)).map { pages[it] }.firstOrNull { r -> songsShown.getOrNull(r.song)?.let { r.page in PageTempo.of(it) } == true } ?: left
    }

    /** Ouvre la pastille du tempo si la page en a une, et relance sa durée. [origin] : instant d'un temps, si on le connaît. */
    private fun refreshTempo(origin: Long = -1L) {
        tempoPage = current
        main.removeCallbacks(hideTempo)
        val ref = tempoRef()
        val song = ref?.let { songsShown.getOrNull(it.song) }
        val mark = song?.let { PageTempo.of(it)[ref.page] }
        val bpm = if (mark == null) 0 else PageTempo.bpm(this, song, mark)
        if (mark == null || bpm <= 0) { tempoBadge.close(); placeTempo(); return }
        // au même tempo que les lumières : elles et la pastille tombent ensemble
        tempoBadge.open(bpm, if (origin >= 0) origin else if (Lights.active(this) && Lights.Output.bpm == bpm) Lights.Output.beatOrigin
            else android.os.SystemClock.elapsedRealtime())
        placeTempo()
        if (mark.secs != PageTempo.ALWAYS) main.postDelayed(hideTempo, mark.secs * 1000L)
    }

    /** Au-dessus du nom du titre, des boutons d'effet et de la poignée des lumières. */
    private fun placeTempo() {
        val fx = fxBar.visibility == View.VISIBLE
        val handle = dotsBox.visibility == View.VISIBLE && Lights.dotsMode(this) == Lights.DOTS_BOTTOM
        // le nom du titre et les messages passent au-dessus des boutons d'effet, qui les cachaient
        val infoAt = if (!fx) 12 else if (handle) 108 else 58
        info.layoutParams = (info.layoutParams as FrameLayout.LayoutParams).apply { bottomMargin = dp(infoAt) }
        val inset = dp(if (fx) infoAt + 40 else if (handle) 96 else 52)
        tempoBadge.bottomInset = inset.toFloat()
        tunePill.layoutParams = (tunePill.layoutParams as FrameLayout.LayoutParams).apply {
            bottomMargin = inset + tempoBadge.boxHeight().let { if (it > 0) it.toInt() + dp(8) else 0 } // au-dessus du tempo
        }
    }

    private fun pageTempoDialog() {
        val ref = tempoRef() ?: return
        val song = songsShown.getOrNull(ref.song) ?: return
        closeNav()
        PageTempo.edit(this, song, ref.page) { refreshTempo(it) }
    }

    // ---------- Temps restant du set ----------

    /** Coin en haut à droite : temps restant, puis titre suivant. */
    private lateinit var topRight: LinearLayout

    private fun refreshTime() {
        main.removeCallbacks(timeTick)
        val c = setClock ?: return
        val now = android.os.SystemClock.elapsedRealtime()
        timeView.show(c, now)
        timeView.visibility = View.VISIBLE
        // au prochain changement de seconde (titre sans durée : rien ne bouge)
        val left = c.titleLeft(now)
        if (c.running && tvVisible && left != null) main.postDelayed(timeTick, left.mod(1000L).let { if (it == 0L) 1000L else it })
    }

    private fun toggleTime() {
        val c = setClock ?: return
        if (touchLocked) { flashInfo("🔒 Tactile verrouillé : gardez le doigt appuyé 2 s sur la page pour déverrouiller"); return }
        val now = android.os.SystemClock.elapsedRealtime()
        if (c.running) c.pause(now) else c.start(now)
        flashInfo(if (c.running) "⏱ Chrono du set en marche" else "⏱ Chrono en pause (appui : reprendre, appui long : remettre à zéro)")
        refreshTime()
    }

    private fun resetTime() {
        if (touchLocked) return
        setClock?.reset()
        flashInfo("⏱ Chrono remis à zéro : il repart d'un appui, ou à la prochaine page tournée")
        refreshTime()
    }

    /** Barre des lumières ouverte en haut : le coin passe dessous ; repliée, il passe sous sa poignée ≡ s'il est trop large pour tenir à côté. */
    private fun placeTopRight() {
        val bar = dotsBox.visibility == View.VISIBLE && Lights.dotsMode(this) != Lights.DOTS_BOTTOM
        val open = bar && dotsPanel.visibility == View.VISIBLE
        val beside = (topRight.parent as View).width - dotsBox.left - dotsHandle.right - dp(12)
        val corner = if (timeView.visibility == View.VISIBLE) timeView.width else topRight.width
        val top = when {
            open -> dotsBox.top + dotsPanel.bottom + dp(4)
            bar && corner > beside -> dotsBox.top + dotsHandle.bottom + dp(4)
            else -> dp(8)
        }
        val lp = topRight.layoutParams as FrameLayout.LayoutParams
        if (lp.topMargin != top) { lp.topMargin = top; topRight.layoutParams = lp }
        // « Ensuite… » est plus large que sa moitié d'écran : il passe sous le repère des lumières
        val mark = if (lightMark.visibility == View.VISIBLE) lightMark.bottom + dp(6) else 0
        val above = when { nextInfo.visibility == View.VISIBLE -> nextInfo.bottom; timeView.visibility == View.VISIBLE -> timeView.bottom + dp(6); else -> 0 }
        val gap = maxOf(0, mark - top - above - dp(6))
        if (nextTodo.paddingTop != gap) nextTodo.setPadding(0, gap, 0, 0)
        // l'alerte d'accordage passe sous le chrono et l'annonce du titre suivant
        val under = if (timeView.visibility == View.VISIBLE || nextInfo.visibility == View.VISIBLE || nextTodo.visibility == View.VISIBLE) top + topRight.height + dp(8) else 0
        val card = tuneCard.layoutParams as FrameLayout.LayoutParams
        maxOf(dp(64), under).let { if (card.topMargin != it) { card.topMargin = it; tuneCard.layoutParams = card } }
    }

    // ---------- Reprise ----------

    /** Propose de reprendre là où la lecture s'était arrêtée (moins de 24 h avant). */
    private fun offerResume(r: Stage.Resume) {
        if (System.currentTimeMillis() - r.time > 24 * 3_600_000L) return
        val songIndex = r.index.takeIf { songsShown.getOrNull(it)?.id == r.songId } ?: songsShown.indexOfFirst { it.id == r.songId }
        if (songIndex < 0) return
        val count = pages.count { it.song == songIndex }
        val target = songFirst[songIndex] + r.page.coerceIn(0, maxOf(0, count - 1))
        if (target <= current || target >= pages.size - 1) return
        val mins = ((System.currentTimeMillis() - r.time) / 60_000L).toInt()
        val ago = when { mins < 1 -> "à l'instant"; mins < 60 -> "il y a $mins min"; else -> "il y a ${mins / 60} h" }
        val dlg = AlertDialog.Builder(this).setTitle("Reprendre la lecture ?")
            .setMessage("Arrêtée $ago à « ${titles[songIndex]} », page ${pages[target].page + 1}.")
            .setPositiveButton("Reprendre") { _, _ -> tuneSong = -1; show(target) } // accordage : comme après les titres d'avant
            .setNegativeButton("Depuis le début", null)
            .create()
        // La pédale ferme la question (on reste au début) sans cliquer un bouton par erreur
        dlg.setOnKeyListener { d, code, ev ->
            if (isNextKey(code) || isPrevKey(code)) { if (ev.action == KeyEvent.ACTION_UP) d.dismiss(); true } else false
        }
        dlg.setOnDismissListener { immersive() }
        dlg.show()
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        pedalHold.up(event)
        return if ((isNextKey(keyCode) || isPrevKey(keyCode)) && (!navOpen() || isPedalOnly(keyCode))) true
        else super.onKeyUp(keyCode, event)
    }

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

    private var lockButton: android.widget.Button? = null
    private var demoButton: android.widget.Button? = null
    private var cropButton: android.widget.Button? = null
    private var twoButton: android.widget.Button? = null

    private fun refreshLockButton() {
        lockButton?.text = if (touchLocked) "🔓 Déverrouiller" else "🔒 Verrouiller le tactile"
    }

    private fun refreshDemoButton() { demoButton?.text = if (StageDemo.on) "👁 Fermer la démo" else "👁 Démo lumières" }

    private fun refreshViewButtons() {
        cropButton?.text = (if (crop) "✅" else "⬜") + " Rogner les marges"
        twoButton?.text = (if (twoPages) "✅" else "⬜") + " 2 pages (paysage)"
    }

    /** Redessine tout (rotation, marges, 2 pages). */
    private fun redraw() {
        generation++
        cache.clear()
        if (pages.isNotEmpty()) image.post { show(current) }
    }

    /** Liste des titres : un appui va au début du morceau. */
    private fun titlesDialog() {
        if (titles.isEmpty()) return
        val curSong = pages.getOrNull(current)?.song ?: -1
        val labels = titles.mapIndexed { i, t -> (if (i == curSong) "▶ " else "") + "${i + 1}. $t" }
        val dlg = AlertDialog.Builder(this).setTitle("🎵  Titres")
            .setItems(labels.toTypedArray()) { _, i -> jump(songFirst[i]); closeNav() }
            .setNegativeButton("Annuler", null).create()
        dlg.setOnDismissListener { immersive() }
        dlg.show()
        if (curSong > 2) dlg.listView?.setSelection(curSong - 2)
    }

    private fun refreshDarkButton() {
        darkButton?.text = if (dark) "☀ Passer en mode clair (fond blanc)" else "🌙 Passer en mode sombre (fond noir)"
    }

    /** Mode sombre : fond noir, texte blanc ; les couleurs gardent leur teinte (surlignage, logos). */
    private fun applyDark() {
        image.colorFilter = if (dark && current !in ownColors) darkFilter() else null
        if (::wash.isInitialized) wash.dark = dark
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
        // Titres de la setlist / verrou du tactile
        lockButton = actionButton("") { if (touchLocked) unlockTouch("🔓 Tactile déverrouillé") else lockTouch() }.apply { minHeight = dp(44) }
        refreshLockButton()
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(actionButton("🎵 Titres…") { titlesDialog() }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(lockButton, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Affichage : marges rognées / 2 pages côte à côte (gardés pour les prochaines lectures)
        cropButton = actionButton("") {
            crop = !crop; Stage.setCrop(this, crop); refreshViewButtons(); redraw()
        }.apply { minHeight = dp(44) }
        twoButton = actionButton("") {
            twoPages = !twoPages; Stage.setTwoPages(this, twoPages); refreshViewButtons(); redraw()
            if (twoPages && !spread()) flashInfo("2 pages côte à côte : tournez la tablette en paysage")
        }.apply { minHeight = dp(44) }
        refreshViewButtons()
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(cropButton, LinearLayout.LayoutParams(0, -2, 1f))
            addView(twoButton, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Mode sombre (couleurs inversées) / mode clair
        darkButton = actionButton("") { dark = !dark; if (spread()) redraw() else applyDark(); if (sheet != NO_SHEET) openSheet(sheet, blink = false); refreshDarkButton(); refreshProjection() }.apply { minHeight = dp(44) }
        refreshDarkButton()
        panel.addView(darkButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Projecteur (second écran)
        panel.addView(actionButton("📺  Télé / projecteur (paroles pour le public)…") { projectorDialog() }.apply { minHeight = dp(44) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Lumières (ambiances DMX / Art-Net)
        demoButton = actionButton("") { setDemo(!StageDemo.on); closeNav() }.apply { minHeight = dp(44) }
        refreshDemoButton()
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(actionButton("💡 Lumières…") { lightsDialog() }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(demoButton, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Accordage et pédale Drop du titre / piste à lancer à la pédale de sons
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(actionButton("🎸 Accordage…") { tuningDialog() }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(actionButton("🔊 Sons (piste)…") { cueDialog() }.apply { minHeight = dp(44) },
                LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Son de l'ampli (rig du Kemper)
        panel.addView(actionButton("📻 Ampli (rig)…") { rigDialog() }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        // Tempo affiché sur la page / répétition à blanc
        panel.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(actionButton("🥁 Tempo (page)…") { pageTempoDialog() }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(0, -1, 1f))
            addView(actionButton("⏯ Répétition…") { rehearsalDialog() }.apply { minHeight = dp(44) },
                LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(8) })
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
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
                val own = bmp != null && ownPaper(ref, bmp)
                main.post { if (gen == searchGeneration && bmp != null) { if (own) img.colorFilter = null; img.setImageBitmap(bmp) } }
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
        leaveSheet()
        if (sheet != NO_SHEET) closeSheet()
        show(index.coerceIn(0, pages.size - 1))
        if (navOpen()) navSeek.progress = current
    }

    override fun onStart() {
        super.onStart()
        tvVisible = true
        refreshTime()
        if (StageDemo.on) startDemo()
        if (Tv.enabled(this)) Tv.keepWifiAwake(this, true)
        projector.start()
    }

    override fun onResume() {
        super.onResume()
        // Réglages de projection peut-être modifiés entre-temps (fenêtre « Projection de ce titre »)
        projConfigs.clear()
        refreshProjection()
        lightConfigs.clear()
        rearrange()
        Lights.Output.setLayers(this, emptyList()) // moitiés coupées ou allumées à la télécommande : la page reprend toute la scène
        refreshLights()
        // une ambiance essayée dans un autre écran ne rallume pas pendant le noir (ni ne remplace l'effet en cours)
        fxActive?.let { Lights.play(this, it, instant = true) }
        // pastille choisie avant de passer par la télécommande ou les réglages : c'est elle qui revient (pas leur noir, qu'on ne saurait rallumer d'ici)
        if (lightManual && fxActive == null) left?.let { (id, since) -> if (Lights.Output.currentId != id) Lights.play(this, id, instant = true, since = since) }
        buildDots()
    }

    override fun onPause() { super.onPause(); pedalHold.cancel(); left = Lights.Output.currentId?.let { it to Lights.Output.startedAt } }

    override fun onStop() {
        super.onStop()
        Remote.releaseAll(this) // un flash tenu ne reste pas allumé
        if (StageDemo.on) stopDemo(hold = true)
        projector.stop()
        tvVisible = false
        main.removeCallbacks(timeTick)
        Tv.keepWifiAwake(this, false)
        if (Tv.enabled(this)) Tv.client(this).show(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        generation++
        projGen++
        projector.stop()
        Lights.Output.setTempo(0)
        if (Lights.autoAll || Lights.autoDevices.isNotEmpty()) Lights.setAuto(this, false)
        rehearsing = false
        (getSystemService(INPUT_SERVICE) as android.hardware.input.InputManager).unregisterInputDeviceListener(inputListener)
        dndBefore?.let { Stage.dndRestore(this, it) }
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
        refreshTv()
        val v = projector.view ?: return
        val gen = ++projGen
        if (pages.isEmpty() || current >= pages.size) { showBg(v, Projection.defaultBg(this), "", gen); return }
        val ref = pages[current]
        val cfg = projConfig(ref.song) ?: return
        when (Projection.mode(this)) {
            Projection.MODE_PAGE -> {
                val size = projector.size ?: return
                val key = Projection.bgFor(this, cfg, ref.page); val black = Projection.pageDark(this, dark)
                worker.execute {
                    val bmp = try { render(ref, size.x, size.y) } catch (e: Throwable) { null }
                    val filter = if (black && !(bmp != null && ownPaper(ref, bmp))) darkFilter() else null
                    fun post(show: (ProjectionView) -> Unit) = main.post { if (gen == projGen && !isFinishing) projector.view?.let(show) }
                    if (bmp == null || key == Projection.BG_NONE) { post { it.setContent(null, "", bmp, filter) }; return@execute }
                    // découpe à part : la page de la tablette ne doit jamais attendre
                    try {
                        projWorker.execute {
                            val bg = Projection.bitmap(this, key)
                            val cut = if (bg == null) null else try { SeeThrough.cut(bmp, black, filter) } catch (e: Throwable) { null }
                            post { if (cut == null) it.setContent(null, "", bmp, filter) else it.setPageOver(cut, black, bg, Projection.PAGE_BG_VISIBLE) }
                        }
                    } catch (e: java.util.concurrent.RejectedExecutionException) {} // lecteur fermé
                }
            }
            Projection.MODE_IMAGE -> showBg(v, Projection.bgFor(this, cfg, ref.page), "", gen)
            else -> {
                val (text, secs) = publicText(cfg)
                showBg(v, Projection.bgFor(this, cfg, ref.page), text, gen, secs)
            }
        }
    }

    /** Paroles et durée de défilement de ce que montre la tablette (deux pages côte à côte : les deux à la suite). */
    private fun publicText(cfg: Projection.Config): Pair<String, Int> {
        val shown = (current..spreadEnd(current)).map { pages[it] }
        val texts = shown.map { r ->
            cfg.pageText[r.page] ?: if (isAmbiance(r)) "" else projTexts[r.song].let { l -> if (l == null) loadProjText(r.song); l?.getOrNull(r.page) } ?: ""
        }
        return texts.filter { it.isNotBlank() }.joinToString("\n\n") to
            shown.indices.filter { texts[it].isNotBlank() }.sumOf { cfg.pageSecs[shown[it].page] ?: 0 }
    }

    /** Envoie la page en cours à l'écran du public (rien si l'envoi est désactivé ; n'attend jamais l'écran). */
    private fun refreshTv() {
        if (!tvVisible || !Tv.enabled(this) || pages.isEmpty() || current >= pages.size) return
        val ref = pages[current]
        val cfg = projConfig(ref.song) ?: return
        val mode = Projection.mode(this)
        val whole = mode == Projection.MODE_PAGE || mode == Projection.MODE_MIRROR
        val black = if (mode == Projection.MODE_PAGE) Projection.pageDark(this, dark) else dark
        fun page(i: Int) = if (!whole) null else pages.getOrNull(i)?.let { r -> songsShown.getOrNull(r.song)?.let { Tv.page(it, r.page, black) } }
        // recopie de la tablette : exactement la page, sans image de fond
        fun bg(i: Int) = if (mode == Projection.MODE_MIRROR) null else
            pages.getOrNull(i)?.let { r -> projConfig(r.song)?.let { Tv.background(this, Projection.bgFor(this, it, r.page)) } }
        val (text, secs) = if (mode == Projection.MODE_LYRICS) publicText(cfg) else "" to 0
        val after = spreadEnd(current) + 1
        val start = System.nanoTime() - (android.os.SystemClock.elapsedRealtime() - tvStart) * 1_000_000
        Tv.client(this).show(TvClient.Frame("$tvSession-$tvTurn", text, secs, start,
            bg = bg(current), page = page(current),
            paper = if (mode != Projection.MODE_PAGE) null else if (black) SeeThrough.BLACK else SeeThrough.WHITE,
            // d'avance : les pages suivantes sont déjà là quand on tourne
            next = listOfNotNull(page(after), bg(after), page(after + 1), page(after + 2)).distinctBy { it.id }))
    }

    /** Image de fond lue en arrière-plan (la page de la tablette ne doit jamais attendre). */
    private fun showBg(v: ProjectionView, key: String, text: String, gen: Int, secs: Int = 0) {
        val start = tvStart
        if (key == Projection.BG_NONE) { v.setContent(null, text, secs = secs, start = start); return }
        projWorker.execute {
            val bmp = Projection.bitmap(this, key)
            main.post { if (gen == projGen && !isFinishing) projector.view?.setContent(bmp, text, secs = secs, start = start) }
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
                "Aucun projecteur branché à la tablette pour l'instant.\nBranchez-le en HDMI (adaptateur USB-C vers HDMI) ou connectez-le " +
                "sans fil (Smart View, Miracast, Cast…) : il est détecté tout seul, même pendant la lecture."
        })
        var dlg: AlertDialog? = null
        val tv = Tv.client(this)
        box.addView(actionButton("📺  Écran télé (Wi-Fi) : " + when {
            !Tv.enabled(this) -> "désactivé"
            tv.connected -> "✅ connecté"
            else -> "⚠ écran non joint"
        } + "…") { dlg?.dismiss(); closeNav(); Tv.open(this) }.apply { minHeight = dp(44) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(subText().apply { text = "Ce que voit le public (projecteur ou télé) :"; setPadding(0, dp(12), 0, dp(4)) })
        val modeButtons = ArrayList<android.widget.Button>()
        val themeButton = actionButton("") {}
        val bgButton = actionButton("") {}
        fun refreshModes() {
            val m = Projection.mode(this)
            themeButton.text = "🌓  Page du PDF : " + Projection.THEME_LABELS[Projection.THEMES.indexOf(Projection.theme(this))].lowercase()
            themeButton.visibility = if (m == Projection.MODE_PAGE) View.VISIBLE else View.GONE
            bgButton.text = "🖼  Image de fond de tous les titres : " + (if (Projection.defaultBg(this) == Projection.BG_NONE) "aucune" else "choisie") + "…"
            Projection.MODES.forEachIndexed { i, k -> modeButtons[i].text = (if (k == m) "● " else "○ ") + Projection.MODE_LABELS[i] }
        }
        Projection.MODES.forEachIndexed { i, k ->
            val b = actionButton("") { Projection.setMode(this, k); refreshModes(); projector.update() }.apply { minHeight = dp(44) }
            modeButtons.add(b)
            box.addView(b, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        themeButton.setOnClickListener {
            Projection.setTheme(this, Projection.THEMES[(Projection.THEMES.indexOf(Projection.theme(this)) + 1) % Projection.THEMES.size])
            refreshModes(); refreshProjection()
        }
        themeButton.minHeight = dp(44)
        box.addView(themeButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        bgButton.setOnClickListener {
            Projection.chooseImage(this, "Image par défaut", Projection.defaultBg(this), null,
                importer = { dlg?.dismiss(); startActivityForResult(Projection.pickIntent(), REQ_PROJ_IMAGE) }) {
                Projection.setDefaultBg(this, it); refreshModes(); refreshProjection()
            }
        }
        bgButton.minHeight = dp(44)
        box.addView(bgButton, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        refreshModes()
        val song = pages.getOrNull(current)?.let { songsShown.getOrNull(it.song) }
        if (song != null) box.addView(actionButton("📺  Paroles télé de « ${song.title} »…") {
            dlg?.dismiss(); closeNav(); Projection.openEditor(this, song)
        }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        dlg = AlertDialog.Builder(this).setTitle("📺  Télé / projecteur")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK", null).create()
        dlg.setOnDismissListener { immersive() }
        dlg.show()
    }

    // ---------- Lumières (ambiances DMX via Art-Net) ----------

    private fun lightConfig(songIndex: Int): Lights.Config? {
        val song = songsShown.getOrNull(songIndex) ?: return null
        return lightConfigs.getOrPut(songIndex) { Lights.configFor(this, song, setlistId) }
    }

    /**
     * Envoie l'ambiance de la page en cours (rien si les lumières sont désactivées ou « ne rien changer »).
     * Après un appui sur une pastille, rien n'est renvoyé tant que l'ambiance prévue reste la même.
     */
    private var tempoSong: String? = null
    /** Ce qui jouait (et depuis quand) en quittant l'écran. */
    private var left: Pair<String, Long>? = null
    private var lightPage = -1
    /** Lumière de la page sans son effet bref : si c'est toujours la même, une pastille touchée reste. */
    private var lightUnder: String? = null

    private fun refreshLights() {
        if (!Lights.active(this) || pages.isEmpty() || current >= pages.size) return
        val ref = pages[current]
        val cfg = lightConfig(ref.song) ?: return
        // tempo du titre (les effets tombent sur le temps) ; repart au premier temps quand on change de titre
        songsShown.getOrNull(ref.song)?.let { sg ->
            if (sg.id != tempoSong) { tempoSong = sg.id; Lights.Output.setTempo(0); Lights.Output.setTempo(Lights.bpm(this, sg.id)) }
        }
        val id = Lights.sceneIdFor(this, cfg, ref.page)
        // on vient de tourner vers une page d'ambiance : sa lumière part toujours, même après une pastille
        val turned = current != lightPage
        val arrived = turned && isAmbiance(ref)
        lightPage = current
        val brief = LightsFx.isBrief(this, id)
        val under = if (brief) Lights.sceneIdFor(this, cfg, ref.page, brief = false) else id
        val same = (id == lightAuto && !(brief && turned)) || (!brief && under == lightUnder && LightsFx.isBrief(this, lightAuto))
        lightUnder = under
        if (lightManual && same && !arrived) { lightAuto = id; return }
        lightManual = false
        lightAuto = id
        // un effet est appliqué par-dessus : la lumière prévue avance dessous, elle reviendra au relâchement
        if (fxActive != null) { if (id != Lights.KEEP) fxBefore = id; return }
        Lights.playFor(this, cfg, ref.page, again = turned)
        highlightDots()
    }

    // ---------- Démo : les lumières dessinées sur la page ----------

    private fun setDemo(on: Boolean) {
        if (on == StageDemo.on) return
        StageDemo.on = on
        refreshDemoButton()
        if (on) startDemo() else stopDemo(hold = false)
        rearrange()
        buildDots()
    }

    private fun startDemo() {
        Lights.demo = true
        demoBar.open()
        // retour d'un autre écran : la même lumière, là où elle en serait
        if (Lights.Output.currentId == null) demoHeld?.let { Lights.play(this, it.first, instant = true, since = it.second) }
        demoHeld = null
        if (Lights.enabled(this)) return // les lumières jouent déjà : il n'y a qu'à les regarder
        refreshLights()
    }

    /** [hold] : le lecteur n'est plus à l'écran ; sans envoi, rien ne doit tourner derrière (calcul, micro). */
    private fun stopDemo(hold: Boolean) {
        Lights.demo = false
        demoBar.close()
        if (Lights.enabled(this)) return
        demoHeld = if (hold) Lights.Output.currentId?.let { it to Lights.Output.startedAt } else null
        Lights.Output.stop()
        if (hold) return
        // plus de démo et pas d'envoi : plus de lumières du tout, comme avant
        if (Lights.autoAll || Lights.autoDevices.isNotEmpty()) Lights.setAuto(this, false)
        Lights.Output.setTempo(0); tempoSong = null
        lightManual = false; lightAuto = null; lightPage = -1; lightProgram = false; blackFrom = null
    }

    // ---------- Barre repliable et boutons d'effet ----------

    private var handleDownY = 0f
    private var handleMoved = false
    private val handleTouch = View.OnTouchListener { v, e ->
        val bottom = Lights.dotsMode(this) == Lights.DOTS_BOTTOM
        when (e.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> { handleDownY = e.rawY; handleMoved = false; true }
            android.view.MotionEvent.ACTION_MOVE -> {
                val dy = e.rawY - handleDownY
                if (!handleMoved && Math.abs(dy) > dp(18)) {
                    handleMoved = true
                    // en haut : vers le bas = ouvrir ; en bas : vers le haut = ouvrir
                    setDotsOpen(if (bottom) dy < 0 else dy > 0)
                }
                true
            }
            android.view.MotionEvent.ACTION_UP -> { if (!handleMoved) { v.performClick(); setDotsOpen(!dotsOpen) }; true }
            else -> true
        }
    }

    private fun setDotsOpen(open: Boolean) {
        if (open == dotsOpen) return
        dotsOpen = open
        Lights.setBarOpen(this, open)
        dotsPanel.visibility = if (open) View.VISIBLE else View.GONE
        dotsHandle.text = if (open) "︿" else "≡"
        if (Lights.dotsMode(this) == Lights.DOTS_BOTTOM) dotsHandle.text = if (open) "﹀" else "≡"
    }

    /** Boutons d'effet de la setlist (ou de la bibliothèque), toujours visibles en bas. */
    private fun buildFxBar() {
        fxBar.removeAllViews()
        if (!Lights.active(this)) { fxBar.visibility = View.GONE; blackButton.visibility = View.GONE; fadeButton.visibility = View.GONE; fxActive = null; fxBefore = null; fxUnder = null; return }
        fun add(key: String, label: String, click: () -> Unit) = fxButton(label, click).also {
            it.tag = key
            fxBar.addView(it, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(4); rightMargin = dp(4) })
        }
        // « 🤖 Auto » : laisser la main aux barres qui ont leur mode musique (toutes, ou une par une)
        add(AUTO_TAG, "🤖 Auto") { chooseAuto() }
        for (id in Lights.fxButtons(this, setlistId).filter { !Lights.isDark(it) })
            add(id, "⚡ " + Lights.sceneLabel(this, id).removePrefix("🔁 ").removePrefix("🎛 ").removePrefix("⚡ ")) { if (LightsFx.isFx(id)) fireFx(id) else toggleFx(id) }.apply {
                if (LightsFx.get(context, id)?.mode == LightsFx.HOLD) setOnTouchListener(holdFx(id)) else setOnLongClickListener { chooseFxButtons(); true }
            }
        // « ⬛ Noir » toujours là : tout éteindre d'un appui, réappui pour rallumer comme avant
        blackButton.visibility = View.VISIBLE; fadeButton.visibility = View.VISIBLE
        fxBar.visibility = View.VISIBLE
        paintFxBar()
    }

    private fun fxButton(label: String, click: () -> Unit) = TextView(this).apply {
        text = label
        setTextColor(Color.WHITE); textSize = if (isPhone) 13f else 15f
        setTypeface(null, android.graphics.Typeface.BOLD)
        gravity = Gravity.CENTER
        setPadding(dp(14), dp(10), dp(14), dp(10))
        setOnClickListener { click() }
    }

    private fun fxBg(on: Boolean) = roundRect(if (on) RED else 0xCC1A1A1A.toInt(), if (on) Color.WHITE else 0xFF777777.toInt(), 20, if (on) 3 else 1)

    private fun paintFxBar() {
        fun bg(on: Boolean) = fxBg(on)
        // celui qui a éteint devient « Rallumer » ; l'autre reste (« Noir » coupe net un fondu en cours)
        val cut = fxActive == Lights.OFF; val faded = isBlack && !cut
        blackButton.text = if (cut) "💡 Rallumer" else "⬛ Noir"; blackButton.background = bg(cut)
        fadeButton.text = if (faded) "💡 Rallumer" else "🌘 Fondu"; fadeButton.background = bg(faded)
        for (i in 0 until fxBar.childCount) {
            val v = fxBar.getChildAt(i)
            val on = if (v.tag == AUTO_TAG) !isBlack && (Lights.autoAll || Lights.autoDevices.isNotEmpty()) else v.tag == fxActive || stays(v.tag as? String)
            v.background = bg(on)
        }
    }

    private fun chooseFadeOut() {
        val ids = Lights.FADE_OUTS.keys.toList()
        AlertDialog.Builder(this).setTitle("🌘 Durée du fondu au noir")
            .setSingleChoiceItems(Lights.FADE_OUTS.values.map { "${it / 1000} s" }.toTypedArray(), ids.indexOf(Lights.fadeOut(this))) { d, i ->
                Lights.setFadeOut(this, ids[i]); d.dismiss(); flashInfo("🌘 Fondu au noir en ${Lights.FADE_OUTS[ids[i]]!! / 1000} s")
            }
            .setNegativeButton("Annuler", null).setOnDismissListener { immersive() }.show()
    }

    private val AUTO_TAG = "__auto"

    /**
     * Rendre ou reprendre la main, appareil par appareil : une seule barre à mode musique = un appui bascule ;
     * plusieurs = on coche celles qui se débrouillent seules. Les autres appareils gardent l'ambiance en cours.
     */
    private fun chooseAuto() {
        if (isBlack) { flashInfo("⬛ Noir en cours : touchez « 💡 Rallumer » d'abord."); return }
        val devs = Lights.devices(this).filter { it.hasAuto }
        if (devs.isEmpty()) {
            // rien ne change : les lumières continuent
            AlertDialog.Builder(this).setTitle("🤖 Auto").setMessage(Lights.autoHelp(this) + "\n\n" + Lights.AUTO_HOW)
                .setPositiveButton("Fermer", null).setOnDismissListener { immersive() }.show()
            return
        }
        if (devs.size <= 1) {
            val on = !(Lights.autoAll || Lights.autoDevices.isNotEmpty())
            Lights.setAuto(this, on)
            flashInfo(if (on) "🤖 ${devs.firstOrNull()?.name ?: "Barre"} : se débrouille avec la musique" else "🤖 Vous reprenez la main")
            paintFxBar(); return
        }
        val cur = if (Lights.autoAll) devs.map { it.id }.toSet() else Lights.autoDevices
        val checked = BooleanArray(devs.size) { devs[it].id in cur }
        AlertDialog.Builder(this).setTitle("🤖 Qui se débrouille avec la musique ?")
            .setMultiChoiceItems(devs.map { it.name }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("OK") { _, _ ->
                val ids = devs.indices.filter { checked[it] }.map { devs[it].id }.toSet()
                Lights.setAutoDevices(this, ids)
                flashInfo(if (ids.isEmpty()) "🤖 Vous reprenez la main" else "🤖 Auto : " + devs.filter { it.id in ids }.joinToString(", ") { it.name })
                paintFxBar(); immersive()
            }
            .setNeutralButton("Toutes") { _, _ -> Lights.setAuto(this, true); flashInfo("🤖 Toutes les barres se débrouillent"); paintFxBar(); immersive() }
            .setNegativeButton("Aucune (je reprends)") { _, _ -> Lights.setAuto(this, false); flashInfo("🤖 Vous reprenez la main"); paintFxBar(); immersive() }
            .show()
    }

    /**
     * Appui : l'effet passe par-dessus ce qui joue. Réappui : retour à la lumière d'avant (ou à celle de la page, si elle a changé).
     * « Noir » passe aussi par-dessus un effet, qu'il rend au réappui. Il éteint même les barres laissées en mode musique
     * (voir [Lights.render]) sans oublier qu'elles l'étaient : elles le retrouvent en rallumant.
     */
    private fun toggleFx(id: String) {
        if (!Lights.active(this)) return
        // toujours sans fondu, sauf « 🌘 Fondu » qui a le sien
        if (fxActive == id) {
            val under = fxUnder
            fxUnder = null
            val back = under ?: fxBefore
            fxActive = under
            if (under == null) fxBefore = null
            val since = blackFrom?.takeIf { Lights.isDark(id) && it.first == back }?.second
            // effet de la page : avec la lumière qu'il a dessous
            val cfg = pages.getOrNull(current)?.takeIf { LightsFx.isFx(back) && back == lightAuto }?.let { r -> lightConfig(r.song) }
            if (cfg != null) Lights.playFor(this, cfg, pages[current].page, instant = true, since = since)
            else if (back != null) Lights.play(this, back, instant = true, since = since)
            flashInfo("💡 Retour : " + (back?.let { Lights.sceneLabel(this, it) } ?: "lumière d'avant"))
        } else {
            if (fxActive == null) fxBefore = Lights.Output.currentId ?: lightAuto
            // d'un noir à l'autre (Noir pendant un fondu) : on rendra toujours ce qui jouait avant le premier
            if (!Lights.isDark(id)) fxUnder = null
            else if (!isBlack) { fxUnder = fxActive; blackFrom = Lights.Output.currentId?.let { it to Lights.Output.startedAt } }
            fxActive = id
            Lights.play(this, id, instant = true)
            flashInfo(if (id == Lights.OFF) "⬛ Noir  (réappui pour rallumer)" else if (Lights.isDark(id)) Lights.sceneLabel(this, id) + "  (réappui pour rallumer)" else "⚡ " + Lights.sceneLabel(this, id) + "  (réappui pour revenir)")
        }
        paintFxBar()
        highlightDots()
    }

    /** Un effet posé sur une partie de la scène, et qui reste : son bouton est allumé. */
    private fun stays(id: String?) = LightsFx.isFx(id) && Lights.Output.layers.any { it.key == LightsFx.layerKey(id!!) && !it.passing } && LightsFx.isOn(id!!)

    /** Un effet ([LightsFx]) : il passe par-dessus ce qui joue, sans rien changer à la lumière de la page. */
    private fun fireFx(id: String, held: Boolean = false) {
        fireFx(LightsFx.get(this, id) ?: run { flashInfo("Cet effet a été supprimé."); return }, held)
    }
    private fun fireFx(e: LightsFx.Effect, held: Boolean) {
        if (!Lights.active(this)) return
        LightsFx.fire(this, e, held = held)?.let { after ->
            fxActive = null; fxBefore = null; fxUnder = null; lightManual = true
            Lights.play(this, after)
        }
        if (!e.brief) flashInfo("⚡ " + e.name + if (stays(e.id)) "  (réappui pour enlever)" else " : enlevé")
        paintFxBar(); highlightDots()
    }

    /** Flash : il dure tant que le doigt appuie. */
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private fun holdFx(id: String) = View.OnTouchListener { v, ev ->
        when (ev.actionMasked) {
            // les boutons ne doivent pas défiler sous le doigt : le flash s'arrêterait
            android.view.MotionEvent.ACTION_DOWN -> { v.parent?.requestDisallowInterceptTouchEvent(true); fireFx(id, held = true); v.background = fxBg(true) }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> { LightsFx.release(this, id); paintFxBar() }
        }
        true
    }

    /** Choisir les boutons d'effet (pour cette setlist, ou pour la lecture depuis la bibliothèque). */
    private fun chooseFxButtons() {
        val items = LightsFx.list(this).map { it.id to "⚡ " + it.name } + Lights.scenes(this).map { it.id to it.name } + Lights.scenarios(this).map { it.id to "🎛 " + it.name } +
            Lights.sequences(this).map { it.id to "🔁 " + it.name }
        val cur = Lights.fxButtons(this, setlistId).filter { !Lights.isDark(it) } // « Noir » a son bouton à lui
        val checked = BooleanArray(items.size) { items[it].first in cur }
        val where = setlistId?.let { "de « ${Store.setlist(it)?.name} »" } ?: "(lecture depuis la bibliothèque)"
        AlertDialog.Builder(this).setTitle("⚡ Boutons d'effet $where")
            .setMultiChoiceItems(items.map { it.second }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Enregistrer") { _, _ ->
                // garde l'ordre déjà choisi, ajoute les nouveaux à la fin
                val sel = items.indices.filter { checked[it] }.map { items[it].first }
                val list = cur.filter { it in sel } + sel.filter { it !in cur }
                Lights.setFxButtons(this, setlistId, list)
                // un effet qui n'a plus de bouton s'arrête ; le noir, lui, reste jusqu'à son réappui
                if (fxUnder != null && fxUnder !in list) fxUnder = null
                if (fxActive != null && !isBlack && fxActive !in list) toggleFx(fxActive!!)
                buildFxBar()
                immersive()
            }
            .setNegativeButton("Annuler") { _, _ -> immersive() }
            .show()
    }

    /** Affiche le repère si la page en cours change la lumière (ou, en mode programmation, toujours). */
    private fun refreshLightMark() {
        if (!::lightMark.isInitialized) return
        val ref = pages.getOrNull(current)
        val cfg = ref?.let { lightConfig(it.song) }
        if (!Lights.active(this) || ref == null || cfg == null) { lightMark.visibility = View.GONE; return }
        val here = cfg.pages[ref.page]
        when {
            here != null -> {
                lightMark.text = "💡 " + Lights.sceneLabel(this, here) + (if (LightsFx.isBrief(this, here)) " en arrivant ici" else " à partir d'ici") + if (lightProgram) "  ✕" else ""
                lightMark.background = roundRect(0xCC000000.toInt(), if (lightProgram) RED else 0xFF777777.toInt(), 14, if (lightProgram) 2 else 1)
                lightMark.visibility = View.VISIBLE
            }
            lightProgram -> {
                lightMark.text = "🎬 Page ${ref.page + 1} : comme avant (" + Lights.sceneLabel(this, Lights.sceneIdFor(this, cfg, ref.page)) + ")"
                lightMark.background = roundRect(0xCC000000.toInt(), RED, 14, 2)
                lightMark.visibility = View.VISIBLE
            }
            else -> lightMark.visibility = View.GONE
        }
    }

    /** Enregistre les lumières d'un titre : pour la setlist seulement si on lit une setlist. */
    private fun saveLights(song: Song, cfg: Lights.Config) {
        Lights.saveFor(this, song, setlistId, cfg)
        if (setlistId != null) lightChanged.add(song.id)
        // le même titre ailleurs dans la setlist a les mêmes lumières
        lightConfigs.entries.removeAll { it.value !== cfg && songsShown.getOrNull(it.key)?.id == song.id }
        rearrange()
    }

    override fun finish() {
        val sl = setlistId
        if (sl == null || lightChanged.isEmpty() || lightAsked || isChangingConfigurations) { super.finish(); return }
        lightAsked = true
        Lights.askApplyToLibrary(this, sl, lightChanged.mapNotNull { Store.song(it) }) { super.finish() }
    }

    /** Enregistre [id] comme ambiance « à partir de cette page » et l'envoie. */
    private fun setPageLight(id: String) {
        val ref = pages.getOrNull(current) ?: return
        val song = songsShown.getOrNull(ref.song) ?: return
        val cfg = lightConfig(ref.song) ?: return
        cfg.pages[ref.page] = id
        saveLights(song, cfg)
        lightManual = false
        lightAuto = null
        refreshLights()
        refreshLightMark()
        flashInfo("💡 " + Lights.sceneLabel(this, id) + (if (LightsFx.isBrief(this, id)) " : en arrivant sur la page ${ref.page + 1}" else " enregistrée à partir de la page ${ref.page + 1}"))
    }

    /** Enlève le changement de lumière de la page en cours (elle reprend celle d'avant). */
    private fun removePageLight() {
        val ref = pages.getOrNull(current) ?: return
        val song = songsShown.getOrNull(ref.song) ?: return
        val cfg = lightConfig(ref.song) ?: return
        if (cfg.pages.remove(ref.page) == null) return
        saveLights(song, cfg)
        lightManual = false
        lightAuto = null
        refreshLights()
        refreshLightMark()
        flashInfo("💡 Page ${ref.page + 1} : comme avant (" + Lights.sceneLabel(this, Lights.sceneIdFor(this, cfg, ref.page)) + ")")
    }

    private fun setLightProgram(on: Boolean) {
        if (on && !Lights.active(this)) { flashInfo("Activez d'abord l'envoi aux lumières (⚙ Réglages des lumières), ou la démo (👁)."); return }
        lightProgram = on
        buildDots()
        refreshLightMark()
        flashInfo(if (on) "🎬 Programmation : tournez les pages et touchez une pastille pour l'enregistrer sur la page."
            else "Programmation terminée : les pastilles changent la lumière sans rien enregistrer.")
    }

    /** Lance la lumière [id] d'un appui (en mode programmation : l'enregistre sur la page). */
    private fun tapLight(id: String) {
        if (lightProgram) { setPageLight(id); return }
        // « Éteint » : comme « ⬛ Noir », pour pouvoir rallumer
        if (id == Lights.OFF) { toggleFx(id); return }
        if (LightsFx.isFx(id)) { fireFx(id); return }
        if (fxActive != null) { fxActive = null; fxBefore = null; fxUnder = null; paintFxBar() }
        lightManual = true
        // enchaînement déjà en cours : un appui le relance du début (au moment où l'on commence à jouer)
        if (Lights.Output.currentId == id && Lights.isSequence(this, id)) {
            Lights.Output.restart(); flashInfo("🔁 " + Lights.sceneLabel(this, id).removePrefix("🔁 ") + " : reprend du début"); return
        }
        Lights.play(this, id)
        highlightDots()
        flashInfo("💡 " + Lights.sceneLabel(this, id) + "  (appui long : l'enregistrer sur cette page)")
    }

    /** Une pastille et son nom. Appui : [tapLight] ; appui long : l'enregistrer « à partir de cette page ». */
    private fun dotItem(id: String): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        tag = id
        val size = dp(if (isPhone) 40 else 50)
        addView(TextView(context).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE); textSize = 14f
            text = if (Lights.isSequence(context, id)) "🔁" else if (Lights.isScenario(context, id)) "🎛" else if (LightsFx.isFx(id)) "⚡" else ""
        }, LinearLayout.LayoutParams(size, size))
        addView(TextView(context).apply {
            text = Lights.sceneLabel(context, id).removePrefix("🔁 ").removePrefix("🎛 ").removePrefix("⚡ ")
            setTextColor(Color.WHITE); textSize = if (isPhone) 10f else 12f
            gravity = Gravity.CENTER; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }, LinearLayout.LayoutParams(dp(if (isPhone) 62 else 76), -2))
        contentDescription = Lights.sceneLabel(context, id)
        setOnClickListener { tapLight(id) }
        setOnLongClickListener { setPageLight(id); true }
    }

    /** Contenu d'un onglet : ses groupes de pastilles, à faire défiler au-delà de [maxH]. */
    private fun dotsPage(groups: List<Pair<String, List<String>>>, empty: String, maxH: Int): View {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        for ((title, ids) in groups) {
            if (title.isNotEmpty()) box.addView(subText().apply { text = "$title (${ids.size})"; setPadding(dp(4), dp(2), dp(4), dp(4)) })
            box.addView(FlowLayout(this).apply {
                setPadding(0, 0, 0, dp(6))
                ids.forEach { id -> addView(dotItem(id).also { dots.add(it) }) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        if (groups.isEmpty()) box.addView(subText().apply { text = empty; setPadding(dp(6), dp(8), dp(6), dp(8)) })
        return object : android.widget.ScrollView(this) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.AT_MOST))
        }.apply { addView(box, FrameLayout.LayoutParams(-1, -2)) }
    }

    /**
     * Barre des lumières (en haut ou en bas, selon les réglages), rangée comme l'écran des lumières :
     * « Programmer », « Effets » et « Éteint » toujours visibles, puis un onglet par sorte de lumière.
     */
    private fun buildDots() { fillDots(); placeTempo() }

    private fun fillDots() {
        dots.clear(); dotsPanel.removeAllViews()
        val mode = Lights.dotsMode(this)
        // en mode programmation, les pastilles s'affichent même si elles sont masquées d'habitude
        buildFxBar()
        if (!Lights.active(this) || (mode == Lights.DOTS_OFF && !lightProgram)) { dotsBox.visibility = View.GONE; refreshLightMark(); return }
        val toolsH = if (isPhone) 40 else 46
        val off = iconButton("Éteint", R.drawable.ic_power) { tapLight(Lights.OFF) }.apply { setOnLongClickListener { setPageLight(Lights.OFF); true } }
        dotsOff = off
        dotsPanel.addView(evenRow(listOf(
            // 🎬 mode programmation
            iconButton(if (lightProgram) "Programmer ✓" else "Programmer", R.drawable.ic_movie, primary = lightProgram) { setLightProgram(!lightProgram) }.apply {
                setOnLongClickListener { flashInfo("🎬 Mode programmation : un appui sur une pastille l'enregistre sur la page affichée."); true } },
            // ⚡ choisir les boutons d'effet permanents (en bas)
            iconButton("Effets", R.drawable.ic_flash) { chooseFxButtons() }.apply {
                setOnLongClickListener { flashInfo("⚡ Choisir les boutons d'effet toujours visibles en bas (appui : par-dessus, réappui : retour)."); true } },
            off), toolsH).apply {
                // « Programmer ✓ » est plus long que les deux autres
                (getChildAt(0).layoutParams as LinearLayout.LayoutParams).weight = 1.5f
            })
        // toute la barre tient à peu près dans la moitié de l'écran ; au-delà, les pastilles défilent sous les onglets
        val maxH = maxOf(dp(84), resources.displayMetrics.heightPixels / 2 - dp(toolsH + (if (isPhone) 54 else 62) + 41))
        val tabs = Lights.dotTabs(this)
        val where = "cochez la case devant son nom, dans l'écran Lumières."
        val pages = listOf(dotsPage(tabs[0], "Aucune ambiance ici. Pour en ajouter : $where", maxH),
            dotsPage(tabs[1], "Aucun scénario ici. Pour en ajouter : $where", maxH),
            dotsPage(tabs[2], "Aucun enchaînement ici. Pour en ajouter : $where", maxH),
            dotsPage(tabs[3], "Aucun effet ici. Pour en ajouter : $where", maxH))
        // première ouverture : l'onglet de la lumière en cours
        if (dotsTab < 0) dotsTab = tabs.indexOfFirst { t -> t.any { Lights.Output.currentId in it.second } }.coerceAtLeast(0)
        dotsPanel.addView(FolderTabs(this, Lights.TABS, pages) { dotsTab = it }.apply { select(dotsTab) },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        dotsPanel.background = roundRect(0xCC000000.toInt(), if (lightProgram) RED else 0, 18, if (lightProgram) 2 else 0)
        val bottom = mode == Lights.DOTS_BOTTOM
        dotsBox.removeAllViews()
        // poignée sous la rangée (en haut) ou au-dessus (en bas) ; un peu loin du bord pour ne pas ouvrir les notifications
        val hp = LinearLayout.LayoutParams(dp(120), dp(32)).apply { if (bottom) bottomMargin = dp(4) else topMargin = dp(4) }
        val sp = LinearLayout.LayoutParams(-1, -2)
        if (bottom) { dotsBox.addView(dotsHandle, hp); dotsBox.addView(dotsPanel, sp) } else { dotsBox.addView(dotsPanel, sp); dotsBox.addView(dotsHandle, hp) }
        (dotsBox.layoutParams as FrameLayout.LayoutParams).apply {
            leftMargin = dp(10); rightMargin = dp(10); width = -1
            gravity = (if (bottom) Gravity.BOTTOM else Gravity.TOP) or Gravity.CENTER_HORIZONTAL
            topMargin = if (!bottom) dp(14) else 0
            bottomMargin = if (bottom) dp(if (fxBar.visibility == View.VISIBLE) 70 else 56) else 0
            dotsBox.layoutParams = this
        }
        if (lightProgram) dotsOpen = true
        dotsPanel.visibility = if (dotsOpen) View.VISIBLE else View.GONE
        dotsHandle.text = if (!dotsOpen) "≡" else if (bottom) "﹀" else "︿"
        dotsBox.visibility = View.VISIBLE
        highlightDots()
        refreshLightMark()
    }

    /** Entoure la pastille de l'ambiance en cours et met son nom en évidence. */
    private fun highlightDots() {
        val cur = Lights.Output.currentId
        dotsOff?.primary = Lights.isDark(cur)
        for (item in dots) {
            val id = item.tag as String
            val on = id == cur || stays(id)
            item.getChildAt(0).background = Lights.swatch(this, id, 30, if (on) Color.WHITE else 0xFF777777.toInt(), if (on) 4 else 1)
            (item.getChildAt(1) as TextView).apply {
                setTypeface(null, if (on) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
                setTextColor(if (on) Color.WHITE else 0xFFBBBBBB.toInt())
            }
        }
    }

    private fun tempoDialog(song: Song) = askTempo(song) { saved ->
        val bpm = Lights.bpm(this, song.id)
        if (bpm != Lights.Output.bpm) Lights.Output.setTempo(bpm)
        if (saved != null) Lights.Output.reconfigure(this) // étapes comptées en tours de l'effet
        if (saved != null) refreshTempo()
        if (saved != null) flashInfo(if (bpm > 0) "🥁 $bpm BPM" else "🥁 Sans tempo")
        immersive()
    }

    private fun lightsDialog() {
        val ref = pages.getOrNull(current)
        val song = ref?.let { songsShown.getOrNull(it.song) }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        box.addView(subText().apply {
            setTextColor(TEXT_COLOR)
            text = when {
                !Lights.enabled(this@ViewerActivity) && StageDemo.on -> "👁 Démo : rien n'est envoyé aux projecteurs (envoi désactivé). En cours : " + (Lights.Output.currentName ?: "aucune lumière")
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
                    saveLights(song, cfg)
                    lightManual = false
                    refreshLights()
                    refreshLightMark()
                    immersive()
                }
            }
            add(if (lightProgram) "🎬  Terminer la programmation des lumières" else "🎬  Programmer les lumières (répétition : un appui sur une pastille l'enregistre sur la page)") {
                setLightProgram(!lightProgram)
            }
            add("🥁  Tempo de « ${song.title} » : " + Lights.bpm(this, song.id).let { if (it > 0) "$it BPM" else "aucun" } + "…") { tempoDialog(song) }
            add("⚡  Boutons d'effet en bas (" + (if (setlistId != null) "pour cette setlist" else "lecture depuis la bibliothèque") + ")…") { chooseFxButtons() }
            add("💡  Lumières de « ${song.title} » (toutes les pages)…") { closeNav(); Lights.openEditor(this, song, setlistId) }
        }
        add("🎛  Télécommande : des boutons à confier à quelqu'un…") { closeNav(); startActivity(Intent(this, RemoteActivity::class.java)) }
        add(if (StageDemo.on) "👁  Fermer la démo des lumières" else "👁  Démo : voir les projecteurs sur la page, même sans boîtier") { closeNav(); setDemo(!StageDemo.on) }
        add("⏹  Éteindre les lumières maintenant") { if (!isBlack) toggleFx(Lights.OFF) }
        add("🌘  Durée du bouton « Fondu » au noir : " + Lights.FADE_OUTS[Lights.fadeOut(this)]!! / 1000 + " s…") { chooseFadeOut() }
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
        private const val NO_SHEET = 0
        private const val BEFORE_SHEET = 1
        private const val AFTER_SHEET = 2
        const val EXTRA_IDS = "song_ids"
        /** Setlist lue (lumières propres à cette setlist). */
        const val EXTRA_SETLIST = "setlist_id"
        const val EXTRA_TITLE = "title"
        /** Titre (place dans EXTRA_IDS) où commencer ; les titres d'avant restent accessibles. */
        const val EXTRA_START = "start"
        /** Clé de la position de reprise (par défaut : la liste des titres). */
        const val EXTRA_KEY = "resume_key"
        /** Proposer de reprendre là où la lecture s'était arrêtée. */
        const val EXTRA_ASK_RESUME = "ask_resume"

        /**
         * Zone utile d'une page (fractions gauche, haut, droite, bas), avec une petite marge ;
         * null si rogner ne fait presque rien gagner ou si la page est (presque) vide.
         */
        fun contentBox(bmp: Bitmap): FloatArray? {
            val w = bmp.width; val h = bmp.height
            if (w < 8 || h < 8) return null
            val px = IntArray(w * h)
            bmp.getPixels(px, 0, w, 0, 0, w, h)
            val rows = IntArray(h); val cols = IntArray(w)
            for (y in 0 until h) {
                val o = y * w
                for (x in 0 until w) {
                    val c = px[o + x]
                    val lum = (((c shr 16) and 0xFF) * 3 + ((c shr 8) and 0xFF) * 6 + (c and 0xFF)) / 10
                    if (lum < 200) { rows[y]++; cols[x]++ }
                }
            }
            // Quelques points isolés (poussière d'un scan) ne comptent pas
            val rowMin = maxOf(1, w / 150); val colMin = maxOf(1, h / 150)
            val top = rows.indexOfFirst { it >= rowMin }; val bottom = rows.indexOfLast { it >= rowMin }
            val left = cols.indexOfFirst { it >= colMin }; val right = cols.indexOfLast { it >= colMin }
            if (top < 0 || left < 0) return null
            val mx = 0.02f * w; val my = 0.02f * h
            val l = ((left - mx) / w).coerceAtLeast(0f); val r = ((right + 1 + mx) / w).coerceAtMost(1f)
            val t = ((top - my) / h).coerceAtLeast(0f); val b = ((bottom + 1 + my) / h).coerceAtMost(1f)
            if (r - l < 0.15f || b - t < 0.1f) return null      // presque rien sur la page
            if ((r - l) * (b - t) > 0.9f) return null            // rien à gagner
            return floatArrayOf(l, t, r, b)
        }
        private const val MAX_RESULTS = 20
        private const val REQ_PROJ_IMAGE = 41
        private const val SAME_LIGHT = "__same"
    }
}
