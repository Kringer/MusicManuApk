package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.Display
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import org.json.JSONObject
import java.io.File

/**
 * Projection sur un second écran (projecteur ou télé, en HDMI ou sans fil : Miracast, Smart View…).
 *
 * Android voit le projecteur comme un deuxième écran : pendant la lecture, l'app y affiche une vue
 * indépendante de la tablette (API Presentation). La tablette garde la partition, le projecteur montre :
 *  - "lyrics" : les paroles en gros (blanc, contour noir) sur une image de fond (réglage par défaut) ;
 *  - "image"  : l'image de fond seule ;
 *  - "page"   : la page du PDF, propre (sans les menus du lecteur) ;
 *  - "mirror" : rien de spécial, Android recopie l'écran de la tablette (comme avant).
 *
 * Réglages d'un titre (rangés dans les préférences "settings", donc inclus dans les sauvegardes) :
 *  - une image de fond pour tout le titre ;
 *  - pour une page : une autre image « à partir de cette page » (elle reste jusqu'à la prochaine page
 *    qui en choisit une autre), et/ou un texte à projeter à la place du texte lu dans le PDF.
 * Les images sont celles des fonds (logos fournis + images importées, dossier files/backgrounds).
 */
object Projection {
    const val MODE_LYRICS = "lyrics"
    const val MODE_IMAGE = "image"
    const val MODE_PAGE = "page"
    const val MODE_MIRROR = "mirror"
    val MODES = listOf(MODE_LYRICS, MODE_IMAGE, MODE_PAGE, MODE_MIRROR)
    val MODE_LABELS = listOf("Paroles + image", "Image seule", "Page du PDF", "Recopie de la tablette")

    /** Image de fond : aucune (fond noir). */
    const val BG_NONE = "none"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun mode(ctx: Context): String = prefs(ctx).getString("proj_mode", MODE_LYRICS).takeIf { it in MODES } ?: MODE_LYRICS
    fun setMode(ctx: Context, m: String) = prefs(ctx).edit().putString("proj_mode", m).apply()

    /** Image par défaut de tous les titres. */
    fun defaultBg(ctx: Context): String = prefs(ctx).getString("proj_bg", BG_NONE) ?: BG_NONE
    fun setDefaultBg(ctx: Context, k: String) = prefs(ctx).edit().putString("proj_bg", k).apply()

    /** Réglages d'un titre. bg = null : image par défaut. */
    class Config(var bg: String? = null) {
        val pageBg = HashMap<Int, String>()      // image à partir de cette page
        val pageText = HashMap<Int, String>()    // texte saisi ("" = aucun texte)
        fun isEmpty() = bg == null && pageBg.isEmpty() && pageText.isEmpty()
    }

