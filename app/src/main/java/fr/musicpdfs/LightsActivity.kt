package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView

/**
 * 💡 Lumières : réglages du boîtier Art-Net (adresse, univers, canaux des projecteurs)
 * et liste des ambiances (couleur, intensité, effet), chacune essayable tout de suite.
 */
class LightsActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var sendCard: LinearLayout
    private lateinit var sendTitle: TextView
    private lateinit var sendIcon: ImageView
    private lateinit var sendSwitch: Switch
    private lateinit var boxInfo: LinearLayout
    private lateinit var sceneList: LinearLayout
    private lateinit var seqList: LinearLayout
    private lateinit var fxList: LinearLayout
    private lateinit var scenarioList: LinearLayout
    private lateinit var defaultText: TextView
    private lateinit var tabs: TabRow
    private lateinit var masterBar: SeekBar
    private val main = Handler(Looper.getMainLooper())
    private val refreshStatus = object : Runnable {
        override fun run() { showStatus(); main.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = if (isPhone) "Lumières" else "Lumières (DMX / Art-Net)"
        setupActionBar(true)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(24)) }
        fun gap(v: View, top: Int = 10) = content.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })

        gap(buildSendCard(), 0)
        boxInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        gap(boxInfo, 4)

        // intensité générale, et fondu entre deux ambiances (0 à 5 s par quarts de seconde)
        gap(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = panel(); setPadding(dp(12), dp(8), dp(12), dp(8))
            masterBar = sliderRow(this, R.drawable.ic_sun, "Intensité générale", 100, Lights.master(context), { "$it %" }) { Lights.setMaster(context, it) }
            addView(View(context).apply { setBackgroundColor(PANEL_LINE) }, LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(6); bottomMargin = dp(6) })
            sliderRow(this, R.drawable.ic_fade, "Fondu entre ambiances", 20, Lights.fadeMs(context) / 250,
                { if (it == 0) "aucun" else String.format(java.util.Locale.FRANCE, "%.2f", it / 4.0).removeSuffix("0") + " s" }) { Lights.setFadeMs(context, it * 250) }
        })

        // quatre listes, une à la fois
        sceneList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        scenarioList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        seqList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fxList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun page(list: View, about: String, label: String, new: () -> Unit, models: (() -> Unit)? = null) = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(subText().apply { text = about; textSize = 13f; setPadding(dp(4), 0, dp(4), 0) })
            addView(list)
            addView(evenRow(listOf(iconButton(label, R.drawable.ic_plus, primary = true) { new() },
                iconButton("Éteindre (noir)", R.drawable.ic_stop) { tryScene(Lights.OFF) }), 48), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            if (models != null) addView(iconButton("Remettre les modèles", R.drawable.ic_sparkle) { models() }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(8) })
        }
        val lists = listOf(page(sceneList, "Une couleur, une intensité, un effet.", if (isPhone) "Ambiance" else "Nouvelle ambiance", { editScene(null) }),
            page(scenarioList, "Une ambiance différente pour chaque appareil.", if (isPhone) "Scénario" else "Nouveau scénario", { RigEditorActivity.openScenario(this, null) }) {
                val n = LightsPack.addScenarios(this); refreshLooks()
                toast(if (n > 0) "$n scénarios ajoutés ou adaptés à vos appareils." else if (LightsPack.build(Lights.devices(this)).isEmpty()) "Il faut au moins deux lumières pour un scénario." else "Tous les modèles sont déjà là.")
            },
            page(seqList, "Des ambiances l'une après l'autre.", if (isPhone) "Enchaînement" else "Nouvel enchaînement", { editSequence(null) }) {
                val n = LightsPack.addSequences(this); refreshLooks()
                toast(if (n > 0) "$n enchaînements ajoutés." else "Tous les modèles sont déjà là.")
            },
            page(fxList, "Par-dessus la lumière qui joue : éclat, flash, une moitié.", "Nouvel effet".takeIf { !isPhone } ?: "Effet", { LightsFx.edit(this, null) { refreshLooks() } }) {
                val n = LightsFx.addDefaults(this); refreshLooks()
                toast(if (n > 0) "$n effet" + (if (n > 1) "s ajoutés." else " ajouté.") else "Tous les modèles sont déjà là.")
            })
        gap(FolderTabs(this, Lights.TABS, lists), 14)

        // pendant la lecture d'une setlist
        gap(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = panel(); setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(titleText(15f).apply { text = "Pendant la lecture" })
            addView(subText().apply { text = "Pastilles de couleur à toucher"; setPadding(0, dp(6), 0, 0) })
            addView(chips(Lights.DOTS_LABELS, Lights.DOTS_MODES.indexOf(Lights.dotsMode(context))) { Lights.setDotsMode(context, Lights.DOTS_MODES[it]) }.apply { setPadding(0, dp(4), 0, dp(4)) })
            addView(subText().apply { text = "Ambiance des titres qui n'en ont pas"; setPadding(0, dp(6), 0, dp(4)) })
            defaultText = TextView(context).apply {
                setTextColor(TEXT_COLOR); textSize = 14f; background = buttonBackground(false); setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true; isFocusable = true; setOnClickListener { chooseDefault() }
            }
            addView(defaultText, LinearLayout.LayoutParams(-1, -2))
        }, 18)

        // onglets : DMX (réglages), Statut (page web du boîtier, ex. ESP32 en http://192.168.4.1), Atelier et Télécommande
        dmxPage = ScrollView(this).apply { addView(content) }
        statusPage = buildStatusPage()
        workshopPage = buildWorkshopPage()
        remotePage = buildRemotePage()
        val pages = android.widget.FrameLayout(this).apply {
            addView(dmxPage, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(statusPage, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(workshopPage, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(remotePage, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        tabs = TabRow(this, listOf(TabItem("DMX", R.drawable.ic_sliders), TabItem(if (isPhone) "Statut" else "Statut du boîtier", R.drawable.ic_wifi, 0xFF4FC3F7.toInt()),
            TabItem("Atelier", R.drawable.ic_palette, 0xFFFFC46B.toInt()),
            TabItem("Télécommande", R.drawable.ic_grid, 0xFF4ADE80.toInt())), stacked = isPhone) { showTab(it) }
        setContentView(BottomNav.under(this, LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(8), dp(10), dp(6)) })
            addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        }, BottomNav.LIGHTS))
        layoutWorkshop()
        showTab(0)
        applyBackground(R.drawable.logo_poultries_rooster)
        LightsPack.installOnce(this)
        refreshBox(); refreshLooks()
    }

    /** Grande carte en haut : l'envoi est-il actif, et vers quoi. Un appui l'active ou l'arrête. */
    private fun buildSendCard(): View {
        sendTitle = titleText(17f)
        status = subText().apply { textSize = 13f }
        sendIcon = ImageView(this).apply { setPadding(dp(9), dp(9), dp(9), dp(9)) }
        sendSwitch = Switch(this).apply {
            isChecked = Lights.enabled(context); contentDescription = "Envoyer les ambiances aux lumières"
            setOnCheckedChangeListener { _, c -> Lights.setEnabled(context, c); showStatus() }
        }
        sendCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(sendIcon, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0); addView(sendTitle); addView(status) }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(sendSwitch)
            isClickable = true; setOnClickListener { sendSwitch.toggle() }
        }
        return sendCard
    }

    /** Un réglage à glisser : icône, nom, curseur et valeur à droite. */
    private fun sliderRow(box: LinearLayout, icon: Int, label: String, max: Int, value: Int, show: (Int) -> String, title: TextView = titleText(14f), onChange: (Int) -> Unit): SeekBar {
        val v = TextView(this).apply { setTextColor(TEXT_COLOR); textSize = 14f; gravity = Gravity.END; text = show(value) }
        val bar = SeekBar(this).apply {
            this.max = max; progress = value; contentDescription = label
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { v.text = show(p); if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        box.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(context).apply { setImageDrawable(icon(icon)) }, LinearLayout.LayoutParams(dp(24), dp(24)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(title.apply { text = label; setPadding(dp(14), 0, 0, 0) })
                addView(bar, LinearLayout.LayoutParams(-1, dp(28)))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(v, LinearLayout.LayoutParams(dp(58), -2))
        })
        return bar
    }

    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        if (tab == 2) for ((id, label, res) in listOf(Triple(MENU_UNDO, "Annuler", R.drawable.ic_undo), Triple(MENU_REDO, "Rétablir", R.drawable.ic_redo))) {
            val can = (if (id == MENU_UNDO) wsUndo else wsRedo).isNotEmpty()
            menu.add(0, id, 0, label).setIcon(icon(res, if (can) TEXT_COLOR else 0xFF555B66.toInt())).setEnabled(can).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        }
        if (tab == 2) menu.add(0, MENU_SAVE, 0, "Enregistrer la création").setIcon(icon(R.drawable.ic_save)).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        menu.add(0, MENU_HELP, 1, "Aide").setIcon(icon(R.drawable.ic_help)).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
        return true
    }

    private fun help() = when (tab) {
        2 -> showHelp("Atelier", listOf(
            "Touchez une LED, ou glissez le doigt dessus pour en choisir plusieurs, puis une couleur ou un effet. Les lumières suivent en direct.",
            "Effet Musique : Sensibilité = plus ou moins de lumière pour un même son. Seuil = les sons sous le repère jaune ne comptent pas. Retombée = temps pour s'éteindre après un coup. Ces réglages sont enregistrés avec la création.",
            "Touchez le nom ⠿ d'un appareil pour choisir toutes ses LED ; glissez-le pour déplacer l'appareil.",
            "Chaque LED peut avoir sa couleur, son effet et sa vitesse. Sans LED choisie, la vitesse s'applique à toutes.",
            "Onglet Ambiances : les LED choisies jouent une ambiance, un scénario ou un enchaînement enregistré, sans toucher aux autres. D'un scénario, chaque appareil prend le rôle qu'il y tient. Une couleur ou « Retirer » les ramène à votre dessin.",
            "Repères : ✦ clignote, ⚡ flash, 〰 respiration, 🌈 arc-en-ciel, ➜ chenillard, 🎵 musique, 🤖 auto.",
            "Onglet Réglages : partir d'un modèle, enregistrer votre création, la rouvrir avec « Ouvrir ». Elle est rangée dans les ambiances (couleurs et effets seuls) ou dans les scénarios (si des LED jouent une lumière enregistrée), et sert ensuite partout : pastilles, pages, setlists, enchaînements.",
            "« Utiliser sur un titre » (Réglages) : choisissez la setlist, le titre et la page où votre création doit jouer.",
            "Onglet Outils : « Copier » puis « Coller » d'un appareil à l'autre, « Miroir » gauche-droite, « Dégradé » entre deux couleurs (LED choisies, sinon toutes).",
            "« Variantes » (Outils) : la même création dans une autre couleur, plus douce ou plus rapide, par exemple pour le refrain. L'originale ne change pas. Avec un tempo de titre, c'est lui qui donne le rythme des clignotements.",
            "↶ et ↷ en haut : annuler et rétablir.",
            "Le dessin en cours est gardé même si vous fermez l'application.",
            "« Éteindre (noir) » coupe les lumières sans effacer votre dessin."))
        3 -> showHelp("Télécommande", listOf(
            "Un bouton par lumière : un appui l'allume, un autre revient à ce qui jouait avant. Le bouton allumé est entouré de blanc.",
            "« Plein écran » : à confier à quelqu'un pendant le concert. L'écran reste allumé, et 🔒 empêche d'en sortir par erreur (appui long pour déverrouiller).",
            "« Modifier » : touchez un bouton pour changer sa lumière, son nom et son texte, ou l'enlever. « Ranger » : par couleur (au départ), par ordre alphabétique, ou dans votre ordre (appui long puis glisser). « Ajouter » en crée un avec n'importe quelle ambiance, scénario, enchaînement ou effet.",
            "Les flashs, « Pow ! » et les moitiés sont des effets (onglet DMX › Effets) : réglez-y leur durée, elle change aussi ici et dans le lecteur.",
            "« Tant qu'on appuie » : la lumière s'arrête quand on lève le doigt, pratique pour un flash. « Gros éclat » : plein feu d'un coup, puis la lumière se diffuse vers les bords et laisse revenir celle d'avant.",
            "Tout, Gauche, Droite (au-dessus des boutons) : où joue le prochain bouton touché. L'autre moitié garde sa lumière ; « Tout » puis une lumière reprend toute la scène.",
            "« Couper la gauche » et « Couper la droite » restent actifs jusqu'au prochain appui, même si vous changez de lumière.",
            "Dans « Modifier », chaque bouton a aussi son endroit : une moitié, certains appareils, ou la gauche puis la droite tout seul (au tempo du titre s'il en a un). Gauche et droite suivent la place des appareils dans Éclairage › Appareils ; un projecteur seul au milieu n'est d'aucun côté.",
            "Plus il y a de boutons, plus ils rétrécissent pour tous tenir à l'écran. Si le texte n'a plus la place, un appui long sur le bouton le montre.",
            "🎤 : la lumière suit le son, par le micro de cet appareil.",
            "« Noir » et « Fondu » éteignent tout ; un nouvel appui rallume comme avant.",
            "Un seul appareil à la fois doit envoyer aux lumières : deux qui envoient ensemble se contredisent.",
            "Dans le lecteur : appui long › « 💡 Lumières » › « Télécommande »."))
        1 -> showHelp("Statut du boîtier", listOf("La page du boîtier lui-même, lue sur son adresse.", "La tablette doit être sur le même Wi-Fi que lui. ↻ recharge la page."))
        else -> showHelp("Lumières", listOf(
            "La tablette envoie les ambiances en Wi-Fi (protocole Art-Net) à un boîtier « Art-Net vers DMX », relié par câble DMX aux projecteurs LED. La tablette et le boîtier doivent être sur le même Wi-Fi.",
            "Choisissez une ambiance par titre ou « à partir de cette page » : bibliothèque ⋮ › 💡 Lumières, ou appui long dans le lecteur.",
            "Ambiance : touchez le nom pour la modifier, la couleur (▶) pour l'envoyer tout de suite aux lumières. Elles sont rangées par couleur proche ; celles avec effets sont à la fin.",
            "Scénario : une ambiance par appareil, par exemple le PAR de gauche en rouge et la barre en bleu qui clignote.",
            "Enchaînement : des ambiances l'une après l'autre, chacune pendant sa durée, avec un fondu ou non, en boucle ou non.",
            "Effet : il passe par-dessus la lumière qui joue, puis la rend. Gros éclat (durée réglable), flash, moitié de scène coupée, gauche puis droite… Sur une page, il part quand vous y arrivez et les pages suivantes gardent la lumière d'avant. En bouton dans le lecteur (« Effets »), un flash dure tant que le doigt appuie.",
            "Scénarios, enchaînements et effets se choisissent comme une ambiance. Dans un scénario, un éclat part une fois au début et un flash continue.",
            "« Remettre les modèles » rajoute les scénarios et enchaînements tout prêts que vous avez supprimés, et adapte ces scénarios si vous avez changé d'appareils. Les vôtres ne changent pas.",
            "Fondu : la lumière passe en douceur d'une ambiance à l'autre. Les boutons d'effet et ⬛ Noir restent instantanés. « 🌘 Fondu au noir » baisse tout en 1 ou 2 s, quel que soit ce réglage.",
            "Pastilles : ronds de couleur dans le lecteur, un appui lance l'ambiance jusqu'à la prochaine page qui en change. Cochez la case devant chaque ambiance, scénario ou enchaînement à y montrer ; la case du haut les coche ou décoche tous.",
            "Ambiance par défaut : « Ne rien changer » garde celle du titre précédent."))
    }

    private var started = false
    override fun onResume() {
        super.onResume(); main.post(refreshStatus)
        // retour de l'éditeur visuel : appareils et scénarios ont pu changer
        if (started) { LightsPack.installOnce(this); refreshBox(); refreshLooks(); if (tab == 1) bindWifi(); if (tab == 2) workshopReload() }
        if (tab == 3) remote?.start()
        started = true; resumed = true; wsListen()
    }
    override fun onPause() { super.onPause(); resumed = false; remote?.stop(); wsListen(); main.removeCallbacks(refreshStatus); unbindWifi(); keepDraft() }

    // ---------- Onglet « Atelier » : dessiner la lumière LED par LED sur le matériel ----------

    private lateinit var workshopPage: LinearLayout
    private lateinit var ws: WorkshopView
    private lateinit var wsInfo: TextView
    private lateinit var wsScroll: ScrollView
    private lateinit var wsPanel: ScrollView
    private lateinit var wsSpeedBar: SeekBar
    private lateinit var wsSpeedLabel: TextView
    private lateinit var wsMaster: SeekBar
    /** Réglages de l'effet musique, montrés seulement quand il sert. */
    private lateinit var wsMicBox: LinearLayout
    private lateinit var wsMeter: MicMeter
    private lateinit var wsGateBar: SeekBar
    private lateinit var wsFallBar: SeekBar
    private var resumed = false
    /** Écoute le micro tant que son niveau est à l'écran, même sans lumières qui jouent. */
    private val wsMicTick = object : Runnable {
        override fun run() {
            if (!resumed || !wsMicBox.isShown) { Sound.unwatch(); return }
            Sound.watch(this@LightsActivity); wsMeter.invalidate()
            main.postDelayed(this, 50)
        }
    }
    private fun wsListen() { main.removeCallbacks(wsMicTick); wsMicTick.run() }
    private var wsFxTiles = listOf<IconButton>()
    private var wsDevices = mutableListOf<Lights.Device>()
    /** Ambiance ouverte dans l'atelier (null = nouvelle). */
    private var wsSceneId: String? = null
    private var wsName = ""
    /** Le dessin tel qu'il a été enregistré ou ouvert : sans changement depuis, inutile de l'enregistrer encore. */
    private var wsSaved: String? = null
    private fun wsDoc() = workshopScenario().toJson().toString()

    private companion object { const val MENU_SAVE = 9010; const val MENU_UNDO = 9011; const val MENU_REDO = 9012 }

    /** Dessin en cours, gardé en quittant l'écran ou l'application. À part des réglages : il ne va pas dans les sauvegardes. */
    private val draftPrefs get() = getSharedPreferences("atelier", MODE_PRIVATE)
    private var draftRead = false
    private fun keepDraft() {
        if (ws.colors.isEmpty()) return
        draftPrefs.edit().putString("draft", org.json.JSONObject().put("leds", ws.colors.size).put("id", wsSceneId ?: "").put("name", wsName).put("clean", wsSaved == wsDoc())
            .put("doc", workshopScenario().toJson()).toString()).apply()
    }
    private fun readDraft() {
        if (draftRead || ws.colors.isEmpty()) return
        draftRead = true
        if (ws.colors.any { it != 0 } || ws.looks.any { it != null }) return
        try {
            val o = org.json.JSONObject(draftPrefs.getString("draft", null) ?: return)
            if (o.optInt("leds") != ws.colors.size) return // le matériel a changé
            drawScenario(Lights.Scenario.from(o.getJSONObject("doc")))
            wsSceneId = o.optString("id").ifEmpty { null }; wsName = o.optString("name")
            wsSaved = if (o.optBoolean("clean")) wsDoc() else null
        } catch (e: org.json.JSONException) {}
    }

    private fun buildWorkshopPage(): LinearLayout = LinearLayout(this).apply {
        visibility = View.GONE
        ws = WorkshopView(context).apply {
            onSelection = { workshopInfo() }
            sceneOf = { workshopScene() }
            playing = { workshopLook() }
            lookName = { id -> if (id == Lights.AUTO_ID) "Auto" else wsNames.getOrPut(id) { Lights.sceneLabel(context, id).removePrefix("🎛 ").removePrefix("🔁 ").removePrefix("⚡ ") } }
            lookTint = { id -> Lights.TABS[lookKind(id)].tint }
            onMoved = { Lights.saveDevices(this@LightsActivity, wsDevices) }
        }
        wsScroll = ScrollView(context).apply { isFillViewport = true; addView(ws) }
        val pages = listOf(workshopColors(), workshopEffects(), workshopLooks(), workshopTools(), workshopSettings())
        // les pages gardent la même hauteur : le dessin au-dessus ne bouge pas en changeant d'onglet
        fun show(i: Int) = pages.forEachIndexed { k, v -> v.visibility = if (k == i) View.VISIBLE else View.INVISIBLE }.also { wsListen() }
        wsInfo = subText().apply { textSize = if (isPhone) 12f else 14f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END; minLines = if (isPhone) 2 else 1 }
        wsPanel = ScrollView(context).apply { addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; background = panel(16); setPadding(dp(8), dp(8), dp(8), dp(8))
                addView(TabRow(context, listOf(TabItem("Couleurs", R.drawable.ic_palette), TabItem("Effets", R.drawable.ic_sparkle),
                    TabItem("Ambiances", R.drawable.ic_bulb_line), TabItem("Outils", R.drawable.ic_pencil), TabItem("Réglages", R.drawable.ic_tune)), stacked = isPhone) { show(it) })
                addView(android.widget.FrameLayout(context).apply { pages.forEach { addView(it, android.widget.FrameLayout.LayoutParams(-1, -2)) } },
                    LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; background = panel(12); setPadding(dp(10), dp(5), dp(10), dp(5))
                addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_info, 0xFF82B1FF.toInt())) }, LinearLayout.LayoutParams(dp(20), dp(20)))
                addView(wsInfo, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(8) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }) }
        addView(wsScroll); addView(wsPanel)
        show(0)
    }

    /** Dessin au-dessus des réglages ; côte à côte sur un téléphone couché. */
    private fun layoutWorkshop() {
        val c = resources.configuration
        val side = c.screenWidthDp > c.screenHeightDp && c.screenHeightDp < 600
        workshopPage.orientation = if (side) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        workshopPage.setPadding(dp(10), 0, dp(10), 0)
        wsScroll.layoutParams = if (side) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, 0, 1f)
        wsPanel.layoutParams = (if (side) LinearLayout.LayoutParams(0, -1, 1f) else LinearLayout.LayoutParams(-1, -2)).apply { if (side) leftMargin = dp(8) else topMargin = dp(8) }
    }
    override fun onConfigurationChanged(c: android.content.res.Configuration) { super.onConfigurationChanged(c); layoutWorkshop() }

    /** Range des éléments sur une ou plusieurs lignes de même largeur. */
    private fun grid(views: List<View>, perRow: Int, heightDp: Int): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        views.chunked(perRow).forEachIndexed { i, r -> addView(evenRow(r, heightDp, 6), LinearLayout.LayoutParams(-1, -2).apply { if (i > 0) topMargin = dp(6) }) }
    }

    private val wsPalette = listOf(0xFF0000, 0xFF6E00, 0xFFC800, 0x00FF1E, 0x00DCFF, 0x0028FF, 0x8C00FF, 0xFF1E78, 0xFFFFFF, 0xFFB060, 0)
    private val wsPaletteNames = listOf("Rouge", "Orange", "Jaune", "Vert", "Cyan", "Bleu", "Violet", "Rose", "Blanc", "Blanc chaud", "LED éteinte")

    // ---------- annuler et rétablir ----------

    /** Un état du dessin ; [saved] : voir [wsSaved]. */
    private data class WsState(val colors: List<Int>, val fx: List<String>, val speed: List<Int>, val mic: List<Lights.Mic>, val looks: List<String?>, val id: String?, val name: String, val saved: String?) {
        fun sameDrawing(o: WsState) = colors == o.colors && fx == o.fx && speed == o.speed && mic == o.mic && looks == o.looks
    }
    private val wsUndo = ArrayList<WsState>()
    private val wsRedo = ArrayList<WsState>()
    private var wsLast: WsState? = null
    /** Réglage en cours (curseur, fenêtre de couleur) : tous ses changements ne font qu'une étape. */
    private var wsMerge: String? = null
    private fun wsState() = WsState(ws.colors.toList(), ws.fx.toList(), ws.speed.toList(), ws.mic.toList(), ws.looks.toList(), wsSceneId, wsName, wsSaved)

    /** Retient l'état d'avant si le dessin a changé. */
    private fun wsMark(merge: String?) {
        val now = wsState(); val last = wsLast; wsLast = now
        if (last == null || last.colors.size != now.colors.size) { wsUndo.clear(); wsRedo.clear() }
        else if (!last.sameDrawing(now)) {
            if (merge == null || merge != wsMerge) { wsUndo.add(last); if (wsUndo.size > 60) wsUndo.removeAt(0) }
            wsMerge = merge; wsRedo.clear()
        }
        invalidateOptionsMenu()
    }
    private fun wsStep(from: ArrayList<WsState>, to: ArrayList<WsState>) {
        val s = from.removeLastOrNull() ?: return
        to.add(wsState())
        for (g in ws.colors.indices) { ws.colors[g] = s.colors[g]; ws.fx[g] = s.fx[g]; ws.speed[g] = s.speed[g]; ws.mic[g] = s.mic[g]; ws.looks[g] = s.looks[g] }
        wsSceneId = s.id; wsName = s.name; wsSaved = s.saved; wsLast = s; wsMerge = null
        workshopInfo(); workshopLive()
    }
    /** La création [oldId] vient d'être enregistrée : revenir en arrière garde son identifiant et son nom. */
    private fun wsKeepIdentity(oldId: String?, oldName: String) {
        for (l in listOf(wsUndo, wsRedo)) for (i in l.indices) if (l[i].id == oldId && l[i].name == oldName) l[i] = l[i].copy(id = wsSceneId, name = wsName, saved = wsSaved)
        wsLast = wsState()
    }

    // ---------- outils ----------

    private class Led(val color: Int, val fx: String, val speed: Int, val mic: Lights.Mic, val look: String?)
    private var wsClip = listOf<Led>()
    private fun led(g: Int) = Led(ws.colors[g], ws.fx[g], ws.speed[g], ws.mic[g], ws.looks[g])
    private fun putLed(g: Int, l: Led) { ws.colors[g] = l.color; ws.fx[g] = l.fx; ws.speed[g] = l.speed; ws.mic[g] = l.mic; ws.looks[g] = l.look?.takeIf { wsCanPlay(it) } }
    /** Ce qui contient la création ouverte ne peut pas y entrer. */
    private fun wsCanPlay(id: String) = wsSceneId.let { it == null || !Lights.uses(this, id, it) }
    /** LED concernées par le miroir et le dégradé, rangée par rangée, de gauche à droite : les LED choisies (au moins deux), sinon toutes. */
    private fun wsRows() = WorkshopTools.rows(ws.rig).map { r -> if (ws.selected.size > 1) r.filter { it in ws.selected } else r }.filter { it.size > 1 }

    private fun workshopTools(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val h = if (isPhone) 52 else 64
        addView(evenRow(listOf(
            iconButton("Copier", R.drawable.ic_copy, 0xFF4FC3F7.toInt(), vertical = true) { workshopCopy() },
            iconButton("Coller", R.drawable.ic_clipboard, 0xFF4FC3F7.toInt(), vertical = true) { workshopPaste() },
            iconButton("Miroir", R.drawable.ic_mirror, 0xFFFFC107.toInt(), vertical = true) { workshopMirror() }), h, 6))
        addView(evenRow(listOf(
            iconButton("Dégradé", R.drawable.ic_fade, 0xFFFF80C0.toInt(), vertical = true) { workshopGradient() },
            iconButton("Variantes", R.drawable.ic_layers, 0xFFC4A7FF.toInt(), vertical = true) { workshopVariants() }), h, 6), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun workshopCopy() {
        if (ws.selected.isEmpty()) { toast("Choisissez d'abord les LED à copier, ou touchez le nom d'un appareil."); return }
        wsClip = ws.selected.sorted().map { led(it) }
        toast("${wsClip.size} LED copiée" + (if (wsClip.size > 1) "s" else "") + ". Choisissez où, par exemple le nom d'un autre appareil, puis « Coller ».")
    }
    /** Dans l'ordre des LED choisies ; s'il y en a plus que de copiées, le motif se répète. */
    private fun workshopPaste() {
        if (wsClip.isEmpty()) { toast("Copiez d'abord des LED."); return }
        if (ws.selected.isEmpty()) { toast("Choisissez d'abord où coller : des LED, ou le nom d'un appareil."); return }
        ws.selected.sorted().forEachIndexed { i, g -> putLed(g, wsClip[i % wsClip.size]) }
        workshopInfo(); workshopLive()
    }

    private fun workshopMirror() {
        val rows = wsRows()
        if (rows.isEmpty()) { toast("Il faut au moins deux LED côte à côte."); return }
        AlertDialog.Builder(this).setTitle("Miroir" + if (ws.selected.size > 1) " (LED choisies)" else "")
            .setItems(arrayOf("Copier la gauche à droite", "Copier la droite à gauche", "Échanger gauche et droite")) { _, how ->
                val was = ws.colors.indices.map { led(it) }
                for (r in rows) for ((to, from) in WorkshopTools.mirror(r, how)) putLed(to, was[from])
                workshopInfo(); workshopLive()
            }.setNegativeButton("Annuler", null).show()
    }

    /** Pastilles de couleur à toucher ; [selected] : celle qui est entourée. */
    private fun swatches(colors: List<Int>, what: String, selected: () -> Int?, onPick: (Int) -> Unit): View {
        val cells = colors.map { c -> View(this).apply { isFocusable = true; helpTip(what + wsPaletteNames[wsPalette.indexOf(c)].lowercase()) } }
        fun paint() = cells.forEachIndexed { i, v -> val on = colors[i] == selected(); v.background = roundRect(colors[i] or 0xFF000000.toInt(), if (on) Color.WHITE else 0x66FFFFFF, 10, if (on) 4 else 1) }
        cells.forEachIndexed { i, v -> v.setOnClickListener { onPick(colors[i]); paint() } }
        paint()
        return grid(cells, 5, 40)
    }

    private var wsDialogs = 0
    private fun workshopGradient() {
        val rows = wsRows()
        if (rows.isEmpty()) { toast("Il faut au moins deux LED côte à côte."); return }
        var a = ws.colors[rows[0].first()].takeIf { it != 0 } ?: wsPalette[5]; var b = ws.colors[rows[0].last()].takeIf { it != 0 } ?: wsPalette[7]
        val key = "grad${wsDialogs++}"; val before = wsState()
        fun show() {
            for (r in rows) { val c = WorkshopTemplates.grad(r.size, listOf(a, b)); r.forEachIndexed { i, g -> redraw(g); ws.colors[g] = c[i] } }
            workshopInfo(); workshopLive(false, key)
        }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8))
            addView(subText().apply { text = "À gauche" }); addView(swatches(wsPalette.filter { it != 0 }, "Gauche : ", { a }) { a = it; show() })
            addView(subText().apply { text = "À droite"; setPadding(0, dp(12), 0, 0) }); addView(swatches(wsPalette.filter { it != 0 }, "Droite : ", { b }) { b = it; show() }) }
        fun cancel() { if (!wsState().sameDrawing(before)) { wsStep(wsUndo, wsRedo); wsRedo.clear(); invalidateOptionsMenu() } }
        show()
        AlertDialog.Builder(this).setTitle("Dégradé" + if (ws.selected.size > 1) " (LED choisies)" else "").setView(box)
            .setPositiveButton("OK", null).setNegativeButton("Annuler") { _, _ -> cancel() }.setOnCancelListener { cancel() }.show()
    }

    /** La même création dans une autre couleur, plus douce, plus vive… C'est une nouvelle création : celle d'origine reste telle quelle. */
    private fun workshopVariants() {
        if (ws.colors.all { it == 0 } && ws.looks.all { it == null }) { toast("Dessinez d'abord une lumière, ou ouvrez une création."); return }
        val base = wsName
        fun vary(suffix: String, how: () -> Unit) {
            // une ambiance devient un dessin ; un scénario ou un enchaînement ne se retouche pas d'ici
            for (g in ws.looks.indices) if (Lights.scene(this, ws.looks[g]) != null) redraw(g)
            how()
            wsSceneId = null; if (base.isNotBlank()) wsName = "$base ($suffix)"
            workshopInfo(); workshopLive()
        }
        fun speed(by: Int) = ws.speed.indices.forEach { ws.speed[it] = (ws.speed[it] + by).coerceIn(1, 10) }
        fun light(by: Float) = ws.colors.indices.forEach { ws.colors[it] = WorkshopTools.brighten(ws.colors[it], by) }
        val stuck = ws.looks.any { it != null && Lights.scene(this, it) == null }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8))
            addView(subText().apply { text = "Une nouvelle création à enregistrer ; celle d'origine ne change pas. ↶ pour revenir." +
                if (stuck) "\nLes LED qui jouent un scénario ou un enchaînement restent comme elles sont." else "" })
            addView(subText().apply { text = "Dans une autre couleur"; setPadding(0, dp(12), 0, 0) })
            var last: Int? = null
            addView(swatches(wsPalette.take(8), "En ", { last }) { c -> last = c; vary("en " + wsPaletteNames[wsPalette.indexOf(c)].lowercase()) { WorkshopTools.recolor(ws.colors, c).copyInto(ws.colors) } })
            addView(evenRow(listOf(
                iconButton("Plus doux", R.drawable.ic_moon) { vary("doux") { light(0.6f); speed(-2); for (g in ws.fx.indices) if (ws.fx[g] == Lights.FX_STROBE || ws.fx[g] == Lights.FX_BLINK) ws.fx[g] = Lights.FX_PULSE } },
                iconButton("Plus vif", R.drawable.ic_sun) { vary("vif") { light(1.7f); speed(2) } }), 46), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
            addView(evenRow(listOf(
                iconButton("Plus lent", R.drawable.ic_timer) { vary("lent") { speed(-2) } },
                iconButton("Plus rapide", R.drawable.ic_forward) { vary("rapide") { speed(2) } }), 46), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) }) }
        AlertDialog.Builder(this).setTitle("Variantes").setView(ScrollView(this).apply { addView(box) }).setPositiveButton("OK", null)
            .setNeutralButton("Enregistrer") { _, _ -> workshopSave() }.show()
    }

    /** Une touche = la couleur des LED choisies. */
    private fun workshopColors(): View {
        val colors = wsPalette; val names = wsPaletteNames
        val cells = colors.mapIndexed { i, c ->
            TextView(this).apply {
                gravity = Gravity.CENTER; text = if (c == 0) "✕" else ""; setTextColor(Color.WHITE); textSize = 16f
                background = android.graphics.drawable.StateListDrawable().apply {
                    val col = if (c == 0) 0xFF202329.toInt() else c or 0xFF000000.toInt()
                    addState(intArrayOf(android.R.attr.state_pressed), roundRect(col, Color.WHITE, 10, 3))
                    addState(intArrayOf(android.R.attr.state_focused), roundRect(col, Color.WHITE, 10, 3))
                    addState(intArrayOf(), roundRect(col, 0x88FFFFFF.toInt(), 10, 1))
                }
                isFocusable = true; helpTip(names[i])
                setOnClickListener {
                    if (ws.selected.isEmpty()) { toast("Choisissez d'abord des LED (appui, ou glissez le doigt dessus)."); return@setOnClickListener }
                    for (g in ws.selected) { ws.colors[g] = c; ws.looks[g] = null }
                    workshopInfo(); workshopLive()
                }
            }
        } + ImageView(this).apply {
            // roue des couleurs : n'importe quelle autre couleur
            background = buttonBackground(false); setPadding(dp(5), dp(5), dp(5), dp(5)); isFocusable = true
            setImageDrawable(android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL; gradientType = android.graphics.drawable.GradientDrawable.SWEEP_GRADIENT
                setColors(intArrayOf(Color.RED, Color.MAGENTA, Color.BLUE, Color.CYAN, Color.GREEN, Color.YELLOW, Color.RED)); setSize(dp(28), dp(28))
            })
            helpTip("Autre couleur"); setOnClickListener { workshopCustomColor() }
        }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(grid(cells, if (isPhone) 6 else 12, if (isPhone) 38 else 48))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                fun b(v: View, w: Float) = addView(v, LinearLayout.LayoutParams(0, dp(if (isPhone) 42 else 50), w).apply { if (childCount > 0) leftMargin = dp(6) })
                b(iconButton("Tout", R.drawable.ic_grid) { ws.selected.clear(); ws.selected.addAll(ws.colors.indices); workshopInfo() }, 1f)
                b(iconButton("Aucune", R.drawable.ic_blink) { ws.selected.clear(); workshopInfo() }, 1.2f)
                b(iconButton("Éteindre (noir)", R.drawable.ic_stop, primary = true) { tryScene(Lights.OFF) }, 1.8f)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }

    /** Effet et vitesse des LED choisies. */
    private fun workshopEffects(): View {
        val icons = listOf(R.drawable.ic_dot, R.drawable.ic_power, R.drawable.ic_flash, R.drawable.ic_pulse, R.drawable.ic_rainbow, R.drawable.ic_chase, R.drawable.ic_music, R.drawable.ic_robot)
        wsFxTiles = Lights.EFFECTS.mapIndexed { i, f -> iconButton(WorkshopView.fxName(f), icons[i], 0xFFD9B3FF.toInt(), vertical = true) { workshopSetFx(f) } }
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(grid(wsFxTiles, if (isPhone) 4 else 8, if (isPhone) 52 else 64))
            wsSpeedLabel = titleText(14f)
            wsSpeedBar = sliderRow(this, R.drawable.ic_forward, "Vitesse", 9, 4, { "${it + 1} / 10" }, wsSpeedLabel) { p ->
                for (g in ws.selected) if (Lights.scene(this@LightsActivity, ws.looks[g]) != null) redraw(g) // une ambiance devient un dessin à retoucher
                for (g in ws.selected.ifEmpty { ws.speed.indices }) ws.speed[g] = p + 1
                ws.invalidate(); workshopLive(merge = "speed" + ws.selected)
            }
            wsMicBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
            wsMeter = MicMeter(context).apply { contentDescription = "Niveau du micro"; setOnClickListener { askMic() } }
            wsMicBox.addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_music)) }, LinearLayout.LayoutParams(dp(24), dp(24)))
                addView(wsMeter, LinearLayout.LayoutParams(0, dp(24), 1f).apply { leftMargin = dp(14); rightMargin = dp(14) })
                addView(subText().apply { text = "Micro"; gravity = Gravity.END }, LinearLayout.LayoutParams(dp(58), -2))
            })
            wsGateBar = sliderRow(wsMicBox, R.drawable.ic_tune, "Seuil (ignorer les petits sons)", Sound.MAX_GATE, 0, { if (it == 0) "aucun" else "${it * 10} %" }) { p -> workshopSetMic("gate") { it.copy(gate = p) } }
            wsFallBar = sliderRow(wsMicBox, R.drawable.ic_fade, "Retombée après un coup", Sound.MAX_FALL - 1, Sound.FALL - 1,
                { String.format(java.util.Locale.FRENCH, "%.1f s", Sound.fallSeconds(it + 1)) }) { p -> workshopSetMic("fall") { it.copy(fall = p + 1) } }
            addView(wsMicBox)
        }
    }

    /** Effet de la LED [g], qu'il vienne du dessin ou de l'ambiance qu'elle joue (null = scénario ou enchaînement). */
    private fun fxOf(g: Int): String? {
        val id = ws.looks[g] ?: return ws.fx[g]
        return (lookOf(id) as? Lights.Scene)?.effectAt(rankIn(g))
    }
    private fun rankIn(g: Int) = g - ws.rig.patches.first { g in it.first until it.first + it.device.count }.first
    /** LED réglées par les curseurs de l'effet musique : parmi les LED choisies, sinon dans tout le dessin. */
    private fun musicLeds() = ws.selected.ifEmpty { ws.fx.indices.filter { ws.looks[it] == null } }.filter { fxOf(it) == Lights.FX_MUSIC }

    private fun workshopSetMic(what: String, change: (Lights.Mic) -> Lights.Mic) {
        val leds = musicLeds()
        for (g in leds) { redraw(g); ws.mic[g] = change(ws.mic[g]) }
        workshopInfo(); workshopLive(merge = what + ws.selected)
    }

    /** Une lumière enregistrée pour les LED choisies seulement. */
    private fun workshopLooks(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val names = listOf("Ambiance", "Scénario", "Enchaînement", "Effet")
        addView(evenRow(Lights.TABS.mapIndexed { i, t -> iconButton(names[i], t.icon, t.tint, vertical = true) { workshopPick(i) }.apply { if (isPhone && i == 2) text.text = "Enchaîn." } }, if (isPhone) 58 else 66, 6))
        addView(iconButton("Retirer des LED choisies", R.drawable.ic_undo) {
            if (ws.selected.none { ws.looks[it] != null }) toast("Choisissez d'abord des LED qui jouent une ambiance, un scénario ou un enchaînement.")
            else { ws.selected.forEach { ws.looks[it] = null }; workshopInfo(); workshopLive() }
        }, LinearLayout.LayoutParams(-1, dp(if (isPhone) 42 else 50)).apply { topMargin = dp(8) })
    }

    /** Lumières enregistrées utilisées par le dessin, prêtes à jouer, et leurs noms (relues quand les listes changent). */
    private val wsLooks = HashMap<String, Lights.Look?>()
    private val wsNames = HashMap<String, String>()
    private fun lookOf(id: String): Lights.Look? { if (id !in wsLooks) wsLooks[id] = Lights.look(this, id); return wsLooks[id] }
    /** Rang dans [Lights.TABS] : ambiance, scénario ou enchaînement. */
    private fun lookKind(id: String) = when (lookOf(id)) { is Lights.ScenarioLook -> 1; is Lights.SequenceLook -> 2; is LightsFx.FxLook -> 3; else -> 0 }

    /** Le dessin de la LED [g] prend la couleur, l'effet et la vitesse de l'ambiance qu'elle joue, pour les retoucher. */
    private fun redraw(g: Int) {
        val id = ws.looks[g] ?: return
        ws.looks[g] = null
        val s = lookOf(id) as? Lights.Scene
        if (s != null) drawLed(g, s, rankIn(g)) else if (ws.colors[g] == 0) ws.colors[g] = 0xFFFFFF
    }
    private fun drawLed(g: Int, s: Lights.Scene, idx: Int) {
        ws.colors[g] = if (s.pattern.isNotEmpty()) s.pattern[idx % s.pattern.size] else (s.r shl 16) or (s.g shl 8) or s.b
        ws.fx[g] = s.effectAt(idx); ws.speed[g] = s.speedAt(idx); ws.mic[g] = s.micAt(idx)
    }

    private fun workshopPick(kind: Int) {
        if (ws.selected.isEmpty()) { toast("Choisissez d'abord des LED, ou touchez le nom d'un appareil."); return }
        val devs = ws.rig.patches.filter { p -> ws.selected.any { it in p.first until p.first + p.device.count } }.map { it.device }
        val groups: List<Pair<String, List<Triple<String, String, String>>>> = when (kind) {
            0 -> Lights.byColor(Lights.scenes(this)).map { (t, l) -> t to l.map { Triple(it.id, it.name, sceneSub(it)) } }
            1 -> listOf("Chaque appareil prend le rôle qu'il a dans le scénario" to Lights.scenarios(this).map { t ->
                Triple(t.id, t.name, devs.joinToString(" • ") { d -> "${d.name} : ${roleIn(t, d)}" }) })
            3 -> listOf("" to LightsFx.list(this).map { Triple(it.id, it.name, LightsFx.about(this, it)) })
            else -> listOf("" to Lights.sequences(this).map { q -> Triple(q.id, q.name, q.steps.joinToString(" › ") { Lights.sceneLabel(this, it.scene) }) })
        }.map { (t, l) -> t to l.filter { wsCanPlay(it.first) } }.filter { it.second.isNotEmpty() }
        if (groups.isEmpty()) { toast(if (kind == 1) "Aucun scénario pour l'instant (onglet DMX)." else "Rien à choisir pour l'instant (onglet DMX)."); return }
        val where = devs.singleOrNull()?.name ?: "${devs.size} appareils"
        lookDialog("${listOf("Ambiance", "Scénario", "Enchaînement", "Effet")[kind]} : $where", groups, ws.selected.map { ws.looks[it] }.distinct().singleOrNull()) { id ->
            for (g in ws.selected) ws.looks[g] = id
            if (lookOf(id)?.listens == true) askMic()
            workshopInfo(); workshopLive()
        }
    }

    /** Ce que joue l'appareil [d] dans le scénario [t]. */
    private fun roleIn(t: Lights.Scenario, d: Lights.Device): String {
        val roles = (0 until d.count).map { t.partOf(d, it) }.distinct()
        return if (roles.size > 1) "LED par LED" else roles.firstOrNull()?.let { Lights.sceneLabel(this, it).substringBefore(" (") } ?: if (t.base != null) "dessin de l'atelier" else "éteint"
    }

    /** Liste de lumières enregistrées, par groupes, avec leurs couleurs. */
    private fun lookDialog(title: String, groups: List<Pair<String, List<Triple<String, String, String>>>>, current: String?, onPicked: (String) -> Unit) {
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8)) }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(ScrollView(this).apply { addView(list) }).setNegativeButton("Annuler", null).create()
        for ((t, items) in groups) {
            if (t.isNotEmpty()) list.addView(subText().apply { text = t; setPadding(dp(4), dp(6), dp(4), dp(6)) })
            for ((id, name, sub) in items) list.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), dp(8), dp(10), dp(8))
                background = if (id == current) roundRect(RED_TINT, RED, 10, 2) else cardBackground()
                isClickable = true; isFocusable = true; contentDescription = name
                addView(swatch(id), LinearLayout.LayoutParams(dp(36), dp(36)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, 0, 0)
                    addView(titleText(15f).apply { text = name })
                    if (sub.isNotEmpty()) addView(subText().apply { text = sub; textSize = 12.5f; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener { dialog.dismiss(); onPicked(id) }
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) })
        }
        dialog.show()
    }

    private fun workshopSettings(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(evenRow(listOf(
            iconButton("Nouvelle", R.drawable.ic_new, vertical = true) { workshopClear() },
            iconButton("Modèles", R.drawable.ic_template, 0xFFC4A7FF.toInt(), vertical = true) { workshopTemplates() },
            iconButton("Ouvrir", R.drawable.ic_open, 0xFFFFC107.toInt(), vertical = true) { workshopOpen() },
            iconButton("Enregistrer", R.drawable.ic_save, 0xFFC4A7FF.toInt(), vertical = true) { workshopSave() }), if (isPhone) 58 else 66, 6))
        addView(iconButton("Utiliser sur un titre", R.drawable.ic_music, 0xFFE0B3FF.toInt()) { workshopUse() }, LinearLayout.LayoutParams(-1, dp(44)).apply { topMargin = dp(6); bottomMargin = dp(6) })
        wsMaster = sliderRow(this, R.drawable.ic_sun, "Intensité générale", 100, Lights.master(context), { "$it %" }) {
            Lights.setMaster(context, it)
            // une création rouverte et retouchée : le réglage ne doit pas remettre la version enregistrée
            if (wsSceneId != null && Lights.Output.currentId == wsSceneId) workshopLive(false)
        }
    }

    private fun workshopClear() {
        fun clear() { wsSceneId = null; wsName = ""; ws.colors.fill(0); ws.fx.fill(Lights.FX_FIXED); ws.speed.fill(5); ws.mic.fill(Lights.Mic()); ws.looks.fill(null); ws.selected.clear(); workshopInfo(); workshopLive() }
        if (ws.colors.any { it != 0 } || ws.looks.any { it != null }) confirm("Repartir d'un dessin vide ? Ce qui n'est pas enregistré sera perdu.", "Repartir de zéro") { clear() } else clear()
    }

    /** Recharge le matériel (il a pu changer dans l'onglet DMX). */
    private fun workshopReload() {
        wsDevices = Lights.devices(this)
        ws.setRig(wsDevices, Lights.buildRig(wsDevices, Lights.universe(this)))
        wsLooks.clear(); wsNames.clear()
        readDraft()
        wsMark(null)
        workshopInfo()
    }

    private fun workshopInfo() {
        ws.invalidate()
        val sel = ws.selected
        wsInfo.text = (if (wsSceneId != null) "« $wsName »  •  " else "") + when {
            ws.colors.isEmpty() -> "Ajoutez votre matériel dans l'onglet DMX › Appareils."
            sel.isEmpty() -> "Touchez une LED, glissez pour en sélectionner plusieurs, puis choisissez une couleur ou un effet."
            else -> "${sel.size} LED : " + sel.sorted().joinToString(", ") { (it + 1).toString() } +
                (sel.map { ws.looks[it] }.distinct().singleOrNull()?.let { "  •  " + Lights.sceneLabel(this, it) } ?: "")
        }
        // l'onglet Effets montre l'effet et la vitesse des LED choisies
        val f = sel.map { if (ws.looks[it] != null) null else ws.fx[it] }.distinct().singleOrNull()
        wsFxTiles.forEachIndexed { i, b -> b.primary = Lights.EFFECTS[i] == f }
        (sel.firstOrNull() ?: ws.speed.indices.firstOrNull())?.let { wsSpeedBar.progress = ws.speed[it] - 1 }
        // avec l'effet musique, la vitesse est une sensibilité, et il a ses propres réglages
        val music = musicLeds()
        val moving = (sel.ifEmpty { ws.fx.indices }).mapNotNull { fxOf(it) }.filter { it != Lights.FX_FIXED && it != Lights.FX_AUTO }
        wsSpeedLabel.text = if (music.isEmpty()) "Vitesse" else if (moving.all { it == Lights.FX_MUSIC }) "Sensibilité à la musique" else "Vitesse (musique : sensibilité)"
        wsSpeedBar.contentDescription = wsSpeedLabel.text
        music.firstOrNull()?.let { g ->
            val m = if (ws.looks[g] == null) ws.mic[g] else (lookOf(ws.looks[g]!!) as Lights.Scene).micAt(rankIn(g))
            wsGateBar.progress = m.gate; wsFallBar.progress = m.fall - 1; wsMeter.gate = m.gate
        }
        val show = if (music.isEmpty()) View.GONE else View.VISIBLE
        if (wsMicBox.visibility != show) {
            wsMicBox.visibility = show; wsListen()
            // les réglages prennent de la place sur le dessin : il montre l'appareil que l'on règle
            if (show == View.VISIBLE) sel.firstOrNull()?.let { g -> wsScroll.post { wsScroll.scrollTo(0, ws.topOf(g) - dp(6)) } }
        }
    }

    private fun workshopScene(): Lights.Scene {
        val first = ws.colors.firstOrNull { it != 0 } ?: 0
        // effet principal = le plus courant parmi les LED animées ; les autres LED animées gardent le leur
        val main = ws.fx.filter { it != Lights.FX_FIXED }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: Lights.FX_FIXED
        // vitesse principale = la plus courante ; les LED qui en ont une autre la gardent
        val wsSpeed = ws.speed.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 5
        val musicLeds = ws.fx.indices.filter { ws.fx[it] == Lights.FX_MUSIC }
        val wsMic = musicLeds.groupingBy { ws.mic[it] }.eachCount().maxByOrNull { it.value }?.key ?: Lights.Mic()
        return Lights.Scene(wsSceneId ?: "workshop", wsName.ifBlank { "Atelier" }, (first shr 16) and 0xFF, (first shr 8) and 0xFF, first and 0xFF,
            effect = main, speed = wsSpeed, pattern = ws.colors.toList().ifEmpty { listOf(0) }, chain = true,
            still = ws.fx.indices.filter { ws.fx[it] == Lights.FX_FIXED }.toSet(),
            ledFx = ws.fx.indices.filter { ws.fx[it] != Lights.FX_FIXED && ws.fx[it] != main }.associateWith { ws.fx[it] },
            ledSpeed = ws.speed.indices.filter { ws.speed[it] != wsSpeed }.associateWith { ws.speed[it] },
            mic = wsMic, ledMic = musicLeds.filter { ws.mic[it] != wsMic }.associateWith { ws.mic[it] })
    }

    /** La création en cours, dessin et lumières enregistrées ; un appareil dont toutes les LED jouent la même la reçoit en entier. */
    private fun workshopScenario(): Lights.Scenario {
        val sc = Lights.Scenario(wsSceneId ?: "workshop", wsName.ifBlank { "Atelier" }, base = workshopScene().apply { id = "drawing"; name = "" })
        for (p in ws.rig.patches) {
            val ids = (0 until p.device.count).map { ws.looks[p.first + it] }
            ids.distinct().singleOrNull()?.let { sc.parts[p.device.id] = it } ?: ids.forEachIndexed { k, id -> if (id != null) sc.parts[Lights.segKey(p.device.id, k)] = id }
        }
        return sc
    }
    private fun workshopLook(): Lights.Look {
        if (ws.looks.all { it == null }) return workshopScene()
        val sc = workshopScenario()
        val parts = HashMap<String, Lights.Look>()
        for ((k, id) in sc.parts) lookOf(id)?.let { parts[k] = it }
        return Lights.ScenarioLook(sc.id, sc.name, parts, sc.base)
    }

    /** Essai en direct sur les lumières. */
    private fun workshopLive(restart: Boolean = true, merge: String? = null) {
        wsMark(merge)
        if (restart) ws.restart()
        if (Lights.enabled(this) && ws.colors.isNotEmpty()) Lights.Output.play(this, workshopLook())
    }

    /** Effet des LED choisies : chacune peut avoir le sien (un PAR qui clignote, un en arc-en-ciel, un fixe…). */
    private fun workshopSetFx(f: String) {
        if (ws.selected.isEmpty()) { toast("Choisissez d'abord des LED."); return }
        for (g in ws.selected) { redraw(g); ws.fx[g] = f }
        if (f == Lights.FX_MUSIC) askMic()
        if (f == Lights.FX_AUTO) {
            val noAuto = ws.selected.filter { g -> ws.rig.patches.none { p -> g in p.first until p.first + p.device.count && p.device.hasAuto } }
            if (noAuto.isNotEmpty()) toast("LED " + noAuto.sorted().joinToString(", ") { (it + 1).toString() } +
                " : cet appareil n'a pas de mode musique déclaré (canal « auto »), sa couleur va respirer à la place.")
        }
        if (f == Lights.FX_CHASE && ws.selected.size == 1)
            toast("Chenillard : il passe d'une LED « chenillard » à la suivante. Seule, elle clignote : choisissez-en plusieurs.")
        workshopInfo(); workshopLive()
    }

    private fun workshopCustomColor() {
        if (ws.selected.isEmpty()) { toast("Choisissez d'abord des LED."); return }
        var r = 255; var g = 255; var b = 255
        ws.colors[ws.selected.first()].takeIf { it != 0 }?.let { r = (it shr 16) and 0xFF; g = (it shr 8) and 0xFF; b = it and 0xFF }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val key = "color${wsDialogs++}"
        val prev = View(this); box.addView(prev, LinearLayout.LayoutParams(-1, dp(36)))
        fun show() {
            prev.background = roundRect(Color.rgb(r, g, b), 0xFF555555.toInt(), 8, 1)
            for (k in ws.selected) { ws.colors[k] = (r shl 16) or (g shl 8) or b; ws.looks[k] = null }
            ws.invalidate(); workshopLive(merge = key)
        }
        seek(box, "Rouge", 255, r) { r = it; show() }
        seek(box, "Vert", 255, g) { g = it; show() }
        seek(box, "Bleu", 255, b) { b = it; show() }
        show()
        AlertDialog.Builder(this).setTitle("Autre couleur").setView(box).setPositiveButton("OK", null).show()
    }

    /** Modèles prêts à l'emploi, par famille ; ils se dessinent sur tout le montage, puis se retouchent. */
    private fun workshopTemplates(group: String? = null) {
        if (ws.colors.isEmpty()) { toast("Ajoutez d'abord votre matériel (onglet DMX)."); return }
        val all = WorkshopTemplates.ALL
        if (group == null) {
            val groups = all.map { it.group }.distinct()
            val icons = mapOf("Ballade" to "🌙", "Rock" to "🎸", "Solo" to "🥁", "Musique" to "🎵", "Final" to "🎆", "Ambiance" to "✨")
            AlertDialog.Builder(this).setTitle("📋 Modèles")
                .setItems(groups.map { g -> "${icons[g] ?: "•"}  $g  (${all.count { it.group == g }})" }.toTypedArray()) { _, i -> workshopTemplates(groups[i]) }
                .setNegativeButton("Annuler", null).show()
            return
        }
        val list = all.filter { it.group == group }
        AlertDialog.Builder(this).setTitle("📋 $group")
            .setItems(list.map { it.name }.toTypedArray()) { _, i ->
                val t = list[i]; val d = t.build(ws.colors.size)
                d.colors.copyInto(ws.colors); d.fx.copyInto(ws.fx); d.speed.copyInto(ws.speed); ws.mic.fill(Lights.Mic()); ws.looks.fill(null)
                // nouvelle ambiance : on ne remplace pas celle qui était ouverte
                wsSceneId = null; wsName = t.name.substringBefore(" (")
                ws.selected.clear(); workshopInfo(); workshopLive()
                toast("Modèle « ${t.name} » : retouchez-le puis enregistrez-le.")
            }
            .setNegativeButton("Retour") { _, _ -> workshopTemplates() }.show()
    }

    /** Rouvrir une création de l'atelier (en premier), une ambiance ou un scénario pour les retoucher. */
    private fun workshopOpen() {
        val (mine, others) = Lights.scenes(this).partition { it.chain }
        val (myTabs, tabs) = Lights.scenarios(this).partition { it.base != null }
        fun rows(l: List<Lights.Scene>) = l.map { Triple(it.id, it.name, sceneSub(it)) }
        fun tabRows(l: List<Lights.Scenario>) = l.map { t -> Triple(t.id, t.name, "Scénario") }
        lookDialog("Ouvrir dans l'atelier", listOf("Mes créations de l'atelier" to rows(mine) + tabRows(myTabs),
            "Ambiances" to rows(others), "Scénarios" to tabRows(tabs)).filter { it.second.isNotEmpty() }, wsSceneId) { id ->
            Lights.scenes(this).firstOrNull { it.id == id }?.let { workshopLoad(it) } ?: Lights.scenarios(this).firstOrNull { it.id == id }?.let { workshopLoad(it) }
        }
    }

    private fun workshopLoad(t: Lights.Scenario) {
        drawScenario(t); wsSceneId = t.id; wsName = t.name; wsSaved = wsDoc()
        workshopInfo(); workshopLive()
    }

    /** Pose sur les LED le dessin du scénario et ses lumières enregistrées. */
    private fun drawScenario(t: Lights.Scenario) {
        ws.selected.clear()
        for (p in ws.rig.patches) for (k in 0 until p.device.count) {
            val g = p.first + k
            t.base?.let { drawLed(g, it, g) } ?: run { ws.colors[g] = 0; ws.fx[g] = Lights.FX_FIXED; ws.speed[g] = 5; ws.mic[g] = Lights.Mic() }
            ws.looks[g] = t.partOf(p.device, k)?.takeIf { it != Lights.OFF }
        }
    }

    private fun workshopLoad(sc: Lights.Scene) {
        wsSceneId = sc.id; wsName = sc.name; ws.looks.fill(null)
        // une LED = sa place dans le montage ; une ambiance sans motif = sa couleur partout
        for (p in ws.rig.patches) for (k in 0 until p.device.count) {
            val gi = p.first + k
            if (gi >= ws.colors.size) continue
            drawLed(gi, sc, if (sc.chain) gi else k)
        }
        wsSaved = wsDoc()
        ws.selected.clear(); workshopInfo(); workshopLive()
    }

    /** « Utiliser sur un titre » : enregistre d'abord ce qui ne l'est pas, puis demande la setlist, le titre et la page. */
    private fun workshopUse() {
        if (ws.colors.isEmpty()) { toast("Ajoutez d'abord votre matériel (onglet DMX)."); return }
        if (ws.colors.all { it == 0 } && ws.looks.all { it == null }) { toast("Dessinez d'abord une lumière, ou ouvrez une création."); return }
        val id = wsSceneId
        if (id != null && wsSaved == wsDoc() && Lights.look(this, id) != null) useLightOnTitle(id) else workshopSave { useLightOnTitle(it) }
    }

    private fun workshopSave(then: ((String) -> Unit)? = null) {
        if (ws.colors.isEmpty()) { toast("Ajoutez d'abord votre matériel (onglet DMX)."); return }
        // des LED jouent une lumière enregistrée : c'est un scénario ; sinon une ambiance
        val mixed = ws.looks.any { it != null }
        val name = EditText(this).apply { setText(wsName); hint = "Nom (ex. Solo batterie)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8))
            addView(subText().apply { text = "Garde tout ce qui est dessiné : la couleur, l'effet et les réglages de chaque LED" +
                (if (mixed) ", et les lumières qu'elles jouent. Rangé dans les scénarios" else ". Rangé dans les ambiances") +
                " (onglet DMX), à rouvrir ici avec « Ouvrir », et utilisable partout : pastilles, pages, setlists, enchaînements." })
            addView(name, LinearLayout.LayoutParams(-1, -2)) }
        val b = AlertDialog.Builder(this).setTitle("💾 Enregistrer la création").setView(box)
        fun save(asNew: Boolean) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { toast("Donnez un nom."); return }
            val list = Lights.scenes(this); val tabs = Lights.scenarios(this)
            val oldTab = tabs.firstOrNull { it.id == wsSceneId }; val old = list.firstOrNull { it.id == wsSceneId } ?: oldTab?.base
            val newId = wsSceneId.takeIf { !asNew } ?: if (mixed) Lights.newScenarioId() else Lights.newSceneId()
            val wasDot = oldTab?.dot ?: old?.dot
            val sc = workshopScene().apply { id = newId; this.name = n
                if (old != null && !asNew) { w = old.w; dim = old.dim; onMs = old.onMs; offMs = old.offMs; auto = old.auto }
                if (wasDot != null && !asNew) dot = wasDot }
            // même identifiant dans une seule liste : les pages qui l'utilisent le gardent, même s'il change de sorte
            val i = list.indexOfFirst { it.id == newId }; val j = tabs.indexOfFirst { it.id == newId }
            if (mixed) {
                val t = workshopScenario().apply { id = newId; this.name = n; dot = sc.dot; base = sc.copy().apply { id = "drawing"; this.name = "" } }
                if (j >= 0) tabs[j] = t else tabs.add(t)
                Lights.saveScenarios(this, tabs)
                if (i >= 0) { list.removeAt(i); Lights.saveScenes(this, list) }
            } else {
                if (i >= 0) list[i] = sc else list.add(sc)
                Lights.saveScenes(this, list)
                if (j >= 0) { tabs.removeAt(j); Lights.saveScenarios(this, tabs) }
            }
            val oldId = wsSceneId; val oldName = wsName
            wsSceneId = newId; wsName = n; wsSaved = wsDoc()
            wsKeepIdentity(oldId, oldName)
            wsLooks.clear(); wsNames.clear()
            refreshLooks(); keepDraft()
            workshopInfo(); toast("« $n » enregistré dans les " + (if (mixed) "scénarios." else "ambiances."))
            then?.invoke(newId)
        }
        if (wsSceneId != null) b.setPositiveButton("Remplacer « $wsName »") { _, _ -> save(false) }.setNeutralButton("Nouvelle") { _, _ -> save(true) }
        else b.setPositiveButton("Enregistrer") { _, _ -> save(true) }
        b.setNegativeButton("Annuler", null).show()
    }

    // ---------- Onglet « Statut du boîtier » : sa page web dans l'app ----------

    private lateinit var dmxPage: View
    private lateinit var statusPage: LinearLayout
    private var web: android.webkit.WebView? = null
    private lateinit var webInfo: TextView
    private var tab = 0
    private var wifiBound = false

    private fun boxUrl(): String? {
        val ip = Lights.ip(this)
        return if (ip == "255.255.255.255" || ip.isBlank()) null else "http://$ip/"
    }

    private fun buildStatusPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        webInfo = subText().apply { setPadding(dp(14), dp(4), dp(14), dp(4)) }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(webInfo, LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconOnly(R.drawable.ic_refresh, "Recharger la page du boîtier", framed = true) { loadStatus(true) }, LinearLayout.LayoutParams(dp(50), dp(44)))
            addView(iconButton("Adresse", R.drawable.ic_router, 0xFF4FC3F7.toInt()) { editIp() }.apply { setPadding(dp(12), 0, dp(12), 0) }, LinearLayout.LayoutParams(-2, dp(44)).apply { leftMargin = dp(6); rightMargin = dp(10) })
        })
    }

    // ---------- Onglet « Télécommande » ----------

    private lateinit var remotePage: LinearLayout
    /** Créée à la première ouverture de l'onglet : c'est là que les boutons tout prêts sont composés. */
    private var remote: RemoteView? = null
    private var remoteEdit: IconButton? = null

    private fun buildRemotePage() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE; setPadding(dp(10), 0, dp(10), 0) }

    private fun showRemote(on: Boolean) {
        remotePage.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) { remote?.run { stop(); Lights.Output.setLayers(context, emptyList()) }; return }
        if (remote == null) {
            val r = RemoteView(this); remote = r
            val edit = iconButton("Modifier", R.drawable.ic_pencil) {
                r.setEditing(!r.editing); remoteEdit?.run { primary = r.editing; text.text = if (r.editing) "Terminer" else "Modifier" }
            }
            remoteEdit = edit
            remotePage.addView(evenRow(listOf(edit, iconButton("Plein écran", R.drawable.ic_open_out, 0xFF4ADE80.toInt()) {
                startActivity(android.content.Intent(this, RemoteActivity::class.java)) }), 46))
            remotePage.addView(r, LinearLayout.LayoutParams(-1, 0, 1f))
            refreshLooks() // les lumières des boutons ont pu s'ajouter aux listes
        }
        remote?.start()
    }

    private fun showTab(i: Int) {
        tab = i
        dmxPage.visibility = if (i == 0) View.VISIBLE else View.GONE
        statusPage.visibility = if (i == 1) View.VISIBLE else View.GONE
        workshopPage.visibility = if (i == 2) View.VISIBLE else View.GONE
        showRemote(i == 3)
        wsListen()
        if (i == 1) loadStatus(false) else unbindWifi()
        if (i == 2) { workshopReload(); wsMaster.progress = Lights.master(this) }
        if (i == 0) masterBar.progress = Lights.master(this)
        // quatre icônes en haut dans l'atelier : sur un téléphone, il reste juste la place d'un nom court
        if (isPhone) { title = if (i == 2) "Atelier" else if (i == 3) "Télécommande" else "Lumières"; actionBar?.setDisplayShowHomeEnabled(i != 2) }
        invalidateOptionsMenu() // « Enregistrer » n'existe que dans l'atelier
    }

    /**
     * Affiche la page du boîtier. Le Wi-Fi du boîtier n'a pas Internet : Android pourrait envoyer la demande
     * par la 4G ; tant que l'onglet est ouvert, l'app passe donc par le Wi-Fi.
     */
    private fun loadStatus(force: Boolean) {
        val url = boxUrl()
        if (url == null) {
            webInfo.text = "Saisissez d'abord l'adresse du boîtier (ex. 192.168.4.1) : bouton « Adresse »."
            web?.visibility = View.GONE
            return
        }
        val wifi = bindWifi()
        webInfo.text = url + if (!wifi) "   ⚠ Pas de Wi-Fi : connectez la tablette au Wi-Fi du boîtier." else ""
        var w = web
        if (w == null) {
            w = android.webkit.WebView(this).apply {
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.loadWithOverviewMode = true
                settings.useWideViewPort = true
                settings.builtInZoomControls = true
                settings.displayZoomControls = false
                setBackgroundColor(Color.WHITE)
                webViewClient = object : android.webkit.WebViewClient() {
                    override fun onReceivedError(v: android.webkit.WebView, req: android.webkit.WebResourceRequest, err: android.webkit.WebResourceError) {
                        if (Build.VERSION.SDK_INT >= 23 && req.isForMainFrame) {
                            webInfo.text = "⚠ Boîtier injoignable (${err.description}). Vérifiez qu'il est allumé et que la tablette est sur son Wi-Fi, puis ↻."
                        }
                    }
                    override fun onPageFinished(v: android.webkit.WebView, u: String?) {
                        if (!webInfo.text.startsWith("⚠")) webInfo.text = (v.title?.takeIf { it.isNotBlank() }?.let { "$it  •  " } ?: "") + (u ?: "")
                    }
                }
            }
            web = w
            statusPage.addView(w, LinearLayout.LayoutParams(-1, 0, 1f))
            w.loadUrl(url)
        } else {
            w.visibility = View.VISIBLE
            if (force || w.url == null || !w.url!!.startsWith(url)) w.loadUrl(url) else w.reload()
        }
    }

    @Suppress("DEPRECATION")
    private fun bindWifi(): Boolean {
        if (Build.VERSION.SDK_INT < 23) return true
        return try {
            val cm = getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
            val n = cm.allNetworks.firstOrNull { cm.getNetworkCapabilities(it)?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true }
            if (n != null) { cm.bindProcessToNetwork(n); wifiBound = true; true } else false
        } catch (e: Exception) { false }
    }

    private fun unbindWifi() {
        if (!wifiBound || Build.VERSION.SDK_INT < 23) return
        try { (getSystemService(CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).bindProcessToNetwork(null) } catch (e: Exception) {}
        wifiBound = false
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val w = web
        if (tab == 1 && w != null && w.canGoBack()) { w.goBack(); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    override fun onDestroy() {
        unbindWifi()
        web?.destroy(); web = null
        super.onDestroy()
    }

    private var shownState: Any? = null
    private fun showStatus() {
        val on = Lights.enabled(this); val err = Lights.Output.lastError; val cur = Lights.Output.currentId; val name = Lights.Output.currentName
        val n = Lights.devices(this).size
        val state = listOf(on, err, cur, name, n, Lights.ip(this))
        if (state == shownState) return // appelé chaque seconde
        shownState = state
        val warn = on && err != null
        sendTitle.text = if (!on) "Envoi désactivé" else if (warn) "Envoi impossible" else "Envoi activé"
        status.text = when {
            !on -> "L'app n'envoie rien aux lumières. Appui pour activer."
            warn -> "$err\nVérifiez que la tablette est sur le Wi-Fi du boîtier."
            name != null -> "En cours : $name"
            else -> "Art-Net → DMX • $n appareil" + (if (n > 1) "s" else "") + " • prêt"
        }
        val c = if (!on) 0xFF9AA1AD.toInt() else if (warn) 0xFFFFB300.toInt() else 0xFF3DDC5A.toInt()
        sendCard.background = roundRect(if (on) (if (warn) 0xF2362A0C.toInt() else 0xF2123A1C.toInt()) else PANEL_TOP, withAlpha(c, 170), 14, 1, PANEL_BOTTOM)
        sendIcon.background = roundRect(withAlpha(c, 38), withAlpha(c, 90), 22)
        sendIcon.setImageDrawable(icon(R.drawable.ic_wifi, c))
        // la ligne de l'ambiance qui joue est encadrée de rouge
        for (l in listOf(sceneList, scenarioList, seqList, fxList)) for (it in looksIn(l)) it.run { isActivated = on && it.tag != null && it.tag == cur }
    }

    private fun tryScene(id: String) {
        if (!Lights.enabled(this)) { toast("Activez d'abord l'envoi aux lumières (onglet DMX, en haut)."); return }
        val fx = LightsFx.get(this, id)
        if (fx != null) LightsFx.fire(this, fx)?.let { Lights.play(this, it) }
        else { Lights.Output.setLayers(this, emptyList()); Lights.play(this, id) }
        showStatus()
    }

    // ---------- Boîtier ----------

    private fun infoRow(icon: Int, name: String, value: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(9), dp(8), dp(9))
            addView(ImageView(context).apply { setImageDrawable(icon(icon)) }, LinearLayout.LayoutParams(dp(26), dp(26)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(14), 0, dp(6), 0)
                addView(titleText(15f).apply { text = name })
                addView(subText().apply { text = value; textSize = 13f; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_chevron)) }, LinearLayout.LayoutParams(dp(26), dp(26)))
            background = cardBackground()
            isClickable = true; isFocusable = true
            setOnClickListener { onClick() }
        }
        boxInfo.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
    }

    private fun refreshBox() {
        boxInfo.removeAllViews()
        val ip = Lights.ip(this)
        infoRow(R.drawable.ic_router, "Boîtier", (if (ip == "255.255.255.255") "Tous les boîtiers du Wi-Fi" else ip) + " • Univers ${Lights.universe(this)}") { boxMenu() }
        val rig = Lights.rig(this)
        infoRow(R.drawable.ic_layers, "Appareils (${rig.patches.size})",
            rig.patches.mapIndexed { i, p -> "${i + 1}. ${p.device.name}" }.joinToString(" › ").ifEmpty { "Aucun : appuyez pour en ajouter" } +
                (if (Lights.overlaps(rig).isNotEmpty()) "\n⚠ Adresses DMX qui se chevauchent" else "")) { RigEditorActivity.openRig(this) }
        val profiles = Lights.profiles(this)
        infoRow(R.drawable.ic_folder, "Configurations", if (profiles.isEmpty()) "Aucune configuration enregistrée" else profiles.joinToString(", ") { it.name }) { profilesMenu() }
    }

    private fun boxMenu() {
        AlertDialog.Builder(this).setTitle("Boîtier Art-Net")
            .setItems(arrayOf("Adresse : ${Lights.ip(this)}", "🔍 Chercher le boîtier sur le Wi-Fi", "Univers Art-Net : ${Lights.universe(this)}\n(0 en général, certains comptent à partir de 1)")) { _, i ->
                when (i) {
                    0 -> editIp()
                    1 -> discover()
                    else -> askNumber("Univers Art-Net", Lights.universe(this), 0, 32767) { save(universe = it) }
                }
            }.setNegativeButton("Fermer", null).show()
    }

    private fun profilesMenu() {
        val profiles = Lights.profiles(this)
        val items = ArrayList<String>()
        items.add("💾 Enregistrer la configuration actuelle…")
        profiles.forEach { items.add("↩ Reprendre « ${it.name} » (${it.ip}, ${it.devices.size} appareil(s))") }
        if (profiles.isNotEmpty()) items.add("🗑 Supprimer une configuration…")
        AlertDialog.Builder(this).setTitle("Configurations enregistrées")
            .setItems(items.toTypedArray()) { _, i ->
                when {
                    i == 0 -> askText("Nom de la configuration", "", "Enregistrer") { n ->
                        if (n.isBlank()) toast("Donnez un nom.") else { Lights.saveCurrentAsProfile(this, n.trim()); refreshBox(); toast("Configuration « ${n.trim()} » enregistrée.") }
                    }
                    i <= profiles.size -> {
                        val p = profiles[i - 1]
                        confirm("Reprendre « ${p.name} » ? Le boîtier et les appareils actuels seront remplacés (pensez à les enregistrer avant si besoin).", "Reprendre") {
                            Lights.applyProfile(this, p); refreshBox(); refreshScenarios(); toast("Configuration « ${p.name} » reprise.")
                        }
                    }
                    else -> AlertDialog.Builder(this).setTitle("Supprimer une configuration")
                        .setItems(profiles.map { it.name }.toTypedArray()) { _, k ->
                            Lights.saveProfiles(this, profiles.filterIndexed { j, _ -> j != k }); refreshBox()
                        }.setNegativeButton("Annuler", null).show()
                }
            }.setNegativeButton("Fermer", null).show()
    }

    private fun save(ip: String = Lights.ip(this), universe: Int = Lights.universe(this)) {
        Lights.saveBox(this, ip, universe)
        refreshBox()
        if (tab == 1) loadStatus(true)
    }

    private fun askNumber(title: String, value: Int, min: Int, max: Int, onOk: (Int) -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER; setText(value.toString()); setSelection(text.length); setSingleLine()
        }
        AlertDialog.Builder(this).setTitle(title)
            .setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton("OK") { _, _ ->
                val v = input.text.toString().trim().toIntOrNull()
                if (v == null || v < min || v > max) toast("Nombre entre $min et $max.") else onOk(v)
            }
            .setNegativeButton("Annuler", null).show()
    }

    private fun editIp() {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setText(Lights.ip(this@LightsActivity)); setSingleLine()
            hint = "ex. 192.168.4.1"
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0)
            addView(subText().apply { text = "Adresse IP du boîtier (dans sa notice ou son appli). 255.255.255.255 : envoyer à tous les boîtiers du Wi-Fi." })
            addView(input, LinearLayout.LayoutParams(-1, -2))
        }
        var dlg: AlertDialog? = null
        box.addView(actionButton("🔍 Chercher le boîtier sur le Wi-Fi") { dlg?.dismiss(); discover() }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        dlg = AlertDialog.Builder(this).setTitle("Adresse du boîtier").setView(box)
            .setPositiveButton("Enregistrer") { _, _ ->
                val t = input.text.toString().trim()
                if (t.isNotEmpty() && !Regex("^[0-9]{1,3}(\\.[0-9]{1,3}){3}$").matches(t)) toast("Adresse invalide (ex. 192.168.4.1).")
                else save(ip = t)
            }
            .setNegativeButton("Annuler", null).create()
        dlg.show()
    }

    private fun discover() {
        val wait = AlertDialog.Builder(this).setTitle("🔍 Recherche…")
            .setMessage("Recherche des boîtiers Art-Net sur le Wi-Fi (2 secondes)…").setCancelable(false).show()
        Thread {
            val nodes = Lights.discover(applicationContext)
            main.post {
                if (isFinishing) return@post
                wait.dismiss()
                if (nodes.isEmpty()) {
                    AlertDialog.Builder(this).setTitle("Aucun boîtier trouvé")
                        .setMessage("Vérifiez que le boîtier est allumé et que la tablette est connectée à son Wi-Fi (ou au même routeur). " +
                            "Vous pouvez aussi saisir son adresse à la main, ou garder 255.255.255.255 (diffusion).")
                        .setPositiveButton("OK", null).show()
                } else {
                    AlertDialog.Builder(this).setTitle("Boîtiers trouvés")
                        .setItems(nodes.map { "${it.name}\n${it.ip}" }.toTypedArray()) { _, i -> save(ip = nodes[i].ip); toast("Boîtier choisi : ${nodes[i].ip}") }
                        .setNegativeButton("Annuler", null).show()
                }
            }
        }.start()
    }

    // ---------- Ambiances ----------

    private fun effectLabel(s: Lights.Scene) = Lights.EFFECT_LABELS[Lights.EFFECTS.indexOf(s.effect).coerceAtLeast(0)].substringBefore(" (")

    private fun swatch(id: String) = View(this).apply { background = Lights.swatch(context, id) }

    /** Case « dans le lecteur » d'une ligne. La liste n'est pas refaite : on peut en cocher plusieurs à la suite sans que l'écran bouge. */
    private fun dotBox(tab: Int, id: String, name: String, dot: Boolean, onDot: (Boolean) -> Unit) = CheckBox(this).apply {
        isChecked = dot; contentDescription = "Afficher « $name » dans le lecteur"
        setOnCheckedChangeListener { _, c -> onDot(c); Lights.setDots(context, tab, c, id); showDotCount(tab) }
    }

    /** En haut de chaque liste : combien sont cochées, et une case pour toutes. */
    private val dotHeads = arrayOfNulls<Pair<CheckBox, TextView>>(Lights.TABS.size)
    private fun dotHead(list: LinearLayout, tab: Int) {
        val all = CheckBox(this).apply { contentDescription = "Tout cocher ou tout décocher"; isClickable = false; isFocusable = false }
        val count = subText().apply { textSize = 13f }
        dotHeads[tab] = all to count
        list.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0); minimumHeight = dp(48)
            isClickable = true; isFocusable = true; setOnClickListener { toggleAllDots(tab) }
            addView(all, LinearLayout.LayoutParams(dp(40), dp(44)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(4), 0, 0, 0)
                addView(titleText(14f).apply { text = "Afficher dans le lecteur" }); addView(count)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        showDotCount(tab)
    }
    private fun showDotCount(tab: Int) {
        val (all, count) = dotHeads[tab] ?: return
        val dots = Lights.dotStates(this, tab); val n = dots.count { it }
        all.isChecked = n == dots.size
        count.text = if (n == 0) "Rien de coché • toucher pour tout cocher" else if (n == dots.size) "Tout est coché ($n) • toucher pour tout décocher"
            else "$n sur ${dots.size} • toucher pour tout cocher ou décocher"
    }
    private fun toggleAllDots(tab: Int) {
        val dots = Lights.dotStates(this, tab); val n = dots.count { it }
        fun set(on: Boolean) { Lights.setDots(this, tab, on); refreshLooks() }
        // un choix fait à la main ne se perd pas d'un appui
        if (n == 0 || n == dots.size) set(n == 0) else AlertDialog.Builder(this).setTitle("Afficher dans le lecteur")
            .setMessage("$n sur ${dots.size} sont cochés. Ce choix sera remplacé.")
            .setPositiveButton("Tout cocher") { _, _ -> set(true) }.setNegativeButton("Tout décocher") { _, _ -> set(false) }
            .setNeutralButton("Annuler", null).show()
    }

    /** Une ligne des listes : case « dans le lecteur », couleurs, nom, résumé, ▶ et ⋮. */
    private fun lookRow(list: LinearLayout, id: String, name: String, sub: String, dot: CheckBox, onOpen: () -> Unit, onMenu: (View) -> Unit) {
        list.addView(LinearLayout(this).apply {
            tag = id
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(7), dp(4), dp(7))
            background = cardBackground()
            isClickable = true; isFocusable = true
            setOnClickListener { onOpen() }
            addView(dot, LinearLayout.LayoutParams(dp(40), dp(44)))
            addView(View(context).apply { background = Lights.swatch(context, id, 11, 0x99FFFFFF.toInt()) }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
                addView(titleText(16f).apply { text = name; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
                addView(subText().apply { text = sub; textSize = 13f; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconOnly(R.drawable.ic_play, "Essayer « $name »", framed = true) { tryScene(id) }, LinearLayout.LayoutParams(dp(48), dp(42)))
            addView(iconOnly(R.drawable.ic_kebab, "Plus d'actions") { onMenu(it) }, LinearLayout.LayoutParams(dp(40), dp(42)))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        shownState = null
    }

    private fun rowMenu(anchor: View, vararg items: Pair<String, () -> Unit>) = android.widget.PopupMenu(this, anchor).apply {
        items.forEachIndexed { i, it -> menu.add(0, i, i, it.first) }
        setOnMenuItemClickListener { items[it.itemId].second(); true }
    }.show()

    private fun refreshLooks() { refreshScenes(); refreshScenarios(); refreshSequences(); refreshFx(); refreshDefault() }

    private fun refreshFx() {
        fxList.removeAllViews()
        val all = LightsFx.list(this)
        if (all.isNotEmpty()) dotHead(fxList, 3)
        for (e in all) {
            fun edit() = LightsFx.edit(this, e) { refreshLooks() }
            lookRow(fxList, e.id, e.name, LightsFx.about(this, e), dotBox(3, e.id, e.name, e.dot) { e.dot = it }, { edit() }) { v ->
                rowMenu(v, "Modifier" to { edit() },
                    "Dupliquer" to { LightsFx.edit(this, e.copy(LightsFx.PREFIX + System.currentTimeMillis().toString(36)).also { it.name += " (2)" }) { refreshLooks() } },
                    "Supprimer" to { LightsFx.delete(this, e) { refreshLooks() } })
            }
        }
        if (all.isEmpty()) empty(fxList, "Aucun effet. Un effet passe par-dessus la lumière qui joue, puis s'en va : un gros éclat, un flash, une moitié coupée.")
        showStatus()
    }

    /** Lignes d'une liste ; pour les ambiances, les cases de chaque rangée. */
    private fun looksIn(l: LinearLayout): List<View> = (0 until l.childCount).map { l.getChildAt(it) }
        .flatMap { v -> if (v is LinearLayout && v.tag == null) (0 until v.childCount).map { v.getChildAt(it) } else listOf(v) }

    /** Une ambiance : la case l'affiche dans le lecteur, toucher la couleur l'essaie, toucher le nom l'ouvre. */
    private fun lookTile(id: String, name: String, sub: String, dot: CheckBox, onOpen: () -> Unit, onMenu: (View) -> Unit) = LinearLayout(this).apply {
        tag = id
        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(4), dp(6), dp(2), dp(6)); minimumHeight = dp(56)
        background = cardBackground()
        isClickable = true; isFocusable = true
        setOnClickListener { onOpen() }
        addView(dot, LinearLayout.LayoutParams(dp(40), dp(44)))
        addView(android.widget.FrameLayout(context).apply {
            background = Lights.swatch(context, id, 11, 0x99FFFFFF.toInt())
            isClickable = true; isFocusable = true
            setOnClickListener { tryScene(id) }; helpTip("Essayer « $name »")
            addView(ImageView(context).apply { setImageDrawable(icon(R.drawable.ic_play)); background = roundRect(0x80000000.toInt(), 0, 12); setPadding(dp(3), dp(3), dp(3), dp(3)) },
                android.widget.FrameLayout.LayoutParams(dp(24), dp(24), Gravity.CENTER))
        }, LinearLayout.LayoutParams(dp(42), dp(42)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(8), 0, 0, 0)
            addView(titleText(16f).apply { text = name; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END })
            addView(subText().apply { text = sub; textSize = 13f; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END })
        }, LinearLayout.LayoutParams(0, -2, 1f))
        addView(iconOnly(R.drawable.ic_kebab, "Plus d'actions") { onMenu(it) }.apply { setPadding(dp(4), dp(8), dp(4), dp(8)) }, LinearLayout.LayoutParams(dp(32), dp(44)))
    }

    private fun refreshScenes() {
        sceneList.removeAllViews()
        // une seule colonne sur un téléphone droit : les cases à cocher tombent l'une sous l'autre
        val perRow = maxOf(1, resources.configuration.screenWidthDp / 270)
        val groups = Lights.byColor(Lights.scenes(this))
        sceneList.addView(autoTile(), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        if (groups.isNotEmpty()) dotHead(sceneList, 0)
        for ((title, scenes) in groups) {
            if (groups.size > 1) sceneList.addView(subText().apply { text = "$title (${scenes.size})"; setPadding(dp(4), dp(10), 0, 0) })
            for (line in scenes.chunked(perRow)) sceneList.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                for (i in 0 until perRow) addView(line.getOrNull(i)?.let { sceneTile(it) } ?: View(context),
                    LinearLayout.LayoutParams(0, -1, 1f).apply { if (i > 0) leftMargin = dp(6) })
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        if (groups.isEmpty()) empty(sceneList, "Aucune ambiance. Créez-en une : une couleur, une intensité, un effet.")
        shownState = null
        showStatus()
    }

    /** « 🤖 Auto », toujours en haut des ambiances : toucher la couleur l'essaie, toucher le nom dit quels appareils jouent seuls. */
    private fun autoTile(): View {
        val n = Lights.devices(this).count { it.hasAuto }
        fun explain() { AlertDialog.Builder(this).setTitle("🤖 Auto").setMessage(Lights.autoHelp(this) + "\n\n" + Lights.AUTO_HOW +
            "\n\nÀ choisir comme une ambiance : sur un titre, une page ou une étape d'enchaînement. En lecture, le bouton « 🤖 Auto » est en bas.")
            .setPositiveButton("Fermer", null).show() }
        return lookTile(Lights.AUTO_ID, "🤖 Auto, au rythme", if (n == 0) "Toucher : comment l'activer" else "$n appareil" + (if (n > 1) "s jouent seuls" else " joue seul"),
            CheckBox(this).apply { visibility = View.INVISIBLE }, { explain() }) { explain() }
    }

    private fun sceneSub(s: Lights.Scene) = listOfNotNull(
            if (s.effect != Lights.FX_FIXED) effectLabel(s) else if (s.ledFx.values.any { it != Lights.FX_FIXED }) "Effet par LED" else null,
            if (s.pattern.isNotEmpty()) "LED par LED" else null, if (s.dim < 100) "${s.dim} %" else null
        ).joinToString(" • ").ifEmpty { "Fixe" }

    private fun sceneTile(s: Lights.Scene) = lookTile(s.id, s.name, sceneSub(s), dotBox(0, s.id, s.name, s.dot) { s.dot = it }, { editScene(s) }) { v ->
            rowMenu(v, "Modifier" to { editScene(s) }, "Ouvrir dans l'atelier" to { tabs.select(2); workshopLoad(s) },
                "Supprimer" to { deleteScene(s) })
        }

    private fun empty(list: LinearLayout, t: String) = list.addView(subText().apply { text = t; background = panel(12); setPadding(dp(14), dp(12), dp(14), dp(12)) },
        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

    private fun deleteScene(s: Lights.Scene) = confirm("Supprimer l'ambiance « ${s.name} » ? Les pages qui l'utilisent ne changeront plus les lumières.", "Supprimer") {
        Lights.saveScenes(this, Lights.scenes(this).filter { it.id != s.id }); refreshLooks()
    }

    private fun refreshScenarios() {
        scenarioList.removeAllViews()
        val devs = Lights.devices(this)
        fun workshop(t: Lights.Scenario) { tabs.select(2); workshopLoad(t) }
        // un scénario fait dans l'atelier (il a un dessin) s'y rouvre
        fun edit(t: Lights.Scenario) = if (t.base != null) workshop(t) else RigEditorActivity.openScenario(this, t.id)
        val all = Lights.scenarios(this)
        if (all.isNotEmpty()) dotHead(scenarioList, 1)
        for (t in all) lookRow(scenarioList, t.id, t.name, devs.joinToString(" • ") { d -> d.name + " : " + roleIn(t, d) }, dotBox(1, t.id, t.name, t.dot) { t.dot = it }, { edit(t) }) { v ->
            rowMenu(v, *listOfNotNull<Pair<String, () -> Unit>>("Modifier" to { edit(t) }, if (t.base == null) "Ouvrir dans l'atelier" to { workshop(t) } else null).toTypedArray(),
                "Supprimer" to { confirm("Supprimer le scénario « ${t.name} » ? Les pages qui l'utilisent ne changeront plus les lumières.", "Supprimer") {
                    Lights.saveScenarios(this, Lights.scenarios(this).filter { it.id != t.id }); refreshLooks() } })
        }
        if (all.isEmpty()) empty(scenarioList, "Aucun scénario pour l'instant. Un scénario donne une ambiance à chaque appareil : le PAR en rouge, la barre en bleu qui clignote…")
        showStatus()
    }

    private fun refreshDefault() {
        defaultText.text = Lights.sceneLabel(this, Lights.defaultScene(this))
    }

    private fun chooseDefault() {
        Lights.chooseScene(this, "Ambiance par défaut des titres", Lights.defaultScene(this), null, fx = false) {
            Lights.setDefaultScene(this, it); refreshDefault()
        }
    }

    private fun seek(box: LinearLayout, label: String, max: Int, value: Int, onChange: (Int) -> Unit): SeekBar {
        val l = subText().apply { text = label; setPadding(0, dp(8), 0, 0) }
        box.addView(l)
        val sb = SeekBar(this).apply {
            this.max = max; progress = value
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        box.addView(sb)
        return sb
    }

    /** Modifier (ou créer, [orig] = null) une ambiance. */
    private fun editScene(orig: Lights.Scene?) {
        val s = orig?.copy() ?: Lights.Scene(Lights.newSceneId(), "", 0, 40, 255)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val name = EditText(this).apply {
            setText(s.name); hint = "Nom (ex. Rose, Bleu qui clignote…)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        box.addView(name, LinearLayout.LayoutParams(-1, -2))
        val preview = View(this)
        box.addView(preview, LinearLayout.LayoutParams(-1, dp(36)).apply { topMargin = dp(8) })
        lateinit var rBar: SeekBar; lateinit var gBar: SeekBar; lateinit var bBar: SeekBar
        fun live() {
            preview.background = roundRect(s.color, 0xFF555555.toInt(), 8, 1)
            // essai en direct si les lumières sont actives
            if (Lights.enabled(this)) Lights.Output.play(this, s)
        }
        // couleurs toutes prêtes
        val presets = listOf(
            intArrayOf(255, 0, 0), intArrayOf(255, 110, 0), intArrayOf(255, 200, 0), intArrayOf(0, 255, 30),
            intArrayOf(0, 220, 255), intArrayOf(0, 40, 255), intArrayOf(140, 0, 255), intArrayOf(255, 30, 120), intArrayOf(255, 255, 255))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0) }
        for (c in presets) row.addView(View(this).apply {
            background = roundRect(Color.rgb(c[0], c[1], c[2]), 0xFF777777.toInt(), 18, 1)
            setOnClickListener {
                s.r = c[0]; s.g = c[1]; s.b = c[2]
                rBar.progress = s.r; gBar.progress = s.g; bBar.progress = s.b
                live()
            }
        }, LinearLayout.LayoutParams(dp(36), dp(36)).apply { rightMargin = dp(8) })
        box.addView(HorizontalScrollView(this).apply { addView(row) })
        rBar = seek(box, "Rouge", 255, s.r) { s.r = it; live() }
        gBar = seek(box, "Vert", 255, s.g) { s.g = it; live() }
        bBar = seek(box, "Bleu", 255, s.b) { s.b = it; live() }
        seek(box, "Blanc (projecteurs avec LED blanche)", 255, s.w) { s.w = it; live() }
        seek(box, "Intensité", 100, s.dim) { s.dim = it; live() }
        val fxBtn = actionButton("Effet : ${Lights.EFFECT_LABELS[Lights.EFFECTS.indexOf(s.effect).coerceAtLeast(0)]}") {}.apply { setMaxLines(2); ellipsize = null }
        fxBtn.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Effet").setItems(Lights.EFFECT_LABELS.toTypedArray()) { _, i ->
                s.effect = Lights.EFFECTS[i]; fxBtn.text = "Effet : ${Lights.EFFECT_LABELS[i]}"; live()
                if (s.effect == Lights.FX_MUSIC) askMic()
            }.show()
        }
        box.addView(fxBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val patBtn = actionButton("") {}.apply { setMaxLines(2); ellipsize = null }
        fun showPat() { patBtn.text = "🎨 LED par LED : " + if (s.pattern.isEmpty()) "non (toutes de la couleur ci-dessus)" else
            "motif de ${s.pattern.size} LED" + (if (s.still.isNotEmpty() && s.effect != Lights.FX_FIXED)
                " • effet sur " + s.pattern.indices.filter { s.moves(it) }.joinToString(", ") { (it + 1).toString() } else "") }
        showPat()
        patBtn.setOnClickListener { editPattern(s) { showPat(); fxBtn.text = "Effet : ${Lights.EFFECT_LABELS[Lights.EFFECTS.indexOf(s.effect).coerceAtLeast(0)]}"; live() } }
        box.addView(patBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        val msBtn = actionButton("") {}.apply { setMaxLines(2); ellipsize = null }
        fun showMs() {
            val (on, off) = Lights.blinkMs(s)
            msBtn.text = "⏱ Clignotement : " + (if (s.timed) "$on ms allumé / $off ms éteint" else "selon la vitesse (≈ $on ms allumé / $off ms éteint)")
        }
        seek(box, "Vitesse de l'effet (lent → rapide) • avec la musique : sensibilité (fort seulement → au moindre son)", 9, s.speed - 1) { s.speed = it + 1; showMs(); live() }
        showMs()
        msBtn.setOnClickListener {
            val (on0, off0) = Lights.blinkMs(s)
            val onE = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(on0.toString()); setSingleLine() }
            val offE = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(off0.toString()); setSingleLine() }
            val f = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8))
                addView(subText().apply { text = "Pour le clignotement et le flash. 1000 ms = 1 seconde." })
                addView(subText().apply { text = "Allumé (ms)"; setPadding(0, dp(8), 0, 0) }); addView(onE)
                addView(subText().apply { text = "Éteint (ms)"; setPadding(0, dp(8), 0, 0) }); addView(offE)
            }
            AlertDialog.Builder(this).setTitle("⏱ Durées du clignotement").setView(f)
                .setPositiveButton("OK") { _, _ ->
                    val on = onE.text.toString().toIntOrNull()?.coerceIn(20, 60000) ?: on0
                    val off = offE.text.toString().toIntOrNull()?.coerceIn(20, 60000) ?: off0
                    s.onMs = on; s.offMs = off
                    if (s.effect != Lights.FX_BLINK && s.effect != Lights.FX_STROBE) {
                        s.effect = Lights.FX_BLINK; fxBtn.text = "Effet : ${Lights.EFFECT_LABELS[Lights.EFFECTS.indexOf(s.effect)]}"
                    }
                    showMs(); live()
                }
                .setNeutralButton("Selon la vitesse") { _, _ -> s.onMs = 0; s.offMs = 0; showMs(); live() }
                .setNegativeButton("Annuler", null).show()
        }
        box.addView(msBtn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        if (Lights.hasAutoDevice(this)) box.addView(CheckBox(this).apply {
            text = "🤖 Les barres à mode musique se débrouillent seules (les autres appareils prennent cette ambiance)"
            setTextColor(TEXT_COLOR); isChecked = s.auto
            setOnCheckedChangeListener { _, c -> s.auto = c; live() }
        })
        box.addView(CheckBox(this).apply {
            text = "Pastille dans le lecteur"; setTextColor(TEXT_COLOR); isChecked = s.dot
            setOnCheckedChangeListener { _, c -> s.dot = c }
        })
        box.addView(smallHint(if (Lights.enabled(this)) "Les lumières suivent vos réglages en direct." else
            "Activez l'envoi aux lumières pour voir les réglages en direct.").apply { gravity = Gravity.START })
        preview.background = roundRect(s.color, 0xFF555555.toInt(), 8, 1)

        formDialog(if (orig == null) "Nouvelle ambiance" else "Ambiance", box,
            onDelete = if (orig == null) null else ({ deleteScene(orig) })) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { toast("Donnez un nom à l'ambiance."); return@formDialog false }
            s.name = n
            val list = Lights.scenes(this)
            val i = list.indexOfFirst { it.id == s.id }
            if (i >= 0) list[i] = s else list.add(s)
            Lights.saveScenes(this, list)
            refreshScenes(); refreshScenarios(); refreshSequences(); refreshDefault()
            true
        }
    }

    /**
     * Motif LED par LED d'une ambiance : une couleur par LED (segment), répétée le long de chaque barre.
     * Carrés numérotés à toucher (sélection multiple), puis une couleur pour la sélection.
     */
    /** Effet « Suit la musique » : demande l'accès au micro (rien n'est enregistré). */
    private fun askMic() {
        if (Sound.allowed(this) || Build.VERSION.SDK_INT < 23) return
        AlertDialog.Builder(this).setTitle("🎵 Micro")
            .setMessage("Pour que les lumières suivent la musique, l'appli écoute le micro de la tablette pendant que l'ambiance joue. " +
                "Rien n'est enregistré ni envoyé. Sans le micro, ces LED restent allumées fixes.")
            .setPositiveButton("Autoriser") { _, _ -> requestPermissions(arrayOf(android.Manifest.permission.RECORD_AUDIO), 77) }
            .setNegativeButton("Plus tard", null).show()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 77) wsListen()
        if ((requestCode == 77 || requestCode == RemoteView.MIC) && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) Lights.Output.reconfigure(this)
    }

    private fun editPattern(s: Lights.Scene, onChange: () -> Unit) {
        val maxSeg = Lights.devices(this).maxOfOrNull { it.count }?.coerceIn(1, 64) ?: 6
        val allUnits = Lights.rig(this).units.coerceIn(1, 64)
        val pat = (if (s.pattern.isNotEmpty()) s.pattern else List(maxOf(if (s.chain) allUnits else maxSeg, 2)) { (s.r shl 16) or (s.g shl 8) or s.b }).toMutableList()
        val still = s.still.toMutableSet()
        val selected = HashSet<Int>()
        val grid = FlowLayout(this).apply { setPadding(dp(4), dp(8), dp(4), dp(8)); hGap = dp(10); vGap = dp(10) }
        val info = subText()
        val cell = dp(if (isPhone) 56 else 64)
        fun apply() { s.pattern = pat.toList(); s.still = still.filter { it < pat.size }.toSet(); onChange() }
        fun build() {
            grid.removeAllViews()
            pat.forEachIndexed { k, c ->
                val on = k in selected
                grid.addView(TextView(this).apply {
                    text = (k + 1).toString(); gravity = Gravity.CENTER; textSize = 20f
                    setTypeface(null, android.graphics.Typeface.BOLD)
                    val col = c or 0xFF000000.toInt()
                    setTextColor(if (Color.red(col) * 0.3 + Color.green(col) * 0.59 + Color.blue(col) * 0.11 > 150) Color.BLACK else Color.WHITE)
                    background = roundRect(if (c == 0) 0xFF202020.toInt() else col, if (on) Color.WHITE else 0xFF666666.toInt(), 8, if (on) 4 else 1)
                    // ⚡ : cette LED suit l'effet de l'ambiance (clignotement…) ; sans ⚡ elle reste fixe
                    if (s.effect != Lights.FX_FIXED && k !in still) text = "${k + 1}" + (if (s.effect == Lights.FX_MUSIC) "🎵" else "⚡")
                    setOnClickListener { if (!selected.remove(k)) selected.add(k); build() }
                }, android.view.ViewGroup.LayoutParams(cell, cell))
            }
            info.text = if (selected.isEmpty()) "Touchez une ou plusieurs LED, puis une couleur ou « ⚡ Effet » / « Fixe »." else
                "${selected.size} sélectionnée(s) : " + selected.sorted().joinToString(", ") { (it + 1).toString() }
        }
        val palette = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(6), 0, dp(6)) }
        val colors = listOf(0xFF0000, 0xFF6E00, 0xFFC800, 0x00FF1E, 0x00DCFF, 0x0028FF, 0x8C00FF, 0xFF1E78, 0xFFFFFF, 0)
        for (c in colors) palette.addView(TextView(this).apply {
            gravity = Gravity.CENTER; text = if (c == 0) "✕" else ""; setTextColor(Color.WHITE)
            background = roundRect(if (c == 0) 0xFF202020.toInt() else c or 0xFF000000.toInt(), 0xFF888888.toInt(), 22, 1)
            helpTip(if (c == 0) "Éteinte" else "Couleur")
            setOnClickListener {
                if (selected.isEmpty()) { toast("Sélectionnez d'abord une ou plusieurs LED."); return@setOnClickListener }
                for (k in selected) pat[k] = c
                selected.clear(); build(); apply()
            }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(8) })
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(subText().apply { text = "Une couleur par LED (segment). Le motif se répète le long de chaque barre : avec 6 LED, la LED 1 de chaque barre prend la couleur 1, etc. " +
                "Cochez « À la suite » pour qu'il continue d'un appareil au suivant. " +
                "Il faut que la barre soit dans un mode DMX où chaque LED a ses canaux (18CH ou plus). Les effets (clignotement, flash, musique…) s'appliquent aux LED marquées ⚡ ; « 🎵 Musique » les fait suivre le son du micro ; « Fixe » les laisse allumées sans effet." })
            addView(CheckBox(context).apply {
                text = "À la suite sur tous les appareils (ex. barre de 6 puis 2 PAR = LED 1 à 8, dans l'ordre du plan)"
                setTextColor(TEXT_COLOR); isChecked = s.chain
                setOnCheckedChangeListener { _, c ->
                    s.chain = c
                    // assez de cases pour tout le montage
                    if (c) while (pat.size < allUnits) pat.add(pat.last())
                    build(); apply()
                }
            })
            addView(grid, LinearLayout.LayoutParams(-1, -2))
            addView(info)
            addView(android.widget.HorizontalScrollView(context).apply { addView(palette) })
            addView(buttonRow(
                actionButton("⚡ Effet") {
                    if (selected.isEmpty()) { toast("Sélectionnez d'abord une ou plusieurs LED."); return@actionButton }
                    if (s.effect == Lights.FX_FIXED) {
                        // pas encore d'effet : clignotement, et seules les LED choisies clignotent
                        s.effect = Lights.FX_BLINK; still.clear(); still.addAll(pat.indices)
                        toast("Effet de l'ambiance : clignotement (changeable avec « Effet »).")
                    }
                    still.removeAll(selected); selected.clear(); build(); apply()
                },
                actionButton("🎵 Musique") {
                    if (selected.isEmpty()) { toast("Sélectionnez d'abord une ou plusieurs LED."); return@actionButton }
                    if (s.effect != Lights.FX_MUSIC) {
                        // les LED déjà animées passent aussi en musique : l'effet est le même pour toute l'ambiance
                        if (s.effect == Lights.FX_FIXED) { still.clear(); still.addAll(pat.indices) }
                        s.effect = Lights.FX_MUSIC
                        toast("Les LED choisies suivent la musique (micro de la tablette).")
                    }
                    still.removeAll(selected); selected.clear(); build(); apply(); askMic()
                },
                actionButton("Fixe") {
                    if (selected.isEmpty()) { toast("Sélectionnez d'abord une ou plusieurs LED."); return@actionButton }
                    still.addAll(selected); selected.clear(); build(); apply()
                }
            ))
            addView(buttonRow(
                actionButton("Tout") { selected.clear(); selected.addAll(pat.indices); build() },
                actionButton("Aucune") { selected.clear(); build() },
                actionButton("＋ LED") { if (pat.size < 64) { pat.add(pat.last()); build(); apply() } },
                actionButton("− LED") { if (pat.size > 1) { pat.removeAt(pat.size - 1); selected.remove(pat.size); build(); apply() } }
            ))
        }
        build()
        apply()
        AlertDialog.Builder(this).setTitle("🎨 LED par LED")
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK", null)
            .setNeutralButton("Supprimer le motif") { _, _ -> s.pattern = emptyList(); s.still = emptySet(); onChange() }
            .show()
    }

    // ---------- Enchaînements ----------

    private fun fmtSec(v: Float): String = if (v == Math.floor(v.toDouble()).toFloat()) "${v.toInt()} s" else String.format(java.util.Locale.FRANCE, "%.1f s", v)

    private fun refreshSequences() {
        seqList.removeAllViews()
        val all = Lights.sequences(this)
        if (all.isNotEmpty()) dotHead(seqList, 2)
        for (q in all) {
            val total = q.steps.sumOf { it.sec.toDouble() }.toFloat()
            lookRow(seqList, q.id, q.name, q.steps.joinToString(" › ") { Lights.sceneLabel(this, it.scene) } +
                "\n${q.steps.size} étape" + (if (q.steps.size > 1) "s" else "") + " • ${fmtSec(total)}" + (if (q.loop) " • en boucle" else "") +
                (if (q.fade > 0) " • fondu ${fmtSec(q.fade / 10f)}" else ""), dotBox(2, q.id, q.name, q.dot) { q.dot = it }, { editSequence(q) }) { v ->
                rowMenu(v, "Modifier" to { editSequence(q) },
                    "Supprimer" to { deleteSequence(q) })
            }
        }
        if (all.isEmpty()) empty(seqList, "Aucun enchaînement. C'est une suite d'ambiances, chacune pendant sa durée, en boucle ou non.")
        showStatus()
    }

    private fun deleteSequence(q: Lights.Sequence) = confirm("Supprimer l'enchaînement « ${q.name} » ? Les pages qui l'utilisent ne changeront plus les lumières.", "Supprimer") {
        Lights.saveSequences(this, Lights.sequences(this).filter { it.id != q.id }); refreshLooks()
    }

    /** Durée d'une étape, en secondes (décimales possibles). */
    private fun askSeconds(title: String, value: Float, onOk: (Float) -> Unit) {
        val input = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(fmtSec(value).removeSuffix(" s").replace(',', '.')); setSelection(text.length); setSingleLine()
        }
        AlertDialog.Builder(this).setTitle(title)
            .setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input, LinearLayout.LayoutParams(-1, -2)) })
            .setPositiveButton("OK") { _, _ ->
                val v = input.text.toString().trim().replace(',', '.').toFloatOrNull()
                if (v == null || v < 0.1f || v > 3600f) toast("Durée entre 0,1 et 3600 secondes.") else onOk(v)
            }
            .setNegativeButton("Annuler", null).show()
    }

    /** Durée d'une étape : secondes, tours de l'effet, ou jusqu'à la fin du morceau. */
    private fun stepDuration(i: Int, st: Lights.Step, done: () -> Unit) {
        AlertDialog.Builder(this).setTitle("Durée de l'étape ${i + 1}")
            .setItems(arrayOf("En secondes…", "En tours de l'effet (ex. 2 tours de chenillard)…", "Jusqu'à la fin du morceau")) { _, w ->
                when (w) {
                    0 -> askSeconds("Durée de l'étape ${i + 1} (secondes)", st.sec) { st.sec = it; st.laps = 0; st.end = false; done() }
                    1 -> {
                        val input = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(maxOf(st.laps, 1).toString()); setSingleLine() }
                        AlertDialog.Builder(this).setTitle("Nombre de tours")
                            .setView(LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0)
                                addView(subText().apply { text = "Un tour = un clignotement, une respiration, un passage du chenillard sur ses LED, un tour d'arc-en-ciel." })
                                addView(input, LinearLayout.LayoutParams(-1, -2)) })
                            .setPositiveButton("OK") { _, _ ->
                                val n = input.text.toString().trim().toIntOrNull()
                                if (n == null || n !in 1..999) toast("Entre 1 et 999 tours.") else { st.laps = n; st.end = false; done() }
                            }.setNegativeButton("Annuler", null).show()
                    }
                    else -> { st.end = true; st.laps = 0; done()
                        toast("Cette étape reste jusqu'à la fin : les étapes après elle ne joueront pas.") }
                }
            }.setNegativeButton("Annuler", null).show()
    }

    /** Arrivée d'une étape : d'un coup, en fondu, ou en passage lent pendant toute l'étape (ex. du bleu vers le rouge en 20 s). */
    private fun stepFadeIn(i: Int, st: Lights.Step, done: () -> Unit) {
        AlertDialog.Builder(this).setTitle("Arrivée de l'étape ${i + 1}")
            .setItems(arrayOf("Comme l'enchaînement (réglage en bas)", "D'un coup", "Fondu de … secondes",
                "Passage lent pendant toute l'étape (de l'étape d'avant vers celle-ci)")) { _, w ->
                when (w) {
                    0 -> { st.fadeIn = -1; done() }
                    1 -> { st.fadeIn = 0; done() }
                    2 -> askSeconds("Fondu (secondes)", if (st.fadeIn in 1 until Lights.FADE_WHOLE) st.fadeIn / 10f else 2f) {
                        st.fadeIn = Math.round(it * 10).coerceIn(1, 36000); done() }
                    else -> { st.fadeIn = Lights.FADE_WHOLE; done() }
                }
            }.setNegativeButton("Annuler", null).show()
    }

    /** Modifier (ou créer, [orig] = null) un enchaînement. */
    private fun editSequence(orig: Lights.Sequence?) {
        val q = orig?.copy() ?: Lights.Sequence(Lights.newSequenceId(), "", steps = mutableListOf(
            Lights.Step(Lights.scenes(this).firstOrNull()?.id ?: Lights.OFF, 2f)))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val name = EditText(this).apply {
            setText(q.name); hint = "Nom (ex. Refrain qui alterne)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        box.addView(name, LinearLayout.LayoutParams(-1, -2))
        val steps = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        box.addView(subText().apply { text = "Étapes (appui : changer l'ambiance ou la durée)"; setPadding(0, dp(10), 0, dp(2)) })
        box.addView(steps)
        fun buildSteps() {
            steps.removeAllViews()
            q.steps.forEachIndexed { i, st ->
                val top = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    // la couleur et le nom ouvrent le choix ; un enchaînement ne peut pas en contenir un autre
                    setOnClickListener { Lights.chooseScene(this@LightsActivity, "Étape ${i + 1}", st.scene, null, step = true) { id -> st.scene = id; LightsFx.get(this@LightsActivity, id)?.takeIf { it.brief }?.let { st.sec = it.ms / 1000f; st.laps = 0 }; buildSteps() } }
                    addView(View(context).apply { background = Lights.swatch(context, st.scene) }, LinearLayout.LayoutParams(dp(28), dp(28)))
                    addView(TextView(context).apply {
                        text = "${i + 1}. ${Lights.sceneLabel(context, st.scene)}"
                        setTextColor(TEXT_COLOR); textSize = 15f; setPadding(dp(10), 0, dp(6), 0)
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(actionButton("✕") { if (q.steps.size > 1) { q.steps.removeAt(i); buildSteps() } }.apply { helpTip("Retirer l'étape") },
                        LinearLayout.LayoutParams(dp(48), dp(44)))
                }
                val durLabel = when { st.end -> "⏱ jusqu'à la fin"; st.laps > 0 -> "⏱ ${st.laps} tour" + (if (st.laps > 1) "s" else ""); else -> "⏱ " + fmtSec(st.sec) }
                val inLabel = when {
                    i == 0 -> "↘ arrive d'un coup"
                    st.fadeIn < 0 -> "↘ fondu de l'enchaînement"
                    st.fadeIn == 0 -> "↘ d'un coup"
                    st.fadeIn >= Lights.FADE_WHOLE -> "↘ fondu sur toute l'étape"
                    else -> "↘ fondu " + fmtSec(st.fadeIn / 10f)
                }
                val bottom = buttonRow(
                    actionButton(durLabel) { stepDuration(i, st) { buildSteps() } },
                    actionButton(inLabel) {
                        if (i == 0) toast("La première étape arrive d'un coup (ou avec le fondu entre ambiances).")
                        else stepFadeIn(i, st) { buildSteps() }
                    })
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(8), dp(6), dp(4), dp(6))
                    background = fieldBackground()
                    addView(top); addView(bottom)
                }
                steps.addView(row, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })
            }
        }
        buildSteps()
        box.addView(actionButton("＋ Étape") {
            val last = q.steps.lastOrNull()
            q.steps.add(Lights.Step(last?.scene ?: Lights.OFF, last?.sec ?: 2f)); buildSteps()
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        val fadeLabel = subText()
        fun showFade() { fadeLabel.text = "Fondu entre deux étapes : " + if (q.fade == 0) "aucun (changement net)" else fmtSec(q.fade / 10f) }
        showFade()
        box.addView(fadeLabel.apply { setPadding(0, dp(10), 0, 0) })
        box.addView(SeekBar(this).apply {
            max = 50; progress = q.fade
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { q.fade = p; showFade() } }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        })
        box.addView(CheckBox(this).apply {
            text = "En boucle (sinon la dernière étape reste ; jamais si une étape est « jusqu'à la fin »)"; setTextColor(TEXT_COLOR); isChecked = q.loop
            setOnCheckedChangeListener { _, c -> q.loop = c }
        })
        box.addView(CheckBox(this).apply {
            text = "Pastille dans le lecteur"; setTextColor(TEXT_COLOR); isChecked = q.dot
            setOnCheckedChangeListener { _, c -> q.dot = c }
        })
        box.addView(actionButton("▶ Essayer") {
            if (!Lights.enabled(this)) toast("Activez d'abord l'envoi aux lumières (onglet DMX, en haut).")
            else Lights.Output.play(this, Lights.resolve(this, q))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        formDialog(if (orig == null) "Nouvel enchaînement" else "Enchaînement", box,
            onDelete = if (orig == null) null else ({ deleteSequence(orig) })) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { toast("Donnez un nom à l'enchaînement."); return@formDialog false }
            q.name = n
            val list = Lights.sequences(this)
            val i = list.indexOfFirst { it.id == q.id }
            if (i >= 0) list[i] = q else list.add(q)
            Lights.saveSequences(this, list)
            refreshSequences(); refreshDefault()
            true
        }
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> { finish(); return true }
            MENU_SAVE -> { workshopSave(); return true }
            MENU_UNDO -> { wsStep(wsUndo, wsRedo); return true }
            MENU_REDO -> { wsStep(wsRedo, wsUndo); return true }
            MENU_HELP -> { help(); return true }
        }
        return super.onOptionsItemSelected(item)
    }
}
