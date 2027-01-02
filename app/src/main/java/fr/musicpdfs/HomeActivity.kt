package fr.musicpdfs

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import fr.musicpdfs.screen.ScreenHomeActivity

/** Écran de démarrage de MusicManu : une brique par module, avec ses chiffres du moment. */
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
        actionBar?.hide() // le titre est dessiné dans la page
        build()
        // l'écran est un peu trop bas pour tout montrer : on resserre avant d'afficher, plutôt que de faire défiler
        window.decorView.viewTreeObserver.addOnPreDrawListener { fits() }
    }

    /** Taille des éléments : 1, ou un peu moins pour que tout tienne en hauteur. */
    private var k = 1f
    private lateinit var scroll: ScrollView
    private fun d(v: Int) = Math.round(dpf(v * k))
    private fun fits(): Boolean {
        val need = scroll.getChildAt(0).height; val room = scroll.height
        val min = if (isPhone) 0.82f else 0.68f
        if (room <= 0 || need <= room || k <= min) return true
        k = maxOf(min, k * minOf(0.98f, room.toFloat() / need))
        build(); fill()
        return false
    }

    private fun build() {
        val gap = d(if (isPhone) 8 else 14)
        shortcuts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        setlistsInfo = pill(Module.SETLISTS.accent); contactsInfo = pill(Module.CONTACTS.accent); agendaInfo = pill(RED); bandsInfo = pill(Module.CONTACTS.accent)
        lightsInfo = pill(Module.LIGHTS.accent); tvInfo = pill(Module.TV.accent); statsInfo = pill(Module.STATS.accent)
        val bricks = listOf(
            brick("Setlists", "PDF, images, setlists\net lecture sur scène", Module.SETLISTS, setlistsInfo, MainActivity::class.java),
            brick("Contacts", "Organisateurs, salles,\ntechniciens…", Module.CONTACTS, contactsInfo, ContactsActivity::class.java),
            brick("Concerts", "Agenda, filtres et\ngestion des concerts", Module.CONCERTS, agendaInfo, AgendaActivity::class.java),
            brick("Groupes", "Mes groupes, membres,\nlogos, concerts joués", Module.BANDS, bandsInfo, BandsActivity::class.java),
            brick("Éclairage", "DMX / Art-Net : appareils,\nambiances, scénarios", Module.LIGHTS, lightsInfo, LightsActivity::class.java),
            brick("Télé", "Paroles pour le public :\nsecond écran ou mode télé", Module.TV, tvInfo, TvActivity::class.java))
        // en largeur (tablette couchée, télé) : trois briques par ligne
        val perRow = if (resources.configuration.screenWidthDp >= 600 && resources.configuration.screenWidthDp > resources.configuration.screenHeightDp) 3 else 2
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(if (isPhone) 10 else 18), d(4), d(if (isPhone) 10 else 18), d(if (isPhone) 10 else 18))
            addView(header())
            addView(shortcuts)
            // les rangées se partagent la hauteur de l'écran ; elles ne descendent jamais sous la taille de leur contenu
            for (row in bricks.chunked(perRow)) addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                row.forEachIndexed { i, v -> addView(v, LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = gap }) }
            }, LinearLayout.LayoutParams(-1, -2, 1f).apply { bottomMargin = gap })
            addView(statsBrick())
        }
        scroll = ScrollView(this).apply { isFillViewport = true; addView(content) }
        setContentView(scroll)
    }

    override fun onResume() {
        super.onResume()
        if (k < 1f) { k = 1f; build() } // le contenu a pu changer (raccourcis)
        fill()
    }

    private fun fill() {
        applyBackground(R.drawable.logo_poultries_hand)
        setlistsInfo.text = count(Store.setlists.size, "setlist") + " • " + count(Store.librarySongs().size, "document")
        val due = Concerts.dueCount(this)
        contactsInfo.text = count(Store.contacts.size, "contact") + if (due > 0) " • 🔔 $due à relancer" else ""
        val t = Concerts.today()
        val next = Store.contactEvents.filter { it.date >= t }.minWithOrNull(compareBy({ it.date }, { it.time }))
        val upcoming = Store.contactEvents.count { it.date >= t }
        agendaInfo.text = if (next == null) count(Store.contactEvents.size, "noté") + " • aucun à venir"
            else "$upcoming à venir • ${ContactsActivity.displayDate(next.date)}"
        val y = t.take(4)
        val ofYear = Store.contactEvents.filter { it.date.startsWith(y) }
        statsInfo.text = "$y : " + count(ofYear.size, "concert") + ofYear.mapNotNull { it.fee }.takeIf { it.isNotEmpty() }?.let { " • " + Concerts.money(it.sum()) }.orEmpty()
        refreshShortcuts()
        val tvOn = Tv.enabled(this) && Tv.host(this).isNotEmpty()
        tvInfo.text = lamp(tvOn, if (!Tv.enabled(this)) "Désactivé" else if (!tvOn) "Aucun écran choisi" else "Envoi activé")
        val on = Lights.enabled(this)
        lightsInfo.text = lamp(on, (if (on) "Envoi actif" else "Désactivé") + " • " + count(Lights.devices(this).size, "appareil"))
        bandsInfo.text = if (Store.bands.isEmpty()) "Aucun groupe" else count(Store.bands.size, "groupe")
    }

    private fun count(n: Int, word: String) = "$n $word" + if (n > 1) "s" else ""

    /** Petit voyant devant un état : vert si actif, gris sinon. */
    private fun lamp(on: Boolean, text: String): CharSequence = SpannableStringBuilder("●  $text").apply {
        setSpan(ForegroundColorSpan(if (on) 0xFF4CE048.toInt() else 0xFF8A909B.toInt()), 0, 1, 0)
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
            val play = actionButton("▶  $whenLabel : ${sl.name}", primary = true) { Stage.play(this, sl) }.apply {
                minimumHeight = 0; minHeight = d(if (compact) 40 else if (isPhone) 44 else 50); setPadding(d(8), d(4), d(8), d(4))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, k * (if (isPhone) 17f else 20f))
                maxLines = 2
                helpTip("Lire la setlist du concert : " + Concerts.title(next))
            }
            shortcuts.addView(LinearLayout(this).apply {
                addView(play, LinearLayout.LayoutParams(0, -2, 1f))
                addView(iconOnly(R.drawable.ic_checkup, "Contrôle avant concert", framed = true) { CheckActivity.open(this@HomeActivity, sl.id) },
                    LinearLayout.LayoutParams(d(if (isPhone) 48 else 60), -1).apply { leftMargin = d(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(if (isPhone) 8 else 14) })
        }
        // app neuve : tout peut revenir d'une sauvegarde
        if (Store.songs.isEmpty() && Store.setlists.isEmpty() && Store.contacts.isEmpty() && Store.contactEvents.isEmpty() && Store.bands.isEmpty())
            shortcuts.addView(buttonRow(actionButton("📥 Restaurer une sauvegarde", primary = true) {
                startActivity(Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_RESTORE, true))
            }), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(if (isPhone) 8 else 14) })
        // 💾 Rappel de sauvegarde (plus de 30 jours)
        val days = Stage.backupReminderDays(this)
        if (days != null) {
            val msg = if (Stage.hasBackup(this)) "💾 Dernière sauvegarde complète il y a $days jours."
                else "💾 Aucune sauvegarde complète sur cette tablette."
            shortcuts.addView(LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBackground()
                setPadding(d(14), d(10), d(14), d(10))
                addView(TextView(context).apply {
                    text = "$msg Pensez à « Tout sauvegarder » pour ne rien perdre (partitions, setlists, contacts…)."
                    setTextColor(TEXT_COLOR); setTextSize(TypedValue.COMPLEX_UNIT_SP, k * (14f))
                })
                addView(buttonRow(
                    actionButton("💾 Sauvegarder", primary = true) {
                        startActivity(Intent(this@HomeActivity, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_BACKUP, true))
                    },
                    actionButton("Plus tard (7 jours)") { Stage.snoozeBackup(this@HomeActivity); refreshShortcuts() }
                ))
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = d(if (isPhone) 8 else 14) })
        }
    }

    /** Téléphone peu haut : tout se resserre pour que l'accueil tienne sans défiler. */
    private val compact get() = isPhone && resources.configuration.screenHeightDp < 700

    /** Tablette couchée : même chose pour l'en-tête. */
    private val low get() = !isPhone && resources.configuration.screenHeightDp < 850

    /** Logo, nom, version et réglages, sous les projecteurs. */
    private fun header(): View = FrameLayout(this).apply {
        background = BeamsDrawable()
        val big = !isPhone
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER
            val logo = d(if (big) 92 else if (compact) 50 else 66)
            addView(ImageView(context).apply { setImageResource(R.drawable.logo_app); contentDescription = null }, LinearLayout.LayoutParams(logo, logo))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
                addView(TextView(context).apply {
                    text = SpannableStringBuilder("MusicManu").apply { setSpan(ForegroundColorSpan(0xFFFF453A.toInt()), 5, 9, 0) }
                    setTextColor(TEXT_COLOR); typeface = Typeface.create("sans-serif-black", Typeface.ITALIC); maxLines = 1
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, k * (if (big) 42f else 29f))
                    setShadowLayer(dpf(6f), 0f, dpf(2f), 0xCC000000.toInt()); setPadding(d(4), 0, d(8), 0) // l'italique dépasse à droite
                }, LinearLayout.LayoutParams(-2, -2))
                addView(TextView(context).apply {
                    text = "v" + appVersion().substringBefore(" "); setTextColor(0xFFD5D9E0.toInt())
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, k * (if (big) 15f else 12f))
                    background = roundRect(0xCC20242C.toInt(), 0xFF4A515E.toInt(), 14); setPadding(d(12), d(2), d(12), d(3))
                }, LinearLayout.LayoutParams(-2, -2))
            }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = d(8) })
        }, FrameLayout.LayoutParams(-1, -2).apply { topMargin = d(if (low) 8 else if (big) 18 else if (compact) 2 else 8); bottomMargin = d(if (low) 8 else if (big) 18 else if (compact) 5 else 10); leftMargin = d(if (big) 48 else 8); rightMargin = d(if (big) 48 else 40) })
        addView(iconOnly(R.drawable.ic_cog, "Réglages et sauvegarde") { startActivity(Intent(this@HomeActivity, SettingsActivity::class.java)) },
            FrameLayout.LayoutParams(d(44), d(44), Gravity.TOP or Gravity.END))
    }

    /** Étiquette arrondie en bas d'une brique : les chiffres du module, sur une seule ligne. */
    private fun pill(accent: Int): TextView = TextView(this).apply {
        gravity = Gravity.CENTER; setTextColor(TEXT_COLOR); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        val size = if (isPhone) 11.5f else 15f
        setTextSize(TypedValue.COMPLEX_UNIT_SP, k * (size))
        if (Build.VERSION.SDK_INT >= 26) setAutoSizeTextTypeUniformWithConfiguration(7, (size * k).toInt(), 1, TypedValue.COMPLEX_UNIT_SP)
        background = roundRect(withAlpha(accent, 46), withAlpha(accent, 130), 14)
        setPadding(d(7), d(3), d(7), d(3))
    }

    private fun frame(v: LinearLayout, name: String, accent: Int, target: Class<out Activity>) = v.apply {
        background = BrickDrawable(context, accent)
        isClickable = true
        isFocusable = true // télécommande d'un boîtier : le cadre plus vif montre où l'on est
        contentDescription = name
        setOnClickListener { startActivity(Intent(this@HomeActivity, target)) }
    }

    private fun desc(t: String) = TextView(this).apply {
        text = t; setTextColor(0xFFC3C8D0.toInt()); setTextSize(TypedValue.COMPLEX_UNIT_SP, k * (if (isPhone) 12f else 16f))
        maxLines = 2; ellipsize = TextUtils.TruncateAt.END
    }

    private fun brick(name: String, about: String, m: Module, info: TextView, target: Class<out Activity>): LinearLayout =
        frame(LinearLayout(this), name, m.accent, target).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            val p = d(if (isPhone) 7 else 14); setPadding(p, if (compact) d(3) else p, p, d(if (compact) 7 else if (isPhone) 9 else 16))
            val s = if (compact) 27 else if (isPhone) 34 else 54
            addView(ImageView(context).apply { setImageDrawable(glowIcon(m.icon, m.light, m.accent, Math.round(s * k))) }, LinearLayout.LayoutParams(d(s * 7 / 5), d(s * 7 / 5)))
            addView(titleText(k * (if (compact) 17f else if (isPhone) 19f else 27f)).apply { text = name; maxLines = 1; gravity = Gravity.CENTER })
            addView(desc(about).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = d(1) })
            addView(info, LinearLayout.LayoutParams(-1, d(if (compact) 24 else if (isPhone) 26 else 36)).apply { topMargin = d(if (compact) 4 else if (isPhone) 7 else 12); if (!isPhone) { leftMargin = d(16); rightMargin = d(16) } })
        }

    /** Statistiques : une brique sur toute la largeur, en bas. */
    private fun statsBrick(): LinearLayout = frame(LinearLayout(this), "Statistiques", Module.STATS.accent, StatsActivity::class.java).apply {
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(d(14), d(if (compact) 5 else 8), d(10), d(if (compact) 5 else 8))
        val s = if (isPhone) 38 else 56
        addView(ImageView(context).apply { setImageDrawable(glowIcon(R.drawable.ic_chart, 0xFFFFD54F.toInt(), Module.STATS.accent, Math.round(s * k))) }, LinearLayout.LayoutParams(d(s * 7 / 5), d(s * 7 / 5)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(d(10), 0, d(6), 0)
            addView(titleText(k * (if (isPhone) 18f else 25f)).apply { text = "Statistiques" })
            addView(desc("Concerts, cachets, lieux, années, titres les plus joués"))
            addView(statsInfo, LinearLayout.LayoutParams(-1, d(if (isPhone) 24 else 34)).apply { topMargin = d(5) })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_chevron)) }, LinearLayout.LayoutParams(d(28), d(28)))
    }

}
