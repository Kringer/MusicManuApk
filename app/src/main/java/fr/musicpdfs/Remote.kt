package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.GridView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * 🎛 Télécommande des lumières : des boutons que l'on compose (une ambiance, un scénario ou un enchaînement, un nom, et un texte
 * qui dit ce que ça fait). Réglage `dmx_remote`, absent tant que la télécommande n'a pas été ouverte ; elle part alors de [proposed].
 */
object Remote {
    const val KEY = "dmx_remote"
    private const val ZONES_DONE = "dmx_remote_zones"
    private const val FX_DONE = "dmx_remote_effects"

    /**
     * Un bouton. [hold] : joue seulement tant que le doigt reste posé. [burst] : un gros éclat qui s'en va tout seul.
     * Sinon un appui allume, un autre revient à ce qui jouait avant. [zone] : sur quels projecteurs ([LightsZone]) ; les autres ne changent pas. [ms] : durée d'un éclat.
     * Si [look] est un effet ([LightsFx]), c'est lui qui dit tout ça, sauf l'endroit s'il joue sur toute la scène.
     */
    data class Key(val look: String, val label: String, val note: String = "", val hold: Boolean = false, val burst: Boolean = false, val zone: String = LightsZone.ALL, val ms: Int = LightsZone.BURST_MS) {
        fun toJson(): JSONObject = JSONObject().put("look", look).put("label", label).put("note", note).put("hold", hold)
            .apply { if (burst) put("burst", true).put("ms", ms); if (zone.isNotEmpty()) put("zone", zone) }
        /** Ce que fait le bouton, sans son nom. */
        internal val does get() = LightsFx.layerKey(look, zone) + if (LightsFx.isFx(look)) "" else if (hold) "!" else if (burst) "*" else ""
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    internal fun key(o: JSONObject) = Key(o.optString("look"), o.optString("label"), o.optString("note"), o.optBoolean("hold"), o.optBoolean("burst"), o.optString("zone"), o.optInt("ms", LightsZone.BURST_MS))

    fun keys(ctx: Context): List<Key> {
        val raw = prefs(ctx).getString(KEY, null) ?: return proposed(ctx).also { save(ctx, it); prefs(ctx).edit().putBoolean(ZONES_DONE, true).putBoolean(FX_DONE, true).apply() }
        val mine = try {
            val a = JSONArray(raw)
            (0 until a.length()).map { key(a.getJSONObject(it)) }
        } catch (e: org.json.JSONException) { emptyList() }
        if (prefs(ctx).getBoolean(FX_DONE, false)) return mine
        // avant la v12.2, chaque bouton avait ses réglages à lui : ceux du modèle deviennent les effets qu'on retrouve partout
        val list = mine.map { k -> effectOf(ctx, k)?.let { k.copy(look = it, hold = false, burst = false, zone = LightsZone.ALL, ms = LightsZone.BURST_MS) } ?: k }
        // télécommande de la v12.0 : les boutons de la v12.1 s'ajoutent à la fin, une seule fois
        val add = if (prefs(ctx).getBoolean(ZONES_DONE, false)) emptyList() else proposed(ctx).filter { p -> LightsFx.isFx(p.look) && p.look != "fx_flash" && list.none { it.does == p.does } }
        prefs(ctx).edit().putBoolean(ZONES_DONE, true).putBoolean(FX_DONE, true).apply()
        return (list + add).also { save(ctx, it) }
    }
    /** L'effet tout prêt qui fait la même chose que l'ancien bouton [k]. */
    private fun effectOf(ctx: Context, k: Key): String? {
        val mode = if (k.burst) LightsFx.BURST else if (k.hold) LightsFx.HOLD else if (k.zone.isNotEmpty()) LightsFx.STAY else return null
        return LightsFx.list(ctx).firstOrNull { e -> e.mode == mode && e.zone == k.zone && (e.look == k.look || e.look == LightsPack.original(ctx, k.look)) }?.id
    }
    fun save(ctx: Context, keys: List<Key>) = prefs(ctx).edit().putString(KEY, JSONArray().apply { keys.forEach { put(it.toJson()) } }.toString()).apply()

    // ---------- ordre des boutons ----------

    const val BY_COLOR = "color"; const val BY_NAME = "name"; const val BY_HAND = "hand"
    val ORDERS = listOf(BY_COLOR, BY_NAME, BY_HAND)
    fun order(ctx: Context): String = prefs(ctx).getString("dmx_remote_order", null)?.takeIf { it in ORDERS } ?: BY_COLOR
    fun setOrder(ctx: Context, o: String) = prefs(ctx).edit().putString("dmx_remote_order", o).apply()

    /** Range [keys] selon le réglage ; les nouveaux boutons prennent donc leur place tout seuls. */
    fun sorted(ctx: Context, keys: List<Key>): List<Key> = when (order(ctx)) {
        BY_COLOR -> keys.sortedBy { rank(Lights.swatchColors(ctx, it.look)) }
        BY_NAME -> java.text.Collator.getInstance(java.util.Locale.FRANCE).let { c -> keys.sortedWith { x, y -> c.compare(x.label, y.label) } }
        else -> keys
    }

