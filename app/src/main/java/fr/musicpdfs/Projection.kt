package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.Presentation
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.tom_roush.pdfbox.pdmodel.PDDocument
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
 *    qui en choisit une autre), et/ou un texte à projeter à la place du texte lu dans le PDF ("" = rien),
 *    et/ou une durée : le texte défile alors doucement de bas en haut, puis s'arrête sur les dernières lignes.
 * Les images sont celles des fonds (logos fournis + images importées, dossier files/backgrounds).
 */
object Projection {
    const val MODE_LYRICS = "lyrics"
    const val MODE_IMAGE = "image"
    const val MODE_PAGE = "page"
    const val MODE_MIRROR = "mirror"
    val MODES = listOf(MODE_LYRICS, MODE_IMAGE, MODE_PAGE, MODE_MIRROR)
    val MODE_LABELS = listOf("Paroles + image", "Image seule", "Page du PDF (sur l'image de fond)", "Recopie de la tablette")

    /** Part de l'image de fond qui se voit à travers le papier, en mode « Page du PDF ». */
    const val PAGE_BG_VISIBLE = 0.4f

    /** Image de fond : aucune (fond noir). */
    const val BG_NONE = "none"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun mode(ctx: Context): String = prefs(ctx).getString("proj_mode", MODE_LYRICS).takeIf { it in MODES } ?: MODE_LYRICS
    fun setMode(ctx: Context, m: String) = prefs(ctx).edit().putString("proj_mode", m).apply()

    /** Page du PDF pour le public : comme la tablette, toujours claire ou toujours sombre. */
    val THEMES = listOf("tablet", "light", "dark")
    val THEME_LABELS = listOf("Comme la tablette", "Clair", "Sombre")
    fun theme(ctx: Context): String = prefs(ctx).getString("proj_theme", THEMES[0]).takeIf { it in THEMES } ?: THEMES[0]
    fun setTheme(ctx: Context, t: String) = prefs(ctx).edit().putString("proj_theme", t).apply()
    fun pageDark(ctx: Context, tablet: Boolean) = when (theme(ctx)) { "light" -> false; "dark" -> true; else -> tablet }

    /** Image par défaut de tous les titres. */
    fun defaultBg(ctx: Context): String = prefs(ctx).getString("proj_bg", BG_NONE) ?: BG_NONE
    fun setDefaultBg(ctx: Context, k: String) = prefs(ctx).edit().putString("proj_bg", k).apply()

