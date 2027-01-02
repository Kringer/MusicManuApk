package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.input.InputManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** « Contrôle avant concert » : lumières, télé, pédale, batterie et fichiers de la setlist, en vert ou en rouge ([PreCheck]). */
class CheckActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val workers = Executors.newFixedThreadPool(3)
    private var setlistId: String? = null
    /** Numéro du contrôle en cours : une réponse d'un contrôle précédent est ignorée. */
    private var round = 0
    private var next = false
    private var prev = false
    /** Un appui a duré assez longtemps pour lancer le flash du lecteur. */
    private var held = false
    private var testing = false
    private var lastBattery: Intent? = null

    private lateinit var verdict: TextView
    private lateinit var verdictCard: LinearLayout
    private lateinit var setName: TextView
    private lateinit var lights: Row
    private lateinit var tv: Row
    private lateinit var pedal: Row
    private lateinit var battery: Row
    private lateinit var files: Row
    private val rows get() = listOf(lights, tv, pedal, battery, files)

    /** Une ligne du contrôle : voyant, nom, explication, et de quoi réparer. */
    private inner class Row(val name: String) {
        var result: PreCheck.Result? = null
        private val lamp = ImageView(this@CheckActivity)
        private val text = subText()
        private val buttons = LinearLayout(this@CheckActivity).apply { orientation = LinearLayout.VERTICAL }
        /** Bouton en plus quand c'est vert. */
        var extra: (() -> View)? = null
        val view = LinearLayout(this@CheckActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(14), dp(12), dp(10), dp(12)); background = panel()
            addView(lamp, LinearLayout.LayoutParams(dp(34), dp(34)).apply { rightMargin = dp(14) })
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(titleText(17f).apply { text = name })
                addView(text); addView(buttons)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }

        fun show(r: PreCheck.Result?) {
            result = r
            val (icon, color, word) = when (r?.state) {
                PreCheck.State.OK -> Triple(R.drawable.ic_check_circle, GREEN, "bon")
                PreCheck.State.BAD -> Triple(R.drawable.ic_close_circle, BAD, "à voir")
                PreCheck.State.UNUSED -> Triple(R.drawable.ic_minus, SUB_COLOR, "non utilisé")
                null -> Triple(R.drawable.ic_refresh, SUB_COLOR, "en cours")
            }
            lamp.setImageDrawable(icon(icon, color)); lamp.contentDescription = "$name : $word"
            view.background = panel(line = if (r?.state == PreCheck.State.BAD) BAD else if (r?.state == PreCheck.State.OK) withAlpha(GREEN, 130) else PANEL_LINE)
            text.text = r?.text ?: "Vérification…"
            text.setTextColor(if (r?.state == PreCheck.State.BAD) TEXT_COLOR else SUB_COLOR)
            buttons.removeAllViews()
            val l = listOfNotNull(r?.fix?.let { f -> actionButton(f.label) { f.act(this@CheckActivity) } }, if (r?.state == PreCheck.State.OK) extra?.invoke() else null)
            if (l.isNotEmpty()) buttons.addView(buttonRow(*l.toTypedArray()))
            refreshVerdict()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        setupActionBar(true)
        title = "Contrôle avant concert"
        setlistId = savedInstanceState?.getString(EXTRA_ID) ?: intent.getStringExtra(EXTRA_ID) ?: PreCheck.nextSetlist()?.id
        verdict = iconTitle(20f, "").apply { gravity = Gravity.CENTER }
        verdictCard = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(14), dp(16), dp(14), dp(16)); addView(verdict) }
        lights = Row("Boîtier lumière"); tv = Row("Télé"); pedal = Row("Pédale"); battery = Row("Batterie de la tablette"); files = Row("Fichiers de la setlist")
        lights.extra = { actionButton("💡 Allumer 3 secondes") { testLights() } }
        setName = titleText(16f)
        val gap = { LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(5), dp(10), dp(5)) } }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(6), 0, dp(24))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14), 0, dp(4), 0)
                addView(setName, LinearLayout.LayoutParams(0, -2, 1f))
                addView(actionButton("Changer") { choose() }, LinearLayout.LayoutParams(-2, -2))
            }, gap())
            addView(verdictCard, gap())
            rows.forEach { addView(it.view, gap()) }
            addView(buttonRow(actionButton("↻ Refaire le contrôle", primary = true) { run() }))
        }
        setContentView(BottomNav.under(this, ScrollView(this).apply { addView(col) }, BottomNav.MORE))
        applyBackground(R.drawable.logo_poultries_hand)
    }

    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putString(EXTRA_ID, setlistId) }

    // ---------- Suivi en direct : batterie et pédale ----------

    private val power = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { lastBattery = i; battery.show(PreCheck.battery(this@CheckActivity, i)) }
    }
    private val inputs = object : InputManager.InputDeviceListener {
        override fun onInputDeviceAdded(id: Int) = showPedal()
        override fun onInputDeviceChanged(id: Int) = showPedal()
        override fun onInputDeviceRemoved(id: Int) { next = false; prev = false; held = false; showPedal() }
    }

    override fun onStart() {
        super.onStart()
        lastBattery = registerReceiver(power, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        (getSystemService(INPUT_SERVICE) as InputManager).registerInputDeviceListener(inputs, main)
    }

    // au retour d'un réglage, tout est revérifié
    override fun onResume() { super.onResume(); run() }

    // avant que l'écran suivant ne lance ses propres lumières
    override fun onPause() { super.onPause(); main.removeCallbacks(endTest); if (testing) endTest.run() }

    override fun onStop() {
        super.onStop()
        round++
        unregisterReceiver(power)
        (getSystemService(INPUT_SERVICE) as InputManager).unregisterInputDeviceListener(inputs)
    }

    override fun onDestroy() { super.onDestroy(); workers.shutdownNow() }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun showPedal() = pedal.show(PreCheck.pedal(Pedal.devices().map { it.name to Pedal.battery(it) }, next, prev,
        if (Stage.pedalFlash(this) && Lights.active(this)) held else null))

    /** La pédale s'essaie ici ; les boutons de volume de la tablette gardent leur rôle. */
    override fun dispatchKeyEvent(e: KeyEvent): Boolean {
        val n = Pedal.isNext(e.keyCode); val p = Pedal.isPrev(e.keyCode)
        if ((n || p) && (Pedal.surelyPedal(e.keyCode) || Pedal.devices().any { it.id == e.deviceId })) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) { if (n) next = true else prev = true; showPedal() }
            if (e.action == KeyEvent.ACTION_UP && !e.isCanceled && e.eventTime - e.downTime >= Pedal.HOLD_MS && !held) { held = true; showPedal() }
            return true
        }
        return super.dispatchKeyEvent(e)
    }

    // ---------- Le contrôle ----------

    fun run() {
        val mine = ++round
        next = false; prev = false; held = false
        val sl = Store.setlist(setlistId)
        setName.text = sl?.name ?: "Aucune setlist"
        listOf(lights, tv, files).forEach { it.show(null) }
        showPedal()
        battery.show(PreCheck.battery(this, lastBattery))
        // lu ici : la bibliothèque appartient au thread principal
        val ids = sl?.songIds?.toList().orEmpty()
        val songs = ids.distinct().mapNotNull { Store.song(it) }
        val display = Projection.presentationDisplay(this)?.name
        val app = applicationContext
        fun check(row: Row, job: () -> PreCheck.Result) = try {
            workers.execute {
                val r = try { job() } catch (e: Exception) { PreCheck.Result(PreCheck.State.BAD, "Vérification impossible : ${e.message ?: e.javaClass.simpleName}") }
                main.post { if (mine == round && !isFinishing) row.show(r) }
            }
        } catch (e: RejectedExecutionException) {}
        check(lights) { PreCheck.lights(app, songs, sl?.id) }
        check(tv) { PreCheck.tv(app, display) }
        if (sl == null) files.show(PreCheck.Result(PreCheck.State.UNUSED, "Aucune setlist à vérifier."))
        else check(files) { PreCheck.files(app, ids, songs, sl.id, display != null || Tv.enabled(app)) }
    }

    private fun refreshVerdict() {
        if (rows.any { it.result == null }) {
            verdict.text = "Vérification en cours…"; verdictCard.background = panel(); return
        }
        val n = rows.count { it.result?.state == PreCheck.State.BAD }
        verdict.text = if (n == 0) "✅ Tout est prêt" else "❌ $n point${if (n > 1) "s" else ""} à voir"
        verdictCard.background = if (n == 0) roundRect(0xFF14532D.toInt(), GREEN, 14, 1, 0xFF0A2E18.toInt()) else roundRect(0xFF6B1414.toInt(), BAD, 14, 1, 0xFF3A0808.toInt())
    }

    private fun choose() {
        val l = Store.setlists.toList()
        if (l.isEmpty()) { toast("Aucune setlist."); return }
        AlertDialog.Builder(this).setTitle("Quelle setlist vérifier ?")
            .setSingleChoiceItems(l.map { it.name }.toTypedArray(), l.indexOfFirst { it.id == setlistId }) { d, i -> setlistId = l[i].id; d.dismiss(); run() }
            .setNegativeButton("Annuler", null).show()
    }

    // ---------- Essai des projecteurs ----------

    private val endTest = Runnable {
        testing = false
        Lights.look(this, Lights.OFF)?.let { Lights.Output.play(this, it, instant = true) }
        // le temps que le noir parte ; sans rien couper si une autre lumière a été lancée depuis
        main.postDelayed({ if (!testing && Lights.Output.currentId == Lights.OFF) Lights.Output.stop() }, 400)
    }

    private fun testLights() {
        if (!Lights.enabled(this)) return
        testing = true
        main.removeCallbacks(endTest)
        Lights.Output.play(this, Lights.Scene("controle", "Contrôle", 255, 255, 255, 255), instant = true)
        main.postDelayed(endTest, 3000)
    }

    companion object {
        const val EXTRA_ID = "setlist_id"
        private const val GREEN = 0xFF4ADE80.toInt()
        private const val BAD = 0xFFFF6B60.toInt()
        fun open(a: Activity, setlistId: String? = null) = a.startActivity(Intent(a, CheckActivity::class.java).apply { setlistId?.let { putExtra(EXTRA_ID, it) } })
    }
}
