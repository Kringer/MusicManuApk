package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView

/**
 * Pages d'ambiance : des pages sans paroles, faites pour changer l'éclairage quand on y arrive.
 * Ce sont de vrais PDF d'une page dans la bibliothèque ; leur lumière est celle du titre (`dmx_song_<id>`). La clé
 * `dmx_amb_<titre>` donne les pages d'un document qui en sont : « 0 » pour une page seule, « 2,5 » au milieu de paroles.
 */
object AmbiancePages {
    private const val KEY = "dmx_amb_"

    fun parse(s: String?): Set<Int> = s.orEmpty().split(",").mapNotNull { it.trim().toIntOrNull() }.toSet()

    /** Pages d'ambiance de [s] ; une version de setlist jamais modifiée a celles du document d'origine. */
    fun of(s: Song): Set<Int> {
        val p = Store.settings() ?: return emptySet()
        return parse(p.getString(KEY + s.id, null) ?: s.origin?.let { p.getString(KEY + it, null) })
    }

    fun mark(s: Song, pages: Set<Int>) {
        val e = Store.settings()?.edit() ?: return
        // vide mais écrit : une version de setlist ne doit pas reprendre les pages de l'original
        if (pages.isEmpty() && s.origin == null) e.remove(KEY + s.id) else e.putString(KEY + s.id, pages.sorted().joinToString(","))
        e.apply()
    }

    /** Le document entier est une page d'ambiance (et pas des paroles qui en contiennent une). */
    fun isAmbiance(s: Song) = s.isPdf && of(s) == setOf(0) && s.pageCount() <= 1

    fun all(): List<Song> = Store.sortedSongs().filter { isAmbiance(it) }

    // ---------- Couleurs ----------

    /** Couleur qui représente la lumière [id] : la première allumée d'un scénario ou d'un enchaînement. */
    fun colorOf(ctx: Context, id: String?, depth: Int = 0): Int? {
        if (id == null || id == Lights.KEEP || depth > 4) return null
        if (id == Lights.OFF) return Color.BLACK
        if (id == Lights.AUTO_ID) return 0xFF8C00FF.toInt()
        Lights.scene(ctx, id)?.let { s -> return s.pattern.firstOrNull { it and 0xFFFFFF != 0 }?.let { it or 0xFF000000.toInt() } ?: s.color }
        val parts = Lights.sequences(ctx).firstOrNull { it.id == id }?.steps?.map { it.scene }
            ?: Lights.scenarios(ctx).firstOrNull { it.id == id }?.let { t -> t.base?.pattern?.firstOrNull { it and 0xFFFFFF != 0 }?.let { return it or 0xFF000000.toInt() }; t.parts.values }
            ?: return null
        return parts.firstNotNullOfOrNull { p -> colorOf(ctx, p, depth + 1)?.takeIf { it != Color.BLACK } } ?: Color.BLACK
    }

    /** Texte lisible sur [bg]. */
    fun inkOn(bg: Int): Int =
        if (Color.red(bg) * 0.299 + Color.green(bg) * 0.587 + Color.blue(bg) * 0.114 > 140) Color.BLACK else Color.WHITE

    /**
     * La page a son propre papier, de couleur vive ou sombre : le mode sombre du lecteur ne doit pas l'inverser.
     * Il faut un bord uni et une bonne part de la page de cette couleur (un scan à bord noir reste une page blanche).
     */
    fun ownPaper(b: Bitmap): Boolean {
        val w = b.width; val h = b.height
        if (w < 20 || h < 20) return false
        val x0 = w / 60; val y0 = h / 60; val x1 = w - 1 - x0; val y1 = h - 1 - y0
        val paper = b.getPixel(x0, y0)
        fun same(c: Int) = Math.abs(Color.red(c) - Color.red(paper)) < 14 && Math.abs(Color.green(c) - Color.green(paper)) < 14 && Math.abs(Color.blue(c) - Color.blue(paper)) < 14
        val hsv = FloatArray(3); Color.colorToHSV(paper, hsv)
        if (hsv[1] < 0.35f && hsv[2] > 0.4f) return false
        if (listOf(x1 to y0, x0 to y1, x1 to y1, w / 2 to y0, w / 2 to y1, x0 to h / 2, x1 to h / 2).any { (x, y) -> !same(b.getPixel(x, y)) }) return false
        var n = 0
        for (i in 0 until 20) for (j in 0 until 20) if (same(b.getPixel((i * 2 + 1) * w / 40, (j * 2 + 1) * h / 40))) n++
        return n >= 160
    }

    // ---------- Deux pages côte à côte ----------

    /**
     * Pour chaque page, celle de gauche de la double page où elle se trouve. Une page d'ambiance est toujours affichée seule :
     * à droite d'une autre, sa lumière partirait trop tard. [first] : la page commence un titre.
     */
    fun spreadStarts(first: List<Boolean>, alone: List<Boolean>): IntArray {
        val out = IntArray(first.size)
        for (i in first.indices) out[i] = if (i > 0 && out[i - 1] == i - 1 && !first[i] && !alone[i] && !alone[i - 1]) i - 1 else i
        return out
    }

    // ---------- Pages ajoutées, déplacées ou supprimées dans un PDF ----------

