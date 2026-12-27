package fr.musicpdfs.screen

import android.app.Activity
import android.app.AlertDialog
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.Toast

/** Mode télé, Configuration : ce qui passe derrière les paroles, avant et après le show. Tout est enregistré aussitôt. */
class ConfigActivity : Activity() {
    private lateinit var s: Settings
    private lateinit var col: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        s = Settings(this)
        col = column()
        build()
    }

    override fun onStart() { super.onStart(); Receiver.enter(this, "home", { _, _ -> }, {}, { build() }) }
    override fun onStop() { super.onStop(); Receiver.leave(this) }

    private fun name(list: List<Pair<String, String>>, v: String) = list.first { it.first == v }.second

    private fun build() {
        val focused = (0 until col.childCount).firstOrNull { col.getChildAt(it).isFocused }
        col.removeAllViews()
        col.put(label("⚙  Configuration", 24f, bold = true))
        col.put(card("▶  Voir le résultat", "Ouvre le Show") { startActivity(Intent(this, ShowActivity::class.java)) })

        col.put(card("🔄  Sens de l'écran", s.turnLabel + ". Aussi pendant le Show : toucher l'écran, ou OK sur la télécommande") {
            choose("Sens de l'écran (pendant le Show)", s.turns, s.turn) { s.put(Settings.TURN, it) }
        })

        col.addView(section("Pendant les paroles"))
        col.put(card("Fond derrière les paroles ou la page", name(Settings.SOURCES, s.behind)) { choose("Fond derrière les paroles", Settings.SOURCES, s.behind) { s.put(Settings.BEHIND, it) } })
        col.put(card("Visibilité du fond", "${s.opacity} %" + if (s.opacity >= 80) " (le texte sera moins lisible)" else "") {
            val l = (1..10).map { "${it * 10}" to "${it * 10} %" }
            choose("Visibilité du fond (transparence)", l, s.opacity.toString()) { s.put(Settings.OPACITY, it.toInt()) }
        })
        col.put(card("Page sans paroles", name(Settings.EMPTIES, s.empty)) { choose("Quand une page n'a pas de paroles", Settings.EMPTIES, s.empty) { s.put(Settings.EMPTY, it) } })
        toggle("Afficher les paroles", s.lyrics, "Oui (karaoké)", "Non : seulement le fond, à 100 %", Settings.LYRICS)

        col.addView(section("Avant et après le show"))
        col.put(card("À l'écran", name(Settings.SOURCES, s.idle)) { choose("Avant et après le show", Settings.SOURCES, s.idle) { s.put(Settings.IDLE, it) } })

        col.addView(section("Photos, vidéos et logo"))
        col.put(card("＋  Ajouter des photos ou des vidéos", "Copiées sur cet appareil") { pick(false) })
        col.put(card("Photos : ${s.photos.size}", if (s.photos.isEmpty()) "Aucune" else "Toucher pour en retirer") { remove(s.photos, "Retirer des photos") })
        col.put(card("Vidéos : ${s.videos.size}", if (s.videos.isEmpty()) "Aucune" else "Toucher pour en retirer") { remove(s.videos, "Retirer des vidéos") })
        col.put(card("Logo", s.logo.label) {
            val l = s.logos.map { it.key to it.label } + ("+" to "＋ Importer une image…")
            choose("Logo", l, s.logo.key) { if (it == "+") pick(true) else s.put(Settings.LOGO_KEY, it) }
        })
        col.put(card("Durée de chaque photo", "${s.photoSecs} secondes") {
            choose("Durée de chaque photo", listOf(4, 6, 8, 10, 15, 20, 30, 60).map { "$it" to "$it secondes" }, s.photoSecs.toString()) { s.put(Settings.PHOTO_SECS, it.toInt()) }
        })
        toggle("Zoom lent sur les photos", s.zoom, "Oui", "Non", Settings.ZOOM)
        toggle("Son des vidéos", s.sound, "Oui", "Non (muettes)", Settings.SOUND)
        col.addView(label("Une image choisie sur la tablette pour un titre passe devant le fond réglé ici.", 13f, SUB))
        (col.getChildAt(focused ?: 1) ?: col.getChildAt(1)).requestFocus()
    }

    private fun toggle(title: String, on: Boolean, yes: String, no: String, key: String) =
        col.put(card(title, if (on) yes else no) { s.put(key, !on); build() })

    private fun choose(title: String, l: List<Pair<String, String>>, cur: String, set: (String) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(l.map { it.second }.toTypedArray(), l.indexOfFirst { it.first == cur }) { d, i ->
                d.dismiss(); set(l[i].first); build()
            }.setNegativeButton("Annuler", null).show()
    }

    private fun remove(l: List<Media>, title: String) {
        if (l.isEmpty()) return pick(false)
        val on = BooleanArray(l.size)
        AlertDialog.Builder(this).setTitle(title)
            .setMultiChoiceItems(l.map { it.label }.toTypedArray(), on) { _, i, c -> on[i] = c }
            .setPositiveButton("Retirer") { _, _ -> l.filterIndexed { i, _ -> on[i] }.forEach { it.file?.delete() }; build() }
            .setNegativeButton("Annuler", null).show()
    }

    private fun pick(logo: Boolean) {
        val types = if (logo) arrayOf("image/*") else arrayOf("image/*", "video/*")
        for (action in listOf(Intent.ACTION_OPEN_DOCUMENT, Intent.ACTION_GET_CONTENT)) try {
            startActivityForResult(Intent(action).addCategory(Intent.CATEGORY_OPENABLE).setType(if (logo) "image/*" else "*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, types).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, !logo), if (logo) REQ_LOGO else REQ_MEDIA)
            return
        } catch (e: ActivityNotFoundException) {}
        Toast.makeText(this, "Cet appareil n'a pas d'application pour choisir des fichiers. Installez un gestionnaire de fichiers.", Toast.LENGTH_LONG).show()
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data == null) return
        val uris = ArrayList<Uri>()
        data.clipData?.let { c -> (0 until c.itemCount).mapNotNullTo(uris) { c.getItemAt(it).uri } }
        if (uris.isEmpty()) data.data?.let { uris.add(it) }
        if (uris.isEmpty()) return
        val wait = AlertDialog.Builder(this).setTitle("Copie en cours…").setMessage("0 / ${uris.size}").setCancelable(false).show()
        Thread {
            val problems = ArrayList<String>()
            uris.forEachIndexed { i, u ->
                s.import(u, requestCode == REQ_LOGO)?.let { problems.add(it) }
                runOnUiThread { if (!isDestroyed) wait.setMessage("${i + 1} / ${uris.size}") }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                wait.dismiss()
                if (problems.isNotEmpty()) AlertDialog.Builder(this).setTitle("Non ajouté").setMessage(problems.joinToString("\n")).setPositiveButton("OK", null).show()
                build()
            }
        }.start()
    }

    private companion object { const val REQ_MEDIA = 1; const val REQ_LOGO = 2 }
}
