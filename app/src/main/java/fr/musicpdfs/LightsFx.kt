package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.os.SystemClock
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import org.json.JSONArray
import org.json.JSONObject

/**
 * ⚡ Effets : une lumière posée par-dessus celle qui joue, sur toute la scène ou une partie ([LightsZone]) ; le reste ne change pas.
 * Gros éclat (« Pow ! »), flash, moitié coupée, gauche puis droite… Réglage `dmx_effects`. Ils servent partout comme les autres
 * lumières : titre, page, bouton du lecteur, étape d'un enchaînement, appareil d'un scénario, télécommande.
 */
object LightsFx {
    const val KEY = "dmx_effects"
    /** Début des identifiants : on reconnaît un effet sans relire la liste. */
    const val PREFIX = "fx_"
    fun isFx(id: String?) = id != null && id.startsWith(PREFIX)

    /** Éclat qui se diffuse et retombe ; flash tenu au doigt, ou bref quand il part tout seul ; lumière qui reste. */
    const val BURST = "burst"; const val HOLD = "hold"; const val STAY = "stay"
    val MODES = listOf(BURST, HOLD, STAY)
    private val MODE_LABELS = listOf("Gros éclat, puis retombe", "Flash : tant qu'on appuie", "Reste, jusqu'au 2e appui")
    const val MIN_MS = 200; const val MAX_MS = 10000

    /** [look] : la lumière jouée, sur [zone]. [ms] : durée d'un éclat, ou d'un flash qui part tout seul. [after] : lumière que prend la scène en même temps (vide : elle garde la sienne). */
    class Effect(val id: String, var name: String, var look: String, var mode: String = BURST, var zone: String = LightsZone.ALL, var ms: Int = 1000,
                 var after: String = "", var dot: Boolean = true) {
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("look", look).put("mode", mode).put("zone", zone).put("ms", ms).put("dot", dot)
            .apply { if (after.isNotEmpty()) put("after", after) }
        fun copy(id: String = this.id) = Effect(id, name, look, mode, zone, ms, after, dot)
        /** S'en va tout seul quand personne ne le tient. */
        val brief get() = mode != STAY
        companion object {
            fun from(o: JSONObject) = Effect(o.optString("id"), o.optString("name"), o.optString("look"), o.optString("mode").takeIf { it in MODES } ?: BURST,
                o.optString("zone"), o.optInt("ms", 1000).coerceIn(MIN_MS, MAX_MS), o.optString("after"), o.optBoolean("dot", true))
        }
    }

    internal fun defaults() = listOf(
        Effect("fx_pow", "Pow !", "white", BURST),
        Effect("fx_flash", "Flash", "flash", HOLD),
        Effect("fx_flash_l", "Flash gauche", "flash", HOLD, LightsZone.LEFT),
        Effect("fx_flash_r", "Flash droite", "flash", HOLD, LightsZone.RIGHT),
        Effect("fx_cut_l", "Couper la gauche", Lights.OFF, STAY, LightsZone.LEFT),
        Effect("fx_cut_r", "Couper la droite", Lights.OFF, STAY, LightsZone.RIGHT),
        Effect("fx_swap", "Ping-pong", "red", STAY, LightsZone.SWAP))

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
    fun list(ctx: Context): MutableList<Effect> {
        val raw = prefs(ctx).getString(KEY, null) ?: return defaults().toMutableList()
        return try { val a = JSONArray(raw); (0 until a.length()).map { Effect.from(a.getJSONObject(it)) }.filter { isFx(it.id) }.toMutableList() }
            catch (e: org.json.JSONException) { defaults().toMutableList() }
    }
    fun save(ctx: Context, l: List<Effect>) {
        prefs(ctx).edit().putString(KEY, JSONArray().apply { l.forEach { put(it.toJson()) } }.toString()).apply()
        Lights.Output.reconfigure(ctx)
    }
    fun get(ctx: Context, id: String?): Effect? = if (isFx(id)) list(ctx).firstOrNull { it.id == id } else null
    /** Le flash de la pédale : « Flash », sinon le premier effet qui dure tant qu'on appuie, sinon celui d'origine. */
    fun pedalFlash(ctx: Context): Effect = list(ctx).filter { it.mode == HOLD }.let { l -> l.firstOrNull { it.id == "fx_flash" } ?: l.firstOrNull() } ?: defaults().first { it.id == "fx_flash" }
    /** Remet les effets tout prêts qui manquent ; renvoie leur nombre. */
    fun addDefaults(ctx: Context): Int {
        val have = list(ctx); val new = defaults().filter { d -> have.none { it.id == d.id } }
        if (new.isNotEmpty()) save(ctx, have + new)
        return new.size
    }