    /**
     * Réglages par page après une modification : [order] donne, pour chaque nouvelle page, son ancien rang (null : elle vient d'ailleurs).
     * [carry] : le réglage vaut « à partir de cette page » ; si la page est supprimée, il passe à la suivante, sauf pour [drop].
     */
    fun <V : Any> remap(old: Map<Int, V>, order: List<Int?>, carry: Boolean, drop: Set<Int> = emptySet()): HashMap<Int, V> {
        val from = HashMap(old)
        if (carry) {
            val kept = order.filterNotNull().toSet()
            val last = kept.maxOrNull() ?: -1
            for (p in 0..last) if (p !in kept && p !in drop) from[p]?.let { v -> if (p + 1 !in from) from[p + 1] = v }
        }
        val out = HashMap<Int, V>()
        order.forEachIndexed { i, p -> if (p != null) from[p]?.let { out[i] = it } }
        return out
    }

    /**
     * Les pages de [song] viennent d'être réécrites dans [target] (le même, ou sa copie). [pages] : document et rang d'où vient
     * chaque page (null : hors bibliothèque). Lumières, images, textes et tempo suivent leurs pages ; une page d'ambiance ajoutée apporte sa lumière.
     */
    fun afterEdit(ctx: Context, song: Song, target: Song, pages: List<Pair<Song?, Int>>) {
        val order = pages.map { (s, p) -> p.takeIf { s?.id == song.id } }
        val mine = of(song)
        val added = HashMap<Int, String>()
        val marks = HashSet<Int>()
        pages.forEachIndexed { i, (s, p) ->
            if (s != null && p in of(s)) {
                marks.add(i)
                if (s.id != song.id) added[i] = Lights.sceneIdFor(ctx, Lights.configFor(ctx, s), p)
            }
        }
        fun lights(c: Lights.Config): Lights.Config = Lights.Config(c.song).apply {
            this.pages.putAll(remap(c.pages, order, true, mine)); this.pages.putAll(added)
        }
        // tout lire avant d'écrire : une version de setlist part des réglages de l'original
        val base = Lights.configFor(ctx, song)
        val lib = lights(base)
        val proj = Projection.configFor(ctx, song)
        val tempo = remap(PageTempo.of(song), order, false)
        val sets = if (target.id != song.id) emptyList() else Store.setlists.filter { Lights.hasSetlistConfig(ctx, it.id, song.id) }
            .map { it.id to lights(Lights.configFor(ctx, song, it.id)) }
        if (lib.isEmpty() && !base.isEmpty() && target.origin != null) lib.song = Lights.defaultScene(ctx)
        Lights.save(ctx, target.id, lib)
        for ((sl, c) in sets) Lights.saveFor(ctx, target, sl, c)
        Projection.save(ctx, target.id, Projection.Config(proj.bg).apply {
            pageBg.putAll(remap(proj.pageBg, order, true, mine)); pageText.putAll(remap(proj.pageText, order, false)); pageSecs.putAll(remap(proj.pageSecs, order, false))
        })
        PageTempo.save(target, tempo)
        mark(target, marks)
    }

    // ---------- Choisir une page d'ambiance ----------

    fun newPage(a: Activity, request: Int) =
        a.startActivityForResult(Intent(a, PageDesignerActivity::class.java).putExtra(PageDesignerActivity.EXTRA_LIGHT, true), request)

    /** Liste des pages d'ambiance de la bibliothèque, et « Nouvelle… » ([onNew], aussi s'il n'y en a pas encore). */
    fun choose(a: Activity, onNew: () -> Unit, onPicked: (Song) -> Unit) {
        val songs = all()
        if (songs.isEmpty()) { onNew(); return }
        val list = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8)) }
        val dialog = AlertDialog.Builder(a).setTitle("💡  Page d'ambiance").setView(ScrollView(a).apply { addView(list) })
            .setPositiveButton("＋ Nouvelle…") { _, _ -> onNew() }.setNegativeButton("Annuler", null).create()
        for (s in songs) list.addView(LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8))
            background = a.roundRect(0xFF1E1E1E.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
            val light = Lights.sceneIdFor(a, Lights.configFor(a, s), 0)
            addView(View(a).apply { background = Lights.swatch(a, light) }, LinearLayout.LayoutParams(a.dp(34), a.dp(34)))
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.VERTICAL; setPadding(a.dp(12), 0, 0, 0)
                addView(a.titleText(16f).apply { text = s.title })
                addView(a.subText().apply { text = Lights.sceneLabel(a, light) })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            contentDescription = s.title; isFocusable = true
            setOnClickListener { dialog.dismiss(); onPicked(s) }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = a.dp(6) })
        dialog.show()
    }
}

/** Icône d'un document : sa feuille PDF ou image, ou la couleur de sa lumière pour une page d'ambiance. */
fun Context.docIcon(s: Song): Drawable =
    if (AmbiancePages.isAmbiance(s)) Lights.swatch(this, Lights.sceneIdFor(this, Lights.configFor(this, s), 0), 5) else DocIconDrawable(this, s.kind)

/** « 12 titres » : les pages d'ambiance n'en sont pas. */
fun titlesLabel(ids: List<String>): String = pagesLabel(ids.count { id -> Store.song(id)?.let { !AmbiancePages.isAmbiance(it) } ?: true })
