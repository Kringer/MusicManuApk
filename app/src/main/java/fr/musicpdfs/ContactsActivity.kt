package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.ActionMode
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.AbsListView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Locale

/** Module Contacts : liste des contacts (recherche, tri, sélection multiple). */
class ContactsActivity : Activity() {
    private lateinit var adapter: SimpleAdapter<Contact>
    private lateinit var list: ListView
    private var shown: List<Contact> = emptyList()
    private var query = ""
    private var sort = 0 // 0 nom, 1 note, 2 dernier concert
    private var actionMode: ActionMode? = null
    private var filter = 0 // 0 tous, 1 actifs, 2..5 chances, 6 inactifs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        title = "Contacts"
        setupActionBar(true)
        sort = getSharedPreferences("settings", MODE_PRIVATE).getInt("contacts_sort", 0)
        filter = getSharedPreferences("settings", MODE_PRIVATE).getInt("contacts_filter", 0)

        adapter = SimpleAdapter({ shown }) { convert, c, _ -> row(convert, c) }
        list = styledList()
        list.adapter = adapter
        list.setOnItemClickListener { _, _, pos, _ -> open(shown[pos]) }
        setupMultiSelect()
        val empty = hint("Aucun contact.\n\nAppuyez sur « ＋ Nouveau » en haut pour ajouter un organisateur, une salle, un technicien…")
        list.emptyView = empty

