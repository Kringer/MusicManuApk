package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Éditeur visuel des lumières, en deux usages :
 *  - le montage : les appareils (PAR LED, barres, lettres…) posés où l'on veut, reliés par un trait dans l'ordre
 *    du câble DMX (boîtier › module 1 › module 2…), chacun avec ses canaux et son adresse ;
 *  - un scénario ([EXTRA_SCENARIO]) : le même dessin, et un appui sur un appareil lui choisit son ambiance
 *    (rouge, bleu qui clignote, éteint…).
 */
class RigEditorActivity : Activity() {
    companion object {
        /** Id du scénario à modifier, ou [NEW] pour en créer un. Absent : on modifie le montage. */
        const val EXTRA_SCENARIO = "scenario"
        const val NEW = "new"
        private const val SAME_AS_DEVICE = "__device"

        fun openRig(a: Activity) = a.startActivity(Intent(a, RigEditorActivity::class.java))
        fun openScenario(a: Activity, id: String?) =
            a.startActivity(Intent(a, RigEditorActivity::class.java).putExtra(EXTRA_SCENARIO, id ?: NEW))
    }

    private lateinit var devices: MutableList<Lights.Device>
    private lateinit var rigView: RigView
    private lateinit var summary: TextView
    private var scenario: Lights.Scenario? = null
    private var isNewScenario = false
    private var linkOrder: MutableList<String>? = null
    private var linkBtn: android.widget.Button? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupActionBar(true)
        devices = Lights.devices(this)
        val scId = intent.getStringExtra(EXTRA_SCENARIO)
        if (scId != null) {
            isNewScenario = scId == NEW
            scenario = (if (isNewScenario) null else Lights.scenarios(this).firstOrNull { it.id == scId }?.copy())
                ?: Lights.Scenario(Lights.newScenarioId(), "").also { isNewScenario = true }
        }
        title = if (scenario == null) "💡 Appareils d'éclairage" else if (isNewScenario) "🎛 Nouveau scénario" else "🎛 Scénario"

        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        rigView = RigView(this, devices).apply {
            onTap = { d -> if (scenario != null) pickForDevice(d) else onDeviceTap(d) }
            onMoved = { if (scenario == null) save() else savePositions() }
        }
        val sc = scenario
        if (sc == null) {
            root.addView(smallHint("Chaque case est un appareil branché sur le câble DMX. Faites-les glisser pour les placer comme sur scène ; " +
                "le trait suit l'ordre du branchement (boîtier › module 1 › module 2…). Appui sur un appareil : ses réglages.").apply { gravity = Gravity.START })
        } else {
            val name = EditText(this).apply {
                setText(sc.name); hint = "Nom du scénario (ex. Couplet rouge, Refrain qui clignote…)"; setSingleLine()
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                setTextColor(TEXT_COLOR); setHintTextColor(SUB_COLOR)
                addTextChangedListener(object : android.text.TextWatcher {
                    override fun afterTextChanged(e: android.text.Editable?) { sc.name = e?.toString()?.trim().orEmpty() }
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                })
            }
            root.addView(name, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(12), dp(6), dp(12), 0) })
            root.addView(smallHint("Appui sur un appareil : choisir son ambiance (couleur, clignotement…). Les appareils sans ambiance restent éteints.")
                .apply { gravity = Gravity.START })
            rigView.colorOf = { d -> sc.parts[d.id] }
            rigView.segColorOf = { d, k -> sc.parts[Lights.segKey(d.id, k)] ?: sc.parts[d.id] }
        }
        root.addView(rigView, LinearLayout.LayoutParams(-1, 0, 1f).apply { setMargins(dp(8), dp(4), dp(8), dp(4)) })
        summary = subText().apply { setPadding(dp(14), dp(2), dp(14), dp(4)) }
        root.addView(summary)

        if (sc == null) {
            val link = actionButton("🔗 Relier dans l'ordre") { toggleLink() }
            linkBtn = link
            root.addView(buttonRow(
                actionButton("＋ Appareil", primary = true) { editDevice(null) },
                link,
                actionButton("▦ Ranger") { arrange() }.apply { helpTip("Ranger les appareils en ligne, dans l'ordre") }
            ))
        } else {
            root.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(10), 0, dp(10), 0)
                addView(CheckBox(context).apply {
                    text = "Pastille dans le lecteur"; setTextColor(TEXT_COLOR); isChecked = sc.dot
                    setOnCheckedChangeListener { _, c -> sc.dot = c }
                })
            })
            val buttons = ArrayList<View>()
            buttons.add(actionButton("Tous en…") { allSame() }.apply { helpTip("La même ambiance pour tous les appareils") })
            buttons.add(actionButton("▶ Essayer") { tryScenario(true) })
            if (!isNewScenario) buttons.add(actionButton("🗑") { deleteScenario() }.apply { helpTip("Supprimer le scénario") })
            buttons.add(actionButton("Enregistrer", primary = true) { saveScenario() })
            root.addView(buttonRow(*buttons.toTypedArray()))
        }
        setContentView(root)
        applyBackground(R.drawable.logo_poultries_rooster)
        refresh()
    }

    private fun refresh() {
        val rig = Lights.buildRig(devices, Lights.universe(this))
        rigView.rig = rig
        rigView.linkOrder = linkOrder
        rigView.invalidate()
        val sc = scenario
        summary.text = when {
            devices.isEmpty() -> "Aucun appareil : « ＋ Appareil » pour en ajouter un."
            linkOrder != null -> "🔗 Touchez les appareils dans l'ordre du câble DMX (${linkOrder!!.size}/${devices.size}), puis « ✓ Terminer »."
            sc != null -> rig.patches.mapIndexed { i, p -> "${i + 1}. ${p.device.name} : " +
                (if (hasSegs(sc, p.device)) "LED par LED" else Lights.sceneLabel(this, sc.parts[p.device.id] ?: Lights.OFF)) }
                .joinToString("   •   ")
            else -> {
                val o = Lights.overlaps(rig)
                "Boîtier › " + rig.patches.mapIndexed { i, p -> "${i + 1}. ${p.device.name} (${addrText(p)})" }.joinToString(" › ") +
                    (if (o.isNotEmpty()) "\n⚠ Adresses qui se chevauchent : " + o.joinToString { "${it.first.device.name} / ${it.second.device.name}" } +
                        " (ils réagiront ensemble)" else "")
            }
        }
    }

    private fun addrText(p: Lights.Patch): String =
        (if (p.address == p.last) "adr. ${p.address}" else "adr. ${p.address}–${p.last}") +
            if (p.device.universe >= 0) ", univ. ${p.universe}" else ""

    private fun save() { Lights.saveDevices(this, devices); refresh() }

    /** Dans un scénario, déplacer un appareil change aussi le montage (même dessin partout). */
    private fun savePositions() {
        val stored = Lights.devices(this)
        for (d in stored) devices.firstOrNull { it.id == d.id }?.let { d.x = it.x; d.y = it.y }
        Lights.saveDevices(this, stored)
    }

    // ---------- Montage ----------

    private fun onDeviceTap(d: Lights.Device) {
        val order = linkOrder
        if (order != null) {
            if (d.id !in order) order.add(d.id)
            if (order.size >= devices.size) finishLink() else refresh()
            return
        }
        editDevice(d)
    }

    private fun toggleLink() {
        if (linkOrder != null) { finishLink(); return }
        if (devices.size < 2) { toast("Ajoutez au moins deux appareils pour les relier."); return }
        linkOrder = ArrayList()
        linkBtn?.text = "✓ Terminer"
        refresh()
    }

    /** Nouvel ordre : les appareils touchés d'abord, les autres ensuite (dans leur ordre d'avant). */
    private fun finishLink() {
        val order = linkOrder ?: return
        linkOrder = null
        linkBtn?.text = "🔗 Relier dans l'ordre"
        if (order.isNotEmpty()) {
            val sorted = order.mapNotNull { id -> devices.firstOrNull { it.id == id } } + devices.filter { it.id !in order }
            devices.clear(); devices.addAll(sorted)
            save()
            toast("Ordre enregistré : " + devices.mapIndexed { i, d -> "${i + 1}. ${d.name}" }.joinToString(", "))
        } else refresh()
    }

    private fun arrange() {
        val n = devices.size
        if (n == 0) return
        val perRow = if (n <= 4) n else 4
        devices.forEachIndexed { i, d ->
            val row = i / perRow; val col = i % perRow
            val rows = (n + perRow - 1) / perRow
            d.x = if (perRow == 1) 0.5f else col.toFloat() / (perRow - 1)
            d.y = if (rows == 1) 0.5f else 0.1f + 0.8f * row / (rows - 1)
        }
        save()
    }

    private fun editDevice(orig: Lights.Device?) {
        val d = orig?.copy() ?: Lights.Device(Lights.newDeviceId(), "", Lights.KIND_PAR,
            x = (devices.lastOrNull()?.x?.plus(0.22f) ?: 0.35f).let { if (it > 0.95f) 0.25f else it },
            y = devices.lastOrNull()?.y ?: 0.5f)
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val name = EditText(this).apply {
            setText(d.name); hint = "Nom (ex. PAR gauche, Barre du fond, Lettres)"; setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        box.addView(name, LinearLayout.LayoutParams(-1, -2))
        box.addView(subText().apply { text = "Type d'appareil"; setPadding(0, dp(8), 0, 0) })
        val countLabel = subText()
        fun showCountLabel() {
            countLabel.text = when (d.kind) {
                Lights.KIND_BAR -> "Nombre de segments de la barre (souvent 1, 4 ou 8 selon le mode DMX choisi sur la barre)"
                Lights.KIND_LETTERS -> "Nombre de lettres ou de zones pilotées séparément (1 si tout s'allume ensemble)"
                else -> "Nombre de projecteurs identiques réglés à la suite (1 en général)"
            }
        }
        box.addView(chips(Lights.KIND_LABELS.map { it.substringBefore(" (") }, Lights.KINDS.indexOf(d.kind).coerceAtLeast(0)) {
            d.kind = Lights.KINDS[it]; showCountLabel()
        }.apply { setPadding(0, dp(4), 0, dp(4)) }.let { android.widget.HorizontalScrollView(this).apply { addView(it) } })

        val layoutBtn = actionButton("") {}.apply { setMaxLines(4); ellipsize = null }
        val generalBtn = actionButton("") {}.apply { setMaxLines(3); ellipsize = null }
        val count = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(d.count.toString()); setSingleLine() }
        // mode musique de l'appareil (canal « auto ») : valeur à envoyer, d'après la notice
        val autoLbl = subText().apply { setPadding(0, dp(8), 0, 0) }
        val autoVal = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(d.autoValue.toString()); setSingleLine() }
        fun roles(l: List<String>) = l.joinToString(" • ") { Lights.roleLabel(it).substringBefore(" (") }
        fun showLayout() {
            val prof = Lights.DEVICE_PROFILES.firstOrNull { p -> Lights.parseRoles(p.head) == d.head && Lights.parseLayout(p.seg) == d.layout && Lights.parseRoles(p.tail) == d.tail }
            layoutBtn.text = "Canaux : " + (prof?.label ?: Lights.layoutLabel(d.layout)) + "\n" +
                "Par segment : " + d.layout.mapIndexed { i, r -> "${i + 1} ${Lights.roleLabel(r).substringBefore(" (")}" }.joinToString(" • ")
            generalBtn.text = "Canaux généraux : " + (if (d.head.isEmpty() && d.tail.isEmpty()) "aucun" else
                (if (d.head.isNotEmpty()) "au début ${roles(d.head)}" else "") + (if (d.head.isNotEmpty() && d.tail.isNotEmpty()) " ; " else "") +
                    (if (d.tail.isNotEmpty()) "à la fin ${roles(d.tail)}" else ""))
            val ha = d.hasAuto
            autoLbl.visibility = if (ha) View.VISIBLE else View.GONE; autoVal.visibility = autoLbl.visibility
            autoLbl.text = "🎵 Mode musique de l'appareil : valeur envoyée sur son canal « son / sound » quand on lui laisse la main (notice ; souvent 255). " +
                "Ses couleurs sont alors mises à 0."
        }
        showLayout()
        layoutBtn.setOnClickListener {
            chooseLayout(d.layout, { prof ->
                // profil complet (ex. Stairville CLB5 26 canaux) : canaux généraux + segments + nombre
                d.head = Lights.parseRoles(prof.head); d.layout = Lights.parseLayout(prof.seg); d.tail = Lights.parseRoles(prof.tail)
                d.count = prof.count; count.setText(prof.count.toString())
                if (d.kind == Lights.KIND_PAR) d.kind = Lights.KIND_BAR
                showLayout()
            }) { d.layout = it; d.head = emptyList(); d.tail = emptyList(); showLayout() }
        }
        generalBtn.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Canaux généraux")
                .setItems(arrayOf("Au début (avant les segments)…", "À la fin (après les segments)…")) { _, i ->
                    if (i == 0) customLayout(d.head.toMutableList(), allowEmpty = true) { d.head = it; showLayout() }
                    else customLayout(d.tail.toMutableList(), allowEmpty = true) { d.tail = it; showLayout() }
                }.setNegativeButton("Annuler", null).show()
        }
        box.addView(subText().apply { text = "Canaux d'un projecteur ou d'un segment, dans l'ordre (voir la notice : « 3CH », « 7CH », « 26CH »…)"; setPadding(0, dp(8), 0, 0) })
        box.addView(layoutBtn, LinearLayout.LayoutParams(-1, -2))
        box.addView(subText().apply { text = "Canaux qui valent pour tout l'appareil (ex. intensité au début, stroboscope à la fin d'une barre). " +
            "L'intensité générale reste à fond et la couleur de chaque segment est dosée directement ; le stroboscope reste à 0." })
        box.addView(generalBtn, LinearLayout.LayoutParams(-1, -2))

        showCountLabel()
        box.addView(countLabel.apply { setPadding(0, dp(8), 0, 0) })
        box.addView(count, LinearLayout.LayoutParams(-1, -2))
        box.addView(autoLbl)
        box.addView(autoVal, LinearLayout.LayoutParams(-1, -2))

        val addr = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(d.address.toString()); setSingleLine(); isEnabled = !d.auto }
        box.addView(CheckBox(this).apply {
            text = "Adresse DMX automatique (juste après l'appareil précédent)"; setTextColor(TEXT_COLOR); isChecked = d.auto
            setOnCheckedChangeListener { _, c -> d.auto = c; addr.isEnabled = !c }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        box.addView(subText().apply { text = "Adresse DMX réglée sur l'appareil (ex. « d001 » = 1, « A013 » = 13)" })
        box.addView(addr, LinearLayout.LayoutParams(-1, -2))
        box.addView(subText().apply { text = "Univers (laisser vide : celui du boîtier ; une autre sortie du boîtier sinon)"; setPadding(0, dp(8), 0, 0) })
        val uni = EditText(this).apply { inputType = InputType.TYPE_CLASS_NUMBER; setText(if (d.universe >= 0) d.universe.toString() else ""); setSingleLine(); hint = "Univers ${Lights.universe(this@RigEditorActivity)}" }
        box.addView(uni, LinearLayout.LayoutParams(-1, -2))
        if (orig != null) box.addView(actionButton("💡 Repérer : le faire clignoter") {
            if (!Lights.enabled(this)) toast("Cochez d'abord « Envoyer les ambiances aux lumières ».")
            else { Lights.identify(this, d.id); toast("« ${d.name} » clignote en blanc, les autres sont éteints.") }
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })

        formDialog(if (orig == null) "Nouvel appareil" else "Appareil", box,
            onDelete = if (orig == null) null else ({
                confirm("Retirer « ${orig.name} » ? Les scénarios n'enverront plus rien à cet appareil.", "Retirer") {
                    devices.removeAll { it.id == orig.id }; save()
                }
            })) {
            val n = name.text.toString().trim()
            val c = count.text.toString().trim().toIntOrNull()
            val a = addr.text.toString().trim().toIntOrNull()
            val u = uni.text.toString().trim().let { if (it.isEmpty()) -1 else it.toIntOrNull() ?: -2 }
            when {
                n.isEmpty() -> { toast("Donnez un nom à l'appareil."); false }
                c == null || c !in 1..128 -> { toast("Nombre entre 1 et 128."); false }
                !d.auto && (a == null || a !in 1..512) -> { toast("Adresse DMX entre 1 et 512."); false }
                u < -1 || u > 32767 -> { toast("Univers entre 0 et 32767, ou vide."); false }
                else -> {
                    d.name = n; d.count = c; if (a != null) d.address = a.coerceIn(1, 512); d.universe = u
                    autoVal.text.toString().trim().toIntOrNull()?.let { d.autoValue = it.coerceIn(0, 255) }
                    val i = devices.indexOfFirst { it.id == d.id }
                    if (i >= 0) devices[i] = d else devices.add(d)
                    save()
                    val p = Lights.buildRig(devices, Lights.universe(this)).patches.firstOrNull { it.device.id == d.id }
                    if (p != null && p.last > 512) toast("⚠ « ${d.name} » dépasse le canal 512 : réglez-le sur un autre univers.")
                    true
                }
            }
        }
    }

    /** Profils complets d'abord (barres à canaux généraux), puis canaux d'un projecteur, puis personnalisé. */
    private fun chooseLayout(current: List<String>, onProfile: (Lights.DeviceProfile) -> Unit, onOk: (List<String>) -> Unit) {
        val profiles = Lights.DEVICE_PROFILES
        val labels = profiles.map { "📦 " + it.label } + Lights.LAYOUT_PRESETS.map { it.first } + "Personnalisé (canal par canal)…"
        AlertDialog.Builder(this).setTitle("Canaux de l'appareil")
            .setItems(labels.toTypedArray()) { _, i ->
                val j = i - profiles.size
                when {
                    i < profiles.size -> onProfile(profiles[i])
                    j < Lights.LAYOUT_PRESETS.size -> onOk(Lights.parseLayout(Lights.LAYOUT_PRESETS[j].second))
                    else -> customLayout(current.toMutableList(), onOk = onOk)
                }
            }.setNegativeButton("Annuler", null).show()
    }

    private fun customLayout(l: MutableList<String>, allowEmpty: Boolean = false, onOk: (List<String>) -> Unit) {
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        fun build() {
            rows.removeAllViews()
            rows.addView(subText().apply { text = "Ordre des canaux donné par la notice (tableau « DMX »). Appui sur un canal pour changer son rôle." +
                if (allowEmpty && l.isEmpty()) "\nAucun canal pour l'instant : « ＋ Canal » pour en ajouter." else "" })
            l.forEachIndexed { i, r ->
                rows.addView(actionButton("Canal ${i + 1} : ${Lights.roleLabel(r)}") {
                    AlertDialog.Builder(this).setTitle("Canal ${i + 1}")
                        .setItems(Lights.ROLE_LABELS.toTypedArray()) { _, k -> l[i] = Lights.ROLES[k]; build() }.show()
                }.apply { minHeight = dp(44) }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
            }
            rows.addView(buttonRow(
                actionButton("＋ Canal") { if (l.size < 32) { l.add("0"); build() } },
                actionButton("− Canal") { if (l.size > (if (allowEmpty) 0 else 1)) { l.removeAt(l.size - 1); build() } }
            ))
        }
        build()
        formDialog("Canaux personnalisés", rows, okLabel = "OK") { onOk(l.toList()); true }
    }

    // ---------- Scénario ----------

    private fun hasSegs(sc: Lights.Scenario, d: Lights.Device) = (0 until d.count).any { sc.parts.containsKey(Lights.segKey(d.id, it)) }

    private fun clearSegs(sc: Lights.Scenario, d: Lights.Device) { for (k in 0 until 128) sc.parts.remove(Lights.segKey(d.id, k)) }

    private fun pickForDevice(d: Lights.Device) {
        val sc = scenario ?: return
        if (d.count <= 1) { pickWhole(d); return }
        val unit = if (d.kind == Lights.KIND_BAR) "LED (segment)" else if (d.kind == Lights.KIND_LETTERS) "lettre / zone" else "projecteur"
        AlertDialog.Builder(this).setTitle(d.name)
            .setItems(arrayOf("Une ambiance pour tout l'appareil…", "Choisir $unit par $unit…" + if (hasSegs(sc, d)) "  (réglé)" else "")) { _, i ->
                if (i == 0) pickWhole(d) else editSegments(d)
            }.setNegativeButton("Annuler", null).show()
    }

    private fun pickWhole(d: Lights.Device) {
        val sc = scenario ?: return
        Lights.chooseScene(this, "Ambiance de « ${d.name} »", sc.parts[d.id] ?: Lights.OFF, null, scenesOnly = true) { id ->
            if (id == Lights.OFF) sc.parts.remove(d.id) else sc.parts[d.id] = id
            clearSegs(sc, d)
            refresh(); tryScenario(false)
        }
    }

    /**
     * LED par LED : les segments de l'appareil en carrés numérotés, de la couleur de leur ambiance.
     * On en touche un ou plusieurs (sélection), puis « Couleur de la sélection… ».
     */
    private fun editSegments(d: Lights.Device) {
        val sc = scenario ?: return
        val scenes = Lights.scenes(this)
        val selected = HashSet<Int>()
        val grid = FlowLayout(this).apply { setPadding(dp(4), dp(8), dp(4), dp(8)); hGap = dp(10); vGap = dp(10) }
        val info = subText()
        val cells = ArrayList<TextView>()
        fun sceneOf(k: Int) = sc.parts[Lights.segKey(d.id, k)] ?: sc.parts[d.id]
        fun paint() {
            cells.forEachIndexed { k, v ->
                val sid = sceneOf(k)
                val col = if (sid == null || sid == Lights.OFF) 0xFF202020.toInt() else scenes.firstOrNull { it.id == sid }?.color ?: 0xFF202020.toInt()
                val on = k in selected
                v.background = roundRect(col, if (on) Color.WHITE else 0xFF666666.toInt(), 8, if (on) 4 else 1)
                // numéro lisible sur fond clair comme foncé
                v.setTextColor(if (Color.red(col) * 0.3 + Color.green(col) * 0.59 + Color.blue(col) * 0.11 > 150) Color.BLACK else Color.WHITE)
            }
            info.text = if (selected.isEmpty()) "Touchez une ou plusieurs LED pour les sélectionner." else
                "${selected.size} sélectionnée(s) : " + selected.sorted().joinToString(", ") { (it + 1).toString() }
        }
        for (k in 0 until d.count) {
            val v = TextView(this).apply {
                text = (k + 1).toString(); gravity = Gravity.CENTER; textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setOnClickListener { if (!selected.remove(k)) selected.add(k); paint() }
            }
            cells.add(v)
            grid.addView(v, android.view.ViewGroup.LayoutParams(dp(if (isPhone) 56 else 64), dp(if (isPhone) 56 else 64)))
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(8), dp(16), dp(8))
            addView(subText().apply { text = "Les LED sans couleur à elles prennent celle de tout l'appareil : " +
                Lights.sceneLabel(context, sc.parts[d.id] ?: Lights.OFF) + "." })
            addView(grid, LinearLayout.LayoutParams(-1, -2))
            addView(info)
            addView(buttonRow(
                actionButton("Tout") { selected.clear(); selected.addAll(0 until d.count); paint() },
                actionButton("Aucune") { selected.clear(); paint() }
            ))
            addView(actionButton("🎨 Couleur de la sélection…", primary = true) {
                if (selected.isEmpty()) { toast("Sélectionnez d'abord une ou plusieurs LED."); return@actionButton }
                Lights.chooseScene(this@RigEditorActivity, "Couleur des LED " + selected.sorted().joinToString(", ") { (it + 1).toString() },
                    null, SAME_AS_DEVICE to "Comme tout l'appareil", scenesOnly = true) { id ->
                    for (k in selected) if (id == SAME_AS_DEVICE) sc.parts.remove(Lights.segKey(d.id, k)) else sc.parts[Lights.segKey(d.id, k)] = id
                    selected.clear(); paint(); refresh(); tryScenario(false)
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        }
        paint()
        AlertDialog.Builder(this).setTitle("💡 ${d.name} : LED par LED")
            .setView(android.widget.ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK", null).show()
    }

    private fun allSame() {
        val sc = scenario ?: return
        Lights.chooseScene(this, "La même ambiance pour tous", null, null, scenesOnly = true) { id ->
            sc.parts.clear()
            if (id != Lights.OFF) devices.forEach { sc.parts[it.id] = id }
            refresh(); tryScenario(false)
        }
    }

    /** Envoie le scénario en cours de modification (en direct si les lumières sont actives). */
    private fun tryScenario(explicit: Boolean) {
        val sc = scenario ?: return
        if (!Lights.enabled(this)) { if (explicit) toast("Cochez d'abord « Envoyer les ambiances aux lumières »."); return }
        Lights.Output.play(this, Lights.resolve(this, sc.copy().also { if (it.name.isEmpty()) it.name = "Scénario (essai)" }))
    }

    private fun saveScenario() {
        val sc = scenario ?: return
        if (sc.name.isEmpty()) { toast("Donnez un nom au scénario."); return }
        val list = Lights.scenarios(this)
        val i = list.indexOfFirst { it.id == sc.id }
        if (i >= 0) list[i] = sc else list.add(sc)
        Lights.saveScenarios(this, list)
        toast("Scénario « ${sc.name} » enregistré.")
        finish()
    }

    private fun deleteScenario() {
        val sc = scenario ?: return
        confirm("Supprimer le scénario « ${sc.name} » ? Les pages qui l'utilisent ne changeront plus les lumières.", "Supprimer") {
            Lights.saveScenarios(this, Lights.scenarios(this).filter { it.id != sc.id })
            finish()
        }
    }

    override fun onPause() {
        super.onPause()
        if (linkOrder != null) finishLink()
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }
}

/**
 * Le dessin du montage : le boîtier à gauche, les appareils où on les a posés, un trait de l'un à l'autre
 * dans l'ordre du branchement, et le numéro de module sur chacun. Les appareils se déplacent au doigt.
 */
class RigView(ctx: Context, private val devices: MutableList<Lights.Device>) : View(ctx) {
    var rig: Lights.Rig = Lights.buildRig(devices, 0)
    var onTap: (Lights.Device) -> Unit = {}
    var onMoved: () -> Unit = {}
    /** Mode scénario : id de l'ambiance de chaque appareil (null = éteint). */
    var colorOf: ((Lights.Device) -> String?)? = null
    /** Mode scénario : ambiance de chaque segment (LED par LED). */
    var segColorOf: ((Lights.Device, Int) -> String?)? = null
    var linkOrder: List<String>? = null

    private val nodeW = ctx.dpf(132f)
    private val nodeH = ctx.dpf(84f)
    private val boxW = ctx.dpf(84f)
    private val boxH = ctx.dpf(56f)
    private val pad = ctx.dpf(8f)
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = ctx.dpf(2f) }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = ctx.dpf(3f); color = 0xFFB0B0B0.toInt()
        pathEffect = DashPathEffect(floatArrayOf(ctx.dpf(10f), ctx.dpf(6f)), 0f)
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = TEXT_COLOR; textSize = ctx.dpf(13f); typeface = Typeface.DEFAULT_BOLD }
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = SUB_COLOR; textSize = ctx.dpf(11f) }
    private val badge = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = ctx.dpf(13f); typeface = Typeface.DEFAULT_BOLD; textAlign = Paint.Align.CENTER }

    private var dragging: Lights.Device? = null
    private var downX = 0f; private var downY = 0f
    private var grabDx = 0f; private var grabDy = 0f
    private var moved = false
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop

    private val left get() = boxW + pad * 3
    /** Coin haut-gauche d'un appareil (x, y entre 0 et 1 dans la zone à droite du boîtier). */
    private fun nodeRect(d: Lights.Device): RectF {
        val ax = left; val aw = (width - left - nodeW - pad).coerceAtLeast(1f)
        val ay = pad; val ah = (height - nodeH - pad * 2).coerceAtLeast(1f)
        val x = ax + d.x * aw; val y = ay + d.y * ah
        return RectF(x, y, x + nodeW, y + nodeH)
    }
    private fun boxRect() = RectF(pad, height / 2f - boxH / 2, pad + boxW, height / 2f + boxH / 2)

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        fill.color = 0xCC101010.toInt()
        c.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), context.dpf(12f), context.dpf(12f), fill)
        stroke.color = BORDER
        c.drawRoundRect(RectF(1f, 1f, width - 1f, height - 1f), context.dpf(12f), context.dpf(12f), stroke)

        // traits : boîtier › module 1 › module 2…
        val b = boxRect()
        var px = b.right; var py = b.centerY()
        for (d in devices) {
            val r = nodeRect(d)
            val tx = r.left; val ty = r.centerY()
            val path = Path().apply {
                moveTo(px, py)
                val mx = (px + tx) / 2
                cubicTo(maxOf(mx, px + context.dpf(30f)), py, minOf(mx, tx - context.dpf(30f)), ty, tx, ty)
            }
            c.drawPath(path, line)
            px = r.right; py = r.centerY()
        }

        // boîtier
        fill.color = 0xFF263238.toInt()
        c.drawRoundRect(b, context.dpf(10f), context.dpf(10f), fill)
        stroke.color = BLUE
        c.drawRoundRect(b, context.dpf(10f), context.dpf(10f), stroke)
        drawCentered(c, "📶 Boîtier", b.centerX(), b.centerY() - context.dpf(4f), text)
        drawCentered(c, "Art-Net", b.centerX(), b.centerY() + context.dpf(14f), small)

        val scenes = if (colorOf != null) Lights.scenes(context) else emptyList()
        rig.patches.forEachIndexed { i, p -> drawDevice(c, p, i, scenes) }
    }

    private fun drawCentered(c: Canvas, s: String, x: Float, y: Float, p: Paint) {
        val w = p.measureText(s)
        c.drawText(s, x - w / 2, y, p)
    }

    private fun ellipsize(s: String, p: Paint, max: Float): String {
        if (p.measureText(s) <= max) return s
        var t = s
        while (t.isNotEmpty() && p.measureText("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }

    private fun drawDevice(c: Canvas, p: Lights.Patch, index: Int, scenes: List<Lights.Scene>) {
        val d = p.device
        val r = nodeRect(d)
        val sel = linkOrder?.contains(d.id) == true
        val sceneId = colorOf?.invoke(d)
        val scene = sceneId?.let { id -> scenes.firstOrNull { it.id == id } }
        val lit = when {
            colorOf == null -> 0xFFFFD54F.toInt()
            scene != null -> scene.color
            else -> 0xFF202020.toInt()
        }
        fill.color = if (d === dragging) 0xFF2A2A2A.toInt() else CARD
        c.drawRoundRect(r, context.dpf(12f), context.dpf(12f), fill)
        stroke.color = if (sel) RED else if (scene != null) lit else 0xFF4A4A4A.toInt()
        c.drawRoundRect(r, context.dpf(12f), context.dpf(12f), stroke)

        // pictogramme selon le type
        val ix = r.left + context.dpf(10f); val iy = r.top + context.dpf(12f)
        val ih = context.dpf(28f)
        fill.color = lit
        when (d.kind) {
            Lights.KIND_PAR -> {
                val n = d.count.coerceIn(1, 4)
                for (k in 0 until n) {
                    fill.color = segColor(d, k, scenes, lit)
                    c.drawCircle(ix + ih / 2 + k * (ih * 0.75f), iy + ih / 2, ih / 2 - context.dpf(1f), fill)
                }
            }
            Lights.KIND_BAR -> {
                val n = d.count.coerceIn(1, 24)
                val w = context.dpf(88f)
                val sw = w / n
                for (k in 0 until n) {
                    fill.color = segColor(d, k, scenes, lit)
                    c.drawRoundRect(RectF(ix + k * sw + 1, iy + ih / 3, ix + (k + 1) * sw - 1, iy + ih * 2 / 3 + 2),
                        context.dpf(2f), context.dpf(2f), fill)
                }
            }
            Lights.KIND_LETTERS -> {
                val lp = Paint(text).apply { color = lit; textSize = context.dpf(24f) }
                c.drawText("ABC", ix, iy + ih - context.dpf(3f), lp)
            }
            else -> c.drawRoundRect(RectF(ix, iy, ix + ih, iy + ih), context.dpf(5f), context.dpf(5f), fill)
        }
        if (scene != null && scene.effect != Lights.FX_FIXED) {
            val fx = when (scene.effect) { Lights.FX_BLINK -> "✱"; Lights.FX_STROBE -> "⚡"; Lights.FX_PULSE -> "∿"; Lights.FX_RAINBOW -> "🌈"; else -> "»" }
            c.drawText(fx, r.right - context.dpf(42f), iy + ih - context.dpf(6f), text)
        }

        // numéro de module (ou rang dans le nouvel ordre pendant « Relier »)
        val num = linkOrder?.let { o -> o.indexOf(d.id).takeIf { it >= 0 }?.plus(1)?.toString() ?: "?" } ?: (index + 1).toString()
        fill.color = if (linkOrder != null && !sel) 0xFF555555.toInt() else RED
        val cx = r.right - context.dpf(14f); val cy = r.top + context.dpf(14f)
        c.drawCircle(cx, cy, context.dpf(11f), fill)
        c.drawText(num, cx, cy + context.dpf(5f), badge)

        val maxW = nodeW - context.dpf(16f)
        c.drawText(ellipsize(d.name, text, maxW), r.left + context.dpf(8f), r.bottom - context.dpf(24f), text)
        val segs = segColorOf != null && d.count > 1 && (0 until d.count).any { segColorOf!!(d, it) != sceneId }
        val sub = if (colorOf != null) (if (segs) "LED par LED" else scene?.name ?: "Éteint")
            else (if (p.address == p.last) "Adr. ${p.address}" else "Adr. ${p.address}–${p.last}") + (if (p.device.universe >= 0) " • U${p.universe}" else "")
        c.drawText(ellipsize(sub, small, maxW), r.left + context.dpf(8f), r.bottom - context.dpf(9f), small)
    }

    /** Couleur d'un segment en mode scénario (LED par LED), sinon celle de l'appareil. */
    private fun segColor(d: Lights.Device, k: Int, scenes: List<Lights.Scene>, lit: Int): Int {
        val f = segColorOf ?: return lit
        val sid = f(d, k) ?: return 0xFF202020.toInt()
        return scenes.firstOrNull { it.id == sid }?.color ?: 0xFF202020.toInt()
    }

    private fun hit(x: Float, y: Float): Lights.Device? = devices.lastOrNull { nodeRect(it).contains(x, y) }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val d = hit(e.x, e.y) ?: return false
                dragging = d; moved = false; downX = e.x; downY = e.y
                val r = nodeRect(d); grabDx = e.x - r.left; grabDy = e.y - r.top
                parent?.requestDisallowInterceptTouchEvent(true)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val d = dragging ?: return false
                if (!moved && Math.hypot((e.x - downX).toDouble(), (e.y - downY).toDouble()) < slop) return true
                moved = true
                val aw = (width - left - nodeW - pad).coerceAtLeast(1f)
                val ah = (height - nodeH - pad * 2).coerceAtLeast(1f)
                d.x = ((e.x - grabDx - left) / aw).coerceIn(0f, 1f)
                d.y = ((e.y - grabDy - pad) / ah).coerceIn(0f, 1f)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val d = dragging ?: return false
                dragging = null
                invalidate()
                if (moved) onMoved() else onTap(d)
                return true
            }
            MotionEvent.ACTION_CANCEL -> { dragging = null; invalidate(); return true }
        }
        return super.onTouchEvent(e)
    }
}