    fun config(ctx: Context, songId: String): Config {
        val c = Config()
        val raw = prefs(ctx).getString("proj_song_$songId", null) ?: return c
        try {
            val o = JSONObject(raw)
            c.bg = o.optString("bg", "").takeIf { it.isNotEmpty() }
            o.optJSONObject("pages")?.let { pages ->
                val keys = pages.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val p = pages.getJSONObject(k)
                    val i = k.toIntOrNull() ?: continue
                    if (p.has("bg")) c.pageBg[i] = p.getString("bg")
                    if (p.has("text")) c.pageText[i] = p.getString("text")
                }
            }
        } catch (e: Exception) {}
        return c
    }

    fun save(ctx: Context, songId: String, c: Config) {
        val key = "proj_song_$songId"
        if (c.isEmpty()) { prefs(ctx).edit().remove(key).apply(); return }
        val o = JSONObject()
        c.bg?.let { o.put("bg", it) }
        val pages = JSONObject()
        for (i in (c.pageBg.keys + c.pageText.keys).toSortedSet()) {
            val p = JSONObject()
            c.pageBg[i]?.let { p.put("bg", it) }
            c.pageText[i]?.let { p.put("text", it) }
            pages.put(i.toString(), p)
        }
        if (pages.length() > 0) o.put("pages", pages)
        prefs(ctx).edit().putString(key, o.toString()).apply()
    }

    /** Réglages à utiliser pour [s] : ceux du titre, sinon ceux du document d'origine (version de setlist). */
    fun configFor(ctx: Context, s: Song): Config {
        val own = config(ctx, s.id)
        if (!own.isEmpty() || s.origin == null) return own
        return config(ctx, s.origin!!)
    }

    /** Image de fond de la page [page] : la dernière page ≤ [page] qui en a choisi une, sinon celle du titre. */
    fun bgFor(ctx: Context, c: Config, page: Int): String {
        val from = c.pageBg.keys.filter { it <= page }.maxOrNull()
        return from?.let { c.pageBg[it] } ?: c.bg ?: defaultBg(ctx)
    }

    fun bitmap(ctx: Context, key: String): Bitmap? = if (key == BG_NONE) null else Backgrounds.bitmapFor(ctx, key)

    // ---------- Texte des pages (lu dans le PDF, avec la casse et les retours à la ligne) ----------

    /** Texte brut de chaque page d'un PDF (thread d'arrière-plan). Liste vide si illisible. */
    fun extractPages(ctx: Context, f: File): List<String> = try {
        TextIndex.ensureInit(ctx)
        val doc = PDDocument.load(f)
        try {
            val stripper = PDFTextStripper()
            (1..doc.numberOfPages).map { p ->
                stripper.startPage = p; stripper.endPage = p
                clean(stripper.getText(doc))
            }
        } finally { doc.close() }
    } catch (e: Throwable) { emptyList() }

    fun clean(s: String): String = s.replace("\r", "")
        .lines().joinToString("\n") { it.trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()

    // ---------- Écran du projecteur ----------

    fun presentationDisplay(ctx: Context): Display? {
        val dm = ctx.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
        return dm.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull()
    }

    // ---------- Choix d'une image ----------

    /**
     * Fenêtre de choix d'une image : « Aucune (fond noir) », les logos, les images importées,
     * « ＋ Importer ». [extra] : un premier choix optionnel (ex. « Comme avant ») renvoyé tel quel.
     * L'import passe par [importer] (l'activité lance le sélecteur et rappelle onPicked).
     */
    fun chooseImage(a: Activity, title: String, current: String?, extra: Pair<String, String>?,
                    importer: () -> Unit, onPicked: (String) -> Unit) {
        val row = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; setPadding(a.dp(12), a.dp(12), a.dp(12), a.dp(8)) }
        val scroll = HorizontalScrollView(a).apply { addView(row) }
        val dialog = AlertDialog.Builder(a).setTitle(title).setView(scroll).setNegativeButton("Annuler", null).create()
        fun add(key: String, thumb: Bitmap?, label: String?) {
            val v = FrameLayout(a).apply {
                setPadding(a.dp(4), a.dp(4), a.dp(4), a.dp(4))
                background = if (key == current) a.roundRect(RED_TINT, RED, 10, 2) else a.roundRect(0xFF1E1E1E.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
                if (thumb != null) addView(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageBitmap(thumb) })
                else addView(TextView(a).apply { text = label; gravity = Gravity.CENTER; setTextColor(TEXT_COLOR); textSize = 13f })
                setOnClickListener {
                    dialog.dismiss()
                    if (key == "+") importer() else onPicked(key)
                }
            }
            row.addView(v, LinearLayout.LayoutParams(a.dp(96), a.dp(72)).apply { rightMargin = a.dp(8) })
        }
        extra?.let { add(it.first, null, it.second) }
        add(BG_NONE, null, "Aucune\n(fond noir)")
        for (b in Backgrounds.builtins) add("res:" + b.key, Backgrounds.bitmapFor(a, "res:" + b.key), null)
        for (f in Backgrounds.customFiles(a)) add("file:" + f.name, Backgrounds.bitmapFor(a, "file:" + f.name), null)
        add("+", null, "＋ Importer\nune image")
        dialog.show()
    }

    fun pickIntent(): Intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").showAllStorage()

    /** Copie l'image choisie dans les fonds ; renvoie sa clé ("file:…") ou null si illisible. */
    fun importImage(a: Activity, uri: android.net.Uri): String? = try {
        val dest = File(Backgrounds.dir(a), "bg_${System.currentTimeMillis()}.img")
        a.contentResolver.openInputStream(uri)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
        if (!Docs.isValidImage(dest)) { dest.delete(); null } else "file:" + dest.name
    } catch (e: Exception) { null }

    fun openEditor(a: Activity, s: Song) {
        a.startActivity(Intent(a, ProjectionEditorActivity::class.java).putExtra(ProjectionEditorActivity.EXTRA_ID, s.id))
    }
}

/**
 * Ce que montre le projecteur : image de fond (recadrée pour remplir l'écran), légèrement assombrie
 * quand il y a du texte, et le texte centré, aussi gros que possible, blanc avec un contour noir.
 * En mode « page », la page du PDF centrée sur fond noir.
 */
