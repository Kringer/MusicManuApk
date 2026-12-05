package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.Intent
import android.net.Uri

/**
 * « Envoyer les infos du groupe » : une fiche de présentation propre (texte), envoyée par e-mail
 * (avec la photo et le logo en pièces jointes), par SMS ou par une autre application.
 */
object BandSend {
    private val PARTS = listOf("Texte de présentation", "Membres et instruments", "Téléphones des membres", "Tarifs", "Derniers concerts", "Photo et logo (e-mail)", "Contact et liens (téléphone, e-mail, Facebook…)")

    /** Depuis la fiche d'un groupe : 1) quoi mettre, 2) comment l'envoyer, 3) à qui (facultatif). */
    fun fromBand(a: Activity, b: Band) = chooseParts(a, b, null)

    /** Depuis la fiche d'un contact : choisir le groupe (s'il y en a plusieurs) ; le destinataire est ce contact. */
    fun fromContact(a: Activity, c: Contact) {
        val bands = Store.bands.filter { !it.inactive }.sortedBy { it.name.lowercase() }.ifEmpty { Store.bands.sortedBy { it.name.lowercase() } }
        when {
            bands.isEmpty() -> a.toast("Aucun groupe : créez-en un dans le module 🎸 Groupes.")
            bands.size == 1 -> chooseParts(a, bands[0], c)
            else -> AlertDialog.Builder(a).setTitle("Quel groupe présenter ?")
                .setItems(bands.map { "🎸 " + it.name }.toTypedArray()) { _, i -> chooseParts(a, bands[i], c) }
                .setNegativeButton("Annuler", null).show()
        }
    }

