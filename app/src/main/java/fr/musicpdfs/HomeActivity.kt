package fr.musicpdfs

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.MenuItem
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import fr.musicpdfs.screen.ScreenHomeActivity

/** Écran de démarrage de MusicManu : un grand bouton par module (Setlists, Contacts, Agenda, Groupes, Statistiques, Éclairage). */
class HomeActivity : Activity() {
    private lateinit var setlistsInfo: TextView
    private lateinit var contactsInfo: TextView
    private lateinit var agendaInfo: TextView
    private lateinit var bandsInfo: TextView
    private lateinit var statsInfo: TextView
    private lateinit var lightsInfo: TextView
    private lateinit var tvInfo: TextView
    /** Raccourcis du moment : setlist du prochain concert, rappel de sauvegarde. */
    private lateinit var shortcuts: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (ScreenMode.on(this)) { // cet appareil est l'écran du public
            // icône touchée de nouveau alors que l'app est ouverte : on retrouve ce qui était affiché
            if (isTaskRoot) startActivity(Intent(this, ScreenHomeActivity::class.java))
            finish()
            return
        }
        Store.init(this)
        TextIndex.indexMissing(this)
        title = "MusicManu"
        actionBar?.subtitle = "version " + appVersion().substringBefore(" ")
        setupActionBar(false)