    /** Réglages d'un titre. bg = null : image par défaut. */
    class Config(var bg: String? = null) {
        val pageBg = HashMap<Int, String>()      // image à partir de cette page
        val pageText = HashMap<Int, String>()    // texte saisi ("" = aucun texte)
        val pageSecs = HashMap<Int, Int>()       // durée du défilement en secondes (absent = texte fixe)
        fun isEmpty() = bg == null && pageBg.isEmpty() && pageText.isEmpty() && pageSecs.isEmpty()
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
                    p.optInt("secs").let { if (it > 0) c.pageSecs[i] = it }
                }
            }
        } catch (e: Exception) {}
        return c
    }

    fun save(ctx: Context, songId: String, c: Config) {
        val key = "proj_song_$songId"
        // vide mais écrit : une version de setlist ne doit pas reprendre les réglages de l'original
        if (c.isEmpty() && Store.song(songId)?.origin == null) { prefs(ctx).edit().remove(key).apply(); return }
        val o = JSONObject()
        c.bg?.let { o.put("bg", it) }
        val pages = JSONObject()
        for (i in (c.pageBg.keys + c.pageText.keys + c.pageSecs.keys).toSortedSet()) {
            val p = JSONObject()
            c.pageBg[i]?.let { p.put("bg", it) }
            c.pageText[i]?.let { p.put("text", it) }
            c.pageSecs[i]?.let { p.put("secs", it) }
            pages.put(i.toString(), p)
        }
        if (pages.length() > 0) o.put("pages", pages)
        prefs(ctx).edit().putString(key, o.toString()).apply()
    }

    /** Réglages à utiliser pour [s] : ceux du titre, sinon ceux du document d'origine (version de setlist). */
    fun configFor(ctx: Context, s: Song): Config =
        config(ctx, s.origin?.takeIf { !prefs(ctx).contains("proj_song_${s.id}") } ?: s.id)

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
            val stripper = PageCut.Stripper() // page coupée en deux : seulement ce qui en est montré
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

    // ---------- Paroles de tout le titre, page par page ----------

    private val PAGE_MARK = Regex("(?i)^\\s*-{2,}\\s*page\\s+(\\d+)\\s*-{2,}\\s*$")
    private val CUT = Regex("^\\s*-{3,}\\s*$")

    /** Toutes les pages dans un seul texte, chacune annoncée par « --- page 2 --- ». */
    fun joinPages(texts: List<String>): String =
        texts.mapIndexed { i, t -> "--- page ${i + 1} ---\n" + t.trim() }.joinToString("\n\n") + "\n"

    /** L'inverse : le texte de chacune des [count] pages. Ce qui dépasse va sur la dernière. */
    fun splitPages(all: String, count: Int): List<String> {
        val out = List(count) { StringBuilder() }
        var p = 0
        for (line in all.replace("\r", "").lines()) {
            val m = PAGE_MARK.find(line)
            if (m != null) {
                p = ((m.groupValues[1].toIntOrNull() ?: 1) - 1).coerceIn(0, count - 1)
                if (out[p].isNotBlank()) out[p].append('\n')
            } else out[p].append(line).append('\n')
        }
        return out.map { clean(it.toString()) }
    }

    /** Fichier de paroles choisi (PDF ou texte) : une partie par page. Thread d'arrière-plan ; vide si illisible. */
    fun readLyrics(ctx: Context, uri: android.net.Uri): List<String> {
        val tmp = File(ctx.cacheDir, "lyrics.tmp")
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
            if (tmp.length() > 30_000_000) return emptyList()
            val head = tmp.inputStream().use { i -> ByteArray(5).also { i.read(it) } }
            if (String(head, Charsets.ISO_8859_1) == "%PDF-") return extractPages(ctx, tmp).takeIf { l -> l.any { it.isNotBlank() } } ?: emptyList()
            if (tmp.length() > 1_000_000) return emptyList()
            return textParts(decodeText(tmp.readBytes()) ?: return emptyList())
        } catch (e: Exception) { return emptyList() } finally { tmp.delete() }
    }

    /** Texte en UTF-8, UTF-16 ou, à défaut, dans l'encodage de Windows ; null si ce n'est pas du texte. */
    fun decodeText(b: ByteArray): String? {
        val utf16 = b.size >= 2 && ((b[0] == 0xFF.toByte() && b[1] == 0xFE.toByte()) || (b[0] == 0xFE.toByte() && b[1] == 0xFF.toByte()))
        if (!utf16 && b.any { it == 0.toByte() }) return null
        val t = if (utf16) String(b, Charsets.UTF_16) else try {
            Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(b)).toString()
        } catch (e: java.nio.charset.CharacterCodingException) { String(b, charset("windows-1252")) }
        return t.removePrefix("\uFEFF")
    }

    /** Coupe un texte aux sauts de page, ou aux lignes « --- ». */
    fun textParts(t: String): List<String> {
        val s = t.replace("\r\n", "\n").replace('\r', '\n')
        val marks = s.lines().mapNotNull { PAGE_MARK.find(it)?.groupValues?.get(1)?.toIntOrNull() }
        if (marks.isNotEmpty()) return splitPages(s, (marks.maxOrNull() ?: 1).coerceIn(1, 500))
        val out = arrayListOf(StringBuilder())
        for (line in s.replace("\u000C", "\n---\n").lines()) if (CUT.matches(line)) out.add(StringBuilder()) else out.last().append(line).append('\n')
        return out.map { clean(it.toString()) }.let { l -> if (l.size > 1 && l.last().isEmpty()) l.dropLast(1) else l }.takeIf { l -> l.any { it.isNotBlank() } } ?: emptyList()
    }

    /** Range [parts] sur [count] pages : une chacune ; le surplus va sur la dernière, le manque reste vide. */
    fun spreadParts(parts: List<String>, count: Int): List<String> = List(count) { i ->
        if (i < count - 1) parts.getOrElse(i) { "" } else parts.drop(i).filter { it.isNotBlank() }.joinToString("\n\n")
    }

    fun secsLabel(s: Int) = if (s < 60) "$s s" else "${s / 60} min" + (if (s % 60 > 0) " %02d".format(s % 60) else "")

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