    /** La lumière de [e] ; si c'est une couleur fournie avec l'app qui a été supprimée, elle sert quand même. */
    internal fun inner(ctx: Context, e: Effect, seen: Set<String> = emptySet()): Lights.Look? =
        if (isFx(e.look) || e.look in seen) null else Lights.look(ctx, e.look, seen + e.id) ?: Lights.builtinScene(e.look)
    fun look(ctx: Context, id: String, seen: Set<String> = emptySet()): Lights.Look? {
        if (id in seen) return null
        val e = get(ctx, id) ?: return null
        val after = e.after.takeIf { it.isNotEmpty() && !isFx(it) && it !in seen }?.let { Lights.look(ctx, it, seen + id) }
        return FxLook(e, inner(ctx, e, seen) ?: return null, after)
    }
    /** Bref, il ne part qu'en arrivant à sa page : les suivantes gardent la lumière d'avant. */
    fun isBrief(ctx: Context, id: String?) = get(ctx, id)?.brief == true

    /**
     * Un effet prêt à jouer, posé sur [base] (qui joue depuis [offset] secondes de plus que lui). Sans [base] : sur ce qui joue au
     * moment où il part ([on]), sinon dans le noir. [endless] : un flash qui dure autant que le scénario qui l'utilise.
     */
    class FxLook(val fx: Effect, val inner: Lights.Look, val base: Lights.Look?, val offset: Double = 0.0, private val endless: Boolean = false) : Lights.Look {
        override val id get() = fx.id
        override val name get() = fx.name
        val brief get() = fx.brief && !endless
        fun over(t: Double) = brief && t * 1000 > fx.ms
        private val parts get() = listOfNotNull(inner, base)
        override val animated get() = brief || fx.zone == LightsZone.SWAP || parts.any { it.animated }
        override val listens get() = parts.any { it.listens }
        override val flashes get() = parts.any { it.flashes }
        override fun signature(): String = fx.toJson().toString() + endless + inner.signature() + "(" + base?.signature().orEmpty() + ")"
        /** Ce qui joue vraiment à l'instant [t] : l'effet fini, il ne reste que le dessous. */
        fun now(t: Double): Lights.Look = if (!over(t)) this else (base as? FxLook)?.now(t + offset) ?: base ?: Lights.darkLook
        override fun frame(t: Double, rig: Lights.Rig, master: Int): HashMap<Int, ByteArray> {
            val out = base?.frame(t + offset, rig, master) ?: rig.blank()
            if (!over(t)) LightsZone.draw(out, inner, fx.zone, if (fx.mode == BURST && !endless) fx.ms else 0, t, rig, master)
            return out
        }
        /** Le même, sur [u] qui joue depuis [sec] secondes. Son propre dessous, s'il en a un, continue sans sursaut s'il jouait déjà. */
        fun on(u: Lights.Look?, sec: Double): FxLook {
            val (b, o) = clean(u, sec)
            return when {
                base == null || (b != null && b.signature() == base.signature()) -> FxLook(fx, inner, b, o, endless)
                base is FxLook && base.fx.after.isEmpty() -> FxLook(fx, inner, base.on(u, sec), 0.0, endless)
                else -> this
            }
        }
        /** [l] sans les effets brefs ni cet effet-ci : ils ne s'empilent pas sans fin. */
        private fun clean(l: Lights.Look?, sec: Double): Pair<Lights.Look?, Double> {
            if (l !is FxLook) return l to sec
            if (l.brief || l.id == id) return clean(l.base, sec + l.offset)
            val (b, o) = clean(l.base, l.offset)
            return FxLook(l.fx, l.inner, b, o, l.endless) to sec
        }
        /** Sur un appareil d'un scénario : un flash y dure, un éclat part une fois. */
        fun inScenario(drawing: Lights.Scene?) = FxLook(fx, inner, base ?: drawing, offset, fx.mode == HOLD)
    }