    /** Place d'une lumière : les blancs, puis l'arc-en-ciel du rouge au rose, les multicolores, et le noir à la fin. Plusieurs teintes voisines comptent pour leur moyenne. */
    internal fun rank(colors: IntArray?): Double {
        val lit = colors.orEmpty().filter { it and 0xFFFFFF != 0 }
        if (lit.isEmpty()) return 2000.0
        val hues = lit.map { c -> FloatArray(3).also { Color.colorToHSV(c, it) } }.filter { it[1] >= 0.4f }.map { Math.toRadians(it[0].toDouble()) }
        if (hues.isEmpty()) return 0.0
        val x = hues.sumOf { Math.cos(it) } / hues.size; val y = hues.sumOf { Math.sin(it) } / hues.size
        if (Math.hypot(x, y) < 0.5) return 1000.0
        return 1 + (Math.toDegrees(Math.atan2(y, x)) + 360 + 15) % 360
    }
    private fun IntArray?.orEmpty() = this ?: IntArray(0)

    /** La télécommande toute prête (lumières de [LightsPack]), du plus calme au plus fort. Ce qui a été supprimé, ou ne va pas avec les appareils, n'y est pas. */
    fun proposed(ctx: Context): List<Key> {
        val all = listOf(
            Key("s:blue", "Bleu", "Calme : intro, couplet"),
            Key("s:amber", "Ambre", "Chaleureux : ballade"),
            Key("s:purple", "Violet", "Mystérieux"),
            Key("s:red", "Rouge", "Énergie : refrain"),
            Key("s:warm", "Blanc chaud", "Parler au public"),
            Key("t:solo", "Solo", "Centre en blanc, côtés en bleu doux"),
            Key("t:rock", "Rock", "Rouge, centre en blanc"),
            Key("q:ballad", "Ballade", "Bleu, violet, turquoise, tout en douceur"),
            Key("q:fire", "Feu", "Flammes qui dansent"),
            Key("q:disco", "Disco", "Couleurs rapides, pour danser"),
            Key("s:vu", "VU-mètre", "Suit le son : monte avec le volume"),
            Key("q:snd_colors", "Couleurs au son", "Suit le son, change de couleur toutes les 8 s"),
            Key("t:snd_drums", "Batterie", "Suit le son : éclat blanc à chaque gros coup"),
            Key("q:snd_calm", "Vagues au son", "Suit le son en douceur, pour les ballades"),
            Key("fx_flash", "Flash", "Gardez le doigt appuyé"),
            Key("fx_pow", "Pow !", "Gros éclat blanc qui se diffuse et retombe"),
            Key("fx_flash_l", "Flash gauche", "Gardez le doigt appuyé"),
            Key("fx_flash_r", "Flash droite", "Gardez le doigt appuyé"),
            Key("fx_cut_l", "Couper la gauche", "Il ne reste que la droite"),
            Key("fx_cut_r", "Couper la droite", "Il ne reste que la gauche"),
            Key("fx_swap", "Ping-pong", "Rouge à gauche, puis à droite, tout seul"),
            Key("q:finale", "Grand final", "Fin du concert, puis salut en blanc chaud"))
        val split = LightsZone.canSplit(Lights.rig(ctx))
        val ids = all.map { it.look }.filter { !LightsFx.isFx(it) }.let { refs -> refs.zip(LightsPack.ids(ctx, refs)).toMap() }
        val fx = LightsFx.list(ctx).associateBy { it.id }
        return all.mapNotNull { k -> if (LightsFx.isFx(k.look)) k.takeIf { fx[k.look]?.let { split || it.zone.isEmpty() } == true } else ids[k.look]?.let { k.copy(look = it) } }
    }

    // ---------- Jouer ----------
    // Un bouton est allumé quand sa lumière est celle qui joue, d'où qu'elle vienne : rien à tenir à jour si elle change ailleurs.

    private var last: String? = null
    /** Ce qui jouait (et depuis quand) avant les boutons, avant le noir. */
    private var before: Was? = null
    private var black: Was? = null
    private class Was(val look: Lights.Look, val since: Long) { val id get() = look.id }

