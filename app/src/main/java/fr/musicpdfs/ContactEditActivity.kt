package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.os.Bundle
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Calendar
import java.util.Locale

/** Fiche d'un contact : coordonnées, note en étoiles, remarques, concerts faits. Enregistrement automatique. */
class ContactEditActivity : Activity() {
    private lateinit var contact: Contact
    private var isNew = false
    private lateinit var name: EditText
    private lateinit var organisation: EditText
    private lateinit var phone: EditText
    private lateinit var email: EditText
    private lateinit var address: EditText
    private lateinit var messengerField: EditText
    private lateinit var usualFee: EditText
    private lateinit var notes: EditText
    private lateinit var starRow: LinearLayout
    private lateinit var eventsBox: LinearLayout
    private var rating = 0
    private lateinit var followupText: TextView
    private lateinit var photoSlot: LinearLayout
    private lateinit var logoSlot: LinearLayout
    private lateinit var statusBanner: TextView
    private lateinit var statusBox: LinearLayout

    /** Case d'image : appui = choisir une image ; si déjà présente, choix Changer / Retirer. */
    private fun imageSlot(kind: String, icon: String, label: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setGravity(Gravity.CENTER_HORIZONTAL)
        setPadding(dp(8), dp(10), dp(8), dp(10))
        background = cardBackground()
        isClickable = true
        val size = if (isPhone) 96 else 120
        addView(FrameLayout(context).apply {
            addView(IconText(context).apply {
                text = icon; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 40f)
                background = roundRect(0xFF2A2A2A.toInt(), 0xFF3A3A3A.toInt(), 12, 1)
            }, FrameLayout.LayoutParams(-1, -1))
            addView(android.widget.ImageView(context).apply {
                scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                background = roundRect(0xFF2A2A2A.toInt(), 0, if (kind == "photo") size / 2 else 12, 0); clipToOutline = true
            }, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(dp(size), dp(size)))
        addView(subText().apply { text = label; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0); textSize = 13f })
        setOnClickListener {
            if (!Store.contactImage(contact.id, kind).exists()) pickImage(kind)
            else AlertDialog.Builder(this@ContactEditActivity).setTitle(label)
                .setItems(arrayOf("🖼  Changer l'image", "🗑  Retirer l'image")) { _, w ->
                    if (w == 0) pickImage(kind) else { Store.contactImage(contact.id, kind).delete(); refreshImages() }
                }.show()
        }
    }

    private fun refreshImages() {
        for ((slot, kind) in listOf(photoSlot to "photo", logoSlot to "logo")) {
            val frame = slot.getChildAt(0) as FrameLayout
            val bmp = ContactImages.thumb(this, Store.contactImage(contact.id, kind), if (isPhone) 96 else 120)
            (frame.getChildAt(1) as android.widget.ImageView).apply { setImageBitmap(bmp); visibility = if (bmp == null) View.GONE else View.VISIBLE }
            frame.getChildAt(0).visibility = if (bmp == null) View.VISIBLE else View.INVISIBLE
        }
    }

    private var pendingKind = "photo"