        val sortBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER_VERTICAL)
            setPadding(dp(10), 0, dp(10), 0)
            addView(smallHint("Trier :").apply { setPadding(dp(2), 0, dp(6), 0) })
            addView(chips(listOf("Nom", "★ Note", "Dernier concert", "🔔 À relancer"), sort) { sort = it; saveSort(); refresh() }.apply { setPadding(0, dp(4), 0, dp(4)) })
        }
        setContentView(BottomNav.under(this, LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(padded(searchBox("Rechercher (nom, organisation, ville, remarques…)") { q -> query = q; actionMode?.finish(); refresh() }))
            addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(sortBar) })
            val filterBar = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(10), 0, dp(10), 0)
                addView(smallHint("Voir :").apply { setPadding(dp(2), 0, dp(6), 0) })
                addView(chips(listOf("Tous", "Actifs", "🟢 Sûr", "🔵 Possible", "🟠 Difficile", "🔴 Jamais pris", "⛔ Inactifs"), filter) {
                    filter = it; getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("contacts_filter", filter).apply(); refresh()
                }.apply { setPadding(0, 0, 0, dp(4)) })
            }
            addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(filterBar) })
            addView(empty, LinearLayout.LayoutParams(-1, -2))
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f))
        }, BottomNav.MORE))
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_poultries_rooster)
        refresh()
    }

    private fun saveSort() = getSharedPreferences("settings", MODE_PRIVATE).edit().putInt("contacts_sort", sort).apply()

    private fun lastDate(c: Contact) = Store.eventsOf(c.id).firstOrNull()?.date ?: ""

    private fun refresh() {
        val f = Store.contacts.filter {
            matches(listOf(it.name, it.organisation, it.address, it.phone, it.email, it.notes).joinToString(" ") + " " +
                Store.eventsOf(it.id).joinToString(" ") { e -> e.place + " " + e.notes }, query)
        }.filter {
            when (filter) {
                1 -> !it.inactive
                in 2..5 -> !it.inactive && it.chance == Concerts.CHANCES[filter - 2].first
                6 -> it.inactive
                else -> true
            }
        }
        val sorted = when (sort) {
            3 -> f.filter { Concerts.followupReason(this, it) != null }.sortedBy { headline(it).lowercase() }
            1 -> f.sortedWith(compareByDescending<Contact> { it.rating }.thenBy { headline(it).lowercase() })
            2 -> f.sortedWith(compareByDescending<Contact> { lastDate(it) }.thenBy { headline(it).lowercase() })
            else -> f.sortedBy { headline(it).lowercase() }
        }
        shown = sorted.filter { !it.inactive } + sorted.filter { it.inactive } // les contacts clôturés en bas
        title = "Contacts (${Store.contacts.size})"
        actionBar?.subtitle = Concerts.dueCount(this).let { if (it > 0) "🔔 $it à relancer" else null }
        adapter.notifyDataSetChanged()
    }

    private fun open(c: Contact?) {
        startActivity(Intent(this, ContactEditActivity::class.java).putExtra(ContactEditActivity.EXTRA_ID, c?.id))
    }

    private fun row(convert: View?, c: Contact): View {
        val shell = (convert as? FrameLayout) ?: run {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(12), dp(10), dp(8), dp(10))
                val av = if (isPhone) 44 else 52
                addView(FrameLayout(context).apply {                  // 0 : photo (ou initiales)
                    addView(TextView(context).apply {
                        gravity = Gravity.CENTER
                        setTextColor(TEXT_COLOR)
                        setTypeface(Typeface.DEFAULT_BOLD)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                        background = roundRect(RED_TINT, RED, av / 2, 1)
                    }, FrameLayout.LayoutParams(-1, -1))
                    addView(android.widget.ImageView(context).apply {
                        scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                        background = roundRect(0xFF2A2A2A.toInt(), 0, av / 2, 0); clipToOutline = true
                    }, FrameLayout.LayoutParams(-1, -1))
                }, LinearLayout.LayoutParams(dp(av), dp(av)).apply { rightMargin = dp(10) })
                addView(LinearLayout(context).apply {                // 1 : textes
                    orientation = LinearLayout.VERTICAL
                    addView(titleText(17f))
                    addView(subText())
                    addView(subText().apply { setPadding(0, dp(2), 0, 0) })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(android.widget.ImageView(context).apply {    // 2 : logo du lieu
                    scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    background = roundRect(0xFF2A2A2A.toInt(), 0, 8, 0); clipToOutline = true
                }, LinearLayout.LayoutParams(dp(av), dp(av)).apply { leftMargin = dp(6) })
                val bs = if (isPhone) 44 else 52
                addView(TextView(context).apply {                    // 3 : appeler
                    text = "📞"
                    gravity = Gravity.CENTER
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 19f else 22f)
                    background = roundRect(0xFF262626.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
                    helpTip("Appeler")
                }, LinearLayout.LayoutParams(dp(bs), dp(bs)).apply { leftMargin = dp(6) })
                addView(android.widget.ImageView(context).apply {    // 4 : partager
                    setImageDrawable(ShareIconDrawable(context))
                    scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
                    setPadding(dp(11), dp(11), dp(11), dp(11))
                    background = roundRect(0xFF262626.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
                    helpTip("Partager le contact")
                }, LinearLayout.LayoutParams(dp(bs), dp(bs)).apply { leftMargin = dp(6); rightMargin = dp(4) })
            }
            // titre (organisation) et prochain / dernier concert sur toute la largeur, au-dessus et en dessous
            card.setPadding(dp(12), dp(2), dp(8), dp(2))
            (card.getChildAt(1) as LinearLayout).getChildAt(0).visibility = View.GONE
            val outer = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleText(17f).apply { setPadding(dp(12), dp(8), dp(12), dp(2)); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(card)
                addView(subText().apply { setPadding(dp(12), dp(2), dp(12), dp(8)); maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            }
            cardShell(outer, 4)
        }
        val outer = shell.getChildAt(0) as LinearLayout
        val card = outer.getChildAt(1) as LinearLayout
        val avatar = card.getChildAt(0) as FrameLayout
        (avatar.getChildAt(0) as TextView).text = initials(c.name)
        val photo = ContactImages.thumb(this, Store.contactImage(c.id, "photo"), 52)
        (avatar.getChildAt(1) as android.widget.ImageView).apply {
            setImageBitmap(photo); visibility = if (photo == null) View.GONE else View.VISIBLE
        }
        (avatar.getChildAt(0) as TextView).visibility = if (photo == null) View.VISIBLE else View.INVISIBLE
        val logo = ContactImages.thumb(this, Store.contactImage(c.id, "logo"), 52)
        (card.getChildAt(2) as android.widget.ImageView).apply {
            setImageBitmap(logo); visibility = if (logo == null) View.GONE else View.VISIBLE
        }
        val texts = card.getChildAt(1) as LinearLayout
        val titleView = outer.getChildAt(0) as TextView
        titleView.text = headline(c)
        val due = Concerts.followupReason(this, c) != null
        val line2 = android.text.SpannableStringBuilder()
        if (c.inactive) line2.append(Concerts.inactiveBadge()).append(if (c.inactiveReason.isNotBlank()) " " + c.inactiveReason else "")
        else if (c.chance.isNotBlank()) line2.append(Concerts.chanceBadge(c.chance))
        if (due) {
            if (line2.isNotEmpty()) line2.append("   ")
            val st = line2.length
            line2.append("🔔 À relancer")
            line2.setSpan(android.text.style.ForegroundColorSpan(RED), st, line2.length, 0)
            line2.setSpan(android.text.style.StyleSpan(Typeface.BOLD), st, line2.length, 0)
        }
        val who = if (c.organisation.isNotBlank()) "👤 " + c.name else ""
        for (part in listOf(who, stars(c.rating)).filter { it.isNotBlank() }) { if (line2.isNotEmpty()) line2.append("   "); line2.append(part) }
        (texts.getChildAt(1) as TextView).apply { text = line2; visibility = if (line2.isEmpty()) View.GONE else View.VISIBLE }
        val ev = Store.eventsOf(c.id)
        val count = (if (ev.isEmpty()) "🎤 Aucun concert" else "🎤 ${ev.size} concert" + (if (ev.size > 1) "s" else "")) +
            (c.usualFee.takeIf { it.isNotBlank() }?.let { "  •  💶 " + it }
                ?: Store.averageFee(c.id)?.let { "  •  💶 ~" + Concerts.money(it.first) } ?: "")
        val line3 = android.text.SpannableStringBuilder(count).apply {
            setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, length, 0)
            if (ev.isNotEmpty()) setSpan(android.text.style.ForegroundColorSpan(TEXT_COLOR), 0, length, 0)
        }
        (texts.getChildAt(2) as TextView).apply { text = line3; visibility = View.VISIBLE }
        val nextLine = outer.getChildAt(2) as TextView
        if (ev.isEmpty()) nextLine.visibility = View.GONE
        else {
            val t = Concerts.today()
            val next = ev.filter { it.date >= t }.minByOrNull { it.date }
            val e2 = next ?: ev.first { it.date < t }
            nextLine.visibility = View.VISIBLE
            nextLine.text = (if (next != null) "📅 Prochain : " else "🎤 Dernier : ") + displayDate(e2.date) + if (e2.place.isNotBlank()) " — ${e2.place}" else ""
        }
        val call = card.getChildAt(3)
        if (c.phone.isBlank()) call.visibility = View.GONE
        else { call.visibility = View.VISIBLE; call.setOnClickListener { dial(this, c.phone) } }
        card.getChildAt(4).setOnClickListener { share(this, listOf(c)) }
        // contact clôturé : grisé
        outer.alpha = if (c.inactive) 0.5f else 1f
        titleView.paintFlags = titleView.paintFlags.let {
            if (c.inactive) it or android.graphics.Paint.STRIKE_THRU_TEXT_FLAG else it and android.graphics.Paint.STRIKE_THRU_TEXT_FLAG.inv()
        }
        return shell
    }

    private fun selected(): List<Contact> {
        val out = ArrayList<Contact>()
        val checked = list.checkedItemPositions
        for (i in 0 until checked.size()) if (checked.valueAt(i)) shown.getOrNull(checked.keyAt(i))?.let { out.add(it) }
        return out
    }

    private fun setupMultiSelect() {
        list.choiceMode = ListView.CHOICE_MODE_MULTIPLE_MODAL
        list.setMultiChoiceModeListener(object : AbsListView.MultiChoiceModeListener {
            override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
                actionMode = mode
                menu.add(0, 1, 0, "Tout").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS or MenuItem.SHOW_AS_ACTION_WITH_TEXT)
                menu.add(0, 3, 0, "Partager").setIcon(ShareIconDrawable(this@ContactsActivity)).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                menu.add(0, 2, 0, "🗑").setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
                return true
            }
            override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
            override fun onItemCheckedStateChanged(mode: ActionMode, position: Int, id: Long, checked: Boolean) {
                mode.title = "${list.checkedItemCount} sélectionné(s)"
            }
            override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
                val sel = selected()
                when (item.itemId) {
                    1 -> for (i in shown.indices) list.setItemChecked(i, true)
                    3 -> if (sel.isNotEmpty()) { share(this@ContactsActivity, sel); mode.finish() }
                    2 -> if (sel.isNotEmpty()) {
                        val names = sel.take(8).joinToString("\n") { "• " + it.name } + if (sel.size > 8) "\n…" else ""
                        AlertDialog.Builder(this@ContactsActivity)
                            .setTitle("Supprimer ${sel.size} contact(s) ?")
                            .setMessage("$names\n\nLeurs concerts restent dans l'Agenda (sans contact).")
                            .setPositiveButton("Supprimer") { _, _ -> sel.forEach { Store.deleteContact(it.id) }; mode.finish(); refresh() }
                            .setNegativeButton("Annuler", null).show()
                    }
                }
                return true
            }
            override fun onDestroyActionMode(mode: ActionMode) { actionMode = null }
        })
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        addNewAndHelpMenu(menu, if (isPhone) "＋ Nouveau" else "＋ Nouveau contact")
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (item.itemId == MENU_NEW) { open(null); return true }
        if (item.itemId == MENU_HELP) { showHelp("Contacts", listOf(
            "« ＋ Nouveau » en haut : ajouter un organisateur, une salle, un festival, un technicien…",
            "Appui sur un contact : ouvrir sa fiche (coordonnées, statut, chance d'être programmé, relances, concerts).",
            "📞 : appeler directement  •  icône partager : envoyer la fiche du contact.",
            "Appui long : sélection multiple pour partager ou supprimer plusieurs contacts.",
            "Trier : par nom, note, dernier concert ou contacts à relancer.  Voir : tous, actifs, par chance (Sûr, Possible, Difficile, Jamais pris) ou inactifs.",
            "Les contacts clôturés (inactifs) restent visibles, grisés et en bas de la liste.")); return true }
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    companion object {
        /** Ce qu'on affiche en premier : l'organisation / salle / festival, sinon le nom. */
        fun headline(c: Contact): String = c.organisation.ifBlank { c.name }

        fun initials(name: String): String =
            name.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.take(2).joinToString("") { it.substring(0, 1).uppercase() }.ifEmpty { "?" }

        fun stars(n: Int): String = if (n <= 0) "" else "★".repeat(n.coerceAtMost(5)) + "☆".repeat(5 - n.coerceAtMost(5))

        /** « 2026-12-03 » -> « 3 déc. 2026 ». */
        fun displayDate(iso: String): String = try {
            SimpleDateFormat("d MMM yyyy", Locale.FRENCH).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso)!!)
        } catch (e: Exception) { iso }

        /** Fiche texte complète d'un contact (coordonnées, note, remarques, concerts). */
        fun card(c: Contact): String = buildString {
            if (c.organisation.isNotBlank()) append("🏢 ").append(c.organisation).append("\n")
            append("👤 ").append(c.name)
            if (c.phone.isNotBlank()) append("\n📞 ").append(c.phone)
            if (c.email.isNotBlank()) append("\n✉ ").append(c.email)
            if (c.address.isNotBlank()) append("\n📍 ").append(c.address)
            messengerLink(c.messenger)?.let { append("\n💭 Messenger : ").append(it) }
            if (c.rating > 0) append("\n").append(stars(c.rating)).append(" (${c.rating}/5)")
            if (c.inactive) append("\n⛔ Inactif").append(if (c.inactiveReason.isNotBlank()) " : " + c.inactiveReason else "")
            else if (c.chance.isNotBlank()) append("\n🎯 Chance d'être programmé : ").append(Concerts.chanceLabel(c.chance))
            if (c.usualFee.isNotBlank()) append("\n💶 Cachet habituel : ").append(c.usualFee)
            if (c.notes.isNotBlank()) append("\n📝 ").append(c.notes)
            val ev = Store.eventsOf(c.id)
            if (ev.isNotEmpty()) {
                append("\n🎤 Concerts (${ev.size}) :")
                for (e in ev) {
                    append("\n  • ").append(displayDate(e.date))
                    if (e.place.isNotBlank()) append(" — ").append(e.place)
                    if (e.notes.isNotBlank()) append(" : ").append(e.notes)
                }
            }
        }

        /** Partage (SMS, WhatsApp, e-mail, Bluetooth…) via le menu de partage d'Android. */
        fun share(a: Activity, list: List<Contact>) {
            val text = list.joinToString("\n\n————————\n\n") { card(it) }
            val i = Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, if (list.size == 1) "Contact : ${list[0].name}" else "${list.size} contacts")
                .putExtra(Intent.EXTRA_TEXT, text)
            launch(a, Intent.createChooser(i, if (list.size == 1) "Partager le contact" else "Partager ${list.size} contacts"))
        }

        /**
         * Lien Messenger à partir de ce qui a été saisi : nom d'utilisateur, lien m.me/…,
         * lien de profil facebook.com/… ou profile.php?id=… -> « https://m.me/<utilisateur> ».
         */
        fun messengerLink(input: String): String? {
            var t = input.trim()
            if (t.isEmpty()) return null
            Regex("[?&]id=(\\d+)").find(t)?.let { return "https://m.me/" + it.groupValues[1] }
            t = t.replace(Regex("^https?://", RegexOption.IGNORE_CASE), "")
                .replace(Regex("^(www\\.|m\\.|web\\.)?(facebook\\.com|fb\\.com|messenger\\.com/t|m\\.me)/", RegexOption.IGNORE_CASE), "")
                .removePrefix("@").substringBefore("?").trim('/')
            if (t.isEmpty() || t.contains(" ")) return null
            return "https://m.me/$t"
        }

        fun messenger(a: Activity, input: String) {
            val link = messengerLink(input) ?: run { a.toast("Nom Messenger non reconnu. Saisissez le nom d'utilisateur ou collez le lien du profil Facebook."); return }
            launch(a, Intent(Intent.ACTION_VIEW, android.net.Uri.parse(link)))
        }

        fun dial(a: Activity, phone: String) = launch(a, Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + phone.trim())))
        fun sms(a: Activity, phone: String) = launch(a, Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("smsto:" + phone.trim())))
        fun mail(a: Activity, email: String) = launch(a, Intent(Intent.ACTION_SENDTO, android.net.Uri.parse("mailto:" + email.trim())))
        fun map(a: Activity, address: String) =
            launch(a, Intent(Intent.ACTION_VIEW, android.net.Uri.parse("geo:0,0?q=" + android.net.Uri.encode(address.trim()))))

        private fun launch(a: Activity, i: Intent) {
            try { a.startActivity(i) } catch (e: Exception) { a.toast("Aucune application installée pour cette action.") }
        }
    }
}