    /** Étape 1 : que mettre dans le message. */
    private fun chooseParts(a: Activity, b: Band, to: Contact?) {
        // tarifs et téléphones personnels des membres : décochés par défaut (on ne les envoie que si on le décide)
        val checked = BooleanArray(PARTS.size) { it != 2 && it != 3 }
        AlertDialog.Builder(a).setTitle("Que mettre dans le message ?")
            .setMultiChoiceItems(PARTS.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Suivant") { _, _ -> chooseFormat(a, b, to, PARTS.filterIndexed { i, _ -> checked[i] }.toSet()) }
            .setNegativeButton("Annuler", null).show()
    }

    /** Étape 2 : comment l'envoyer. */
    private fun chooseFormat(a: Activity, b: Band, to: Contact?, parts: Set<String>) {
        val opts = listOf("✉  E-mail", "💬  SMS", "📤  Autre application (WhatsApp, Messenger…)")
        AlertDialog.Builder(a).setTitle("Comment l'envoyer ?")
            .setItems(opts.toTypedArray()) { _, i ->
                val text = text(b, to, parts)
                val img = PARTS[5] in parts
                when (i) {
                    0 -> if (to != null && to.email.isNotBlank()) mail(a, b, to.email, text, img)
                         else chooseRecipient(a, true) { dest, c -> mail(a, b, dest, if (c != null && to == null) text(b, c, parts) else text, img) }
                    1 -> if (to != null && to.phone.isNotBlank()) sms(a, to.phone, text)
                         else chooseRecipient(a, false) { dest, c -> sms(a, dest, if (c != null && to == null) text(b, c, parts) else text) }
                    else -> other(a, b, text, img)
                }
            }.setNegativeButton("Annuler", null).show()
    }

    /** Étape 3 (facultative) : à qui ? Saisir librement, choisir un contact, ou plus tard dans l'appli d'envoi. */
    private fun chooseRecipient(a: Activity, email: Boolean, go: (String, Contact?) -> Unit) {
        val list = Store.contacts.filter { !it.inactive && (if (email) it.email.isNotBlank() else it.phone.isNotBlank()) }
            .sortedBy { ContactsActivity.headline(it).lowercase() }
        val labels = listOf(
            if (email) "⏭  Choisir plus tard (dans l'appli mail)" else "⏭  Choisir plus tard (dans l'appli SMS)",
            if (email) "⌨  Saisir une adresse e-mail…" else "⌨  Saisir un numéro de téléphone…"
        ) + list.map { (if (it.organisation.isNotBlank()) it.organisation + " — " + it.name else it.name) + "  (" + (if (email) it.email else it.phone) + ")" }
        AlertDialog.Builder(a).setTitle("À qui ?")
            .setItems(labels.toTypedArray()) { _, i ->
                when (i) {
                    0 -> go("", null)
                    1 -> {
                        val f = android.widget.EditText(a).apply {
                            inputType = if (email) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                                        else android.text.InputType.TYPE_CLASS_PHONE
                            hint = if (email) "adresse@exemple.fr" else "06 12 34 56 78"
                            setTextColor(TEXT_COLOR)
                        }
                        AlertDialog.Builder(a).setTitle(if (email) "Adresse e-mail" else "Numéro de téléphone")
                            .setView(android.widget.FrameLayout(a).apply { setPadding(a.dp(20), a.dp(8), a.dp(20), 0); addView(f) })
                            .setPositiveButton("Envoyer") { _, _ -> go(f.text.toString().trim(), null) }
                            .setNegativeButton("Annuler", null).show()
                    }
                    else -> list[i - 2].let { c -> go(if (email) c.email else c.phone, c) }
                }
            }.setNegativeButton("Annuler", null).show()
    }

    /** Fiche texte du groupe. */
    fun text(b: Band, to: Contact?, parts: Set<String>): String = buildString {
        val hello = to?.name?.takeIf { it.isNotBlank() }?.let { "Bonjour ${it.substringBefore(' ')}," } ?: "Bonjour,"
        append(hello).append("\n\n")
        append("Voici quelques informations sur ").append(b.name).append(".\n")
        // uniquement le texte de présentation (jamais les remarques internes, la note ou le statut)
        val pitch = b.links["pitch"]?.trim().orEmpty()
        if (PARTS[0] in parts && pitch.isNotEmpty()) append("\n").append(pitch).append("\n")
        if (PARTS[1] in parts && b.members.isNotEmpty()) {
            append("\n🎸 ").append(b.name.uppercase()).append(" — ").append(b.members.size).append(" musicien").append(if (b.members.size > 1) "s" else "").append("\n")
            for (m in b.members) {
                append("• ").append(m.name)
                if (m.instrument.isNotBlank()) append(" : ").append(m.instrument)
                if (PARTS[2] in parts && m.phone.isNotBlank()) append("  (").append(m.phone).append(")")
                append("\n")
            }
        }
        if (PARTS[3] in parts && b.rates.isNotEmpty()) {
            append("\n💶 Tarifs\n")
            for (r in b.rates) append("• ").append(r.label).append(" : ").append(r.amount?.let { Concerts.money(it) } ?: "sur devis").append("\n")
        }
        if (PARTS[4] in parts) {
            // les plus récents d'abord, 6 lieux au maximum, toujours suivis de « … »
            val venues = Store.eventsOfBand(b.id).filter { it.date <= Concerts.today() }.map { Concerts.title(it) }.distinct().take(6)
            if (venues.isNotEmpty()) append("\n🎤 Derniers concerts joués : ").append(venues.joinToString(", ")).append("…\n")
        }
        if (PARTS[6] in parts) {
            val ph = b.links["phone"]?.trim().orEmpty(); val em = b.links["email"]?.trim().orEmpty()
            if (ph.isNotEmpty() || em.isNotEmpty()) {
                append("\n📇 Contact du groupe\n")
                if (ph.isNotEmpty()) append("• Téléphone : ").append(ph).append("\n")
                if (em.isNotEmpty()) append("• E-mail : ").append(em).append("\n")
            }
            val l = Band.LINKS.mapNotNull { (k, label) -> b.links[k]?.takeIf { it.isNotBlank() }?.let { label to it.trim() } }
            if (l.isNotEmpty()) {
                append("\n🌐 Retrouvez-nous\n")
                for ((label, url) in l) append("• ").append(label).append(" : ").append(url).append("\n")
            }
        }
        append("\nN'hésitez pas à me contacter pour en discuter.\nÀ bientôt !\n")
    }

    private fun images(a: Activity, b: Band): List<Uri> {
        Sharing.dir(a).listFiles()?.forEach { it.delete() }
        return listOfNotNull(
            Sharing.prepareImage(a, Store.bandImage(b.id, "photo"), "${b.name} - photo"),
            Sharing.prepareImage(a, Store.bandImage(b.id, "logo"), "${b.name} - logo")
        ).map { Sharing.uriFor(it) }
    }

    private fun attach(a: Activity, i: Intent, uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (uris.size == 1) i.putExtra(Intent.EXTRA_STREAM, uris[0])
        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        val clip = ClipData.newUri(a.contentResolver, "images", uris[0])
        for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
        i.clipData = clip
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    private fun mail(a: Activity, b: Band, dest: String, text: String, withImages: Boolean) {
        val uris = if (withImages) images(a, b) else emptyList()
        val i = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND)
            .setType(if (uris.isEmpty()) "text/plain" else "image/*")
            .putExtra(Intent.EXTRA_SUBJECT, "🎸 ${b.name} – présentation du groupe")
            .putExtra(Intent.EXTRA_TEXT, text)
        if (dest.isNotBlank()) i.putExtra(Intent.EXTRA_EMAIL, arrayOf(dest.trim()))
        attach(a, i, uris)
        // seules les applications d'e-mail
        i.selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        try { a.startActivity(i) } catch (e: Exception) {
            i.selector = null
            start(a, Intent.createChooser(i, "Envoyer par e-mail").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    private fun sms(a: Activity, dest: String, text: String) {
        val num = dest.replace(" ", "").trim()
        val i = if (num.isNotEmpty()) Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + Uri.encode(num))).putExtra("sms_body", text)
                else Intent(Intent.ACTION_VIEW, Uri.parse("sms:")).putExtra("sms_body", text)
        start(a, i)
    }

    private fun other(a: Activity, b: Band, text: String, withImages: Boolean) {
        val uris = if (withImages) images(a, b) else emptyList()
        val i = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND)
            .setType(if (uris.isEmpty()) "text/plain" else "image/*")
            .putExtra(Intent.EXTRA_SUBJECT, "🎸 ${b.name}")
            .putExtra(Intent.EXTRA_TEXT, text)
        attach(a, i, uris)
        start(a, Intent.createChooser(i, "Envoyer les infos du groupe").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun start(a: Activity, i: Intent) {
        try { a.startActivity(i) } catch (e: Exception) { a.toast("Aucune application installée pour cet envoi.") }
    }
}
