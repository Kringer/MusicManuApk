package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import fr.musicpdfs.screen.card
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

/** Module « Télé » : activer l'envoi des paroles, voir si l'écran (MusicManu en mode télé) répond, l'essayer. */
class TvActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private lateinit var state: TextView
    private lateinit var report: TextView
    private lateinit var field: EditText
    private lateinit var send: CheckBox
    private var tests = 0
    private val client get() = Tv.client(this)

    private val refresh = object : Runnable {
        override fun run() {
            val h = Tv.host(this@TvActivity)
            if (h.isEmpty()) state.text = "Aucun écran choisi. Touchez « Chercher l'écran »."
            else background({ client.ping(h) }) { a -> state.text = describe(h, a) + "\nEnvoyé depuis l'ouverture : ${size(client.sentBytes)}" +
                (if (client.lastPageMs >= 0) "\nDernière page arrivée en ${client.lastPageMs} ms • ${client.retries} renvoi(s)" else "") }
            main.postDelayed(this, 3000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setupActionBar(true)
        title = "📺 Télé"
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(6), dp(10), dp(40)) }
        col.addView(card("🖥  Cet appareil est l'écran du public", "Passer en mode télé : plein écran, paroles, photos et vidéos. À faire sur l'appareil relié à la télé, pas sur la tablette.") {
            AlertDialog.Builder(this).setTitle("Passer cet appareil en mode télé ?")
                .setMessage("Il n'enverra plus ni lumières ni paroles, et MusicManu s'y ouvrira directement en mode télé. Vos setlists restent là. Pour revenir : « Quitter le mode télé », en bas de son accueil.")
                .setPositiveButton("Mode télé") { _, _ -> ScreenMode.switch(this, true) }
                .setNegativeButton("Annuler", null).show()
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        col.addView(section("Envoyer depuis cette tablette"))
        fun hint(t: String) = col.addView(smallHint(t).apply { gravity = Gravity.START })
        hint("Affiche les paroles au public sur un autre appareil (téléphone, boîtier Android branché à la télé) où MusicManu est installé et mis en mode télé. " +
            "Les deux doivent être sur le même Wi-Fi, par exemple celui du boîtier des lumières.")
        send = CheckBox(this).apply {
            text = "Envoyer les paroles à l'écran"; setTextColor(TEXT_COLOR); textSize = 17f; isChecked = Tv.enabled(context)
            setOnCheckedChangeListener { _, on -> Tv.setEnabled(context, on) }
        }
        col.addView(send)
        state = titleText(16f)
        col.addView(cardShell(LinearLayout(this).apply { setPadding(dp(14), dp(12), dp(14), dp(12)); addView(state) }))

        col.addView(section("Écran"))
        field = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setTextColor(TEXT_COLOR); setHintTextColor(SUB_COLOR); hint = "Adresse, ex. 192.168.4.3"; setText(Tv.host(context))
        }
        col.addView(field)
        col.addView(buttonRow(
            actionButton("🔍 Chercher l'écran", primary = true) { search() },
            actionButton("✓ Utiliser l'adresse") { choose(field.text.toString()) }
        ))
        col.addView(section("Affichage"))
        hint("« Démarrer » ouvre le Show sur l'autre appareil. MusicManu doit déjà y être ouvert, en mode télé. Lancer une setlist le démarre aussi.")
        col.addView(buttonRow(
            actionButton("▶ Démarrer") { order(true) },
            actionButton("⬛ Écran noir") { order(false) }
        ))
        col.addView(buttonRow(actionButton("🔄 Tourner l'image (paysage, portrait…)") { turn() }))
        col.addView(section("Essais"))
        col.addView(buttonRow(
            actionButton("Texte fixe") { test(0) },
            actionButton("Défilement 20 s") { test(20) },
            actionButton("Effacer") { client.show(null); report.text = "Fin de l'essai." }
        ))
        col.addView(buttonRow(actionButton("🩺 Vérifier la liaison") { diagnose() }))
        report = subText().apply { setPadding(dp(8), dp(8), dp(8), dp(8)); setTextColor(TEXT_COLOR) }
        col.addView(report)
        hint("Les paroles de chaque titre se préparent dans la bibliothèque : ⋮ › « 📺 Paroles pour la télé ».")
        setContentView(BottomNav.under(this, ScrollView(this).apply { addView(col) }, BottomNav.MORE))
        applyBackground(R.drawable.logo_poultries_hand)
    }

    private fun section(t: String) = titleText(17f).apply { text = t; setTextColor(RED); setPadding(dp(8), dp(18), 0, dp(4)) }

    override fun onStart() { super.onStart(); refresh.run() }

    override fun onStop() {
        super.onStop()
        main.removeCallbacksAndMessages(null)
        if (tests > 0) { tests = 0; client.show(null) }
    }

    override fun onDestroy() { super.onDestroy(); worker.shutdownNow() }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == android.R.id.home) { finish(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun <T> background(job: () -> T, done: (T) -> Unit) = try {
        worker.execute { val r = job(); main.post { if (!isFinishing) done(r) } }
    } catch (e: RejectedExecutionException) {}

    private fun size(b: Long) = if (b < 10_000) "$b octets" else "${b / 1000} Ko"

    private fun describe(host: String, a: TvClient.Answer) = when {
        a.name != null -> "✅ « ${a.name} » répond en ${a.ms} ms ($host)\n" + when (a.state) {
            "show" -> "Show en cours"; "black" -> "Écran noir"; else -> "Show pas encore démarré"
        }
        a.refused -> "⚠ L'appareil $host est là, mais MusicManu n'y est pas ouvert en mode télé."
        else -> "⚠ Pas de réponse de $host."
    }

    private fun choose(h: String) {
        val host = h.trim()
        if (host.isEmpty()) { toast("Tapez l'adresse affichée par l'écran."); return }
        Tv.setHost(this, host); field.setText(host); send.isChecked = true
        main.removeCallbacks(refresh); state.text = "Essai de $host…"; refresh.run()
    }

    private fun search() {
        report.text = "Recherche… (4 secondes)"
        background({ try { client.discover(true) } catch (e: Exception) { emptyList() } }) { l ->
            when (l.size) {
                0 -> report.text = "⚠ Aucun écran trouvé. Ouvrez MusicManu en mode télé sur l'autre appareil, vérifiez qu'il est sur le même Wi-Fi, ou tapez l'adresse qu'il affiche. « Vérifier la liaison » aide à voir d'où ça vient."
                1 -> { report.text = "✅ « ${l[0].name} » trouvé."; choose(l[0].host) }
                else -> AlertDialog.Builder(this).setTitle("Quel écran ?").setItems(l.map { "${it.name} (${it.host})" }.toTypedArray()) { _, i ->
                    report.text = "✅ « ${l[i].name} » choisi."; choose(l[i].host)
                }.show()
            }
        }
    }

    private fun order(on: Boolean) = background({ client.screen(on) }) { ok ->
        report.text = if (!ok) "⚠ L'écran n'a pas répondu." else if (on) "✅ Affichage démarré." else "✅ Écran noir. « Démarrer » pour le rallumer."
        main.removeCallbacks(refresh); refresh.run()
    }

    private fun turn() = background({ client.turn() }) { t ->
        report.text = when {
            t == null -> "⚠ L'écran n'a pas répondu."
            t.isEmpty() -> "⚠ Mettez MusicManu à jour sur l'écran pour pouvoir le tourner d'ici."
            else -> "🔄 Sens de l'écran : $t. Touchez encore pour le suivant."
        }
    }

    private fun test(secs: Int) {
        if (Tv.host(this).isEmpty()) { toast("Cherchez d'abord l'écran."); return }
        tests++
        val text = if (secs == 0) "Essai de MusicManu\n\nSi vous lisez ceci,\nla liaison fonctionne !"
            else (1..5).joinToString("\n\n") { p -> "Paragraphe $p\nLes paroles montent doucement\net s'arrêtent sur la dernière ligne" }
        client.show(TvClient.Frame("essai-${System.currentTimeMillis().toString(36)}", text, secs))
        report.text = "Essai envoyé. Il s'efface quand vous quittez cette page."
    }

    /** Vingt questions de suite : dit si c'est le Wi-Fi qui rate, et quoi essayer. */
    private fun quality(l: List<Long?>): String {
        val ok = l.filterNotNull(); val lost = l.size - ok.size
        val figures = "${ok.size} réponses sur ${l.size}" + if (ok.isEmpty()) "" else ", ${ok.sorted()[ok.size / 2]} ms en général, ${ok.maxOrNull()} ms au pire"
        if (lost == 0 && ok.all { it < 400 }) return "✅ Liaison bonne : $figures."
        return "⚠ Le Wi-Fi perd ou retarde des messages : $figures.\nRapprochez les appareils du boîtier Wi-Fi" +
            (if (Lights.enabled(this) && Lights.ip(this).endsWith(".255")) ", et dans 💡 Éclairage mettez l'adresse du boîtier (souvent 192.168.4.1) au lieu de ${Lights.ip(this)} : les lumières occuperont moins le Wi-Fi." else ".")
    }

    /** Pas à pas : la tablette, le Wi-Fi, l'écran. Dit de quel côté chercher. */
    private fun diagnose() {
        val host = Tv.host(this)
        report.text = "Vérification…"
        background({
            val out = ArrayList<String>()
            val mine = try {
                NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && Regex("(wlan|swlan|ap|eth).*").matches(it.name) }
                    .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().mapNotNull { it.hostAddress }
            } catch (e: Exception) { emptyList<String>() }
            out.add(if (mine.isEmpty()) "❌ Cette tablette n'est pas en Wi-Fi." else "✅ Cette tablette : ${mine.joinToString()}")
            val net = mine.firstOrNull()?.substringBeforeLast('.')
            if (net != null) {
                val box = "$net.1"
                val there = client.ping(box).let { it.refused || it.name != null } || try { InetAddress.getByName(box).isReachable(1500) } catch (e: Exception) { false }
                out.add(if (there) "✅ Le boîtier Wi-Fi ($box) répond." else "➖ Le boîtier Wi-Fi ($box) ne répond pas à la question (certains ne répondent jamais).")
                if (host.isEmpty()) out.add("➖ Aucun écran choisi : touchez « Chercher l'écran », ou tapez son adresse.")
                else {
                    val a = client.ping(host)
                    val near = host.substringBefore(':').substringBeforeLast('.') == net
                    out.add(describe(host, a))
                    if (a.name != null) out.add(quality(client.measure()))
                    if (a.name == null && !a.refused) out.add(
                        if (!near) "L'adresse de l'écran ne commence pas par « $net. » : il n'est sans doute pas sur le même Wi-Fi, ou son adresse a changé."
                        else "Comparez avec l'adresse affichée par l'écran. Si c'est bien la même et que l'application est ouverte, c'est que le Wi-Fi empêche ses appareils de se parler : il faudra modifier le programme de l'ESP32.")
                }
            }
            out.joinToString("\n")
        }) { report.text = it }
    }
}
