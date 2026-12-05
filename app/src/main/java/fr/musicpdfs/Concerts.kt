package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.text.InputType
import android.util.TypedValue
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Concerts (agenda + historique des contacts) : saisie, cachets, paiement, Google Agenda, relances. */
object Concerts {
    val PAYMENTS = listOf(
        "Main à la main (espèces)", "GUSO", "Facture / association", "Chèque", "Virement",
        "Au chapeau", "Gratuit / bénévole", "Autre"
    )

    fun today(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun isoOf(cal: Calendar) = String.format(Locale.US, "%04d-%02d-%02d", cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH))

    fun money(v: Double): String =
        if (v == Math.floor(v)) String.format(Locale.FRANCE, "%,.0f €", v) else String.format(Locale.FRANCE, "%,.2f €", v)

    /** Premier nombre d'un texte de cachet (« 200 à 300 € » -> 200), pour pré-remplir un concert. */
    fun firstAmount(text: String): String =
        Regex("\\d+(?:[.,]\\d+)?").find(text.replace(" ", "").replace("\u00a0", ""))?.value?.replace(',', '.') ?: ""

    /** Titre d'un concert : le contact, sinon le lieu. */
    /** Titre d'un concert : l'organisation / salle du contact, sinon son nom, sinon le lieu. */
    fun title(e: ContactEvent): String =
        Store.contact(e.contactId)?.let { ContactsActivity.headline(it) }?.takeIf { it.isNotBlank() } ?: e.place.ifBlank { "Concert" }

    /** « 21:00 • Captain Pub • Setlist du 5 déc. » */
    fun details(e: ContactEvent): String = listOfNotNull(
        e.time.ifBlank { null },
        Store.contact(e.contactId)?.takeIf { it.organisation.isNotBlank() && it.name.isNotBlank() }?.let { "👤 " + it.name },
        e.place.ifBlank { null }?.takeIf { it != title(e) },
        Store.setlist(e.setlistId)?.let { "🎵 " + it.name },
        bandNames(e).ifBlank { null }?.let { "🎸 " + it }
    ).joinToString("  •  ")

    /** « Les Zicos + Duo Manu » */
    fun bandNames(e: ContactEvent): String = e.bandIds.mapNotNull { Store.band(it)?.name }.joinToString(" + ")

    /** « 💶 250 € • GUSO » */
    fun feeLine(e: ContactEvent): String = listOfNotNull(
        e.fee?.let { "💶 " + money(it) }, e.payment.ifBlank { null }
    ).joinToString("  •  ")

    // ---------- Saisie ----------