    // ---------- Jouer d'un appui (télécommande, lecteur) ----------

    /** Qui a posé la lumière : l'effet, et l'endroit demandé s'il n'en a pas à lui. */
    fun layerKey(id: String, side: String = LightsZone.ALL) = "$id@$side"
    fun isOn(id: String, side: String = LightsZone.ALL) = Lights.Output.layersShown && Lights.Output.layers.any { it.key == layerKey(id, side) }

    /**
     * Lance [e] par-dessus ce qui joue. Un éclat repart à chaque appui ; un effet qui reste s'en va au deuxième. [held] : jusqu'à [release].
     * Renvoie la lumière que la scène doit prendre en même temps, ou null.
     */
    fun fire(ctx: Context, e: Effect, side: String = LightsZone.ALL, held: Boolean = false): String? {
        if (!Lights.active(ctx)) return null
        val l = inner(ctx, e) ?: return null
        val key = layerKey(e.id, side); val zone = e.zone.ifEmpty { side }
        val now = Lights.Output.layers
        if (!e.brief && isOn(e.id, side)) { Lights.Output.setLayers(ctx, now.filter { it.key != key }); return null }
        // une seule lumière qui reste par endroit ; « gauche puis droite » prend toute la scène
        val keep = now.filter { it.key != key && (e.brief || it.passing || (zone != LightsZone.SWAP && it.zone != zone && it.zone != LightsZone.SWAP)) }
        Lights.Output.setLayers(ctx, keep + LightsZone.Layer(key, l, zone, SystemClock.elapsedRealtime(), e.mode == BURST, if (held || !e.brief) 0 else e.ms, held))
        return e.after.ifEmpty { null }
    }
    fun release(ctx: Context, id: String, side: String = LightsZone.ALL) = Lights.Output.setLayers(ctx, Lights.Output.layers.filter { it.key != layerKey(id, side) })

    // ---------- Écrans ----------

    fun seconds(ms: Int): String = if (ms % 1000 == 0) "${ms / 1000} s" else String.format(java.util.Locale.FRANCE, "%.1f s", ms / 1000f)
    /** En une ligne : ce que fait l'effet. */
    fun about(ctx: Context, e: Effect): String = listOfNotNull(
        when (e.mode) { BURST -> "Éclat de " + seconds(e.ms); HOLD -> "Flash au doigt (" + seconds(e.ms) + " tout seul)"; else -> "Reste" },
        LightsZone.label(ctx, e.zone).takeIf { e.zone.isNotEmpty() },
        if (e.look == Lights.OFF) "éteint" else Lights.sceneLabel(ctx, e.look).lowercase(),
        e.after.takeIf { it.isNotEmpty() }?.let { "la scène passe à " + Lights.sceneLabel(ctx, it).lowercase() }).joinToString(" • ")

