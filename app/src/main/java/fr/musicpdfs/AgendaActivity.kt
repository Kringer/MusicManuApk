package fr.musicpdfs

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Locale

/** Module Agenda : tous les concerts (à venir, puis passés), liés aux contacts et aux setlists. */
class AgendaActivity : Activity() {
    private class Row(val event: ContactEvent?, val header: String? = null)

    private lateinit var adapter: SimpleAdapter<Row>
    private lateinit var list: ListView
    private var rows: List<Row> = emptyList()
    private var query = ""
    private lateinit var summary: TextView
    private var period = 0          // 0 tous, 1 à venir, 2 passés, 3+ = années
    private var years: List<String> = emptyList()
    private var bandFilter = ""     // "" tous, "-" sans groupe, sinon id
    private var payFilter = ""      // "" tous, "-" non précisé, sinon mode
    private var feeFilter = 0       // 0 tous, 1 avec cachet, 2 sans cachet
    private lateinit var periodBox: LinearLayout
    private lateinit var bandBtn: android.widget.Button
    private lateinit var payBtn: android.widget.Button
    private lateinit var feeBtn: android.widget.Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        title = "Concerts"
        setupActionBar(true)
        adapter = SimpleAdapter({ rows }) { convert, r, _ -> if (r.header != null) header(r.header) else row(convert, r.event!!) }
        list = styledList()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> rows[pos].event?.let { e -> Concerts.edit(this, e, null) { refresh() } } }
        val empty = hint("Aucun concert.\n\n« ＋ Nouveau » en haut pour en ajouter un : date, heure, lieu, contact, setlist, cachet…")
        list.emptyView = empty
        summary = smallHint("").apply { setTextColor(0xFFFFC107.toInt()) }
        setContentView(BottomNav.under(this, LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(padded(searchBox("Rechercher (lieu, contact, groupe, setlist, paiement, remarques, date…)") { q -> query = q; refresh() }))
            periodBox = LinearLayout(context)
            addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(periodBox) })
            bandBtn = actionButton("") { chooseBand() }
            payBtn = actionButton("") { choosePayment() }
            feeBtn = actionButton("") { feeFilter = (feeFilter + 1) % 3; refresh() }
            for (b in listOf(bandBtn, payBtn, feeBtn)) { b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f); b.minHeight = dp(38) }
            addView(buttonRow(bandBtn, payBtn, feeBtn).apply { setPadding(dp(10), dp(2), dp(10), dp(2)) })
            addView(summary)
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }, BottomNav.CONCERTS))
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_fireking)
        refresh()
    }

    private fun buildPeriods() {
        val ys = Store.contactEvents.map { it.date.take(4) }.filter { it.length == 4 }.distinct().sortedDescending()
        if (ys != years || periodBox.childCount == 0) {
            val old = if (period >= 3) years.getOrNull(period - 3) else null
            years = ys
            if (old != null) period = (years.indexOf(old).takeIf { it >= 0 } ?: -3) + 3
            periodBox.removeAllViews()
            periodBox.addView(chips(listOf("Tous", "À venir", "Passés") + years, period) { period = it; refresh() })
        }
    }

    private fun chooseBand() {
        val bands = Store.bands.sortedBy { it.name.lowercase() }
        val labels = listOf("Tous les groupes") + bands.map { "🎸 " + it.name } + "Sans groupe"
        android.app.AlertDialog.Builder(this).setTitle("Groupe")
            .setItems(labels.toTypedArray()) { _, i ->
                bandFilter = when (i) { 0 -> ""; labels.size - 1 -> "-"; else -> bands[i - 1].id }; refresh()
            }.show()
    }

    private fun choosePayment() {
        val modes = (Concerts.PAYMENTS.filter { it != "Autre" } + Store.contactEvents.map { it.payment }.filter { it.isNotBlank() }).distinct()
        val labels = listOf("Tous les paiements") + modes + "Non précisé"
        android.app.AlertDialog.Builder(this).setTitle("Mode de paiement")
            .setItems(labels.toTypedArray()) { _, i ->
                payFilter = when (i) { 0 -> ""; labels.size - 1 -> "-"; else -> modes[i - 1] }; refresh()
            }.show()
    }

    private fun refresh() {
        buildPeriods()
        val t = Concerts.today()
        if (bandFilter.isNotEmpty() && bandFilter != "-" && Store.band(bandFilter) == null) bandFilter = ""
        bandBtn.text = when (bandFilter) { "" -> "🎸 Groupe ▾"; "-" -> "🎸 Sans groupe"; else -> "🎸 " + Store.band(bandFilter)!!.name }
        payBtn.text = when (payFilter) { "" -> "💳 Paiement ▾"; "-" -> "💳 Non précisé"; else -> "💳 $payFilter" }
        feeBtn.text = when (feeFilter) { 1 -> "💶 Avec cachet"; 2 -> "💶 Sans cachet"; else -> "💶 Cachet ▾" }
        val all = Store.contactEvents.filter {
            matches(listOf(it.place, it.notes, it.payment, Concerts.title(it), Store.setlist(it.setlistId)?.name ?: "",
                Store.contact(it.contactId)?.organisation ?: "", Concerts.bandNames(it),
                ContactsActivity.displayDate(it.date), it.date).joinToString(" "), query)
        }.filter {
            when (period) { 0 -> true; 1 -> it.date >= t; 2 -> it.date < t; else -> it.date.startsWith(years.getOrElse(period - 3) { "" }) }
        }.filter {
            when (bandFilter) { "" -> true; "-" -> it.bandIds.none { b -> Store.band(b) != null }; else -> bandFilter in it.bandIds }
        }.filter {
            when (payFilter) { "" -> true; "-" -> it.payment.isBlank(); else -> it.payment == payFilter }
        }.filter {
            when (feeFilter) { 1 -> it.fee != null; 2 -> it.fee == null; else -> true }
        }
        val upcoming = all.filter { it.date >= t }.sortedWith(compareBy({ it.date }, { it.time }))
        val past = all.filter { it.date < t }.sortedWith(compareByDescending<ContactEvent> { it.date }.thenByDescending { it.time })
        val out = ArrayList<Row>()
        if (upcoming.isNotEmpty()) { out.add(Row(null, "À venir  (${upcoming.size})")); upcoming.forEach { out.add(Row(it)) } }
        if (past.isNotEmpty()) { out.add(Row(null, "Passés  (${past.size})")); past.forEach { out.add(Row(it)) } }
        rows = out
        val fees = all.mapNotNull { it.fee }
        val filtered = all.size != Store.contactEvents.size
        summary.text = (if (filtered) "🔎 ${all.size} concert(s) trouvé(s)" else "${all.size} concert(s)") +
            (if (fees.isNotEmpty()) "  •  cachets : ${Concerts.money(fees.sum())}  •  moyenne : ${Concerts.money(fees.average())}" else "") +
            ""
        title = "Concerts (${Store.contactEvents.size})"
        adapter.notifyDataSetChanged()
    }

    private fun header(text: String) = titleText(17f).apply {
        this.text = text; setTextColor(RED); setPadding(dp(18), dp(14), dp(18), dp(4))
    }

    private fun row(convert: View?, e: ContactEvent): View {
        val shell = (convert as? FrameLayout)?.takeIf { it.tag == "event" } ?: run {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(10), dp(10), dp(8), dp(10))
                addView(LinearLayout(context).apply {               // 0 : date (jour / mois)
                    orientation = LinearLayout.VERTICAL
                    setGravity(Gravity.CENTER)
                    background = roundRect(RED_TINT, RED, 10, 1)
                    addView(TextView(context).apply { setTextColor(TEXT_COLOR); setTypeface(Typeface.DEFAULT_BOLD); setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f); gravity = Gravity.CENTER })
                    addView(TextView(context).apply { setTextColor(TEXT_COLOR); setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f); gravity = Gravity.CENTER })
                }, LinearLayout.LayoutParams(dp(58), dp(62)).apply { rightMargin = dp(12) })
                addView(LinearLayout(context).apply {               // 1 : textes
                    orientation = LinearLayout.VERTICAL
                    addView(titleText(17f))
                    addView(subText())
                    addView(subText().apply { setTextColor(0xFFFFC107.toInt()) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(TextView(context).apply {                   // 2 : Google Agenda
                    text = "📅"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                    background = roundRect(0xFF262626.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
                    helpTip("Ajouter à Google Agenda")
                }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(6) })
            }
            cardShell(card, 4).apply { tag = "event" }
        }
        val card = shell.getChildAt(0) as LinearLayout
        val d = try { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(e.date) } catch (ex: Exception) { null }
        val dateBox = card.getChildAt(0) as LinearLayout
        (dateBox.getChildAt(0) as TextView).text = d?.let { SimpleDateFormat("d", Locale.FRENCH).format(it) } ?: "?"
        (dateBox.getChildAt(1) as TextView).text = d?.let { SimpleDateFormat("MMM yy", Locale.FRENCH).format(it) } ?: e.date
        val texts = card.getChildAt(1) as LinearLayout
        (texts.getChildAt(0) as TextView).text = Concerts.title(e)
        val det = Concerts.details(e)
        (texts.getChildAt(1) as TextView).apply { text = det; visibility = if (det.isEmpty()) View.GONE else View.VISIBLE }
        val fee = Concerts.feeLine(e)
        (texts.getChildAt(2) as TextView).apply { text = fee; visibility = if (fee.isEmpty()) View.GONE else View.VISIBLE }
        card.getChildAt(2).setOnClickListener { Concerts.addToCalendar(this, e) }
        return shell
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        addNewAndHelpMenu(menu, if (isPhone) "＋ Nouveau" else "＋ Nouveau concert")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_NEW) { Concerts.edit(this, null, null) { refresh() }; return true }
        if (item.itemId == MENU_HELP) { showHelp("Concerts", listOf(
            "« ＋ Nouveau » en haut : ajouter un concert (date, heure, contact, lieu, groupe(s), setlist, cachet, paiement).",
            "Appui sur un concert : le modifier ou le supprimer.  📅 : l'ajouter à Google Agenda.",
            "Recherche : lieu, contact, organisation, groupe, setlist, paiement, remarques, date.",
            "Filtres : Tous / À venir / Passés / année, 🎸 groupe, 💳 paiement, 💶 avec ou sans cachet.",
            "La ligne jaune donne le nombre de concerts trouvés, le total et la moyenne des cachets.")); return true }
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}
