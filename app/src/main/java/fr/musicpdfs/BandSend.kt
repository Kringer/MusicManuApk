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
    private val PARTS = listOf("Présentation (remarques)", "Membres et instruments", "Téléphones des membres", "Tarifs", "Derniers concerts", "Photo et logo (e-mail)", "Contact et liens (téléphone, e-mail, Facebook…)")

    /** Depuis la fiche d'un groupe : choisir éventuellement le destinataire parmi les contacts. */
    fun fromBand(a: Activity, b: Band) {
        val list = Store.contacts.filter { !it.inactive && (it.email.isNotBlank() || it.phone.isNotBlank()) }
            .sortedBy { ContactsActivity.headline(it).lowercase() }
        val labels = listOf("— Choisir plus tard (dans l'appli d'envoi) —") + list.map {
            if (it.organisation.isNotBlank()) it.organisation + " — " + it.name else it.name
        }
        AlertDialog.Builder(a).setTitle("À qui envoyer « ${b.name} » ?")
            .setItems(labels.toTypedArray()) { _, i -> chooseParts(a, b, if (i == 0) null else list[i - 1]) }
            .setNegativeButton("Annuler", null).show()
    }

    /** Depuis la fiche d'un contact : choisir le groupe (s'il y en a plusieurs). */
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

    private fun chooseParts(a: Activity, b: Band, to: Contact?) {
        val checked = BooleanArray(PARTS.size) { true }
        AlertDialog.Builder(a).setTitle("Que mettre dans le message ?")
            .setMultiChoiceItems(PARTS.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setPositiveButton("Suivant") { _, _ -> chooseFormat(a, b, to, PARTS.filterIndexed { i, _ -> checked[i] }.toSet()) }
            .setNegativeButton("Annuler", null).show()
    }

    private fun chooseFormat(a: Activity, b: Band, to: Contact?, parts: Set<String>) {
        val opts = listOf("✉  E-mail" + (to?.email?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
            "💬  SMS" + (to?.phone?.takeIf { it.isNotBlank() }?.let { " ($it)" } ?: ""),
            "📤  Autre application (WhatsApp, Messenger…)")
        AlertDialog.Builder(a).setTitle("Comment l'envoyer ?")
            .setItems(opts.toTypedArray()) { _, i ->
                val text = text(b, to, parts)
                when (i) {
                    0 -> mail(a, b, to, text, PARTS[5] in parts)
                    1 -> sms(a, to, text)
                    else -> other(a, b, text, PARTS[5] in parts)
                }
            }.setNegativeButton("Annuler", null).show()
    }

    /** Fiche texte du groupe. */
    fun text(b: Band, to: Contact?, parts: Set<String>): String = buildString {
        val hello = to?.name?.takeIf { it.isNotBlank() }?.let { "Bonjour ${it.substringBefore(' ')}," } ?: "Bonjour,"
        append(hello).append("\n\n")
        append("Voici quelques informations sur ").append(b.name).append(".\n")
        if (PARTS[0] in parts && b.notes.isNotBlank()) append("\n").append(b.notes).append("\n")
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

    private fun mail(a: Activity, b: Band, to: Contact?, text: String, withImages: Boolean) {
        val uris = if (withImages) images(a, b) else emptyList()
        val i = Intent(if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND)
            .setType(if (uris.isEmpty()) "text/plain" else "image/*")
            .putExtra(Intent.EXTRA_SUBJECT, "🎸 ${b.name} – présentation du groupe")
            .putExtra(Intent.EXTRA_TEXT, text)
        to?.email?.takeIf { it.isNotBlank() }?.let { i.putExtra(Intent.EXTRA_EMAIL, arrayOf(it.trim())) }
        attach(a, i, uris)
        // seules les applications d'e-mail
        i.selector = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:"))
        try { a.startActivity(i) } catch (e: Exception) {
            i.selector = null
            start(a, Intent.createChooser(i, "Envoyer par e-mail").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }
    }

    private fun sms(a: Activity, to: Contact?, text: String) {
        val i = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + (to?.phone?.trim() ?: ""))).putExtra("sms_body", text)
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
