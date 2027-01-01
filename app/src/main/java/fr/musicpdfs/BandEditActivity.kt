package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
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

/** Fiche d'un groupe : photo, logo, nom, membres, remarques, concerts joués. Enregistrement automatique. */
class BandEditActivity : Activity() {
    private lateinit var band: Band
    private lateinit var name: EditText
    private lateinit var notes: EditText
    private lateinit var membersBox: LinearLayout
    private lateinit var eventsBox: LinearLayout
    private lateinit var photoSlot: LinearLayout
    private lateinit var logoSlot: LinearLayout
    private var pendingKind = "photo"
    private lateinit var starRow: LinearLayout
    private lateinit var statusBox: LinearLayout
    private lateinit var statusBanner: TextView
    private lateinit var ratesBox: LinearLayout
    private val linkFields = LinkedHashMap<String, EditText>()
    private lateinit var pitch: EditText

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
                background = roundRect(0xFF2A2A2A.toInt(), 0, 12, 0); clipToOutline = true
            }, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(dp(size), dp(size)))
        addView(subText().apply { text = label; gravity = Gravity.CENTER; setPadding(0, dp(6), 0, 0); textSize = 13f })
        setOnClickListener {
            if (!Store.bandImage(band.id, kind).exists()) pickImage(kind)
            else AlertDialog.Builder(this@BandEditActivity).setTitle(label)
                .setItems(arrayOf("🖼  Changer l'image", "🗑  Retirer l'image")) { _, w ->
                    if (w == 0) pickImage(kind) else { Store.bandImage(band.id, kind).delete(); refreshImages() }
                }.show()
        }
    }

    private fun refreshImages() {
        for ((slot, kind) in listOf(photoSlot to "photo", logoSlot to "logo")) {
            val frame = slot.getChildAt(0) as FrameLayout
            val bmp = ContactImages.thumb(this, Store.bandImage(band.id, kind), if (isPhone) 96 else 120)
            (frame.getChildAt(1) as android.widget.ImageView).apply { setImageBitmap(bmp); visibility = if (bmp == null) View.GONE else View.VISIBLE }
            frame.getChildAt(0).visibility = if (bmp == null) View.VISIBLE else View.INVISIBLE
        }
    }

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
            val ok = ContactImages.save(this, uri, Store.bandImage(band.id, kind))
            runOnUiThread { if (ok) refreshImages() else toast("Image illisible.") }
        }.start()
    }

    override fun onDestroy() {
        super.onDestroy()
        // groupe jamais enregistré (pas de nom) : on ne garde pas ses images
        if (isFinishing && Store.band(band.id) == null) {
            Store.bandImage(band.id, "photo").delete(); Store.bandImage(band.id, "logo").delete()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setupActionBar(true)
        // écran recréé par Android : on retrouve la fiche commencée, sans en ouvrir une deuxième
        val id = savedInstanceState?.getString(EXTRA_ID) ?: intent.getStringExtra(EXTRA_ID)
        savedInstanceState?.getString("kind")?.let { pendingKind = it }
        val existing = Store.band(id)
        band = existing ?: Band(id ?: Store.newId(), "")
        title = if (existing == null) "Nouveau groupe" else band.name

        name = field("Nom du groupe *", band.name, InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        notes = field("Remarques (style, répertoire, matériel, fiche technique…)", band.notes,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply { minLines = 3; setSingleLine(false) }
        membersBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        eventsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        starRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(12), 0, dp(12), 0) }
        for (i in 1..5) starRow.addView(IconText(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
            setPadding(dp(4), 0, dp(4), 0)
            setOnClickListener { if (ensureNamed()) { band.rating = if (band.rating == i) 0 else i; drawStars(); save() } }
        })
        drawStars()
        statusBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        ratesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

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
                photoSlot = imageSlot("photo", "📷", "Photo du groupe")
                logoSlot = imageSlot("logo", "🎸", "Logo du groupe")
                addView(photoSlot, LinearLayout.LayoutParams(0, -2, 1f))
                addView(logoSlot, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(10) })
            })
            addView(section("Nom"))
            addView(name, lp())
            addView(buttonRow(actionButton("✉ Envoyer les infos du groupe", primary = true) { if (ensureNamed()) BandSend.fromBand(this@BandEditActivity, band) }))
            addView(section("Note"))
            addView(starRow)
            addView(section("Statut"))
            addView(statusBox)
            addView(section("Tarifs demandés"))
            addView(ratesBox)
            addView(buttonRow(actionButton("＋ Ajouter une formule") { if (ensureNamed()) editRate(-1) }))
            addView(smallHint("Ex. : « Set 1 h » 200 €, « Set 2 h » 350 €, « Avec sono » +100 €. Elles sont proposées pour le cachet quand ce groupe joue un concert.").apply { gravity = Gravity.START; setPadding(dp(16), 0, dp(16), 0) })
            addView(section("Membres"))
            addView(membersBox)
            addView(buttonRow(actionButton("＋ Ajouter un membre") { if (ensureNamed()) editMember(null) }))
            addView(section("Texte de présentation"))
            pitch = field("Quelques lignes pour présenter le groupe aux organisateurs (style, répertoire, ambiance…)", band.links["pitch"] ?: "",
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_MULTI_LINE).apply { minLines = 3; setSingleLine(false) }
            addView(pitch, lp())
            addView(smallHint("C'est ce texte qui est envoyé avec « Envoyer les infos du groupe ». Les remarques ci-dessous restent privées.").apply { gravity = Gravity.START; setPadding(dp(16), dp(2), dp(16), 0) })
            addView(section("Remarques (privées)"))
            addView(notes, lp())
            addView(section("Contact du groupe"))
            for ((k, label) in Band.CONTACT) {
                val f = field(if (k == "phone") "Téléphone de contact du groupe" else "E-mail de contact du groupe", band.links[k] ?: "",
                    if (k == "phone") InputType.TYPE_CLASS_PHONE else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS)
                linkFields[k] = f
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setGravity(Gravity.CENTER_VERTICAL)
                    addView(f, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(IconText(context).apply {
                        text = if (k == "phone") "📞" else "✉"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setTextColor(TEXT_COLOR)
                        background = buttonBackground(false)
                        helpTip(if (k == "phone") "Appeler" else "Écrire")
                        setOnClickListener {
                            val v = f.text.toString().trim()
                            if (v.isEmpty()) toast("Saisissez d'abord le $label.".lowercase().replaceFirstChar { it.uppercase() })
                            else if (k == "phone") ContactsActivity.dial(this@BandEditActivity, v) else ContactsActivity.mail(this@BandEditActivity, v)
                        }
                    }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(6) })
                }, lp())
            }
            addView(section("Liens"))
            for ((k, label) in Band.LINKS) {
                val f = field("$label (adresse de la page)", band.links[k] ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
                linkFields[k] = f
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setGravity(Gravity.CENTER_VERTICAL)
                    addView(f, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(IconText(context).apply {
                        text = "↗"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f); setTextColor(TEXT_COLOR)
                        background = buttonBackground(false)
                        helpTip("Ouvrir")
                        setOnClickListener { openLink(f.text.toString()) }
                    }, LinearLayout.LayoutParams(dp(46), dp(46)).apply { leftMargin = dp(6) })
                }, lp())
            }
            addView(section("Concerts joués"))
            addView(eventsBox)
            addView(buttonRow(actionButton("＋ Ajouter un concert", primary = true) { if (ensureNamed()) editEvent(null) }))
        }
        intoPanels(content)
        setContentView(ScrollView(this).apply { addView(content) })
        refreshMembers()
        refreshEvents()
        refreshImages()
        refreshStatus()
        refreshRates()
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_poultries_rooster)
        if (::eventsBox.isInitialized) refreshEvents()
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString(EXTRA_ID, band.id); o.putString("kind", pendingKind) }

    override fun onPause() {
        super.onPause()
        save()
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

    private fun ensureNamed(): Boolean {
        if (name.text.toString().isNotBlank()) { save(); return true }
        toast("Saisissez d'abord le nom du groupe."); name.requestFocus(); return false
    }

    /** Enregistre (dès que le nom est rempli). */
    private fun save() {
        val n = name.text.toString().trim()
        if (n.isEmpty()) return
        band.name = n
        band.notes = notes.text.toString().trim()
        for ((k, f) in linkFields) band.links[k] = f.text.toString().trim()
        band.links["pitch"] = pitch.text.toString().trim()
        Store.saveBand(band)
        title = n
    }

    private fun drawStars() {
        for (i in 0 until 5) (starRow.getChildAt(i) as TextView).apply {
            text = if (i < band.rating) "★" else "☆"
            setTextColor(if (i < band.rating) 0xFFFFC107.toInt() else 0xFF777777.toInt())
        }
    }

    private fun openLink(raw: String) {
        val t = raw.trim()
        if (t.isEmpty()) { toast("Saisissez d'abord l'adresse."); return }
        val url = if (t.startsWith("http://") || t.startsWith("https://")) t else "https://$t"
        try { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(url))) }
        catch (e: Exception) { toast("Aucune application pour ouvrir ce lien.") }
    }

    // ---------- Statut ----------

    private fun refreshStatus() {
        statusBanner.visibility = if (band.inactive) View.VISIBLE else View.GONE
        statusBanner.text = "⛔ GROUPE INACTIF" + if (band.inactiveReason.isNotBlank()) "\n" + band.inactiveReason else ""
        statusBox.removeAllViews()
        statusBox.addView(chips(listOf("✅ Actif", "⛔ Inactif"), if (band.inactive) 1 else 0) { i ->
            if (i == 0 && band.inactive) { band.inactive = false; band.inactiveReason = ""; save(); refreshStatus() }
            else if (i == 1 && !band.inactive) askInactive() else refreshStatus()
        })
        statusBox.addView(subText().apply {
            setPadding(dp(16), dp(2), dp(16), dp(2)); textSize = 14f
            if (band.inactive) {
                text = "Motif : " + band.inactiveReason.ifBlank { "non précisé" } + "   ✏ modifier"
                setOnClickListener { askInactive() }
            } else text = "Groupe actif. Choisissez « Inactif » s'il est en pause ou séparé (il reste dans les anciens concerts)."
        })
    }

    private fun askInactive() {
        if (!ensureNamed()) { refreshStatus(); return }
        val reasons = arrayOf("En pause", "Séparé", "Je n'en fais plus partie", "Autre raison…", "Sans préciser")
        AlertDialog.Builder(this).setTitle("Pourquoi ce groupe est inactif ?")
            .setItems(reasons) { _, i ->
                fun close(r: String) { band.inactive = true; band.inactiveReason = r; save(); refreshStatus() }
                when (i) {
                    3 -> askText("Raison", band.inactiveReason, "OK") { close(it.trim()) }
                    4 -> close("")
                    else -> close(reasons[i])
                }
            }.setNegativeButton("Annuler", null)
            .setOnDismissListener { refreshStatus() }
            .show()
    }

    // ---------- Tarifs ----------

    private fun refreshRates() {
        ratesBox.removeAllViews()
        if (band.rates.isEmpty()) ratesBox.addView(smallHint("Aucun tarif noté.").apply { gravity = Gravity.START; setPadding(dp(16), dp(4), dp(16), dp(4)) })
        band.rates.forEachIndexed { i, rt ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(14), dp(8), dp(6), dp(8))
                addView(iconTitle(16f, "💶 " + rt.label.ifBlank { "Formule" }), LinearLayout.LayoutParams(0, -2, 1f))
                addView(titleText(16f).apply { text = rt.amount?.let { Concerts.money(it) } ?: "sur devis"; setTextColor(0xFFFFC107.toInt()); setPadding(dp(8), 0, dp(8), 0) })
                if (i > 0) addView(IconText(context).apply {
                    text = "↑"; gravity = Gravity.CENTER; setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f); setTextColor(0xFFBDBDBD.toInt())
                    helpTip("Monter")
                    setOnClickListener { band.rates.add(i - 1, band.rates.removeAt(i)); save(); refreshRates() }
                }, LinearLayout.LayoutParams(dp(40), dp(40)))
                isClickable = true
                setOnClickListener { editRate(i) }
            }
            ratesBox.addView(cardShell(card, 3))
        }
    }

    private fun editRate(index: Int) {
        val rt = band.rates.getOrNull(index)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        val l = field("Formule (ex : Set 1 h, Set 2 h, Avec sono…)", rt?.label ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val a = field("Montant en € (vide = sur devis)", rt?.amount?.let { if (it == Math.floor(it)) it.toLong().toString() else it.toString() } ?: "",
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL)
        for (f in listOf(l, a)) box.addView(f, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        formDialog(if (rt == null) "Nouveau tarif" else "Tarif", box,
            onDelete = if (rt == null) null else ({ band.rates.remove(rt); save(); refreshRates() })) {
            val label = l.text.toString().trim()
            if (label.isEmpty()) { toast("Donnez un nom à la formule."); false }
            else {
                val amount = a.text.toString().trim().replace(',', '.').replace(" ", "").replace("€", "").replace("+", "").toDoubleOrNull()
                if (rt == null) band.rates.add(BandRate(label, amount)) else { rt.label = label; rt.amount = amount }
                save(); refreshRates(); true
            }
        }
    }

    // ---------- Membres ----------

    private fun refreshMembers() {
        membersBox.removeAllViews()
        if (band.members.isEmpty()) membersBox.addView(smallHint("Aucun membre pour l'instant.").apply { gravity = Gravity.START; setPadding(dp(16), dp(4), dp(16), dp(4)) })
        for (m in band.members) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(14), dp(8), dp(8), dp(8))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(iconTitle(16f, "👤 " + m.name))
                    val sub = listOf(m.instrument.ifBlank { "" }.let { if (it.isNotBlank()) "🎵 $it" else "" }, if (m.phone.isNotBlank()) "📞 ${m.phone}" else "")
                        .filter { it.isNotBlank() }.joinToString("   ")
                    if (sub.isNotBlank()) addView(subText().apply { text = sub; setPadding(0, dp(2), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (m.phone.isNotBlank()) {
                    val bs = if (isPhone) 44 else 50
                    addView(IconText(context).apply {
                        text = "📞"; gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 19f else 22f)
                        background = buttonBackground(false)
                        helpTip("Appeler")
                        setOnClickListener { ContactsActivity.dial(this@BandEditActivity, m.phone) }
                    }, LinearLayout.LayoutParams(dp(bs), dp(bs)).apply { leftMargin = dp(6) })
                    addView(IconText(context).apply {
                        text = "💬"; gravity = Gravity.CENTER
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 19f else 22f)
                        background = buttonBackground(false)
                        helpTip("SMS")
                        setOnClickListener { ContactsActivity.sms(this@BandEditActivity, m.phone) }
                    }, LinearLayout.LayoutParams(dp(bs), dp(bs)).apply { leftMargin = dp(6) })
                }
                isClickable = true
                setOnClickListener { editMember(m) }
            }
            membersBox.addView(cardShell(card, 3))
        }
    }

    private fun editMember(m: BandMember?) {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(8))
        }
        val n = field("Nom *", m?.name ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS)
        val ins = field("Instrument (guitare, chant, batterie…)", m?.instrument ?: "", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES)
        val ph = field("Téléphone", m?.phone ?: "", InputType.TYPE_CLASS_PHONE)
        for (f in listOf(n, ins, ph)) box.addView(f, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        formDialog(if (m == null) "Nouveau membre" else "Membre", box, deleteLabel = "Retirer",
            onDelete = if (m == null) null else ({ confirm("Retirer « ${m.name} » du groupe ?", "Retirer") { band.members.remove(m); save(); refreshMembers() } })) {
            val nn = n.text.toString().trim()
            if (nn.isEmpty()) { toast("Le nom du membre est obligatoire."); false }
            else {
                val mm = m ?: BandMember(nn).also { band.members.add(it) }
                mm.name = nn; mm.instrument = ins.text.toString().trim(); mm.phone = ph.text.toString().trim()
                save(); refreshMembers(); true
            }
        }
    }

    // ---------- Concerts ----------

    private fun refreshEvents() {
        eventsBox.removeAllViews()
        val ev = Store.eventsOfBand(band.id)
        val fees = ev.mapNotNull { it.fee }
        if (ev.isNotEmpty()) eventsBox.addView(iconTitle(16f, "").apply {
            text = "🎤 ${ev.size} concert" + (if (ev.size > 1) "s" else "") +
                if (fees.isNotEmpty()) "   •   💶 total ${Concerts.money(fees.sum())}   •   moyenne ${Concerts.money(fees.average())}" else ""
            setTextColor(0xFFFFC107.toInt()); setPadding(dp(16), dp(2), dp(16), dp(6))
        })
        if (ev.isEmpty()) eventsBox.addView(smallHint("Aucun concert pour ce groupe. Dans un concert (Agenda ou Contacts), choisissez « 🎸 Groupe(s) », ou ajoutez-en un ici.").apply { gravity = Gravity.START; setPadding(dp(16), dp(4), dp(16), dp(4)) })
        for (e in ev) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(iconTitle(16f, "").apply {
                    text = (if (e.date > Concerts.today()) "📅 " else "🎤 ") + ContactsActivity.displayDate(e.date) +
                        (if (e.time.isNotBlank()) " à ${e.time}" else "") + " — " + Concerts.title(e)
                })
                Concerts.details(e).takeIf { it.isNotBlank() }?.let { d -> addView(subText().apply { text = d; setPadding(0, dp(3), 0, 0) }) }
                Concerts.feeLine(e).takeIf { it.isNotBlank() }?.let { f -> addView(subText().apply { text = f; setTextColor(0xFFFFC107.toInt()); setPadding(0, dp(3), 0, 0) }) }
                if (e.notes.isNotBlank()) addView(subText().apply { text = e.notes; setPadding(0, dp(4), 0, 0) })
                isClickable = true
                setOnClickListener { editEvent(e) }
            }
            eventsBox.addView(cardShell(card, 3))
        }
    }

    private fun editEvent(e: ContactEvent?) = Concerts.edit(this, e, null, band.id) { refreshEvents() }

    // ---------- Menu ----------

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menu.add(0, 2, 0, "Envoyer les infos").setIcon(icon(R.drawable.ic_share)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, 1, 0, "Supprimer").setIcon(icon(R.drawable.ic_trash)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { finish(); return true }
            2 -> { if (ensureNamed()) BandSend.fromBand(this, band); return true }
            1 -> {
                if (Store.band(band.id) == null) { name.setText(""); finish(); return true }
                confirm("Supprimer le groupe « ${band.name} » ? Ses concerts restent dans l'Agenda.", "Supprimer") {
                    Store.deleteBand(band.id); name.setText(""); finish()
                }
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        const val EXTRA_ID = "band_id"
        private const val REQ_IMAGE = 52
    }
}