    /**
     * Fenêtre de saisie d'un concert. [contactId] pré-remplit le contact (nouveau concert depuis une fiche).
     * [onDone] est appelé après enregistrement ou suppression.
     */
    fun edit(a: Activity, e: ContactEvent?, contactId: String?, bandId: String? = null, onDone: () -> Unit) {
        val cal = Calendar.getInstance()
        var date = e?.date ?: isoOf(cal)
        var time = e?.time ?: ""
        var cId = e?.contactId ?: contactId ?: ""
        var slId = e?.setlistId ?: ""
        var payment = e?.payment ?: ""
        val bIds = (e?.bandIds?.toMutableList() ?: (if (bandId != null) mutableListOf(bandId) else mutableListOf()))

        fun btn(onClick: () -> Unit) = a.actionButton("") { onClick() }.apply {
            setMaxLines(2); ellipsize = null; setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        }
        val dateBtn = btn {}
        val timeBtn = btn {}
        val contactBtn = btn {}
        val setlistBtn = btn {}
        val payBtn = btn {}
        val bandBtn = btn {}
        val place = field(a, "Lieu (salle, ville, événement)", e?.place ?: Store.contact(cId)?.let { it.organisation.ifBlank { it.address } } ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val fee = field(a, "Cachet en € (ex : 250)", e?.fee?.let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() }
                ?: Store.contact(cId)?.let { firstAmount(it.usualFee) } ?: "",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        val notes = field(a, "Remarques (public, ambiance, son…)", e?.notes ?: "",
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply { minLines = 2; setSingleLine(false) }

        fun refresh() {
            dateBtn.text = "📅  " + ContactsActivity.displayDate(date)
            timeBtn.text = "🕗  " + time.ifBlank { "Heure (facultatif)" }
            contactBtn.text = "👥  " + (Store.contact(cId)?.name ?: "Contact : aucun")
            setlistBtn.text = "🎵  " + (Store.setlist(slId)?.name ?: "Setlist : aucune")
            payBtn.text = "💳  " + payment.ifBlank { "Mode de paiement" }
            bandBtn.text = "🎸  " + (bIds.mapNotNull { Store.band(it)?.name }.joinToString(" + ").ifBlank { "Groupe(s) : aucun" })
        }
        dateBtn.setOnClickListener {
            val p = date.split("-").mapNotNull { it.toIntOrNull() }
            DatePickerDialog(a, { _, y, m, d -> date = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d); refresh() },
                p.getOrElse(0) { cal.get(Calendar.YEAR) }, p.getOrElse(1) { cal.get(Calendar.MONTH) + 1 } - 1, p.getOrElse(2) { cal.get(Calendar.DAY_OF_MONTH) }).show()
        }
        timeBtn.setOnClickListener {
            val p = time.split(":").mapNotNull { it.toIntOrNull() }
            val d = TimePickerDialog(a, { _, h, m -> time = String.format(Locale.US, "%02d:%02d", h, m); refresh() },
                p.getOrElse(0) { 21 }, p.getOrElse(1) { 0 }, true)
            d.setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Sans heure") { _, _ -> time = ""; refresh() }
            d.show()
        }
        contactBtn.setOnClickListener {
            val list = Store.contacts.sortedBy { ContactsActivity.headline(it).lowercase() }
            AlertDialog.Builder(a).setTitle("Contact / organisateur")
                .setItems((listOf("— Aucun —") + list.map { if (it.organisation.isNotBlank()) it.organisation + " — " + it.name else it.name }).toTypedArray()) { _, i ->
                    cId = if (i == 0) "" else list[i - 1].id
                    if (place.text.isBlank()) Store.contact(cId)?.let { place.setText(it.organisation.ifBlank { it.address }) }
                    if (fee.text.isBlank()) Store.contact(cId)?.let { fee.setText(firstAmount(it.usualFee)) }
                    refresh()
                }.show()
        }
        setlistBtn.setOnClickListener {
            val list = Store.setlists
            AlertDialog.Builder(a).setTitle("Setlist jouée")
                .setItems((listOf("— Aucune —") + list.map { it.name }).toTypedArray()) { _, i -> slId = if (i == 0) "" else list[i - 1].id; refresh() }.show()
        }
        /** Propose un cachet d'après les tarifs des groupes choisis. */
        fun proposeRate() {
            val rates = bIds.mapNotNull { Store.band(it) }.flatMap { b -> b.rates.filter { it.amount != null }.map { b to it } }
            if (rates.isEmpty()) return
            val multi = bIds.size > 1
            AlertDialog.Builder(a).setTitle("Cachet : reprendre un tarif ?")
                .setItems(rates.map { (b, r) -> (if (multi) b.name + " – " else "") + r.label + " : " + money(r.amount!!) }.toTypedArray()) { _, i ->
                    val v = rates[i].second.amount!!
                    fee.setText(if (v == Math.floor(v)) v.toLong().toString() else v.toString())
                }.setNegativeButton("Non merci", null).show()
        }
        fee.setOnLongClickListener { proposeRate(); true }
        bandBtn.setOnClickListener {
            val list = Store.bands.sortedWith(compareBy<Band> { it.inactive }.thenBy { it.name.lowercase() })
            if (list.isEmpty()) { a.toast("Aucun groupe : créez-en un dans le module 🎸 Groupes."); return@setOnClickListener }
            val checked = BooleanArray(list.size) { list[it].id in bIds }
            AlertDialog.Builder(a).setTitle("Quel(s) groupe(s) a joué ?")
                .setMultiChoiceItems(list.map { it.name + if (it.inactive) "  (inactif)" else "" }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
                .setPositiveButton("OK") { _, _ ->
                    bIds.removeAll { id -> list.any { it.id == id } }
                    list.forEachIndexed { i, b -> if (checked[i]) bIds.add(b.id) }
                    refresh()
                    if (fee.text.isBlank()) proposeRate()
                }.setNegativeButton("Annuler", null).show()
        }
        payBtn.setOnClickListener {
            AlertDialog.Builder(a).setTitle("Comment avez-vous été payés ?")
                .setItems((listOf("— Non précisé —") + PAYMENTS).toTypedArray()) { _, i ->
                    if (i == 0) { payment = ""; refresh() }
                    else if (PAYMENTS[i - 1] == "Autre") a.askText("Mode de paiement", "", "OK") { payment = it; refresh() }
                    else { payment = PAYMENTS[i - 1]; refresh() }
                }.show()
        }
        refresh()

        val box = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(16), a.dp(8), a.dp(16), a.dp(8))
            fun add(v: android.view.View) = addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(6) })
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(dateBtn, LinearLayout.LayoutParams(0, -1, 1.3f))
                addView(timeBtn, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = a.dp(6) })
            })
            add(contactBtn); add(place); add(bandBtn); add(setlistBtn)
            addView(LinearLayout(a).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(fee, LinearLayout.LayoutParams(0, -1, 1f))
                addView(payBtn, LinearLayout.LayoutParams(0, -1, 1.3f).apply { leftMargin = a.dp(6) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = a.dp(6) })
            add(notes)
        }
        a.formDialog(if (e == null) "Nouveau concert" else "Concert", box,
            onDelete = if (e == null) null else ({ a.confirm("Supprimer ce concert ?", "Supprimer") { Store.deleteEvent(e.id); onDone() } })) {
            val ev = e ?: ContactEvent(Store.newId(), cId, date, "", "")
            ev.contactId = cId; ev.date = date; ev.time = time; ev.setlistId = slId; ev.payment = payment
            ev.bandIds = bIds.filter { Store.band(it) != null }.toMutableList()
            ev.place = place.text.toString().trim(); ev.notes = notes.text.toString().trim()
            ev.fee = fee.text.toString().trim().replace(',', '.').replace(" ", "").replace("€", "").toDoubleOrNull()
            Store.saveEvent(ev)
            onDone()
            true
        }
    }

    private fun field(a: Activity, hintText: String, value: String, type: Int) = EditText(a).apply {
        hint = hintText; setText(value); inputType = type
        setTextColor(TEXT_COLOR); setHintTextColor(0xFF8A8A8A.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        background = a.roundRect(0xFF1E1E1E.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
        setPadding(a.dp(12), a.dp(10), a.dp(12), a.dp(10))
    }

    // ---------- Google Agenda (ou tout autre agenda installé) ----------

    /** Ouvre l'agenda du téléphone (Google Agenda) avec le concert pré-rempli : il suffit d'enregistrer. */
    fun addToCalendar(a: Activity, e: ContactEvent) {
        val c = Store.contact(e.contactId)
        val p = e.date.split("-").mapNotNull { it.toIntOrNull() }
        if (p.size < 3) return
        val t = e.time.split(":").mapNotNull { it.toIntOrNull() }
        val begin = Calendar.getInstance().apply {
            set(p[0], p[1] - 1, p[2], t.getOrElse(0) { 0 }, t.getOrElse(1) { 0 }, 0)
        }
        val desc = listOfNotNull(
            c?.let { "Contact : ${it.name}" + if (it.phone.isNotBlank()) " (${it.phone})" else "" },
            bandNames(e).ifBlank { null }?.let { "Groupe(s) : $it" },
            Store.setlist(e.setlistId)?.let { "Setlist : ${it.name}" },
            e.fee?.let { "Cachet : ${money(it)}" + if (e.payment.isNotBlank()) " (${e.payment})" else "" },
            e.notes.ifBlank { null }
        ).joinToString("\n")
        val i = Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, "🎤 Concert – " + title(e))
            .putExtra(android.provider.CalendarContract.Events.EVENT_LOCATION, e.place.ifBlank { c?.address ?: "" })
            .putExtra(android.provider.CalendarContract.Events.DESCRIPTION, desc)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin.timeInMillis)
        if (e.time.isBlank()) i.putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, true)
        else i.putExtra(android.provider.CalendarContract.EXTRA_EVENT_END_TIME, begin.timeInMillis + 2 * 3600_000L)
        try { a.startActivity(i) } catch (ex: Exception) { a.toast("Aucune application d'agenda installée.") }
    }

    /** Rappel « Relancer X » dans l'agenda du téléphone, à la date choisie (journée entière). */
    fun reminderToCalendar(a: Activity, c: Contact, iso: String) {
        val p = iso.split("-").mapNotNull { it.toIntOrNull() }
        if (p.size < 3) return
        val begin = Calendar.getInstance().apply { set(p[0], p[1] - 1, p[2], 9, 0, 0) }
        val i = Intent(Intent.ACTION_INSERT).setData(android.provider.CalendarContract.Events.CONTENT_URI)
            .putExtra(android.provider.CalendarContract.Events.TITLE, "🔔 Relancer " + c.name)
            .putExtra(android.provider.CalendarContract.Events.DESCRIPTION, listOf(c.organisation, c.phone, c.email).filter { it.isNotBlank() }.joinToString("\n"))
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_BEGIN_TIME, begin.timeInMillis)
            .putExtra(android.provider.CalendarContract.EXTRA_EVENT_ALL_DAY, true)
        try { a.startActivity(i) } catch (ex: Exception) { a.toast("Aucune application d'agenda installée.") }
    }

    // ---------- Chance d'être programmé ----------

    /** (clé, libellé, couleur) */
    val CHANCES = listOf(
        Triple("sure", "Sûr", 0xFF2E7D32.toInt()),
        Triple("possible", "Possible", 0xFF1565C0.toInt()),
        Triple("hard", "Difficile", 0xFFEF6C00.toInt()),
        Triple("never", "Jamais pris", 0xFFC62828.toInt())
    )
    fun chanceLabel(key: String) = CHANCES.firstOrNull { it.first == key }?.second ?: ""
    fun chanceColor(key: String) = CHANCES.firstOrNull { it.first == key }?.third ?: 0xFF555555.toInt()

    /** Badge coloré « Sûr », « Possible »… (texte blanc sur fond de couleur). */
    fun chanceBadge(key: String): CharSequence {
        val l = chanceLabel(key)
        if (l.isEmpty()) return ""
        return android.text.SpannableString(" $l ").apply {
            setSpan(android.text.style.BackgroundColorSpan(chanceColor(key)), 0, length, 0)
            setSpan(android.text.style.ForegroundColorSpan(0xFFFFFFFF.toInt()), 0, length, 0)
            setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
        }
    }

    /** Badge gris « INACTIF ». */
    fun inactiveBadge(): CharSequence = android.text.SpannableString(" ⛔ INACTIF ").apply {
        setSpan(android.text.style.BackgroundColorSpan(0xFF616161.toInt()), 0, length, 0)
        setSpan(android.text.style.ForegroundColorSpan(0xFFFFFFFF.toInt()), 0, length, 0)
        setSpan(android.text.style.StyleSpan(android.graphics.Typeface.BOLD), 0, length, 0)
    }

    // ---------- Relances ----------

    /** Délai (en mois) sans concert ni échange avant de proposer une relance ; 0 = jamais. */
    fun followupMonths(ctx: android.content.Context) =
        ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).getInt("followup_months", 6)

    fun setFollowupMonths(ctx: android.content.Context, m: Int) =
        ctx.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE).edit().putInt("followup_months", m).apply()

    /** Dernière activité avec ce contact : dernier concert passé ou dernier échange noté. */
    fun lastActivity(c: Contact): String {
        val t = today()
        val lastConcert = Store.eventsOf(c.id).map { it.date }.filter { it <= t }.maxOrNull() ?: ""
        return maxOf(lastConcert, c.lastContact)
    }

    /** Raison de relancer ce contact, ou null. */
    fun followupReason(ctx: android.content.Context, c: Contact): String? {
        if (c.inactive) return null // contact clôturé : plus de relance
        val t = today()
        if (c.followup.isNotBlank()) return if (c.followup <= t) "relance prévue le ${ContactsActivity.displayDate(c.followup)}" else null
        val months = followupMonths(ctx)
        if (months <= 0) return null
        if (Store.eventsOf(c.id).any { it.date > t }) return null // un concert est déjà prévu
        val last = lastActivity(c).ifBlank { return null }
        val limit = Calendar.getInstance().apply { add(Calendar.MONTH, -months) }
        return if (last <= isoOf(limit)) "rien depuis le ${ContactsActivity.displayDate(last)}" else null
    }

    fun dueCount(ctx: android.content.Context) = Store.contacts.count { followupReason(ctx, it) != null }
}