    private fun now() = Lights.Output.current?.let { Was(it, Lights.Output.startedAt) }
    /** Sur une partie des projecteurs, tenu ou en éclat : posé par-dessus ce qui joue, qui continue dessous. */
    private fun layered(k: Key) = LightsFx.isFx(k.look) || k.hold || k.burst || k.zone != LightsZone.ALL
    fun isLit(k: Key) = if (layered(k)) Lights.Output.layers.any { it.key == k.does } && Lights.Output.layersShown else Lights.Output.currentId == k.look
    private fun put(ctx: Context, k: Key, keep: (LightsZone.Layer) -> Boolean) {
        val l = Lights.look(ctx, k.look) ?: return
        Lights.Output.setLayers(ctx, Lights.Output.layers.filter(keep) + LightsZone.Layer(k.does, l, k.zone, android.os.SystemClock.elapsedRealtime(), k.burst, if (k.burst) k.ms else 0, k.hold))
    }
    private fun take(ctx: Context, keep: (LightsZone.Layer) -> Boolean) = Lights.Output.setLayers(ctx, Lights.Output.layers.filter(keep))
    val isDark get() = Lights.isDark(Lights.Output.currentId)

    private fun back(ctx: Context, to: Was?, instant: Boolean) {
        // rien à reprendre, ou une lumière supprimée entre-temps : éteint
        if (to == null || Lights.look(ctx, to.id) == null) Lights.play(ctx, Lights.OFF, instant)
        // un effet de page : avec la lumière qu'il avait dessous
        else if (to.look is LightsFx.FxLook) { if (Lights.active(ctx)) Lights.Output.play(ctx, to.look, instant, to.since) }
        else Lights.play(ctx, to.id, instant, to.since)
        last = null
    }

    fun press(ctx: Context, k: Key) {
        if (!Lights.active(ctx) || Lights.look(ctx, k.look) == null) return
        if (LightsFx.isFx(k.look)) { fire(ctx, k, false); return }
        if (k.burst) { put(ctx, k) { it.key != k.does }; return }
        if (k.zone != LightsZone.ALL) {
            // une seule lumière par endroit ; « gauche puis droite » prend toute la scène
            if (isLit(k)) take(ctx) { it.key != k.does }
            else put(ctx, k) { it.passing || (k.zone != LightsZone.SWAP && it.zone != k.zone && it.zone != LightsZone.SWAP) }
            return
        }
        // toute la scène : les lumières posées sur une partie s'en vont, mais ce qui est coupé le reste
        val n = Lights.Output.layers.size
        take(ctx) { it.passing || (it.look.id == Lights.OFF && it.zone != LightsZone.SWAP) }
        if (isLit(k) && Lights.Output.layers.size < n) return // elle jouait encore à côté : elle reprend toute la place
        if (isLit(k)) { back(ctx, before, false); before = null; return }
        // d'un bouton à l'autre, on rendra toujours ce qui jouait avant le premier
        val cur = if (isDark && !Lights.isDark(k.look)) black else now()
        if (cur?.id != last || last == null) before = cur
        if (!Lights.isDark(k.look)) black = null
        last = k.look
        Lights.play(ctx, k.look)
    }

    private fun fire(ctx: Context, k: Key, held: Boolean) {
        val e = LightsFx.get(ctx, k.look) ?: return
        LightsFx.fire(ctx, e, k.zone, held)?.let { black = null; last = null; Lights.play(ctx, it) }
    }

    fun hold(ctx: Context, k: Key) {
        if (!Lights.active(ctx) || Lights.look(ctx, k.look) == null) return
        if (LightsFx.isFx(k.look)) { fire(ctx, k, true); return }
        put(ctx, k) { it.key != k.does }
    }

    fun release(ctx: Context, k: Key) = take(ctx) { it.key != k.does }

    fun releaseAll(ctx: Context) = take(ctx) { !it.held }

    /** « Noir » ([id] = OFF) ou « Fondu » ; réappui : tout revient comme avant. */
    fun dark(ctx: Context, id: String) {
        if (!Lights.active(ctx)) return
        // du noir, mais une moitié rallumée par-dessus : tout éteindre pour de bon
        if (isDark && Lights.Output.layersShown) { Lights.Output.setLayers(ctx, emptyList()); return }
        if (isDark) { val b = black ?: return; black = null; val l = last; back(ctx, b, true); last = l; return }
        black = now() ?: return Lights.play(ctx, id, instant = true)
        Lights.play(ctx, id, instant = true)
    }
    val canRelight get() = isDark && black != null && !Lights.Output.layersShown
    /** Éteint par « Noir » ou « Fondu », mais c'est lui que « Rallumer » rendra. */
    fun isWaiting(k: Key) = canRelight && if (layered(k)) Lights.Output.layers.any { it.key == k.does && !it.passing } else black?.id == k.look
    /** Le nom de la lumière que « Rallumer » rendra. */
    fun waitingName(ctx: Context): String? = if (canRelight) black?.id?.let { Lights.look(ctx, it)?.name } else null