    private fun pickImage(kind: String) {
        pendingKind = kind
        val i = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("image/*").showAllStorage()
        try { startActivityForResult(i, REQ_IMAGE) } catch (e: Exception) { toast("Aucune application pour choisir une image.") }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_IMAGE || resultCode != RESULT_OK || uri == null) return
        val kind = pendingKind
        Thread {
            val ok = ContactImages.save(this, uri, Store.contactImage(contact.id, kind))
            runOnUiThread { if (ok) refreshImages() else toast("Image illisible.") }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        // contact jamais enregistré (pas de nom) : on ne garde pas ses images
        if (isFinishing && Store.contact(contact.id) == null) {
            Store.contactImage(contact.id, "photo").delete(); Store.contactImage(contact.id, "logo").delete()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setupActionBar(true)
        // écran recréé par Android : on retrouve la fiche commencée, sans en ouvrir une deuxième
        val id = savedInstanceState?.getString(EXTRA_ID) ?: intent.getStringExtra(EXTRA_ID)
        savedInstanceState?.getString("kind")?.let { pendingKind = it }
        val existing = Store.contact(id)
        isNew = existing == null
        contact = existing ?: Contact(id ?: Store.newId(), "")
        rating = contact.rating
        title = if (isNew) "Nouveau contact" else ContactsActivity.headline(contact)

        name = field("Nom du contact *", contact.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        organisation = field("Organisation, salle, festival…", contact.organisation, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        phone = field("Téléphone", contact.phone, InputType.TYPE_CLASS_PHONE)
        email = field("E-mail", contact.email, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
        usualFee = field("Cachet habituel ici (ex : 250 € ou 200 à 300 €)", contact.usualFee, InputType.TYPE_CLASS_TEXT)
        messengerField = field("Messenger : nom d'utilisateur ou lien du profil Facebook", contact.messenger, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        address = field("Adresse / ville", contact.address, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE)
        notes = field("Remarques (accueil, cachet, son, conditions…)", contact.notes,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply { minLines = 3; setSingleLine(false) }
        address.setSingleLine(false)

        starRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), 0, dp(12), 0) }
        for (i in 1..5) starRow.addView(IconText(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { rating = if (rating == i) 0 else i; drawStars(); save() }
        })
        drawStars()

        eventsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, dp(40))
            statusBanner = IconText(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); setTypeface(android.graphics.Typeface.DEFAULT_BOLD)
                setTextColor(0xFFFFFFFF.toInt()); gravity = Gravity.CENTER
                setPadding(dp(14), dp(12), dp(14), dp(12))
                background = roundRect(0xFF616161.toInt(), 0, 10, 0)
            }
            addView(statusBanner, lp())
            addView(section("Photos"))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(dp(12), dp(4), dp(12), 0)
                photoSlot = imageSlot("photo", "👤", "Photo de la personne")
                logoSlot = imageSlot("logo", "🏛", "Logo du lieu / de l'organisation")
                addView(photoSlot, LinearLayout.LayoutParams(0, -2, 1f))
                addView(logoSlot, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
            })
            addView(section("Coordonnées"))
            addView(organisation, lp()); addView(name, lp()); addView(phone, lp()); addView(email, lp()); addView(messengerField, lp()); addView(address, lp())
            val bCall = smallAction("📞", "Appeler") { if (need(phone, "un téléphone")) ContactsActivity.dial(this@ContactEditActivity, phone.text.toString()) }
            val bSms = smallAction("💬", "SMS") { if (need(phone, "un téléphone")) ContactsActivity.sms(this@ContactEditActivity, phone.text.toString()) }
            val bMsg = smallAction("💭", "Messenger") { if (need(messengerField, "le nom Messenger")) ContactsActivity.messenger(this@ContactEditActivity, messengerField.text.toString()) }
            val bMail = smallAction("✉", "E-mail") { if (need(email, "un e-mail")) ContactsActivity.mail(this@ContactEditActivity, email.text.toString()) }
            val bMap = smallAction("📍", "Plan") { if (need(address, "une adresse")) ContactsActivity.map(this@ContactEditActivity, address.text.toString()) }
            val bBand = smallAction("🎸", "Infos groupe") { if (ensureNamed()) BandSend.fromContact(this@ContactEditActivity, contact) }
            if (isPhone) {
                addView(buttonRow(bCall, bSms, bMsg))
                addView(buttonRow(bMail, bMap, bBand).apply { setPadding(dp(10), dp(4), dp(10), dp(4)) })
            } else addView(buttonRow(bCall, bSms, bMsg, bMail, bMap, bBand))
            addView(section("Cachet habituel"))
            addView(usualFee, lp())
            addView(smallHint("Ce qu'on est payé en général dans ce lieu, pour avoir une idée. Il pré-remplit le cachet des nouveaux concerts. Le cachet moyen réel est calculé plus bas, avec les concerts.").apply { gravity = Gravity.START; setPadding(dp(16), dp(2), dp(16), 0) })
            addView(section("Note"))
            addView(starRow)
            addView(smallHint("Appuyez sur une étoile pour noter, sur la même pour effacer.").apply { gravity = Gravity.START; setPadding(dp(16), 0, dp(16), 0) })
            addView(section("Chance d'être programmé"))
            addView(android.widget.HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                addView(chips(listOf("Non précisé", "🟢 Sûr", "🔵 Possible", "🟠 Difficile", "🔴 Jamais pris"),
                    1 + Concerts.CHANCES.indexOfFirst { it.first == contact.chance }) { i ->
                    contact.chance = if (i == 0) "" else Concerts.CHANCES[i - 1].first; save()
                })
            })
            addView(smallHint("Sûr : ils nous prennent à chaque fois • Possible : on peut être pris • Difficile : rarement • Jamais pris : pas encore réussi.").apply { gravity = Gravity.START; setPadding(dp(16), 0, dp(16), 0) })
            addView(section("Remarques"))
            addView(notes, lp())
            addView(section("Statut"))
            statusBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(statusBox)
            addView(section("Relance"))
            followupText = subText().apply { setPadding(dp(16), dp(2), dp(16), dp(2)); textSize = 15f }
            addView(followupText)
            addView(buttonRow(
                actionButton("✅ Relancé aujourd'hui") { contactedToday() },
                actionButton("🗓 Programmer") { planFollowup() }
            ))
            addView(section("Concerts"))
            addView(eventsBox)
            addView(buttonRow(actionButton("＋ Ajouter un concert", primary = true) { if (ensureNamed()) editEvent(null) }))
        }
        intoPanels(content)
        setContentView(ScrollView(this).apply { addView(content) })
        refreshEvents()
        refreshImages()
        refreshStatus()
    }

    private fun refreshStatus() {
        statusBanner.visibility = if (contact.inactive) View.VISIBLE else View.GONE
        statusBanner.text = "⛔ CONTACT INACTIF" + if (contact.inactiveReason.isNotBlank()) "\n" + contact.inactiveReason else ""
        // sélecteur : état actuel (Actif par défaut) ; Clôturé demande le motif
        statusBox.removeAllViews()
        statusBox.addView(chips(listOf("✅ Actif", "⛔ Clôturé"), if (contact.inactive) 1 else 0) { i ->
            if (i == 0 && contact.inactive) setActive()
            else if (i == 1 && !contact.inactive) askClose() else refreshStatus()
        })
        statusBox.addView(subText().apply {
            setPadding(dp(16), dp(2), dp(16), dp(2)); textSize = 14f
            if (contact.inactive) {
                text = "Motif : " + contact.inactiveReason.ifBlank { "non précisé" } + "   ✏ modifier"
                setOnClickListener { askClose() }
            } else text = "Contact actif. Choisissez « Clôturé » si le lieu a fermé ou n'organise plus de concerts."
        })
        if (::followupText.isInitialized) refreshFollowup()
    }

    /** Clôturer / réactiver : un contact inactif reste visible (grisé, en bas de liste) mais n'est plus relancé. */
    private fun setActive() {
        contact.inactive = false; contact.inactiveReason = ""; save(); refreshStatus()
    }

    private fun askClose() {
        if (!ensureNamed()) { refreshStatus(); return }
        val reasons = arrayOf("Lieu / entreprise fermé(e)", "Ne fait plus de concerts", "Plus de contact avec cette personne", "Autre raison…", "Sans préciser")
        AlertDialog.Builder(this).setTitle("Pourquoi clôturer ce contact ?")
            .setItems(reasons) { _, i ->
                fun close(r: String) { contact.inactive = true; contact.inactiveReason = r; contact.followup = ""; save(); refreshStatus() }
                when (i) {
                    3 -> askText("Raison", contact.inactiveReason, "Clôturer") { close(it.trim()) }
                    4 -> close("")
                    else -> close(reasons[i])
                }
            }.setNegativeButton("Annuler", null)
            .setOnCancelListener { refreshStatus() }
            .setOnDismissListener { refreshStatus() }
            .show()
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_poultries_rooster)
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString(EXTRA_ID, contact.id); o.putString("kind", pendingKind) }

    override fun onPause() {
        super.onPause()
        save()
    }

    /** Petit bouton icône + texte sur deux lignes (les 4 boutons ont la même hauteur). */
    private fun smallAction(icon: String, label: String, onClick: () -> Unit) = actionButton("$icon\n$label", onClick = onClick).apply {
        setMaxLines(2); ellipsize = null
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 13f else 15f)
        setLineSpacing(0f, 1.05f)
    }

    private fun lp() = LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(12); rightMargin = dp(12); topMargin = dp(6) }

    private fun section(t: String) = sectionTitle(t)

    private fun field(hintText: String, value: String, type: Int) = EditText(this).apply {
        hint = hintText
        setText(value)
        inputType = type
        setTextColor(TEXT_COLOR)
        setHintTextColor(0xFF8A8A8A.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
        background = fieldBackground()
        setPadding(dp(14), dp(12), dp(14), dp(12))
    }

    private fun drawStars() {
        for (i in 0 until 5) (starRow.getChildAt(i) as TextView).apply {
            text = if (i < rating) "★" else "☆"
            setTextColor(if (i < rating) 0xFFFFC107.toInt() else 0xFF777777.toInt())
        }
    }

    private fun need(f: EditText, what: String): Boolean {
        if (f.text.toString().isNotBlank()) return true
        toast("Saisissez d'abord $what."); f.requestFocus(); return false
    }

    private fun ensureNamed(): Boolean {
        if (name.text.toString().isNotBlank()) { save(); return true }
        toast("Saisissez d'abord le nom du contact."); name.requestFocus(); return false
    }

    /** Enregistre (dès que le nom est rempli). */
    private fun save() {
        val n = name.text.toString().trim()
        if (n.isEmpty()) return
        contact.name = n
        contact.organisation = organisation.text.toString().trim()
        contact.phone = phone.text.toString().trim()
        contact.email = email.text.toString().trim()
        contact.address = address.text.toString().trim()
        contact.messenger = messengerField.text.toString().trim()
        contact.usualFee = usualFee.text.toString().trim()
        contact.notes = notes.text.toString().trim()
        contact.rating = rating
        Store.saveContact(contact)
        isNew = false
        title = ContactsActivity.headline(contact)
    }

    // ---------- Concerts ----------

    private fun refreshEvents() {
        eventsBox.removeAllViews()
        val ev = Store.eventsOf(contact.id)
        Store.averageFee(contact.id)?.let { (avg, n) ->
            val total = ev.mapNotNull { it.fee }.sum()
            eventsBox.addView(iconTitle(16f, "").apply {
                text = "💶 Cachet moyen : ${Concerts.money(avg)}   (sur $n concert${if (n > 1) "s" else ""}, total ${Concerts.money(total)})"
                setTextColor(0xFFFFC107.toInt()); setPadding(dp(16), dp(2), dp(16), dp(6))
            })
        }
        if (::followupText.isInitialized) refreshFollowup()
        if (ev.isEmpty()) eventsBox.addView(smallHint("Aucun concert noté pour l'instant.").apply { gravity = Gravity.START; setPadding(dp(16), dp(4), dp(16), dp(4)) })
        for (e in ev) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(iconTitle(16f, "").apply {
                    text = (if (e.date > Concerts.today()) "📅 " else "🎤 ") + ContactsActivity.displayDate(e.date) +
                        (if (e.time.isNotBlank()) " à ${e.time}" else "") + if (e.place.isNotBlank()) " — ${e.place}" else ""
                })
                Store.setlist(e.setlistId)?.let { sl -> addView(subText().apply { text = "🎵 " + sl.name; setPadding(0, dp(3), 0, 0) }) }
                Concerts.feeLine(e).takeIf { it.isNotBlank() }?.let { f -> addView(subText().apply { text = f; setTextColor(0xFFFFC107.toInt()); setPadding(0, dp(3), 0, 0) }) }
                if (e.notes.isNotBlank()) addView(subText().apply { text = e.notes; setPadding(0, dp(4), 0, 0) })
                isClickable = true
                setOnClickListener { editEvent(e) }
            }
            eventsBox.addView(cardShell(card, 3))
        }
    }

    private fun editEvent(e: ContactEvent?) = Concerts.edit(this, e, contact.id) { refreshEvents() }

    // ---------- Relance ----------

    private fun refreshFollowup() {
        val reason = Concerts.followupReason(this, contact)
        val last = Concerts.lastActivity(contact)
        followupText.text = when {
            contact.inactive -> "⛔ Contact inactif : pas de relance."
            reason != null -> "🔔 À relancer : $reason"
            contact.followup.isNotBlank() -> "🗓 Relance prévue le ${ContactsActivity.displayDate(contact.followup)}"
            last.isNotBlank() -> "✅ Dernier échange ou concert : ${ContactsActivity.displayDate(last)}"
            else -> "Pas encore d'échange noté."
        }
        followupText.setTextColor(if (reason != null) RED else TEXT_COLOR)
    }

    private fun contactedToday() {
        if (!ensureNamed()) return
        contact.lastContact = Concerts.today(); contact.followup = ""
        Store.saveContact(contact); refreshFollowup(); toast("Noté : relancé aujourd'hui.")
    }

    private fun planFollowup() {
        if (!ensureNamed()) return
        val cal = java.util.Calendar.getInstance().apply { add(java.util.Calendar.MONTH, 1) }
        DatePickerDialog(this, { _, y, m, d ->
            contact.followup = String.format(Locale.US, "%04d-%02d-%02d", y, m + 1, d)
            Store.saveContact(contact); refreshFollowup()
            AlertDialog.Builder(this).setMessage("Ajouter aussi un rappel « Relancer ${contact.name} » dans votre agenda (Google Agenda) ?")
                .setPositiveButton("Oui") { _, _ -> Concerts.reminderToCalendar(this, contact, contact.followup) }
                .setNegativeButton("Non", null).show()
        }, cal.get(java.util.Calendar.YEAR), cal.get(java.util.Calendar.MONTH), cal.get(java.util.Calendar.DAY_OF_MONTH)).apply {
            if (contact.followup.isNotBlank()) setButton(android.content.DialogInterface.BUTTON_NEUTRAL, "Annuler la relance") { _, _ ->
                contact.followup = ""; Store.saveContact(contact); refreshFollowup()
            }
        }.show()
    }

    // ---------- Menu ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 2, 0, "Partager").setIcon(icon(R.drawable.ic_share)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 1, 0, "Supprimer").setIcon(icon(R.drawable.ic_trash)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { finish(); return true }
            2 -> {
                save()
                if (Store.contact(contact.id) == null) toast("Saisissez d'abord le nom du contact.")
                else ContactsActivity.share(this, listOf(contact))
                return true
            }
            1 -> {
                if (Store.contact(contact.id) == null) { name.setText(""); finish(); return true }
                confirm("Supprimer « ${contact.name} » ? Ses concerts restent dans l'Agenda.", "Supprimer") {
                    Store.deleteContact(contact.id); name.setText(""); finish()
                }
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_ID = "contact_id"
        private const val REQ_IMAGE = 51
    }
}