        setlistsInfo = smallHint("")
        contactsInfo = smallHint("")
        agendaInfo = smallHint("")
        bandsInfo = smallHint("")
        statsInfo = smallHint("")
        lightsInfo = smallHint("")
        tvInfo = smallHint("")
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            if (isPhone) setPadding(dp(10), dp(10), dp(10), dp(10)) else setPadding(dp(16), dp(24), dp(16), dp(24))
            shortcuts = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            addView(shortcuts)
            addView(module("🎵", "Setlists", "Bibliothèque de PDF et d'images, setlists, lecture sur scène", setlistsInfo) {
                startActivity(Intent(this@HomeActivity, MainActivity::class.java))
            })
            addView(module("👥", "Contacts", "Organisateurs, salles, techniciens : coordonnées, notes, concerts faits", contactsInfo) {
                startActivity(Intent(this@HomeActivity, ContactsActivity::class.java))
            })
            addView(module("📅", "Concerts", "Agenda : chercher, filtrer et ajouter des concerts (lieu, groupe, cachet…)", agendaInfo) {
                startActivity(Intent(this@HomeActivity, AgendaActivity::class.java))
            })
            addView(module("🎸", "Groupes", "Mes groupes : photo, logo, membres, concerts joués", bandsInfo) {
                startActivity(Intent(this@HomeActivity, BandsActivity::class.java))
            })
            addView(module("💡", "Éclairage", "Boîtier Art-Net, appareils (PAR, barres, lettres…), ambiances et scénarios", lightsInfo) {
                startActivity(Intent(this@HomeActivity, LightsActivity::class.java))
            })
            addView(module("📺", "Télé", "Paroles pour le public : envoi à un autre écran, ou mode télé ici", tvInfo) {
                Tv.open(this@HomeActivity)
            })
            addView(module("📊", "Statistiques", "Concerts et cachets par groupe, par lieu, par année ; titres les plus joués", statsInfo) {
                startActivity(Intent(this@HomeActivity, StatsActivity::class.java))
            })
            twoPerRow(this)
        }
        setContentView(ScrollView(this).apply { addView(content) })
    }

    override fun onResume() {
        super.onResume()
        applyBackground(R.drawable.logo_poultries_hand)
        setlistsInfo.text = "${Store.setlists.size} setlist(s) • ${Store.librarySongs().size} document(s)"
        val due = Concerts.dueCount(this)
        contactsInfo.text = "${Store.contacts.size} contact(s)" + if (due > 0) " • 🔔 $due à relancer" else ""
        val t = Concerts.today()
        val next = Store.contactEvents.filter { it.date >= t }.minWithOrNull(compareBy({ it.date }, { it.time }))
        val upcoming = Store.contactEvents.count { it.date >= t }
        agendaInfo.text = if (next == null) "${Store.contactEvents.size} concert(s) noté(s) • aucun à venir"
            else "$upcoming à venir • prochain : ${ContactsActivity.displayDate(next.date)} (${Concerts.title(next)})"
        val y = Concerts.today().take(4)
        val ofYear = Store.contactEvents.filter { it.date.startsWith(y) }
        statsInfo.text = "$y : ${ofYear.size} concert(s)" + ofYear.mapNotNull { it.fee }.takeIf { it.isNotEmpty() }?.let { " • 💶 " + Concerts.money(it.sum()) }.orEmpty()
        refreshShortcuts()
        val nDev = Lights.devices(this).size
        val nTab = Lights.scenarios(this).size
        tvInfo.text = when {
            !Tv.enabled(this) -> "Désactivé"
            Tv.host(this).isEmpty() -> "Aucun écran choisi"
            else -> "Envoi activé"
        }
        lightsInfo.text = (if (Lights.enabled(this)) "Envoi activé" else "Envoi désactivé") +
            " • $nDev appareil(s) • $nTab scénario(s)"
        bandsInfo.text = if (Store.bands.isEmpty()) "Aucun groupe pour l'instant"
            else Store.bands.sortedBy { it.name.lowercase() }.joinToString(" • ") { b -> b.name + " (" + Store.eventsOfBand(b.id).size + ")" }
    }

    private fun refreshShortcuts() {
        shortcuts.removeAllViews()
        // ▶ Setlist du prochain concert (aujourd'hui ou plus tard)
        val t = Concerts.today()
        val next = Store.contactEvents
            .filter { it.date >= t && it.setlistId.isNotEmpty() && Store.setlist(it.setlistId) != null }
            .minWithOrNull(compareBy({ it.date }, { it.time }))
        if (next != null) {
            val sl = Store.setlist(next.setlistId)!!
            val whenLabel = if (next.date == t) "Ce soir" else ContactsActivity.displayDate(next.date)
            shortcuts.addView(actionButton("▶  $whenLabel : ${sl.name}", primary = true) { Stage.play(this, sl) }.apply {
                minHeight = dp(if (isPhone) 52 else 64)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 17f else 20f)
                maxLines = 2
                helpTip("Lire la setlist du concert : " + Concerts.title(next))
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (isPhone) 8 else 14) })
        }
        // 💾 Rappel de sauvegarde (plus de 30 jours)
        val days = Stage.backupReminderDays(this)
        if (days != null) {
            val msg = if (Stage.hasBackup(this)) "💾 Dernière sauvegarde complète il y a $days jours."
                else "💾 Aucune sauvegarde complète sur cette tablette."
            shortcuts.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBackground()
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addView(TextView(context).apply {
                    text = "$msg Pensez à « Exporter tout » pour ne rien perdre (partitions, setlists, contacts…)."
                    setTextColor(TEXT_COLOR); setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                })
                addView(buttonRow(
                    actionButton("💾 Sauvegarder", primary = true) {
                        startActivity(Intent(this@HomeActivity, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_BACKUP, true))
                    },
                    actionButton("Plus tard (7 jours)") { Stage.snoozeBackup(this@HomeActivity); refreshShortcuts() }
                ))
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (isPhone) 8 else 14) })
        }
    }

    /** Range les modules deux par deux (le dernier seul prend toute la largeur). Les raccourcis, en premier, restent au-dessus. */
    private fun twoPerRow(col: LinearLayout) {
        val cards = (1 until col.childCount).map { col.getChildAt(it) }
        col.removeViews(1, cards.size)
        val gap = dp(if (isPhone) 8 else 14)
        for (pair in cards.chunked(2)) col.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            // même hauteur pour les deux
            pair.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = gap }) }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = gap })
    }

    private fun module(icon: String, name: String, desc: String, info: TextView, onClick: () -> Unit): LinearLayout =
        LinearLayout(this).apply {
            // deux par ligne : sur téléphone, l'icône passe au-dessus du nom
            orientation = if (isPhone) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            setGravity(if (isPhone) Gravity.START else Gravity.CENTER_VERTICAL)
            if (isPhone) setPadding(dp(12), dp(10), dp(10), dp(12)) else setPadding(dp(16), dp(18), dp(12), dp(18))
            background = cardBackground()
            isClickable = true
            isFocusable = true // télécommande d'un boîtier : le cadre rouge montre où l'on est
            setOnFocusChangeListener { v, f -> v.isActivated = f }
            setOnClickListener { onClick() }
            addView(TextView(context).apply {
                text = icon
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 28f else 42f)
                setPadding(0, 0, dp(if (isPhone) 0 else 14), 0)
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleText(if (isPhone) 18f else 24f).apply { text = name })
                addView(TextView(context).apply {
                    text = desc
                    setTextColor(0xFFBDBDBD.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 13f else 14f)
                    setPadding(0, dp(if (isPhone) 2 else 4), 0, 0)
                    if (isPhone) { maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END }
                })
                addView(info.apply { gravity = Gravity.START; setPadding(0, dp(if (isPhone) 3 else 6), 0, 0); setTextColor(RED)
                    maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            }, if (isPhone) LinearLayout.LayoutParams(-1, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        addSettingsMenu(menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        if (handleSettingsMenu(item)) return true
        return super.onOptionsItemSelected(item)
    }
}
