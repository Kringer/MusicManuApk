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
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/**
 * 💡 Lumières : réglages du boîtier Art-Net (adresse, univers, canaux des projecteurs)
 * et liste des ambiances (couleur, intensité, effet), chacune essayable tout de suite.
 */
class LightsActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var boxInfo: LinearLayout
    private lateinit var sceneList: LinearLayout
    private lateinit var seqList: LinearLayout
    private lateinit var scenarioList: LinearLayout
    private lateinit var defaultBtn: android.widget.Button
    private val main = Handler(Looper.getMainLooper())
    private val refreshStatus = object : Runnable {
        override fun run() { showStatus(); main.postDelayed(this, 1000) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "💡 Lumières (DMX / Art-Net)"
        setupActionBar(true)
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(8), 0, dp(40)) }

        content.addView(smallHint("La tablette envoie les ambiances en Wi-Fi (protocole Art-Net) à un boîtier « Art-Net vers DMX », " +
            "relié par câble DMX aux projecteurs LED. La tablette et le boîtier doivent être sur le même Wi-Fi. " +
            "Choisissez ensuite une ambiance par titre ou « à partir de cette page » (bibliothèque ⋮ › 💡 Lumières, ou appui long dans le lecteur).")
            .apply { gravity = Gravity.START })
        content.addView(CheckBox(this).apply {
            text = "Envoyer les ambiances aux lumières"
            setTextColor(TEXT_COLOR); textSize = 16f
            isChecked = Lights.enabled(context)
            setPadding(dp(8), dp(4), dp(8), dp(4))
            setOnCheckedChangeListener { _, c -> Lights.setEnabled(context, c); showStatus() }
        }, LinearLayout.LayoutParams(-2, -2).apply { leftMargin = dp(10) })
        status = subText().apply { setPadding(dp(18), dp(2), dp(18), dp(6)) }
        content.addView(status)

        content.addView(section("Boîtier et appareils"))
        boxInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(boxInfo)
        content.addView(section("Intensité générale"))
        content.addView(SeekBar(this).apply {
            max = 100; progress = Lights.master(context)
            setPadding(dp(24), dp(12), dp(24), dp(12))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) Lights.setMaster(context, p) }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        })

        // fondu entre deux ambiances (0 à 5 s par quarts de seconde)
        content.addView(section("Fondu entre ambiances"))
        val fadeLbl = smallHint("").apply { gravity = Gravity.START }
        fun showFade(ms: Int) { fadeLbl.text = if (ms == 0) "Aucun : la lumière change d'un coup." else
            "La lumière passe en douceur d'une ambiance à l'autre en " + String.format(java.util.Locale.FRANCE, "%.2f", ms / 1000.0).trimEnd('0').trimEnd(',') + " s. " +
            "Les boutons d'effet et ⬛ Noir restent instantanés." }
        showFade(Lights.fadeMs(this))
        content.addView(SeekBar(this).apply {
            max = 20; progress = Lights.fadeMs(context) / 250
            setPadding(dp(24), dp(12), dp(24), dp(4))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { if (fromUser) { Lights.setFadeMs(context, p * 250); showFade(p * 250) } }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        })
        content.addView(fadeLbl)

        content.addView(section("Ambiances"))
        content.addView(smallHint("Appui sur une ambiance : la modifier. « ▶ » : l'envoyer tout de suite aux lumières pour voir.").apply { gravity = Gravity.START })
        sceneList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(sceneList)
        content.addView(buttonRow(
            actionButton("＋ Nouvelle ambiance", primary = true) { editScene(null) },
            actionButton("⏹ Éteindre (noir)") { tryScene(Lights.OFF) }
        ))
        content.addView(section("Scénarios"))
        content.addView(smallHint("Une ambiance par appareil : par exemple le PAR de gauche en rouge, la barre en bleu qui clignote, les lettres en rose. " +
            "Un scénario se choisit comme une ambiance : pour un titre, à partir d'une page, dans un enchaînement ou d'un appui sur sa pastille.").apply { gravity = Gravity.START })
        scenarioList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(scenarioList)
        content.addView(buttonRow(actionButton("＋ Nouveau scénario", primary = true) { RigEditorActivity.openScenario(this, null) }))
        content.addView(section("Enchaînements"))
        content.addView(smallHint("Des ambiances l'une après l'autre, chacune pendant sa durée, avec un fondu entre deux si vous voulez, en boucle ou non. " +
            "Un enchaînement se choisit comme une ambiance : pour un titre, à partir d'une page, ou d'un appui sur sa pastille.").apply { gravity = Gravity.START })
        seqList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(seqList)
        content.addView(buttonRow(actionButton("＋ Nouvel enchaînement", primary = true) { editSequence(null) }))

        content.addView(section("Pastilles dans le lecteur"))
        content.addView(smallHint("Pendant la lecture, une rangée de ronds de couleur : un appui lance l'ambiance ou l'enchaînement tout de suite. " +
            "Elle reste jusqu'à la prochaine page qui change d'ambiance. Choisissez les pastilles en cochant « Pastille dans le lecteur » dans chaque ambiance ou enchaînement.").apply { gravity = Gravity.START })
        content.addView(chips(Lights.DOTS_LABELS, Lights.DOTS_MODES.indexOf(Lights.dotsMode(this))) { Lights.setDotsMode(this, Lights.DOTS_MODES[it]) })

        content.addView(section("Ambiance par défaut"))
        defaultBtn = actionButton("") { chooseDefault() }.apply { setMaxLines(2); ellipsize = null }
        content.addView(smallHint("Ambiance des titres qui n'en ont pas : « Ne rien changer » garde celle du titre précédent.").apply { gravity = Gravity.START })
        content.addView(buttonRow(defaultBtn))

        // deux onglets : DMX (réglages) et Statut (page web du boîtier, ex. ESP32 en http://192.168.4.1)
        dmxPage = ScrollView(this).apply { addView(content) }
        statusPage = buildStatusPage()
        workshopPage = buildWorkshopPage()
        val pages = android.widget.FrameLayout(this).apply {
            addView(dmxPage, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(statusPage, android.widget.FrameLayout.LayoutParams(-1, -1))
            addView(workshopPage, android.widget.FrameLayout.LayoutParams(-1, -1))
        }
        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false
                addView(chips(listOf("🎛 DMX", "🌐 Statut du boîtier", "🎨 Atelier"), 0) { showTab(it) }.apply { setPadding(dp(12), dp(8), dp(12), dp(6)) }) })
            addView(pages, LinearLayout.LayoutParams(-1, 0, 1f))
        })
        showTab(0)
        applyBackground(R.drawable.logo_poultries_rooster)
        refreshBox(); refreshScenes(); refreshScenarios(); refreshSequences(); refreshDefault()
    }

    private var started = false
    override fun onResume() {
        super.onResume(); main.post(refreshStatus)
        // retour de l'éditeur visuel : appareils et scénarios ont pu changer
        if (started) { refreshBox(); refreshScenarios(); refreshSequences(); refreshDefault(); if (tab == 1) bindWifi(); if (tab == 2) workshopReload() }
        started = true
    }
    override fun onPause() { super.onPause(); main.removeCallbacks(refreshStatus); unbindWifi() }

    // ---------- Onglet « Atelier » : dessiner la lumière LED par LED sur le matériel ----------

    private lateinit var workshopPage: LinearLayout
    private lateinit var ws: WorkshopView
    private lateinit var wsInfo: TextView
    private lateinit var wsFx: TextView
    private var wsDevices = mutableListOf<Lights.Device>()
    /** Ambiance ouverte dans l'atelier (null = nouvelle). */
    private var wsSceneId: String? = null
    private var wsName = ""

    private fun buildWorkshopPage(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
        ws = WorkshopView(context).apply {
            onSelection = { workshopInfo() }
            sceneOf = { workshopScene() }
            onMoved = { Lights.saveDevices(this@LightsActivity, wsDevices) }
        }
        addView(ScrollView(context).apply { isFillViewport = true; setPadding(dp(10), dp(4), dp(10), dp(4)); addView(ws) }, LinearLayout.LayoutParams(-1, 0, 1f))
        wsInfo = subText().apply { setPadding(dp(14), dp(2), dp(14), dp(2)) }
        addView(wsInfo)
        // palette : touche = couleur des LED choisies
        val palette = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(4), dp(10), dp(4)) }
        val colors = listOf(0xFF0000, 0xFF6E00, 0xFFC800, 0x00FF1E, 0x00DCFF, 0x0028FF, 0x8C00FF, 0xFF1E78, 0xFFFFFF, 0)
        for (c in colors) palette.addView(TextView(context).apply {
            gravity = Gravity.CENTER; text = if (c == 0) "✕" else ""; setTextColor(Color.WHITE)
            background = roundRect(if (c == 0) 0xFF202020.toInt() else c or 0xFF000000.toInt(), 0xFF888888.toInt(), 24, 1)
            helpTip(if (c == 0) "Éteinte" else "Couleur")
            setOnClickListener {
                if (ws.selected.isEmpty()) { toast("Choisissez d'abord des LED (appui, ou glissez le doigt dessus)."); return@setOnClickListener }
                for (g in ws.selected) ws.colors[g] = c
                ws.invalidate(); workshopLive()
            }
        }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { rightMargin = dp(8) })
        palette.addView(TextView(context).apply {
            gravity = Gravity.CENTER; text = "＋"; textSize = 20f; setTextColor(Color.WHITE)
            background = roundRect(0xFF333333.toInt(), 0xFF888888.toInt(), 24, 1); helpTip("Autre couleur")
            setOnClickListener { workshopCustomColor() }
        }, LinearLayout.LayoutParams(dp(48), dp(48)))
        addView(HorizontalScrollView(context).apply { addView(palette) })
        wsFx = actionButton("⏩ Vitesse") { workshopSpeed() }
        addView(buttonRow(
            actionButton("Tout") { ws.selected.clear(); ws.selected.addAll(ws.colors.indices); ws.invalidate(); workshopInfo() },
            actionButton("Aucune") { ws.selected.clear(); ws.invalidate(); workshopInfo() },
            actionButton("✨ Effet…") { workshopChooseFx() }
        ).apply { setPadding(dp(10), 0, dp(10), 0) })
        addView(buttonRow(wsFx, actionButton("📋 Modèles") { workshopTemplates() }, actionButton("📂 Ouvrir") { workshopOpen() }, actionButton("💾 Enregistrer") { workshopSave() })
            .apply { setPadding(dp(10), 0, dp(10), dp(8)) })
    }

    /** Recharge le matériel (il a pu changer dans l'onglet DMX). */
    private fun workshopReload() {
        wsDevices = Lights.devices(this)
        ws.setRig(wsDevices, Lights.buildRig(wsDevices, Lights.universe(this)))
        workshopInfo()
    }

    private fun workshopInfo() {
        ws.invalidate()
        val sel = ws.selected
        wsInfo.text = (if (wsSceneId != null) "« $wsName »  •  " else "") + when {
            ws.colors.isEmpty() -> "Ajoutez votre matériel dans l'onglet DMX › Appareils."
            sel.isEmpty() -> "Touchez des LED, ou glissez le doigt dessus, puis une couleur ou « ✨ Effet ». Glissez le nom ⠿ d'un appareil pour le placer. " +
                "Repères : ✦ clignote, ⚡ flash, 〰 respiration, 🌈 arc-en-ciel, ➜ chenillard, 🎵 musique."
            else -> "${sel.size} LED : " + sel.sorted().joinToString(", ") { (it + 1).toString() }
        }
    }

    private fun workshopScene(): Lights.Scene {
        val first = ws.colors.firstOrNull { it != 0 } ?: 0
        // effet principal = le plus courant parmi les LED animées ; les autres LED animées gardent le leur
        val main = ws.fx.filter { it != Lights.FX_FIXED }.groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: Lights.FX_FIXED
        // vitesse principale = la plus courante ; les LED qui en ont une autre la gardent
        val wsSpeed = ws.speed.toList().groupingBy { it }.eachCount().maxByOrNull { it.value }?.key ?: 5
        return Lights.Scene(wsSceneId ?: "workshop", wsName.ifBlank { "Atelier" }, (first shr 16) and 0xFF, (first shr 8) and 0xFF, first and 0xFF,
            effect = main, speed = wsSpeed, pattern = ws.colors.toList().ifEmpty { listOf(0) }, chain = true,
            still = ws.fx.indices.filter { ws.fx[it] == Lights.FX_FIXED }.toSet(),
            ledFx = ws.fx.indices.filter { ws.fx[it] != Lights.FX_FIXED && ws.fx[it] != main }.associateWith { ws.fx[it] },
            ledSpeed = ws.speed.indices.filter { ws.speed[it] != wsSpeed }.associateWith { ws.speed[it] })
    }

    /** Essai en direct sur les lumières. */
    private fun workshopLive() { if (Lights.enabled(this) && ws.colors.isNotEmpty()) Lights.Output.play(this, workshopScene()) }

    /** Effet des LED choisies : chacune peut avoir le sien (un PAR qui clignote, un en arc-en-ciel, un fixe…). */
    private fun workshopChooseFx() {
        if (ws.selected.isEmpty()) { toast("Choisissez d'abord des LED."); return }
        val labels = Lights.EFFECTS.mapIndexed { i, f -> (WorkshopView.fxMark(f).ifEmpty { "●" }) + "  " + Lights.EFFECT_LABELS[i] }
        AlertDialog.Builder(this).setTitle("Effet de ${ws.selected.size} LED")
            .setItems(labels.toTypedArray()) { _, i ->
                val f = Lights.EFFECTS[i]
                for (g in ws.selected) ws.fx[g] = f
                if (f == Lights.FX_MUSIC) askMic()
                if (f == Lights.FX_AUTO) {
                    val noAuto = ws.selected.filter { g -> ws.rig.patches.none { p -> g in p.first until p.first + p.device.count && p.device.hasAuto } }
                    if (noAuto.isNotEmpty()) toast("LED " + noAuto.sorted().joinToString(", ") { (it + 1).toString() } +
                        " : cet appareil n'a pas de mode musique déclaré (canal « auto »), il restera fixe dans cette couleur.")
                }
                if (f == Lights.FX_CHASE && ws.selected.size == 1)
                    toast("Chenillard : il passe d'une LED « chenillard » à la suivante. Seule, elle clignote : choisissez-en plusieurs.")
                ws.selected.clear(); workshopInfo(); workshopLive()
            }.setNegativeButton("Annuler", null).show()
    }

    /** Vitesse des LED choisies (ou de toutes si aucune n'est choisie) : un PAR peut respirer lentement, un autre clignoter vite. */
    private fun workshopSpeed() {
        val which = if (ws.selected.isEmpty()) ws.speed.indices.toList() else ws.selected.toList()
        if (which.isEmpty()) return
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        box.addView(subText().apply { text = (if (ws.selected.isEmpty()) "Toutes les LED. Choisissez des LED avant pour ne régler qu'elles. "
            else "${which.size} LED choisie(s). ") + "Avec la musique : sensibilité. Avec un tempo sur le titre, les effets suivent le temps." })
        val lbl = subText()
        fun show(v: Int) { lbl.text = "Vitesse : $v / 10" }
        show(ws.speed[which.first()])
        box.addView(lbl)
        box.addView(SeekBar(this).apply {
            max = 9; progress = ws.speed[which.first()] - 1
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    for (g in which) ws.speed[g] = p + 1
                    show(p + 1); ws.invalidate(); workshopLive()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        })
        AlertDialog.Builder(this).setTitle("⏩ Vitesse").setView(box).setPositiveButton("OK") { _, _ -> ws.selected.clear(); workshopInfo() }.show()
    }

    private fun workshopCustomColor() {
        if (ws.selected.isEmpty()) { toast("Choisissez d'abord des LED."); return }
        var r = 255; var g = 255; var b = 255
        ws.colors[ws.selected.first()].takeIf { it != 0 }?.let { r = (it shr 16) and 0xFF; g = (it shr 8) and 0xFF; b = it and 0xFF }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val prev = View(this); box.addView(prev, LinearLayout.LayoutParams(-1, dp(36)))
        fun show() {
            prev.background = roundRect(Color.rgb(r, g, b), 0xFF555555.toInt(), 8, 1)
            for (k in ws.selected) ws.colors[k] = (r shl 16) or (g shl 8) or b
            ws.invalidate(); workshopLive()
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
                d.colors.copyInto(ws.colors); d.fx.copyInto(ws.fx); d.speed.copyInto(ws.speed)
                // nouvelle ambiance : on ne remplace pas celle qui était ouverte
                wsSceneId = null; wsName = t.name.substringBefore(" (")
                ws.selected.clear(); workshopInfo(); workshopLive()
                toast("Modèle « ${t.name} » : retouchez-le puis 💾 Enregistrer.")
            }
            .setNegativeButton("Retour") { _, _ -> workshopTemplates() }.show()
    }

    /** Rouvrir une ambiance pour la retoucher (ou repartir de zéro). */
    private fun workshopOpen() {
        val list = Lights.scenes(this)
        val labels = listOf("✨ Nouvelle (tout éteint)") + list.map { (if (it.chain) "🎨 " else "") + it.name }
        AlertDialog.Builder(this).setTitle("Ouvrir dans l'atelier").setItems(labels.toTypedArray()) { _, i ->
            if (i == 0) {
                wsSceneId = null; wsName = ""
                ws.colors.fill(0); ws.fx.fill(Lights.FX_FIXED); ws.speed.fill(5)
            } else {
                val sc = list[i - 1]
                wsSceneId = sc.id; wsName = sc.name
                // une LED = sa place dans le montage ; une ambiance sans motif = sa couleur partout
                for (p in ws.rig.patches) for (k in 0 until p.device.count) {
                    val gi = p.first + k
                    if (gi >= ws.colors.size) continue
                    val idx = if (sc.chain) gi else k
                    ws.colors[gi] = if (sc.pattern.isNotEmpty()) sc.pattern[idx % sc.pattern.size] else (sc.r shl 16) or (sc.g shl 8) or sc.b
                    ws.fx[gi] = sc.effectAt(idx)
                    ws.speed[gi] = sc.speedAt(idx)
                }
            }
            ws.selected.clear(); workshopInfo(); workshopLive()
        }.setNegativeButton("Annuler", null).show()
    }

    private fun workshopSave() {
        if (ws.colors.isEmpty()) { toast("Ajoutez d'abord votre matériel (onglet DMX)."); return }
        val name = EditText(this).apply { setText(wsName); hint = "Nom (ex. Solo batterie)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8))
            addView(subText().apply { text = "Enregistrée comme ambiance : elle sert ensuite partout (pastilles, pages, setlists, enchaînements)." })
            addView(name, LinearLayout.LayoutParams(-1, -2)) }
        val b = AlertDialog.Builder(this).setTitle("💾 Enregistrer l'ambiance").setView(box)
        fun save(asNew: Boolean) {
            val n = name.text.toString().trim()
            if (n.isEmpty()) { toast("Donnez un nom."); return }
            val list = Lights.scenes(this)
            val old = list.firstOrNull { it.id == wsSceneId }
            val sc = workshopScene().apply { id = if (asNew || wsSceneId == null) Lights.newSceneId() else wsSceneId!!; this.name = n
                if (old != null && !asNew) { w = old.w; dim = old.dim; dot = old.dot; onMs = old.onMs; offMs = old.offMs; auto = old.auto } }
            val i = list.indexOfFirst { it.id == sc.id }
            if (i >= 0) list[i] = sc else list.add(sc)
            Lights.saveScenes(this, list)
            wsSceneId = sc.id; wsName = n
            refreshScenes(); refreshScenarios(); refreshSequences(); refreshDefault()
            workshopInfo(); toast("Ambiance « $n » enregistrée.")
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
            addView(actionButton("↻") { loadStatus(true) }.apply { helpTip("Recharger") }, LinearLayout.LayoutParams(dp(56), dp(44)))
            addView(actionButton("Adresse…") { editIp() }, LinearLayout.LayoutParams(-2, dp(44)).apply { leftMargin = dp(6); rightMargin = dp(10) })
        })
    }

    private fun showTab(i: Int) {
        tab = i
        dmxPage.visibility = if (i == 0) View.VISIBLE else View.GONE
        statusPage.visibility = if (i == 1) View.VISIBLE else View.GONE
        workshopPage.visibility = if (i == 2) View.VISIBLE else View.GONE
        if (i == 1) loadStatus(false) else unbindWifi()
        if (i == 2) workshopReload()
    }

    /**
     * Affiche la page du boîtier. Le Wi-Fi du boîtier n'a pas Internet : Android pourrait envoyer la demande
     * par la 4G ; tant que l'onglet est ouvert, l'app passe donc par le Wi-Fi.
     */
    private fun loadStatus(force: Boolean) {
        val url = boxUrl()
        if (url == null) {
            webInfo.text = "Saisissez d'abord l'adresse du boîtier (ex. 192.168.4.1) : bouton « Adresse… »."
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

    private fun section(t: String) = titleText(18f).apply { text = t; setTextColor(RED); setPadding(dp(16), dp(18), dp(16), dp(4)) }

    private fun showStatus() {
        status.text = when {
            !Lights.enabled(this) -> "Désactivé : l'app n'envoie rien aux lumières."
            Lights.Output.lastError != null -> "⚠ Envoi impossible : ${Lights.Output.lastError}\nVérifiez que la tablette est connectée au Wi-Fi du boîtier."
            Lights.Output.currentName != null -> "✅ Envoi en cours vers ${Lights.ip(this)} : ${Lights.Output.currentName}"
            else -> "Prêt. Rien n'est envoyé tant qu'aucune ambiance n'est choisie."
        }
    }

    private fun tryScene(id: String) {
        if (!Lights.enabled(this)) { toast("Cochez d'abord « Envoyer les ambiances aux lumières »."); return }
        Lights.play(this, id); showStatus()
    }

    // ---------- Boîtier ----------

    private fun infoRow(label: String, value: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(titleText(15f).apply { text = value })
            addView(subText().apply { text = label })
            background = cardBackground()
            isClickable = true
            setOnClickListener { onClick() }
        }
        boxInfo.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(3), dp(10), dp(3)) })
    }

    private fun refreshBox() {
        boxInfo.removeAllViews()
        val ip = Lights.ip(this)
        infoRow("Adresse du boîtier (appui : modifier ou chercher sur le Wi-Fi)",
            if (ip == "255.255.255.255") "Tous les boîtiers du Wi-Fi (diffusion)" else ip) { editIp() }
        infoRow("Univers Art-Net (0 en général ; certains boîtiers comptent à partir de 1)", "Univers ${Lights.universe(this)}") {
            askNumber("Univers Art-Net", Lights.universe(this), 0, 32767) { save(universe = it) }
        }
        val rig = Lights.rig(this)
        infoRow("Appareils branchés à la suite (PAR LED, barres, lettres…) : appui pour les placer, les relier et régler leurs canaux",
            "💡 " + (if (rig.patches.size == 1) "1 appareil" else "${rig.patches.size} appareils") + " : " +
                rig.patches.mapIndexed { i, p -> "${i + 1}. ${p.device.name}" }.joinToString(" › ").ifEmpty { "aucun" } +
                (if (Lights.overlaps(rig).isNotEmpty()) "\n⚠ Adresses DMX qui se chevauchent" else "")) { RigEditorActivity.openRig(this) }
        val profiles = Lights.profiles(this)
        infoRow("Configurations enregistrées (boîtier + appareils) : pour changer de salle ou de matériel sans tout ressaisir",
            "💾 " + if (profiles.isEmpty()) "Aucune configuration enregistrée" else profiles.joinToString(", ") { it.name }) { profilesMenu() }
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

    private fun refreshScenes() {
        sceneList.removeAllViews()
        for (s in Lights.scenes(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(8), dp(8))
                background = cardBackground()
                isClickable = true
                setOnClickListener { editScene(s) }
                addView(swatch(s.id), LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
                    addView(titleText(15f).apply { text = s.name })
                    addView(subText().apply { text = effectLabel(s) + (if (s.pattern.isNotEmpty()) " • 🎨 LED par LED" else "") + (if (s.dim < 100) " • ${s.dim} %" else "") + if (s.dot) " • ● pastille" else "" })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(actionButton("▶") { tryScene(s.id) }.apply { helpTip("Essayer") }, LinearLayout.LayoutParams(dp(60), dp(48)))
            }
            sceneList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(3), dp(10), dp(3)) })
        }
    }

    private fun refreshScenarios() {
        scenarioList.removeAllViews()
        val devs = Lights.devices(this)
        for (t in Lights.scenarios(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(8), dp(8))
                background = cardBackground()
                isClickable = true
                setOnClickListener { RigEditorActivity.openScenario(this@LightsActivity, t.id) }
                addView(swatch(t.id), LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
                    addView(titleText(15f).apply { text = "🎛 " + t.name })
                    addView(subText().apply {
                        text = devs.joinToString(" • ") { d -> d.name + " : " +
                            (if ((0 until d.count).any { t.parts.containsKey(Lights.segKey(d.id, it)) }) "LED par LED"
                            else Lights.sceneLabel(context, t.parts[d.id] ?: Lights.OFF).substringBefore(" (")) } +
                            if (t.dot) " • ● pastille" else ""
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(actionButton("▶") { tryScene(t.id) }.apply { helpTip("Essayer") }, LinearLayout.LayoutParams(dp(60), dp(48)))
            }
            scenarioList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(3), dp(10), dp(3)) })
        }
        if (Lights.scenarios(this).isEmpty()) scenarioList.addView(subText().apply {
            text = "Aucun scénario pour l'instant."; setPadding(dp(18), dp(2), dp(18), dp(2))
        })
    }

    private fun refreshDefault() {
        defaultBtn.text = "Par défaut : " + Lights.sceneLabel(this, Lights.defaultScene(this))
    }

    private fun chooseDefault() {
        Lights.chooseScene(this, "Ambiance par défaut des titres", Lights.defaultScene(this), null) {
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
            deleteLabel = null, onDelete = if (orig == null) null else ({
                confirm("Supprimer l'ambiance « ${orig.name} » ? Les pages qui l'utilisent ne changeront plus les lumières.", "Supprimer") {
                    Lights.saveScenes(this, Lights.scenes(this).filter { it.id != orig.id }); refreshScenes(); refreshScenarios(); refreshSequences(); refreshDefault()
                }
            })) {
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
        if (requestCode == 77 && grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED) Lights.Output.reconfigure(this)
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
        for (q in Lights.sequences(this)) {
            val total = q.steps.sumOf { it.sec.toDouble() }.toFloat()
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(8), dp(8))
                background = cardBackground()
                isClickable = true
                setOnClickListener { editSequence(q) }
                addView(swatch(q.id), LinearLayout.LayoutParams(dp(40), dp(40)))
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), 0, dp(8), 0)
                    addView(titleText(15f).apply { text = "🔁 " + q.name })
                    addView(subText().apply {
                        text = q.steps.joinToString(" › ") { Lights.sceneLabel(context, it.scene) } +
                            "\n${q.steps.size} étape(s) • ${fmtSec(total)}" + (if (q.loop) " • en boucle" else "") +
                            (if (q.fade > 0) " • fondu ${fmtSec(q.fade / 10f)}" else "") + if (q.dot) " • ● pastille" else ""
                    })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(actionButton("▶") { tryScene(q.id) }.apply { helpTip("Essayer") }, LinearLayout.LayoutParams(dp(60), dp(48)))
            }
            seqList.addView(row, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(3), dp(10), dp(3)) })
        }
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
                    addView(View(context).apply { background = Lights.swatch(context, st.scene) }, LinearLayout.LayoutParams(dp(28), dp(28)))
                    addView(TextView(context).apply {
                        text = "${i + 1}. ${Lights.sceneLabel(context, st.scene)}"
                        setTextColor(TEXT_COLOR); textSize = 15f; setPadding(dp(10), 0, dp(6), 0)
                        setOnClickListener {
                            Lights.chooseScene(this@LightsActivity, "Étape ${i + 1}", st.scene, null) { id ->
                                // un enchaînement ne peut pas en contenir un autre ; « ne rien changer » n'a pas de sens ici
                                if (id == Lights.KEEP || Lights.isSequence(this@LightsActivity, id)) toast("Choisissez une ambiance, un scénario ou « Éteint ».")
                                else { st.scene = id; buildSteps() }
                            }
                        }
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
                    background = roundRect(0xFF1E1E1E.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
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
            if (!Lights.enabled(this)) toast("Cochez d'abord « Envoyer les ambiances aux lumières ».")
            else Lights.Output.play(this, Lights.resolve(this, q))
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })

        formDialog(if (orig == null) "Nouvel enchaînement" else "Enchaînement", box,
            onDelete = if (orig == null) null else ({
                confirm("Supprimer l'enchaînement « ${orig.name} » ? Les pages qui l'utilisent ne changeront plus les lumières.", "Supprimer") {
                    Lights.saveSequences(this, Lights.sequences(this).filter { it.id != orig.id }); refreshSequences(); refreshDefault()
                }
            })) {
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
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}
