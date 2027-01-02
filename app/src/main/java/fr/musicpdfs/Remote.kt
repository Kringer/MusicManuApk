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

    /** Un bouton. [hold] : joue seulement tant que le doigt reste posé ; sinon un appui allume, un autre revient à ce qui jouait avant. */
    data class Key(val look: String, val label: String, val note: String = "", val hold: Boolean = false) {
        fun toJson(): JSONObject = JSONObject().put("look", look).put("label", label).put("note", note).put("hold", hold)
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun keys(ctx: Context): List<Key> {
        val raw = prefs(ctx).getString(KEY, null) ?: return proposed(ctx).also { save(ctx, it) }
        return try {
            val a = JSONArray(raw)
            (0 until a.length()).map { a.getJSONObject(it) }.map { Key(it.optString("look"), it.optString("label"), it.optString("note"), it.optBoolean("hold")) }
        } catch (e: org.json.JSONException) { emptyList() }
    }
    fun save(ctx: Context, keys: List<Key>) = prefs(ctx).edit().putString(KEY, JSONArray().apply { keys.forEach { put(it.toJson()) } }.toString()).apply()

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
            Key("s:flash", "Flash", "Gardez le doigt appuyé", hold = true),
            Key("q:finale", "Grand final", "Fin du concert, puis salut en blanc chaud"))
        return LightsPack.ids(ctx, all.map { it.look }).zip(all).mapNotNull { (id, k) -> id?.let { k.copy(look = it) } }
    }

    // ---------- Jouer ----------
    // Un bouton est allumé quand sa lumière est celle qui joue, d'où qu'elle vienne : rien à tenir à jour si elle change ailleurs.

    private var last: String? = null
    /** Ce qui jouait (et depuis quand) avant les boutons, avant le noir, avant un bouton tenu. */
    private var before: Pair<String, Long>? = null
    private var black: Pair<String, Long>? = null
    private var held: Pair<String, Long>? = null
    private val fingers = ArrayList<String>()

    private fun now() = Lights.Output.currentId?.let { it to Lights.Output.startedAt }
    fun isLit(k: Key) = Lights.Output.currentId == k.look
    val isDark get() = Lights.isDark(Lights.Output.currentId)

    private fun back(ctx: Context, to: Pair<String, Long>?, instant: Boolean) {
        // rien à reprendre, ou une lumière supprimée entre-temps : éteint
        val ok = to != null && Lights.look(ctx, to.first) != null
        Lights.play(ctx, if (ok) to!!.first else Lights.OFF, instant, if (ok) to!!.second else null)
        last = null
    }

    fun press(ctx: Context, k: Key) {
        if (!Lights.active(ctx) || Lights.look(ctx, k.look) == null) return
        if (isLit(k)) { back(ctx, before, false); before = null; return }
        // d'un bouton à l'autre, on rendra toujours ce qui jouait avant le premier
        val cur = if (isDark && !Lights.isDark(k.look)) black else now()
        if (cur?.first != last || last == null) before = cur
        if (!Lights.isDark(k.look)) black = null
        last = k.look
        Lights.play(ctx, k.look)
    }

    fun hold(ctx: Context, k: Key) {
        if (!Lights.active(ctx) || Lights.look(ctx, k.look) == null) return
        if (fingers.isEmpty()) held = now()
        fingers.add(k.look)
        Lights.play(ctx, k.look, instant = true)
    }

    fun release(ctx: Context, k: Key) {
        if (!fingers.remove(k.look)) return
        // un autre doigt tient encore un bouton
        fingers.lastOrNull()?.let { Lights.play(ctx, it, instant = true); return }
        val to = held; held = null; val l = last
        back(ctx, to, true); last = l
    }

    /** « Noir » ([id] = OFF) ou « Fondu » ; réappui : tout revient comme avant. */
    fun dark(ctx: Context, id: String) {
        if (!Lights.active(ctx)) return
        if (isDark) { val b = black ?: return; black = null; val l = last; back(ctx, b, true); last = l; return }
        black = now() ?: return Lights.play(ctx, id, instant = true)
        Lights.play(ctx, id, instant = true)
    }
    val canRelight get() = isDark && black != null

    /** Pour les tests : comme au démarrage de l'app. */
    internal fun reset() { last = null; before = null; black = null; held = null; fingers.clear() }
}