class ProjectionView(ctx: Context) : View(ctx) {
    private var bg: Bitmap? = null
    private var page: Bitmap? = null
    private var text: String = ""
    private var pageFilter: android.graphics.ColorFilter? = null
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val dim = Paint().apply { color = 0x59000000 }
    private val fill = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; typeface = android.graphics.Typeface.DEFAULT_BOLD }
    private val stroke = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.BLACK; style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND
        typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private var layoutCache: Triple<String, Int, Int>? = null
    private var fillLayout: StaticLayout? = null
    private var strokeLayout: StaticLayout? = null

    init { setBackgroundColor(Color.BLACK) }

    fun setContent(bg: Bitmap?, text: String, page: Bitmap? = null, pageFilter: android.graphics.ColorFilter? = null) {
        this.bg = bg; this.page = page; this.text = text.trim(); this.pageFilter = pageFilter
        layoutCache = null
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) { layoutCache = null }

    @Suppress("DEPRECATION")
    private fun makeLayout(t: String, p: TextPaint, w: Int) =
        StaticLayout(t, p, w, Layout.Alignment.ALIGN_CENTER, 1.08f, 0f, false)

    /** Cherche la plus grande taille de texte qui tient dans l'écran. */
    private fun fit(w: Int, h: Int) {
        val key = Triple(text, w, h)
        if (layoutCache == key) return
        layoutCache = key
        fillLayout = null; strokeLayout = null
        if (text.isEmpty() || w <= 0 || h <= 0) return
        val maxW = (w * 0.92f).toInt(); val maxH = h * 0.9f
        var lo = 8f; var hi = h / 7f
        val longestWord = text.split(Regex("\\s+")).maxByOrNull { it.length } ?: ""
        repeat(14) {
            val mid = (lo + hi) / 2
            fill.textSize = mid
            val l = makeLayout(text, fill, maxW)
            if (l.height <= maxH && fill.measureText(longestWord) <= maxW) lo = mid else hi = mid
        }
        fill.textSize = lo
        stroke.textSize = lo
        stroke.strokeWidth = maxOf(2f, lo / 7f)
        fillLayout = makeLayout(text, fill, maxW)
        strokeLayout = makeLayout(text, stroke, maxW)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width; val h = height
        page?.let { p ->
            val s = minOf(w.toFloat() / p.width, h.toFloat() / p.height)
            val dw = p.width * s; val dh = p.height * s
            bmpPaint.colorFilter = pageFilter
            c.drawBitmap(p, null, RectF((w - dw) / 2, (h - dh) / 2, (w + dw) / 2, (h + dh) / 2), bmpPaint)
            bmpPaint.colorFilter = null
            return
        }
        bg?.let { b ->
            // recadrage pour remplir tout l'écran
            val s = maxOf(w.toFloat() / b.width, h.toFloat() / b.height)
            val sw = (w / s).toInt(); val sh = (h / s).toInt()
            val sx = (b.width - sw) / 2; val sy = (b.height - sh) / 2
            c.drawBitmap(b, Rect(sx, sy, sx + sw, sy + sh), Rect(0, 0, w, h), bmpPaint)
            if (text.isNotEmpty()) c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), dim)
        }
        fit(w, h)
        val fl = fillLayout ?: return
        val sl = strokeLayout ?: return
        c.save()
        c.translate((w - fl.width) / 2f, (h - fl.height) / 2f)
        sl.draw(c)
        fl.draw(c)
        c.restore()
    }
}

/** La fenêtre affichée sur l'écran du projecteur. */
class ProjectorPresentation(ctx: Context, display: Display) : Presentation(ctx, display) {
    lateinit var view: ProjectionView
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Ne prend jamais le focus : la pédale Bluetooth et les appuis restent pour la tablette
        window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            android.view.WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        view = ProjectionView(context)
        setContentView(view)
    }
}

/**
 * Gère l'écran du projecteur pour le lecteur : le détecte quand on le branche ou le débranche,
 * et l'affiche tant que le lecteur est au premier plan. N'a aucun effet sans second écran.
 */
class Projector(private val a: Activity, private val onChange: () -> Unit) {
    private val dm = a.getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    private val main = Handler(Looper.getMainLooper())
    private var presentation: ProjectorPresentation? = null
    private var started = false

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) { update() }
        override fun onDisplayRemoved(displayId: Int) { update() }
        override fun onDisplayChanged(displayId: Int) { update() }
    }

    val view: ProjectionView? get() = presentation?.takeIf { it.isShowing }?.view
    val displayName: String? get() = presentation?.display?.name ?: Projection.presentationDisplay(a)?.name
    val size: android.graphics.Point? get() = presentation?.display?.let { d -> android.graphics.Point().also { d.getRealSize(it) } }

    fun start() {
        if (started) return
        started = true
        dm.registerDisplayListener(listener, main)
        update()
    }

    fun stop() {
        if (!started) return
        started = false
        try { dm.unregisterDisplayListener(listener) } catch (e: Exception) {}
        dismiss()
    }

    private fun dismiss() {
        try { presentation?.dismiss() } catch (e: Exception) {}
        presentation = null
    }

    /** (Ré)affiche ou retire la vue du projecteur selon l'écran branché et le mode choisi. */
    fun update() {
        val display = if (started && Projection.mode(a) != Projection.MODE_MIRROR) Projection.presentationDisplay(a) else null
        val p = presentation
        if (p != null && (display == null || p.display.displayId != display.displayId)) dismiss()
        if (display != null && presentation == null) {
            val np = ProjectorPresentation(a, display)
            np.setOnDismissListener { if (presentation === np) presentation = null }
            try { np.show(); presentation = np } catch (e: Exception) {
                // écran retiré entre-temps ou refusé par le système
                presentation = null
            }
        }
        onChange()
    }
}
