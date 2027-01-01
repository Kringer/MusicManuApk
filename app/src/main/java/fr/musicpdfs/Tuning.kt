package fr.musicpdfs

import android.app.Activity
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

/**
 * Accordage de la guitare et pédale Drop (qui descend tout de quelques demi-tons) demandés par un titre.
 * Sans réglage, un titre se joue en accordage standard, pédale éteinte : c'est ce qui permet de dire « éteins la pédale » en l'abordant.
 * Clé `tuning_<titre>` : {"strings": [-2,0,0,0,0,0], "drop": 2} ou {"keep": true}.
 */
object Tuning {
    private const val KEY = "tuning_"
    private val NOTES = listOf("Do", "Do♯", "Ré", "Mi♭", "Mi", "Fa", "Fa♯", "Sol", "La♭", "La", "Si♭", "Si")
    /** Cordes de la plus grave à la plus aiguë, et leur note à vide (rang dans [NOTES]). */
    val STRINGS = listOf("Mi grave", "La", "Ré", "Sol", "Si", "Mi aigu")
    private val OPEN = listOf(4, 9, 2, 7, 11, 4)
    /** Crans de la pédale, en demi-tons (12 : octave). */
    val DROPS = listOf(0, 1, 2, 3, 4, 5, 6, 7, 12)
    val RANGE = -12..5

    /** [strings] : écart de chaque corde à l'accordage standard, en demi-tons. [drop] : demi-tons descendus par la pédale (0 = éteinte). */
    data class State(val strings: List<Int> = List(6) { 0 }, val drop: Int = 0) {
        val standard get() = strings.all { it == 0 }
        val isDefault get() = standard && drop == 0
    }

    val PRESETS = listOf(
        "Standard" to listOf(0, 0, 0, 0, 0, 0), "Mi grave en Ré (Drop D)" to listOf(-2, 0, 0, 0, 0, 0),
        "Tout 1 demi-ton plus bas" to List(6) { -1 }, "Tout 2 demi-tons plus bas" to List(6) { -2 },
        "DADGAD" to listOf(-2, 0, 0, 0, -2, -2), "Sol ouvert" to listOf(-2, -2, 0, 0, 0, -2), "Ré ouvert" to listOf(-2, 0, 0, -1, -2, -2)
    )

    fun note(string: Int, offset: Int) = NOTES[Math.floorMod(OPEN[string] + offset, 12)]
    fun semitones(n: Int) = if (n == 12) "1 octave" else "$n demi-ton" + if (n > 1) "s" else ""

    // ---------- Textes ----------

    private fun guitarLabel(s: State): String {
        val all = s.strings.distinct().singleOrNull()
        val named = PRESETS.drop(4).firstOrNull { it.second == s.strings }
        val guitar = when {
            s.standard -> "Accordage standard"
            all != null -> "Toutes les cordes ${semitones(Math.abs(all))} plus " + if (all < 0) "bas" else "haut"
            named != null -> named.first + " (" + s.strings.mapIndexed { i, o -> note(i, o) }.joinToString(" ") + ")"
            else -> s.strings.withIndex().filter { it.value != 0 }.joinToString(", ") { (i, o) -> "${STRINGS[i]} en ${note(i, o)}" }
        }
        return guitar
    }

    private fun pedalLabel(s: State) = if (s.drop == 0) "Pédale Drop éteinte" else "Pédale Drop −${semitones(s.drop)}"

    /** État d'un seul des deux, pour sa miniature. */
    fun label(s: State, gear: Gear) = if (gear == Gear.GUITAR) "🎸 " + guitarLabel(s) else "🎛 " + pedalLabel(s)

    /** « Mi grave en Ré  •  Pédale Drop −2 demi-tons ». */
    fun label(s: State): String = if (s.isDefault) "Accordage standard, pédale éteinte" else
        listOfNotNull(if (s.standard) null else guitarLabel(s), if (s.drop == 0) null else pedalLabel(s)).joinToString("  •  ")