    /** Curseur de durée, de 0,2 à 10 s ; pas plus fin sur les durées courtes. */
    private val STEPS = (2..20).map { it * 100 } + (5..20).map { it * 500 }
    fun durationBar(ctx: Context, ms: Int, onChange: (Int) -> Unit) = SeekBar(ctx).apply {
        max = STEPS.size - 1; progress = STEPS.indices.minByOrNull { Math.abs(STEPS[it] - ms) }!!; contentDescription = "Durée"
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) onChange(STEPS[p]) }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }

    /** Fiche d'un effet ([orig] null : nouveau). [then] : après l'enregistrement ou la suppression. */
    fun edit(a: Activity, orig: Effect?, then: () -> Unit) {
        val e = orig?.copy() ?: Effect(PREFIX + System.currentTimeMillis().toString(36), "", "white")
        val box = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(8)) }
        fun title(t: String) = a.subText().apply { text = t; setPadding(0, a.dp(8), 0, a.dp(4)) }.also { box.addView(it) }
        val name = EditText(a).apply {
            setText(e.name); hint = "Nom (ex. Pow rouge)"; setSingleLine(); contentDescription = "Nom de l'effet"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            filters = arrayOf(android.text.InputFilter.LengthFilter(30))
        }
        box.addView(name, LinearLayout.LayoutParams(-1, -2))
        val shows = ArrayList<() -> Unit>(); fun show() = shows.forEach { it() }
        fun choice(t: String, value: () -> String, open: () -> Unit) {
            title(t)
            box.addView(a.titleText(15f).apply {
                background = a.buttonBackground(false); setPadding(a.dp(12), a.dp(11), a.dp(12), a.dp(11)); isClickable = true; isFocusable = true
                shows.add { text = value(); contentDescription = "$t : " + value() }
                setOnClickListener { open() }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        choice("Ce qu'il fait", { MODE_LABELS[MODES.indexOf(e.mode)] }) {
            AlertDialog.Builder(a).setTitle("Ce que fait l'effet").setSingleChoiceItems(MODE_LABELS.toTypedArray(), MODES.indexOf(e.mode)) { d, i -> e.mode = MODES[i]; d.dismiss(); show() }
                .setNegativeButton("Annuler", null).show()
        }
        val length = title("Durée"); val bar = durationBar(a, e.ms) { e.ms = it; show() }
        box.addView(bar, LinearLayout.LayoutParams(-1, a.dp(40)))
        shows.add {
            length.text = (if (e.mode == HOLD) "Durée s'il part tout seul (page, enchaînement) : " else "Durée : ") + seconds(e.ms)
            val v = if (e.brief) android.view.View.VISIBLE else android.view.View.GONE; length.visibility = v; bar.visibility = v
        }
        choice("Lumière", { Lights.sceneLabel(a, e.look) }) { Lights.chooseScene(a, "Lumière de l'effet", e.look, null, keep = false, fx = false) { e.look = it; show() } }
        choice("Où", { LightsZone.label(a, e.zone) }) { LightsZone.pick(a, "Où joue l'effet ?", e.zone) { e.zone = it; show() } }
        choice("Et la scène, en même temps", { if (e.after.isEmpty()) "Garde sa lumière" else "Passe à : " + Lights.sceneLabel(a, e.after) }) {
            Lights.chooseScene(a, "La scène, en même temps", e.after, "" to "Elle garde sa lumière", keep = false, fx = false) { e.after = it; show() }
        }
        show()
        box.addView(a.actionButton("▶ Essayer") {
            if (!Lights.active(a)) a.toast("Activez d'abord l'envoi aux lumières (onglet DMX, en haut).")
            else fire(a, e)?.let { Lights.play(a, it) }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(12) })
        a.formDialog(if (orig == null) "Nouvel effet" else "Effet", box, onDelete = if (orig == null) null else ({ delete(a, orig, then) })) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { a.toast("Donnez un nom à l'effet."); return@formDialog false }
            e.name = n
            val l = list(a); val i = l.indexOfFirst { it.id == e.id }
            if (i >= 0) l[i] = e else l.add(e)
            save(a, l); then(); true
        }
    }
    fun delete(a: Activity, e: Effect, then: () -> Unit) =
        a.confirm("Supprimer l'effet « ${e.name} » ? Les pages et les boutons qui l'utilisent ne feront plus rien.", "Supprimer") { save(a, list(a).filter { it.id != e.id }); then() }
}