/** Photos et logos des contacts : enregistrement (réduits à 600 px) et miniatures en cache. */
object ContactImages {
    private val cache = android.util.LruCache<String, android.graphics.Bitmap>(6 * 1024 * 1024)
    private fun key(f: java.io.File, size: Int) = "${f.path}_${f.lastModified()}_$size"

    /** Copie l'image choisie (rotation des photos respectée), en PNG si elle a de la transparence. */
    fun save(ctx: android.content.Context, uri: android.net.Uri, dest: java.io.File): Boolean = try {
        val tmp = java.io.File(ctx.cacheDir, "contact-img.tmp")
        ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
        val bmp = Docs.decodeImage(tmp, 600, 600)
        tmp.delete()
        if (bmp == null) false else {
            dest.outputStream().use {
                if (bmp.hasAlpha()) bmp.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                else bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, it)
            }
            bmp.recycle(); true
        }
    } catch (e: Throwable) { false }

    /** Miniature carrée (recadrée au centre) ou null s'il n'y a pas d'image. */
    fun thumb(ctx: android.content.Context, f: java.io.File, sizeDp: Int): android.graphics.Bitmap? {
        if (!f.exists()) return null
        val px = ctx.dp(sizeDp)
        val k = key(f, px)
        cache.get(k)?.let { return it }
        val src = Docs.decodeImage(f, px * 2, px * 2) ?: return null
        val side = minOf(src.width, src.height)
        val crop = android.graphics.Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = android.graphics.Bitmap.createScaledBitmap(crop, px, px, true)
        cache.put(k, out)
        return out
    }
}