    enum class Gear(val title: String, val color: Int) { SOUND("🔊 PÉDALE DE SONS", 0xFF4DD0E1.toInt()), AMP("📻 AMPLI", 0xFF9CCC65.toInt()), GUITAR("🎸 GUITARE", ORANGE), PEDAL("🎛 PÉDALE DROP", 0xFFFFEE58.toInt()) }
    /** Une chose à faire : chacune a sa propre bulle, pour n'en oublier aucune. */
    data class Action(val gear: Gear, val text: String)

    /** Ce qu'il faut faire pour passer de [from] à [to] (vide : rien à changer). */
    fun actions(from: State, to: State): List<Action> {
        val out = ArrayList<Action>()
        val d = to.strings.indices.map { to.strings[it] - from.strings[it] }
        fun arrow(n: Int) = if (n < 0) "↓" else "↑"
        val same = d.distinct().singleOrNull()
        val lines = if (same == 0) emptyList()
            else if (same != null) listOf("Toutes les cordes : ${semitones(Math.abs(same))} plus ${if (same < 0) "bas ↓" else "haut ↑"}")
            else d.indices.filter { d[it] != 0 }.map { "Corde de ${STRINGS[it]} : ${note(it, from.strings[it])} → ${note(it, to.strings[it])} ${arrow(d[it])}" }
        if (lines.isNotEmpty()) out.add(Action(Gear.GUITAR, (lines + if (to.standard) listOf("(retour à l'accordage standard)") else emptyList()).joinToString("\n")))
        if (from.drop != to.drop) out.add(Action(Gear.PEDAL, when {
            to.drop == 0 -> "ÉTEINDRE la pédale"
            from.drop == 0 -> "ACTIVER : −${semitones(to.drop)}"
            else -> "Passer de −${semitones(from.drop)} à −${semitones(to.drop)}"
        }))
        return out
    }

    // ---------- Affichage des alertes (réglages communs à tous les titres) ----------

    /** Bulles sur la page du titre ; une page avant le titre ; une page avant, et une après pour tout remettre. */
    const val ON_PAGE = 0
    const val BEFORE = 1
    const val AROUND = 2
    private val MODES = listOf("Sur la page du titre", "Une page avant le titre", "Une page avant et une page après")
    private val MODE_HELP = listOf("Les bulles s'affichent par-dessus la première page du titre.",
        "Une page à part s'affiche avant le titre, puis les paroles. Le retour au standard est rappelé sur le titre d'après.",
        "Une page à part avant le titre, et une autre à la fin pour remettre l'accordage standard et éteindre la pédale. Si le titre d'après demande lui aussi un réglage, seule sa page s'affiche, avec ce qui change.")

    fun mode() = (Store.settings()?.getInt("tune_alert_mode", ON_PAGE) ?: ON_PAGE).coerceIn(ON_PAGE, AROUND)
    fun setMode(m: Int) { Store.settings()?.edit()?.putInt("tune_alert_mode", m)?.apply() }
    fun blink() = Store.settings()?.getBoolean("tune_alert_blink", true) ?: true
    fun setBlink(on: Boolean) { Store.settings()?.edit()?.putBoolean("tune_alert_blink", on)?.apply() }

    /** Temps des bulles en haut de la page avant de passer en miniature (clignotement compris). */
    val SECONDS = listOf(5, 10, 15, 20)
    fun seconds() = Store.settings()?.getInt("tune_alert_s", 5)?.takeIf { it in SECONDS } ?: 5
    fun setSeconds(s: Int) { Store.settings()?.edit()?.putInt("tune_alert_s", s)?.apply() }

