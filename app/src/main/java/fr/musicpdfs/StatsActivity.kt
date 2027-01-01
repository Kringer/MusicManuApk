package fr.musicpdfs

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.MenuItem
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.DateFormatSymbols
import java.util.Calendar
import java.util.Locale

/** Module Statistiques : concerts, cachets, groupes, lieux, paiements, titres joués. Filtre par année et par groupe. */
class StatsActivity : Activity() {
    private var year = ""        // "" = toutes les années
    private var bandId = ""      // "" = tous les groupes, "-" = sans groupe
    private lateinit var body: LinearLayout
    private lateinit var filters: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        title = "Statistiques"
        setupActionBar(true)
        filters = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 0, 0, dp(40)) }
        setContentView(BottomNav.under(this, ScrollView(this).apply {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(filters)
                addView(body)
            })
        }, BottomNav.MORE))
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_poultries_hand)
        buildFilters()
        refresh()
    }

    private fun buildFilters() {
        filters.removeAllViews()
        val years = Store.contactEvents.map { it.date.take(4) }.filter { it.length == 4 }.distinct().sortedDescending()
        if (year.isNotEmpty() && year !in years) year = ""
        filters.addView(scrollChips("Année :", listOf("Toutes") + years, if (year.isEmpty()) 0 else years.indexOf(year) + 1) { i ->
            year = if (i == 0) "" else years[i - 1]; refresh()
        })
        val bands = Store.bands.sortedBy { it.name.lowercase() }
        if (bands.isNotEmpty()) {
            if (bandId.isNotEmpty() && bandId != "-" && Store.band(bandId) == null) bandId = ""
            val sel = when (bandId) { "" -> 0; "-" -> bands.size + 1; else -> bands.indexOfFirst { it.id == bandId } + 1 }
            filters.addView(scrollChips("Groupe :", listOf("Tous") + bands.map { "🎸 " + it.name } + "Sans groupe", sel) { i ->
                bandId = when (i) { 0 -> ""; bands.size + 1 -> "-"; else -> bands[i - 1].id }; refresh()
            })
        }
    }

    private fun scrollChips(label: String, labels: List<String>, sel: Int, onChange: (Int) -> Unit) =
        HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(10), dp(2), dp(10), 0)
                addView(smallHint(label).apply { setPadding(dp(2), 0, dp(6), 0) })
                addView(chips(labels, sel) { onChange(it) }.apply { setPadding(0, dp(4), 0, dp(4)) })
            })
        }

    private fun events(): List<ContactEvent> = Store.contactEvents.filter { e ->
        (year.isEmpty() || e.date.startsWith(year)) &&
            when (bandId) { "" -> true; "-" -> e.bandIds.none { Store.band(it) != null }; else -> bandId in e.bandIds }
    }

    private fun venue(e: ContactEvent): String {
        val c = Store.contact(e.contactId)
        return when {
            c != null -> c.name + if (c.organisation.isNotBlank() && c.organisation != c.name) " (${c.organisation})" else ""
            e.place.isNotBlank() -> e.place
            else -> "Lieu non précisé"
        }
    }

    private fun refresh() {
        body.removeAllViews()
        val ev = events()
        val t = Concerts.today()
        if (ev.isEmpty()) {
            body.addView(hint("Aucun concert pour ce choix.\n\nLes statistiques sont calculées à partir des concerts de l'Agenda (date, lieu, groupe(s), cachet, paiement, setlist)."))
            return
        }
        val past = ev.filter { it.date <= t }
        val future = ev.filter { it.date > t }
        val fees = ev.mapNotNull { it.fee }
        val pastFees = past.mapNotNull { it.fee }

        // ---- Résumé ----
        section("Résumé")
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), 0, dp(8), 0) }
        tiles.addView(tile("${past.size}", "concert" + (if (past.size > 1) "s" else "") + " joué" + (if (past.size > 1) "s" else "")), LinearLayout.LayoutParams(0, -1, 1f))
        tiles.addView(tile("${future.size}", "à venir"), LinearLayout.LayoutParams(0, -1, 1f))
        tiles.addView(tile(Concerts.money(pastFees.sum()), "cachets encaissés"), LinearLayout.LayoutParams(0, -1, 1f))
        if (!isPhone) tiles.addView(tile(if (fees.isEmpty()) "—" else Concerts.money(fees.average()), "cachet moyen"), LinearLayout.LayoutParams(0, -1, 1f))
        body.addView(tiles)
        line(listOfNotNull(
            if (isPhone && fees.isNotEmpty()) "Cachet moyen : ${Concerts.money(fees.average())}" else null,
            fees.maxOrNull()?.let { mx -> "Plus gros cachet : ${Concerts.money(mx)} (${ev.first { it.fee == mx }.let { venue(it) }})" },
            if (future.mapNotNull { it.fee }.isNotEmpty()) "Cachets prévus (à venir) : ${Concerts.money(future.mapNotNull { it.fee }.sum())}" else null,
            if (ev.size > fees.size) "${ev.size - fees.size} concert(s) sans cachet renseigné" else null,
            "Lieux différents : ${ev.map { venue(it) }.distinct().size}"
        ).joinToString("\n"))

        // ---- Par groupe ----
        if (Store.bands.isNotEmpty() && bandId.isEmpty()) {
            section("Par groupe")
            val rows = Store.bands.map { b -> b.name to ev.filter { b.id in it.bandIds } }.filter { it.second.isNotEmpty() }.toMutableList()
            val none = ev.filter { e -> e.bandIds.none { Store.band(it) != null } }
            if (none.isNotEmpty()) rows.add("Sans groupe" to none)
            groupBars(rows.sortedByDescending { it.second.size }, "🎸 ")
        }

        // ---- Par lieu ----
        section("Par lieu / organisateur")
        val byVenue = ev.groupBy { venue(it) }.toList().sortedWith(compareByDescending<Pair<String, List<ContactEvent>>> { it.second.size }.thenByDescending { it.second.mapNotNull { e -> e.fee }.sum() })
        groupBars(byVenue.take(15), "📍 ", showLast = true)
        if (byVenue.size > 15) line("… et ${byVenue.size - 15} autre(s) lieu(x).")

        // ---- Par année ou par mois ----
        if (year.isEmpty()) {
            section("Par année")
            groupBars(ev.groupBy { it.date.take(4) }.toList().sortedByDescending { it.first }, "📅 ")
        } else {
            section("Par mois ($year)")
            val months = DateFormatSymbols(Locale.FRENCH).months
            val byMonth = ev.groupBy { it.date.substring(5, 7).toIntOrNull() ?: 0 }
            val max = byMonth.values.maxOfOrNull { it.size } ?: 1
            for (m in 1..12) {
                val l = byMonth[m] ?: emptyList()
                shortBar(months[m - 1].replaceFirstChar { it.uppercase() }, l.size, max,
                    "${l.size}" + (l.mapNotNull { it.fee }.takeIf { it.isNotEmpty() }?.let { "  •  " + Concerts.money(it.sum()) } ?: ""))
            }
        }

        // ---- Jours de la semaine ----
        section("Jours de la semaine")
        val days = DateFormatSymbols(Locale.FRENCH).weekdays
        val byDay = ev.groupBy { e ->
            val p = e.date.split("-").mapNotNull { it.toIntOrNull() }
            if (p.size < 3) 0 else Calendar.getInstance().apply { set(p[0], p[1] - 1, p[2]) }.get(Calendar.DAY_OF_WEEK)
        }
        val dMax = byDay.filterKeys { it > 0 }.values.maxOfOrNull { it.size } ?: 1
        for (d in listOf(Calendar.MONDAY, Calendar.TUESDAY, Calendar.WEDNESDAY, Calendar.THURSDAY, Calendar.FRIDAY, Calendar.SATURDAY, Calendar.SUNDAY)) {
            val n = byDay[d]?.size ?: 0
            shortBar(days[d].replaceFirstChar { it.uppercase() }, n, dMax, "$n")
        }

        // ---- Paiements ----
        val withPay = ev.filter { it.payment.isNotBlank() || it.fee != null }
        if (withPay.isNotEmpty()) {
            section("Modes de paiement")
            groupBars(withPay.groupBy { it.payment.ifBlank { "Non précisé" } }.toList().sortedByDescending { it.second.size }, "💳 ")
        }

        // ---- Titres les plus joués ----
        val played = HashMap<String, Int>()
        for (e in past) Store.setlist(e.setlistId)?.songIds?.mapNotNull { Store.song(it) }?.filter { !AmbiancePages.isAmbiance(it) }?.map { it.title }?.distinct()?.forEach { played[it] = (played[it] ?: 0) + 1 }
        section("Titres les plus joués")
        if (played.isEmpty()) line("Choisissez la setlist jouée dans chaque concert pour voir ici les titres les plus joués.")
        else {
            val top = played.toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first.lowercase() }).take(20)
            val mx = top.first().second
            top.forEachIndexed { i, (title, n) -> bar("${i + 1}. $title", n, mx, "$n fois") }
            val sl = past.mapNotNull { Store.setlist(it.setlistId) }.groupBy { it.id }.values.maxByOrNull { it.size }
            if (sl != null) line("Setlist la plus utilisée : « ${sl.first().name} » (${sl.size} concert${if (sl.size > 1) "s" else ""})")
        }

        // ---- Contacts ----
        if (year.isEmpty() && bandId.isEmpty() && Store.contacts.isNotEmpty()) {
            section("Contacts")
            val act = Store.contacts.filter { !it.inactive }
            val parts = Concerts.CHANCES.map { (k, l, _) -> "$l : ${act.count { it.chance == k }}" }
            line("${act.size} actif(s), ${Store.contacts.size - act.size} inactif(s)\n" + parts.joinToString("  •  ") +
                "\nJamais joué chez : ${act.count { c -> Store.eventsOf(c.id).isEmpty() }} contact(s) actif(s)")
        }
        intoPanels(body)
    }

    // ---------- Affichage ----------

    private fun section(t: String) = body.addView(sectionTitle(t))

    private fun line(t: String) = body.addView(subText().apply { text = t; textSize = 15f; setPadding(dp(16), dp(4), dp(16), dp(4)) })

    private fun tile(value: String, label: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setGravity(Gravity.CENTER)
        setPadding(dp(6), dp(12), dp(6), dp(12))
        background = cardBackground()
        addView(TextView(context).apply {
            text = value; gravity = Gravity.CENTER; setTextColor(0xFFFFC107.toInt()); setTypeface(Typeface.DEFAULT_BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 20f else 26f); maxLines = 1
        })
        addView(subText().apply { text = label; gravity = Gravity.CENTER; textSize = 12f })
    }.also { it.layoutParams = LinearLayout.LayoutParams(0, -1, 1f) }.let { v ->
        LinearLayout(this).apply { setPadding(dp(4), dp(4), dp(4), dp(4)); addView(v, LinearLayout.LayoutParams(-1, -1)) }
    }

    /** Une ligne par groupe : libellé, barre, « N concerts • total • moyenne ». */
    private fun groupBars(rows: List<Pair<String, List<ContactEvent>>>, icon: String, showLast: Boolean = false) {
        val max = rows.maxOfOrNull { it.second.size } ?: 1; val today = Concerts.today()
        for ((label, l) in rows) {
            val f = l.mapNotNull { it.fee }
            val value = "${l.size} concert" + (if (l.size > 1) "s" else "") +
                (if (f.isNotEmpty()) "  •  💶 ${Concerts.money(f.sum())}  •  moy. ${Concerts.money(f.average())}" else "") +
                (if (!showLast) "" else l.filter { it.date <= today }.maxOfOrNull { it.date }?.let { "  •  dernier : " + ContactsActivity.displayDate(it) }
                    ?: ("  •  prochain : " + ContactsActivity.displayDate(l.minOf { it.date })))
            bar(icon + label, l.size, max, value)
        }
    }

    /** Mois ou jour : tout sur une ligne. */
    private fun shortBar(label: String, n: Int, max: Int, value: String) {
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setGravity(Gravity.CENTER_VERTICAL)
            setPadding(dp(16), dp(4), dp(16), dp(4))
            addView(subText().apply { text = label; maxLines = 1; if (n > 0) setTextColor(TEXT_COLOR) }, LinearLayout.LayoutParams(0, -2, 0.27f))
            val frac = if (max <= 0) 0f else n.toFloat() / max
            addView(LinearLayout(context).apply {
                background = roundRect(0xFF20242C.toInt(), 0, 4, 0)
                addView(View(context).apply { background = barFill() }, LinearLayout.LayoutParams(0, dp(10), frac.coerceAtLeast(0.001f)))
                addView(View(context), LinearLayout.LayoutParams(0, dp(10), (1f - frac).coerceAtLeast(0.001f)))
            }, LinearLayout.LayoutParams(0, -2, 0.41f))
            addView(subText().apply { text = value; textSize = 13f; gravity = Gravity.END }, LinearLayout.LayoutParams(0, -2, 0.32f))
        })
    }

    private fun barFill() = roundRect(0xFFFF6B60.toInt(), 0, 4, 0, 0xFFB71C1C.toInt())

    /** Libellé, puis une barre proportionnelle et la valeur. */
    private fun bar(label: String, n: Int, max: Int, value: String) {
        body.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(5), dp(16), dp(5))
            addView(iconTitle(15f, label))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                val frac = if (max <= 0) 0f else n.toFloat() / max
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(View(context).apply { background = barFill() }, LinearLayout.LayoutParams(0, dp(12), frac.coerceAtLeast(0.001f)))
                    addView(View(context), LinearLayout.LayoutParams(0, dp(12), (1f - frac).coerceAtLeast(0.001f)))
                }, LinearLayout.LayoutParams(0, -2, 0.45f))
                addView(subText().apply { text = value; textSize = 13f; setPadding(dp(8), 0, 0, 0) }, LinearLayout.LayoutParams(0, -2, 0.55f))
            })
        })
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        addNewAndHelpMenu(menu, null)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_HELP) { showHelp("Statistiques", listOf(
            "Tout est calculé à partir des concerts (module Concerts, fiches contacts et groupes).",
            "Filtres en haut : une année, un groupe ou « sans groupe ».",
            "Cachets encaissés = concerts passés ; les cachets prévus des concerts à venir sont indiqués à part.",
            "Titres les plus joués : choisissez la setlist jouée dans chaque concert.")); return true }
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}
