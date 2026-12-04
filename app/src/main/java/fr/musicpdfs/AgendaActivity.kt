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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        title = "Agenda des concerts"
        setupActionBar(true)
        adapter = SimpleAdapter({ rows }) { convert, r, _ -> if (r.header != null) header(r.header) else row(convert, r.event!!) }
        list = styledList()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> rows[pos].event?.let { e -> Concerts.edit(this, e, null) { refresh() } } }
        val empty = hint("Aucun concert.\n\n« Nouveau concert » pour en ajouter un : date, heure, lieu, contact, setlist, cachet…")
        list.emptyView = empty
        summary = smallHint("").apply { setTextColor(0xFFFFC107.toInt()) }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(buttonRow(actionButton("＋ Nouveau concert", primary = true) { Concerts.edit(this@AgendaActivity, null, null) { refresh() } }))
            addView(padded(searchBox("Rechercher (lieu, contact, setlist, remarques…)") { q -> query = q; refresh() }))
            addView(summary)
            addView(smallHint("Appui : modifier  •  📅 : ajouter à Google Agenda"))
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        })
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_fireking)
        refresh()
    }

    private fun refresh() {
        val t = Concerts.today()
        val all = Store.contactEvents.filter {
            matches(listOf(it.place, it.notes, it.payment, Concerts.title(it), Store.setlist(it.setlistId)?.name ?: "",
                ContactsActivity.displayDate(it.date)).joinToString(" "), query)
        }
        val upcoming = all.filter { it.date >= t }.sortedWith(compareBy({ it.date }, { it.time }))
        val past = all.filter { it.date < t }.sortedWith(compareByDescending<ContactEvent> { it.date }.thenByDescending { it.time })
        val out = ArrayList<Row>()
        if (upcoming.isNotEmpty()) { out.add(Row(null, "À venir  (${upcoming.size})")); upcoming.forEach { out.add(Row(it)) } }
        if (past.isNotEmpty()) { out.add(Row(null, "Passés  (${past.size})")); past.forEach { out.add(Row(it)) } }
        rows = out
        val year = t.substring(0, 4)
        val thisYear = Store.contactEvents.filter { it.date.startsWith(year) && it.date <= t }
        val fees = thisYear.mapNotNull { it.fee }
        summary.text = "$year : ${thisYear.size} concert(s) joué(s)" + if (fees.isNotEmpty()) "  •  cachets : ${Concerts.money(fees.sum())}" else ""
        title = "Agenda (${Store.contactEvents.size})"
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

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}