    fun alertPanel(ctx: android.content.Context): View = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        val help = ctx.subText().apply { setPadding(ctx.dp(4), ctx.dp(6), ctx.dp(4), ctx.dp(6)) }
        val chips = MODES.map { m -> IconText(ctx).apply { text = m; textSize = 14f; gravity = Gravity.CENTER; setPadding(ctx.dp(12), ctx.dp(10), ctx.dp(12), ctx.dp(10)) } }
        fun paint() {
            chips.forEachIndexed { i, c -> val on = i == mode(); c.background = ctx.chipBackground(on); c.setTextColor(if (on) TEXT_COLOR else SUB_COLOR); c.isSelected = on }
            help.text = MODE_HELP[mode()]
        }
        chips.forEachIndexed { i, c -> c.setOnClickListener { setMode(i); paint() }; addView(c, LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.dp(6) }) }
        paint()
        addView(help)
        addView(ctx.subText().apply { text = "Bulles en haut de la page, avant de passer en miniature en bas à droite :"; setTextColor(TEXT_COLOR); setPadding(ctx.dp(4), ctx.dp(8), ctx.dp(4), ctx.dp(2)) })
        addView(ctx.chips(SECONDS.map { "$it s" }, SECONDS.indexOf(seconds())) { setSeconds(SECONDS[it]) })
        addView(ctx.switchRow("Faire clignoter les alertes 4 fois au début", blink()) { _, on -> setBlink(on) })
    }

    // ---------- Réglage d'un titre ----------

    private fun raw(s: Song): String? = Store.settings()?.let { p -> p.getString(KEY + s.id, null) ?: s.origin?.let { p.getString(KEY + it, null) } }

    private fun parse(raw: String): State? = try {
        val o = JSONObject(raw)
        if (o.optBoolean("keep")) null else {
            val a = o.optJSONArray("strings")
            State(List(6) { (a?.optInt(it) ?: 0).coerceIn(RANGE) }, o.optInt("drop").coerceIn(0, 12))
        }
    } catch (e: Exception) { State() }

    /** Accordage demandé par [s] ; null : il ne demande rien (pause, page d'ambiance…), la guitare reste comme elle est. */
    fun of(s: Song): State? = raw(s).let { r -> if (r != null) parse(r) else if (AmbiancePages.isAmbiance(s)) null else State() }

    /** [state] null : « garder l'accordage d'avant ». */
    fun save(s: Song, state: State?) {
        val e = Store.settings()?.edit() ?: return
        // le standard d'une version de setlist s'écrit : elle ne doit pas reprendre l'accordage de l'original
        if (state != null && state.isDefault && s.origin == null && !AmbiancePages.isAmbiance(s)) e.remove(KEY + s.id)
        else e.putString(KEY + s.id, (if (state == null) JSONObject().put("keep", true)
            else JSONObject().put("strings", JSONArray(state.strings)).put("drop", state.drop)).toString())
        e.apply()
    }

    /** Écrit dans [to] l'accordage de [from] (copie, ou original sur le point de disparaître), sauf s'il a déjà le sien. */
    fun inherit(from: Song, to: Song) {
        val p = Store.settings() ?: return
        if (!p.contains(KEY + to.id)) raw(from)?.let { p.edit().putString(KEY + to.id, it).apply() }
    }

    /** État de la guitare après les titres [before], dans l'ordre : celui du dernier qui demande quelque chose. */
    fun after(before: List<Song?>): State = before.asReversed().firstNotNullOfOrNull { s -> s?.let { of(it) } } ?: State()

    /** Ligne montrée dans une setlist : l'accordage du titre, ou le retour au standard après un titre accordé autrement. */
    fun setlistNote(ids: List<String>, pos: Int): String? {
        val now = ids.getOrNull(pos)?.let { Store.song(it) }?.let { of(it) } ?: return null
        if (!now.isDefault) return label(now)
        return if (after(ids.take(pos).map { Store.song(it) }).isDefault) null else "Retour : " + label(now).lowercase()
    }

    // ---------- Fenêtre de réglage ----------

    fun edit(a: Activity, s: Song, after: () -> Unit) {
        val cur = of(s)
        var keep = cur == null
        val strings = (cur ?: State()).strings.toMutableList()
        var drop = cur?.drop ?: 0
        val redraw = ArrayList<() -> Unit>()
        fun refresh() = redraw.forEach { it() }

        fun title(t: String) = a.subText().apply { text = t; setTextColor(TEXT_COLOR); setPadding(0, a.dp(14), 0, a.dp(6)) }
        fun chip(t: String, on: () -> Boolean, tap: () -> Unit) = IconText(a).apply {
            text = t; textSize = 14f; gravity = Gravity.CENTER; minWidth = a.dp(44)
            setPadding(a.dp(12), a.dp(8), a.dp(12), a.dp(8))
            setOnClickListener { tap(); refresh() }
            redraw.add { background = a.chipBackground(on()); setTextColor(if (on()) TEXT_COLOR else SUB_COLOR); isSelected = on() }
        }
        fun flow(chips: List<View>) = FlowLayout(a).apply { chips.forEach { addView(it) } }

        val guitar = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        guitar.addView(title("🎛 Pédale Drop : descendre de… (demi-tons)"))
        guitar.addView(flow(DROPS.map { n -> chip(when (n) { 0 -> "Éteinte"; 12 -> "Octave"; else -> "$n" }, { drop == n }) { drop = n } }))
        guitar.addView(title("🎸 Accordage de la guitare"))
        guitar.addView(flow(PRESETS.map { (n, v) -> chip(n, { strings == v }) { v.forEachIndexed { i, o -> strings[i] = o } } }))
        guitar.addView(title("Ou corde par corde"))
        STRINGS.forEachIndexed { i, name ->
            fun step(t: String, by: Int) = a.actionButton(t) { strings[i] = (strings[i] + by).coerceIn(RANGE); refresh() }.apply {
                contentDescription = "$name : " + if (by < 0) "plus bas" else "plus haut"
            }
            guitar.addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(TextView(a).apply { text = name; textSize = 16f; setTextColor(TEXT_COLOR) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(step("−", -1), LinearLayout.LayoutParams(a.dp(52), a.dp(44)))
                addView(TextView(a).apply {
                    textSize = 17f; gravity = Gravity.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
                    redraw.add { text = note(i, strings[i]); setTextColor(if (strings[i] == 0) SUB_COLOR else ORANGE) }
                }, LinearLayout.LayoutParams(a.dp(64), -2))
                addView(step("+", 1), LinearLayout.LayoutParams(a.dp(52), a.dp(44)))
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(4) })
        }
        redraw.add { guitar.visibility = if (keep) View.GONE else View.VISIBLE }

        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL; setPadding(a.dp(18), a.dp(8), a.dp(18), a.dp(8))
            addView(flow(listOf(chip("Accorder pour ce titre", { !keep }) { keep = false }, chip("Garder l'accordage d'avant", { keep }) { keep = true })))
            addView(a.subText().apply {
                setPadding(0, a.dp(10), 0, 0)
                redraw.add {
                    text = if (keep) "Pour une pause, une annonce ou un titre sans guitare : rien n'est demandé, et le titre d'après est comparé à celui d'avant."
                        else "En concert : " + label(State(strings.toList(), drop)) + "."
                }
            })
            addView(guitar)
            addView(a.actionButton("⚙ Affichage des alertes…") {
                val p = LinearLayout(a).apply { setPadding(a.dp(16), a.dp(4), a.dp(16), a.dp(4)); addView(alertPanel(a), LinearLayout.LayoutParams(-1, -2)) }
                android.app.AlertDialog.Builder(a).setTitle("Affichage des alertes").setView(android.widget.ScrollView(a).apply { addView(p) }).setPositiveButton("OK", null).show()
            }.apply { minHeight = a.dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(14) })
        }
        refresh()
        a.formDialog("🎸 Accordage de « ${s.title} »", box) { save(s, if (keep) null else State(strings.toList(), drop)); after(); true }
    }

    const val ORANGE = 0xFFFFA726.toInt()
}