    /** Pour les tests : comme au démarrage de l'app. */
    internal fun reset() { last = null; before = null; black = null; }
}

/** La grille de boutons et la barre du bas (noir, fondu, intensité) : onglet « Télécommande » et plein écran [RemoteActivity]. */
class RemoteView(private val a: Activity) : LinearLayout(a) {
    private val grid = DragGridView(a)
    private var keys = Remote.sorted(a, Remote.keys(a)).toMutableList()
    private val info = a.subText().apply { textSize = 13f; gravity = Gravity.CENTER; setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4)) }
    private val blackBtn = a.iconButton("Noir", R.drawable.ic_moon) { act { Remote.dark(a, Lights.OFF) } }
    private val fadeBtn = a.iconButton("Fondu", R.drawable.ic_fade, 0xFFC4A7FF.toInt()) { act { Remote.dark(a, Lights.fadeOut(a)) } }
    private val master = SeekBar(a)
    /** Où joue le prochain bouton touché : toute la scène, ou une moitié (pour les boutons qui n'ont pas leur propre endroit). */
    private var side = LightsZone.ALL
    private val sides = listOf(Triple(LightsZone.ALL, "Tout", R.drawable.ic_sun), Triple(LightsZone.LEFT, "Gauche", R.drawable.ic_previous), Triple(LightsZone.RIGHT, "Droite", R.drawable.ic_next))
        .map { (z, name, res) -> z to a.iconButton(name, res) { side = z; paint() } }
    private val sideRow = a.evenRow(sides.map { it.second }, 42, 6)
    /** Le bouton tel qu'il joue avec la moitié choisie. */
    private fun sided(k: Remote.Key, fx: LightsFx.Effect?) = if (k.zone == LightsZone.ALL && fx?.zone.isNullOrEmpty()) k.copy(zone = side) else k
    private val bar: LinearLayout
    private val tools: LinearLayout
    private val main = Handler(Looper.getMainLooper())
    private var rowHeight = 0

    private val tiles: BaseAdapter = object : BaseAdapter() {
        override fun getCount() = keys.size + if (editing) 1 else 0
        override fun getItem(i: Int): Any? = keys.getOrNull(i)
        override fun getItemId(i: Int) = i.toLong()
        override fun getView(i: Int, old: View?, parent: ViewGroup): View = keys.getOrNull(i).let { k ->
            (if (k == null) plus() else Tile(k).apply { if (i == grid.dragPosition) alpha = 0.5f }).apply {
                layoutParams = android.widget.AbsListView.LayoutParams(-1, maxOf(rowHeight, a.dp(48)))
            }
        }
    }

    /** Mode « Modifier » : toucher un bouton l'ouvre, un appui long le déplace. */
    var editing = false
        private set

    init {
        orientation = VERTICAL
        grid.apply {
            stretchMode = GridView.STRETCH_COLUMN_WIDTH
            horizontalSpacing = a.dp(8); verticalSpacing = a.dp(8)
            setSelector(android.R.color.transparent)
            isVerticalScrollBarEnabled = false; clipToPadding = false
            setPadding(0, a.dp(4), 0, a.dp(4))
            adapter = tiles
            setOnItemClickListener { _, _, i, _ -> if (editing) if (i < keys.size) edit(i) else edit(-1) }
            setOnItemLongClickListener { _, _, i, _ -> if (editing && i < keys.size) startDrag(i); true }
            onMove = { from, to -> if (to < keys.size) { keys.add(to, keys.removeAt(from)); tiles.notifyDataSetChanged() } }
            // déplacer un bouton, c'est choisir son ordre à soi : celui qu'on voit en devient le départ
            onDrop = { if (Remote.order(a) != Remote.BY_HAND) { Remote.setOrder(a, Remote.BY_HAND); a.toast("Vos boutons gardent maintenant l'ordre que vous leur donnez.") }; Remote.save(a, keys) }
        }
        addView(info, LayoutParams(-1, -2))
        addView(sideRow, LayoutParams(-1, -2))
        addView(grid, LayoutParams(-1, 0, 1f))
        bar = LinearLayout(a).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = a.panel(14); setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8))
            addView(blackBtn, LayoutParams(0, a.dp(50), 1f))
            addView(fadeBtn, LayoutParams(0, a.dp(50), 1f).apply { leftMargin = a.dp(8) })
            addView(ImageView(a).apply { setImageDrawable(a.icon(R.drawable.ic_sun)); contentDescription = null }, LayoutParams(a.dp(22), a.dp(22)).apply { leftMargin = a.dp(10) })
            addView(master.apply {
                max = 100; contentDescription = "Intensité générale"
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) Lights.setMaster(a, p) }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            }, LayoutParams(0, a.dp(44), 1.3f))
        }
        addView(bar, LayoutParams(-1, -2).apply { topMargin = a.dp(6) })
        tools = LinearLayout(a).apply {
            visibility = View.GONE
            addView(a.evenRow(listOf(a.iconButton("Ajouter", R.drawable.ic_plus, primary = true) { edit(-1) },
                a.iconButton("Ranger", R.drawable.ic_swap) { chooseOrder() },
                a.iconButton("Modèle", R.drawable.ic_sparkle) { restore() }), 50), LayoutParams(-1, -2))
        }
        addView(tools, LayoutParams(-1, -2).apply { topMargin = a.dp(6) })
        // les rangées remplissent la hauteur ; s'il y a trop de boutons, la grille défile
        grid.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) grid.post { arrange() } }
    }

    private fun arrange() {
        if (grid.width <= 0 || grid.height <= 0) return
        // plus il y a de boutons, plus ils rétrécissent pour tous tenir à l'écran ; en dessous de la taille d'un doigt, la grille défile
        val n = maxOf(1, tiles.count); val gap = a.dp(8)
        fun rows(c: Int) = (n + c - 1) / c
        fun w(c: Int) = (grid.width - gap * (c - 1)) / c
        fun high(c: Int) = (grid.height - gap * (rows(c) + 1)) / rows(c)
        val most = maxOf(2, (grid.width + gap) / (a.dp(76) + gap))
        val cols = (2..most).maxByOrNull { minOf(w(it) / 1.5, high(it).toDouble()) }!!
        val least = a.dp(48)
        // elle défile : la dernière rangée visible est coupée à moitié, on voit qu'il y a une suite
        val h = if (high(cols) >= least) minOf(high(cols), a.dp(230))
            else maxOf(least, (grid.height / (maxOf(1, (grid.height.toFloat() / (least + gap) - 0.5f).toInt()) + 0.5f)).toInt() - gap)
        if (cols != grid.numColumns || h != rowHeight) { rowHeight = h; grid.numColumns = cols; tiles.notifyDataSetChanged() }
    }

    fun setEditing(on: Boolean) {
        editing = on
        bar.visibility = if (on) View.GONE else View.VISIBLE
        tools.visibility = if (on) View.VISIBLE else View.GONE
        tiles.notifyDataSetChanged(); arrange(); paint()
    }

    /** Lumières ou boutons modifiés ailleurs. */
    fun reload() { keys = Remote.sorted(a, Remote.keys(a)).toMutableList(); tiles.notifyDataSetChanged(); grid.post { arrange() }; paint() }

    // ---------- suivre ce qui joue ----------

    private val tick = object : Runnable { override fun run() { paint(); main.postDelayed(this, 400) } }
    fun start() { main.removeCallbacks(tick); reload(); master.progress = Lights.master(a); tick.run() }
    fun stop() { main.removeCallbacks(tick); letGo() }
    /** Aucun bouton ne reste tenu quand l'écran s'en va. */
    private fun letGo() = Remote.releaseAll(a)
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop() }

    /** Les cases déjà à l'écran changent d'aspect sans être refaites : un doigt peut être posé dessus. */
    private fun paint() {
        val split = LightsZone.canSplit(Lights.rig(a))
        if (!split) side = LightsZone.ALL
        sideRow.visibility = if (editing || !split) View.GONE else View.VISIBLE
        sides.forEach { (z, b) -> b.primary = z == side }
        for (i in 0 until grid.childCount) (grid.getChildAt(i) as? Tile)?.show()
        val dark = Lights.active(a) && Remote.canRelight; val cut = dark && Lights.Output.currentId == Lights.OFF
        blackBtn.text.text = if (cut) "Rallumer" else "Noir"; blackBtn.primary = cut
        fadeBtn.text.text = if (dark && !cut) "Rallumer" else "Fondu"; fadeBtn.primary = dark && !cut
        // téléphone : « Rallumer » ne tient en entier que sans l'icône
        listOf(blackBtn, fadeBtn).forEach { it.contentDescription = it.text.text; it.getChildAt(0).visibility = if (it.primary && a.isPhone) View.GONE else View.VISIBLE }
        val err = Lights.Output.lastError
        info.text = when {
            editing -> "Touchez un bouton pour le modifier. Appui long puis glisser : le déplacer."
            !Lights.active(a) -> "⚠ Envoi aux lumières désactivé : touchez ici pour l'activer."
            err != null -> "⚠ Envoi impossible : la tablette est-elle sur le Wi-Fi du boîtier ?"
            Remote.canRelight -> (Lights.Output.currentName ?: "Noir") + "  •  au rallumage : " + Remote.waitingName(a).orEmpty().lowercase()
            else -> "En cours : " + (Lights.Output.currentName ?: "rien") + (if (Lights.Output.layersShown) Lights.Output.layers.filter { it.zone != LightsZone.ALL }
                .joinToString("") { "  •  " + LightsZone.label(a, it.zone).lowercase() + " : " + it.look.name.lowercase() } else "")
        }
        // téléphone couché : la place va aux boutons
        val low = resources.configuration.screenHeightDp in 1..419
        info.visibility = if (low && !editing && !info.text.startsWith("⚠")) View.GONE else View.VISIBLE
        sides.forEach { (_, b) -> val h = a.dp(if (low) 36 else 42); if (b.layoutParams.height != h) { b.layoutParams.height = h; b.requestLayout() } }
        info.setOnClickListener(if (!editing && !Lights.active(a)) View.OnClickListener { Lights.setEnabled(a, true); paint() } else null)
        info.isClickable = !editing && !Lights.active(a)
    }

    private fun act(what: () -> Unit) {
        if (!Lights.active(a)) { a.toast("Activez d'abord l'envoi aux lumières (ligne du haut)."); return }
        what(); paint()
    }

    /** Une lumière qui suit le son a besoin du micro : Android le demande une fois. */
    private fun askMic(id: String) {
        if (Build.VERSION.SDK_INT >= 23 && !Sound.allowed(a) && Lights.look(a, id)?.listens == true)
            a.requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), MIC)
    }

    // ---------- les cases ----------

    private fun plus() = LinearLayout(a).apply {
        gravity = Gravity.CENTER; background = a.roundRect(0x33FFFFFF, 0xFF777777.toInt(), 16, 1); contentDescription = "Ajouter un bouton"
        addView(ImageView(a).apply { setImageDrawable(a.icon(R.drawable.ic_plus)) }, LayoutParams(a.dp(34), a.dp(34)))
    }

    private inner class Tile(val key: Remote.Key) : LinearLayout(a) {
        private val colors = Lights.swatchColors(a, key.look)
        private val fx = LightsFx.get(a, key.look)
        private val zone = fx?.zone?.ifEmpty { null } ?: key.zone
        private val holds = key.hold || fx?.mode == LightsFx.HOLD
        private val absent = LightsZone.units(Lights.rig(a), zone).isEmpty()
        private val gone = colors == null || absent
        private var down: Remote.Key? = null
        private var lit: Int? = null // 0 éteint, 1 allumé, 2 reviendra au rallumage

        init {
            orientation = VERTICAL; gravity = Gravity.CENTER
            setPadding(a.dp(5), a.dp(4), a.dp(5), a.dp(4))
            addView(LinearLayout(a).apply {
                gravity = Gravity.CENTER
                addView(View(a).apply { background = Lights.swatch(a, key.look, 6, 0x99FFFFFF.toInt()) }, LayoutParams(a.dp(44), a.dp(12)))
                val res = if (holds || key.burst || fx?.mode == LightsFx.BURST) R.drawable.ic_flash else if (zone == LightsZone.LEFT) R.drawable.ic_previous else if (zone == LightsZone.RIGHT) R.drawable.ic_next else if (zone == LightsZone.SWAP) R.drawable.ic_swap else if (Lights.look(a, key.look)?.listens == true) R.drawable.ic_mic else if (Lights.isSequence(a, key.look)) R.drawable.ic_sequence
                    else if (Lights.isScenario(a, key.look)) R.drawable.ic_scenario else 0
                if (res != 0) addView(ImageView(a).apply { setImageDrawable(a.icon(res, 0xFFD5D9E0.toInt())) }, LayoutParams(a.dp(18), a.dp(18)).apply { leftMargin = a.dp(8) })
            }, LayoutParams(-1, -2))
            // le nom d'abord, aussi gros que la place le permet ; puis le texte, s'il en reste
            val w = (if (grid.width > 0) (grid.width - a.dp(8) * (grid.numColumns - 1)) / maxOf(1, grid.numColumns) else a.dp(150)) - a.dp(12)
            var room = maxOf(rowHeight, a.dp(48)) - a.dp(8 + 18 + 2)
            fun height(t: String, size: Float, bold: Boolean): Int? {
                val p = android.text.TextPaint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { textSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, size, resources.displayMetrics); if (bold) typeface = Typeface.DEFAULT_BOLD }
                if (t.split(' ').any { p.measureText(it) > w }) return null
                @Suppress("DEPRECATION") val l = android.text.StaticLayout(t, p, w, android.text.Layout.Alignment.ALIGN_CENTER, 1f, 0f, true)
                return l.height.takeIf { l.lineCount <= 2 }
            }
            val sizes = (if (a.isPhone) 17 else 21).downTo(9).map { it.toFloat() }
            val size = sizes.firstOrNull { s -> height(key.label, s, true).let { it != null && it <= room } } ?: 9f
            addView(text(key.label, size, TEXT_COLOR, 2).apply { typeface = Typeface.DEFAULT_BOLD }, LayoutParams(-1, -2).apply { topMargin = a.dp(2) })
            room -= (height(key.label, size, true) ?: room) + a.dp(2)
            val note = if (absent) "Appareil absent" else if (gone) "Lumière supprimée" else key.note
            val small = (if (a.isPhone) 12 else 15).downTo(10).map { it.toFloat() }.firstOrNull { s -> height(note, s, false).let { it != null && it <= room } }
            if (note.isNotEmpty() && small != null) addView(text(note, small, 0xFFD5D9E0.toInt(), 2), LayoutParams(-1, -2).apply { topMargin = a.dp(1) })
            if (gone) alpha = 0.45f
            if (!editing && !gone) {
                isClickable = true; isFocusable = true
                if (holds) setOnTouchListener { v, e -> touch(v, e) } else {
                    setOnClickListener { act { askMic(key.look); Remote.press(a, sided(key, fx)) } }
                    // bouton trop petit pour son texte : un appui long le montre
                    if (note.isNotEmpty() && small == null) setOnLongClickListener { a.toast(key.label + " : " + note); true }
                }
            }
            show()
        }

        private fun text(t: String, size: Float, color: Int, lines: Int) = TextView(a).apply {
            text = t; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, size); gravity = Gravity.CENTER
            maxLines = lines; ellipsize = TextUtils.TruncateAt.END; setShadowLayer(a.dpf(2f), 0f, a.dpf(1f), 0xCC000000.toInt())
        }

        private fun touch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                // la grille ne doit pas prendre le doigt pour défiler : le bouton se relâcherait
                MotionEvent.ACTION_DOWN -> { v.parent?.requestDisallowInterceptTouchEvent(true); act { askMic(key.look); val k = sided(key, fx); down = k; Remote.hold(a, k) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { down?.let { Remote.release(a, it) }; down = null; paint() }
            }
            return true
        }

        fun show() {
            val k = sided(key, fx); val live = !editing && Lights.active(a)
            val on = live && Remote.isLit(k); val waits = live && !on && Remote.isWaiting(k)
            val state = if (on) 1 else if (waits) 2 else 0
            if (state == lit) return
            lit = state; isSelected = on
            contentDescription = key.label + (if (key.note.isEmpty()) "" else ". " + key.note) + if (waits) ". Revient quand on rallume" else ""
            val c = colors ?: intArrayOf(0xFF333333.toInt(), 0xFF333333.toInt())
            // allumé : ses couleurs, assez sombres pour que le texte blanc reste lisible ; éteint : juste une teinte ; il va revenir : contour en pointillé
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, IntArray(c.size) { shade(c[it], if (on) 0.62f else 0.24f) }).apply {
                cornerRadius = a.dpf(16f)
                if (waits) setStroke(a.dp(3), Color.WHITE, a.dpf(7f), a.dpf(5f)) else setStroke(a.dp(if (on) 3 else 1), if (on) Color.WHITE else shade(c[0], 0.6f, 0x30))
            }
        }
        private fun shade(c: Int, f: Float, min: Int = 0x16) = Color.rgb(maxOf(min, (Color.red(c) * f).toInt()), maxOf(min, (Color.green(c) * f).toInt()), maxOf(min, (Color.blue(c) * f).toInt()))
    }

    // ---------- modifier ----------

    private fun chooseOrder() = AlertDialog.Builder(a).setTitle("Ranger les boutons")
        .setSingleChoiceItems(arrayOf("Par couleur", "Par ordre alphabétique", "Dans mon ordre (appui long pour déplacer)"), Remote.ORDERS.indexOf(Remote.order(a))) { d, i ->
            Remote.setOrder(a, Remote.ORDERS[i]); store(); d.dismiss()
        }.setNegativeButton("Annuler", null).show()

    private fun store() { keys = Remote.sorted(a, keys).toMutableList(); Remote.save(a, keys); tiles.notifyDataSetChanged(); arrange() }

    private fun restore() = AlertDialog.Builder(a).setTitle("Remettre le modèle")
        .setMessage("Remplacer vos boutons par la télécommande toute prête, ou seulement ajouter à la suite les boutons du modèle qui manquent ?")
        .setPositiveButton("Ajouter") { _, _ ->
            val add = Remote.proposed(a).filter { p -> keys.none { it.does == p.does } }
            keys.addAll(add); store(); a.toast(if (add.isEmpty()) "Tous les boutons du modèle sont déjà là." else "${add.size} bouton" + (if (add.size > 1) "s ajoutés." else " ajouté."))
        }
        .setNegativeButton("Remplacer") { _, _ -> keys = Remote.proposed(a).toMutableList(); store() }
        .setNeutralButton("Annuler", null).show()

    /** Fiche du bouton [i] ; -1 : nouveau, on choisit d'abord la lumière. */
    private fun edit(i: Int) {
        if (i < 0) { pick(null) { form(-1, Remote.Key(it, name(it))) }; return }
        form(i, keys[i])
    }
    private fun name(id: String) = Lights.sceneLabel(a, id).removePrefix("🎛 ").removePrefix("🔁 ").removePrefix("⚡ ").removePrefix("🌘 ").removePrefix("🤖 ").substringBefore(" :")
    private fun pick(cur: String?, then: (String) -> Unit) = Lights.chooseScene(a, "Lumière du bouton", cur, null, keep = false) { then(it) }

    private fun form(i: Int, k: Remote.Key) {
        var look = k.look
        val box = LinearLayout(a).apply { orientation = VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(4)) }
        fun field(title: String, value: String, max: Int) = EditText(a).apply {
            setText(value); hint = title; setTextColor(TEXT_COLOR); contentDescription = title
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(android.text.InputFilter.LengthFilter(max))
            box.addView(a.subText().apply { text = title; setPadding(0, a.dp(8), 0, 0) }); box.addView(this, LayoutParams(-1, -2))
        }
        box.addView(a.subText().apply { text = "Lumière" })
        val sw = View(a); val lookName = a.titleText(16f)
        fun showLook() { sw.background = Lights.swatch(a, look, 8, 0x99FFFFFF.toInt()); lookName.text = Lights.sceneLabel(a, look) }
        showLook()
        var label: EditText? = null
        val own = ArrayList<View>() // réglages du bouton lui-même : un effet a déjà les siens
        lateinit var fxRow: View
        fun showOwn() { val f = LightsFx.isFx(look); own.forEach { it.visibility = if (f) View.GONE else View.VISIBLE }; fxRow.visibility = if (f) View.VISIBLE else View.GONE }
        box.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; background = a.buttonBackground(false); setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); isClickable = true; isFocusable = true
            contentDescription = "Changer la lumière du bouton"
            addView(sw, LayoutParams(a.dp(36), a.dp(36))); addView(lookName, LayoutParams(0, -2, 1f).apply { leftMargin = a.dp(12) })
            addView(ImageView(a).apply { setImageDrawable(a.icon(R.drawable.ic_pencil)) }, LayoutParams(a.dp(22), a.dp(22)))
            setOnClickListener { pick(look) { id ->
                // le nom suit la lumière tant qu'il n'a pas été choisi à la main
                label?.let { if (it.text.isBlank() || it.text.toString() == name(look)) it.setText(name(id)) }
                look = id; showLook(); showOwn()
            } }
        }, LayoutParams(-1, -2).apply { topMargin = a.dp(4) })
        label = field("Nom du bouton", k.label, 30)
        val note = field("Ce que ça fait (facultatif)", k.note, 80)
        /** Une ligne à toucher, qui ouvre ses choix. */
        fun choice(title: String, value: () -> String, open: (() -> Unit) -> Unit) {
            box.addView(a.subText().apply { text = title; setPadding(0, a.dp(8), 0, a.dp(4)); own.add(this) })
            box.addView(a.titleText(15f).apply {
                own.add(this)
                text = value(); background = a.buttonBackground(false); setPadding(a.dp(12), a.dp(11), a.dp(12), a.dp(11)); isClickable = true; isFocusable = true
                setOnClickListener { open { text = value() } }
            }, LayoutParams(-1, -2))
        }
        val modes = arrayOf("Allume, puis éteint au 2e appui", "Joue tant qu'on appuie", "Gros éclat, puis retombe")
        var mode = if (k.hold) 1 else if (k.burst) 2 else 0
        var ms = k.ms
        choice("Quand on appuie", { modes[mode] + if (mode == 2) " (" + LightsFx.seconds(ms) + ")" else "" }) { done ->
            AlertDialog.Builder(a).setTitle("Quand on appuie").setSingleChoiceItems(modes, mode) { d, w -> mode = w; done(); d.dismiss(); if (w == 2) askLength(ms) { ms = it; done() } }.setNegativeButton("Annuler", null).show()
        }
        var zone = k.zone
        choice("Où", { LightsZone.label(a, zone) }) { done -> LightsZone.pick(a, "Où joue le bouton ?", zone) { zone = it; done() } }
        fxRow = a.actionButton("⚡ Régler l'effet (durée, endroit…)") { LightsFx.get(a, look)?.let { LightsFx.edit(a, it) { showLook(); reload() } } }
        box.addView(fxRow, LayoutParams(-1, -2).apply { topMargin = a.dp(12) })
        showOwn()
        a.formDialog(if (i < 0) "Nouveau bouton" else "Modifier le bouton", box, "Enregistrer", if (i < 0) null else "Enlever", if (i < 0) null else ({ keys.removeAt(i); store() })) {
            val f = LightsFx.isFx(look)
            val n = Remote.Key(look, label.text.toString().trim().ifEmpty { name(look) }, note.text.toString().trim(), !f && mode == 1, !f && mode == 2, if (f) LightsZone.ALL else zone, if (!f && mode == 2) ms else LightsZone.BURST_MS)
            if (i < 0) { keys.add(n); store(); grid.post { grid.setSelection(keys.indexOf(n)) } } else { keys[i] = n; store() }
            true
        }
    }

    private fun askLength(ms: Int, then: (Int) -> Unit) {
        var v = ms; val t = a.titleText(16f).apply { text = LightsFx.seconds(v) }
        AlertDialog.Builder(a).setTitle("Durée de l'éclat").setView(LinearLayout(a).apply {
            orientation = VERTICAL; setPadding(a.dp(18), a.dp(12), a.dp(18), a.dp(4))
            addView(t); addView(LightsFx.durationBar(a, v) { v = it; t.text = LightsFx.seconds(v) }, LayoutParams(-1, a.dp(44)))
        }).setPositiveButton("OK") { _, _ -> then(v) }.setNegativeButton("Annuler", null).show()
    }

    companion object { const val MIC = 78 }
}