/** La grille de boutons et la barre du bas (noir, fondu, intensité) : onglet « Télécommande » et plein écran [RemoteActivity]. */
class RemoteView(private val a: Activity) : LinearLayout(a) {
    private val grid = DragGridView(a)
    private var keys = Remote.keys(a).toMutableList()
    private val info = a.subText().apply { textSize = 13f; gravity = Gravity.CENTER; setPadding(a.dp(8), a.dp(4), a.dp(8), a.dp(4)) }
    private val blackBtn = a.iconButton("Noir", R.drawable.ic_moon) { act { Remote.dark(a, Lights.OFF) } }
    private val fadeBtn = a.iconButton("Fondu", R.drawable.ic_fade, 0xFFC4A7FF.toInt()) { act { Remote.dark(a, Lights.fadeOut(a)) } }
    private val master = SeekBar(a)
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
                layoutParams = android.widget.AbsListView.LayoutParams(-1, maxOf(rowHeight, a.dp(88)))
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
            onDrop = { Remote.save(a, keys) }
        }
        addView(info, LayoutParams(-1, -2))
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
                a.iconButton(if (a.isPhone) "Modèle" else "Remettre le modèle", R.drawable.ic_sparkle) { restore() }), 50), LayoutParams(-1, -2))
        }
        addView(tools, LayoutParams(-1, -2).apply { topMargin = a.dp(6) })
        // les rangées remplissent la hauteur ; s'il y a trop de boutons, la grille défile
        grid.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob -> if (r - l != or - ol || b - t != ob - ot) grid.post { arrange() } }
    }

    private fun arrange() {
        if (grid.width <= 0 || grid.height <= 0) return
        val cols = maxOf(2, grid.width / a.dp(if (a.isPhone) 150 else 185))
        val n = tiles.count; val rows = maxOf(1, (n + cols - 1) / cols)
        val gap = a.dp(8); val min = a.dp(if (a.isPhone) 94 else 112)
        // trop de rangées pour l'écran : la dernière visible est coupée à moitié, on voit qu'il y a une suite
        val h = if (rows * (min + gap) <= grid.height) ((grid.height - gap * rows) / rows).coerceAtMost(a.dp(230))
            else maxOf(min, (grid.height / (maxOf(1, (grid.height.toFloat() / (min + gap) - 0.5f).toInt()) + 0.5f)).toInt() - gap)
        if (cols != grid.numColumns || h != rowHeight) { rowHeight = h; grid.numColumns = cols; tiles.notifyDataSetChanged() }
    }

    fun setEditing(on: Boolean) {
        editing = on
        bar.visibility = if (on) View.GONE else View.VISIBLE
        tools.visibility = if (on) View.VISIBLE else View.GONE
        tiles.notifyDataSetChanged(); arrange(); paint()
    }

    /** Lumières ou boutons modifiés ailleurs. */
    fun reload() { keys = Remote.keys(a).toMutableList(); tiles.notifyDataSetChanged(); grid.post { arrange() }; paint() }

    // ---------- suivre ce qui joue ----------

    private val tick = object : Runnable { override fun run() { paint(); main.postDelayed(this, 400) } }
    fun start() { main.removeCallbacks(tick); reload(); master.progress = Lights.master(a); tick.run() }
    fun stop() { main.removeCallbacks(tick); letGo() }
    /** Aucun bouton ne reste tenu quand l'écran s'en va. */
    private fun letGo() = keys.filter { it.hold }.forEach { Remote.release(a, it) }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop() }

    /** Les cases déjà à l'écran changent d'aspect sans être refaites : un doigt peut être posé dessus. */
    private fun paint() {
        for (i in 0 until grid.childCount) (grid.getChildAt(i) as? Tile)?.show()
        val dark = Lights.active(a) && Remote.canRelight; val cut = dark && Lights.Output.currentId == Lights.OFF
        blackBtn.text.text = if (cut) "Rallumer" else "Noir"; blackBtn.primary = cut
        fadeBtn.text.text = if (dark && !cut) "Rallumer" else "Fondu"; fadeBtn.primary = dark && !cut
        val err = Lights.Output.lastError
        info.text = when {
            editing -> "Touchez un bouton pour le modifier. Appui long puis glisser : le déplacer."
            !Lights.active(a) -> "⚠ Envoi aux lumières désactivé : touchez ici pour l'activer."
            err != null -> "⚠ Envoi impossible : la tablette est-elle sur le Wi-Fi du boîtier ?"
            else -> "En cours : " + (Lights.Output.currentName ?: "rien")
        }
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
        private val gone = colors == null
        private var lit: Boolean? = null

        init {
            orientation = VERTICAL; gravity = Gravity.CENTER
            setPadding(a.dp(8), a.dp(8), a.dp(8), a.dp(8))
            contentDescription = key.label + if (key.note.isEmpty()) "" else ". " + key.note
            addView(LinearLayout(a).apply {
                gravity = Gravity.CENTER
                addView(View(a).apply { background = Lights.swatch(a, key.look, 6, 0x99FFFFFF.toInt()) }, LayoutParams(a.dp(44), a.dp(12)))
                val res = if (key.hold) R.drawable.ic_flash else if (Lights.look(a, key.look)?.listens == true) R.drawable.ic_mic else if (Lights.isSequence(a, key.look)) R.drawable.ic_sequence
                    else if (Lights.isScenario(a, key.look)) R.drawable.ic_scenario else 0
                if (res != 0) addView(ImageView(a).apply { setImageDrawable(a.icon(res, 0xFFD5D9E0.toInt())) }, LayoutParams(a.dp(18), a.dp(18)).apply { leftMargin = a.dp(8) })
            }, LayoutParams(-1, -2))
            addView(text(key.label, if (a.isPhone) 16f else 20f, TEXT_COLOR, if (key.note.isEmpty()) 2 else 1).apply { typeface = Typeface.DEFAULT_BOLD }, LayoutParams(-1, -2).apply { topMargin = a.dp(5) })
            val note = if (gone) "Lumière supprimée" else key.note
            if (note.isNotEmpty()) addView(text(note, if (a.isPhone) 12f else 14f, 0xFFD5D9E0.toInt(), 2), LayoutParams(-1, -2).apply { topMargin = a.dp(2) })
            if (gone) alpha = 0.45f
            if (!editing && !gone) {
                isClickable = true; isFocusable = true
                if (key.hold) setOnTouchListener { v, e -> touch(v, e) } else setOnClickListener { act { askMic(key.look); Remote.press(a, key) } }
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
                MotionEvent.ACTION_DOWN -> { v.parent?.requestDisallowInterceptTouchEvent(true); act { askMic(key.look); Remote.hold(a, key) } }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { Remote.release(a, key); paint() }
            }
            return true
        }

        fun show() {
            val on = !editing && Lights.active(a) && Remote.isLit(key)
            if (on == lit) return
            lit = on; isSelected = on
            val c = colors ?: intArrayOf(0xFF333333.toInt(), 0xFF333333.toInt())
            // allumé : ses couleurs, assez sombres pour que le texte blanc reste lisible ; éteint : juste une teinte
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, IntArray(c.size) { shade(c[it], if (on) 0.62f else 0.24f) }).apply {
                cornerRadius = a.dpf(16f); setStroke(a.dp(if (on) 3 else 1), if (on) Color.WHITE else shade(c[0], 0.6f, 0x30))
            }
        }
        private fun shade(c: Int, f: Float, min: Int = 0x16) = Color.rgb(maxOf(min, (Color.red(c) * f).toInt()), maxOf(min, (Color.green(c) * f).toInt()), maxOf(min, (Color.blue(c) * f).toInt()))
    }

    // ---------- modifier ----------

    private fun store() { Remote.save(a, keys); tiles.notifyDataSetChanged(); arrange() }

    private fun restore() = AlertDialog.Builder(a).setTitle("Remettre le modèle")
        .setMessage("Remplacer vos boutons par la télécommande toute prête, ou seulement ajouter à la suite les boutons du modèle qui manquent ?")
        .setPositiveButton("Ajouter") { _, _ ->
            val add = Remote.proposed(a).filter { p -> keys.none { it.look == p.look } }
            keys.addAll(add); store(); a.toast(if (add.isEmpty()) "Tous les boutons du modèle sont déjà là." else "${add.size} bouton" + (if (add.size > 1) "s ajoutés." else " ajouté."))
        }
        .setNegativeButton("Remplacer") { _, _ -> keys = Remote.proposed(a).toMutableList(); store() }
        .setNeutralButton("Annuler", null).show()

    /** Fiche du bouton [i] ; -1 : nouveau, on choisit d'abord la lumière. */
    private fun edit(i: Int) {
        if (i < 0) { pick(null) { form(-1, Remote.Key(it, name(it))) }; return }
        form(i, keys[i])
    }
    private fun name(id: String) = Lights.sceneLabel(a, id).removePrefix("🎛 ").removePrefix("🔁 ").removePrefix("🌘 ").removePrefix("🤖 ").substringBefore(" :")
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
        box.addView(LinearLayout(a).apply {
            gravity = Gravity.CENTER_VERTICAL; background = a.buttonBackground(false); setPadding(a.dp(10), a.dp(8), a.dp(10), a.dp(8)); isClickable = true; isFocusable = true
            contentDescription = "Changer la lumière du bouton"
            addView(sw, LayoutParams(a.dp(36), a.dp(36))); addView(lookName, LayoutParams(0, -2, 1f).apply { leftMargin = a.dp(12) })
            addView(ImageView(a).apply { setImageDrawable(a.icon(R.drawable.ic_pencil)) }, LayoutParams(a.dp(22), a.dp(22)))
            setOnClickListener { pick(look) { id ->
                // le nom suit la lumière tant qu'il n'a pas été choisi à la main
                label?.let { if (it.text.isBlank() || it.text.toString() == name(look)) it.setText(name(id)) }
                look = id; showLook()
            } }
        }, LayoutParams(-1, -2).apply { topMargin = a.dp(4) })
        label = field("Nom du bouton", k.label, 30)
        val note = field("Ce que ça fait (facultatif)", k.note, 80)
        var hold = k.hold
        box.addView(a.subText().apply { text = "Quand on appuie"; setPadding(0, a.dp(10), 0, a.dp(4)) })
        box.addView(a.chips(listOf("Allume / éteint", "Tant qu'on appuie"), if (hold) 1 else 0) { hold = it == 1 })
        a.formDialog(if (i < 0) "Nouveau bouton" else "Modifier le bouton", box, "Enregistrer", if (i < 0) null else "Enlever", if (i < 0) null else ({ keys.removeAt(i); store() })) {
            val n = Remote.Key(look, label.text.toString().trim().ifEmpty { name(look) }, note.text.toString().trim(), hold)
            if (i < 0) { keys.add(n); store(); grid.post { grid.setSelection(keys.size) } } else { keys[i] = n; store() }
            true
        }
    }

    companion object { const val MIC = 78 }
}
