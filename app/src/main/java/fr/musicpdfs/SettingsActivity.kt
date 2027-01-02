package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Bitmap
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File

/** Réglages : choix du fond d'écran (logos fournis ou images importées), taille et intensité. */
class SettingsActivity : Activity() {
    private lateinit var choices: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        title = "Réglages et sauvegarde"
        setupActionBar(true)

        choices = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(40))
        }
        // ---------- Scène : tout ce qui sert en concert ----------
        content.addView(section("Scène (lecture en concert)"))
        fun check(label: String, on: Boolean, onChange: (Boolean) -> Unit) = content.addView(switchRow(label, on) { _, c -> onChange(c) })
        check("PDF en mode sombre par défaut : fond noir, texte blanc (couleurs inversées)", readerDark(this)) { setReaderDark(this, it) }
        check("Rogner les marges blanches (paroles plus grosses)", Stage.crop(this)) { Stage.setCrop(this, it) }
        check("En paysage : 2 pages côte à côte", Stage.twoPages(this)) { Stage.setTwoPages(this, it) }
        check("Afficher le titre suivant en haut à droite pendant la lecture", Stage.showNext(this)) { Stage.setShowNext(this, it) }
        check("Temps restant du set pendant la lecture (si les titres ont une durée)", Stage.showTime(this)) { Stage.setShowTime(this, it) }
        check("Pédale : rester appuyé lance un flash de lumière tant que le pied reste posé (appui court : tourner la page)", Stage.pedalFlash(this)) { Stage.setPedalFlash(this, it) }
        check("Mode concert : luminosité au maximum pendant la lecture", Stage.maxBrightness(this)) { Stage.setMaxBrightness(this, it) }
        if (Stage.dndSupported()) content.addView(switchRow("Mode concert : « Ne pas déranger » pendant la lecture (rétabli en sortant)",
            Stage.dnd(this) && Stage.dndAllowed(this)) { b, c ->
                Stage.setDnd(this, c)
                if (c && !Stage.dndAllowed(this)) {
                    AlertDialog.Builder(this@SettingsActivity).setTitle("« Ne pas déranger »")
                        .setMessage("Android doit autoriser MusicManu à activer « Ne pas déranger ». Dans l'écran qui s'ouvre, choisissez MusicManu et autorisez, puis revenez ici.")
                        .setPositiveButton("Ouvrir") { _, _ -> Stage.askDndAccess(this@SettingsActivity) }
                        .setNegativeButton("Annuler") { _, _ -> b.isChecked = false }
                        .setCancelable(false).show()
                }
            })
        content.addView(smallHint("Pendant la lecture, appui long sur la page : titres, verrou du tactile, marges, 2 pages, mode clair / sombre, télé, lumières et répétition à blanc.").apply { gravity = android.view.Gravity.START })
        content.addView(buttonRow(actionButton("💡 Lumières : boîtier et ambiances…") { startActivity(Intent(this, LightsActivity::class.java)) }))
        content.addView(smallHint("Ambiances des projecteurs LED (couleur, clignotement…) par titre ou à partir d'une page, envoyées en Wi-Fi à un boîtier Art-Net vers DMX. Le projecteur (2e écran) se règle depuis le lecteur.").apply { gravity = android.view.Gravity.START })
        content.addView(buttonRow(actionButton("📺 Télé : paroles pour le public…") { Tv.open(this) }))
        content.addView(smallHint("Les paroles suivent les pages sur un autre appareil (MusicManu en mode télé), par le Wi-Fi. Elles se préparent dans la bibliothèque : ⋮ › « 📺 Paroles pour la télé ».").apply { gravity = android.view.Gravity.START })
        content.addView(section("Alertes : pédale de sons, accordage, pédale Drop"))
        content.addView(smallHint("Comment le lecteur vous prévient qu'il faut lancer une piste, changer de rig sur l'ampli, s'accorder autrement ou toucher à la pédale Drop. Pour régler un titre : appui long sur la page › « 🎸 Accordage… », « 🔊 Sons… » ou « 📻 Ampli… ».").apply { gravity = android.view.Gravity.START })
        content.addView(Tuning.alertPanel(this), LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(12); rightMargin = dp(12) })
        content.addView(section("Tempo sur les pages"))
        content.addView(smallHint("Comment le tempo s'affiche dans le lecteur. Pour choisir les pages : appui long sur la page › « 🥁 Tempo (page)… ».").apply { gravity = android.view.Gravity.START })
        content.addView(TempoStyle.panel(this), LinearLayout.LayoutParams(-1, -2).apply { leftMargin = dp(12); rightMargin = dp(12) })
        val backupSection = section("Sauvegarde")
        content.addView(backupSection)
        content.addView(smallHint("« Tout sauvegarder » met TOUT dans un seul fichier .zip : documents, setlists, tags, contacts, concerts, groupes, éclairage (boîtier, appareils, ambiances, scénarios, enchaînements, lumières de chaque titre), projection, fonds d'écran et réglages. « Restaurer » le reprend sur cet appareil ou sur un autre."))
        content.addView(smallHint(Stage.lastBackupLabel(this)).apply { setTextColor(TEXT_COLOR) })
        content.addView(buttonRow(
            actionButton("💾 Tout sauvegarder", primary = true) { createBackup(Backup.ALL) },
            actionButton("📥 Restaurer") { pickRestore() }
        ))
        content.addView(buttonRow(actionButton("📤 Exporter une partie…") { pickExport() }))
        content.addView(smallHint("En Bluetooth, d'un appareil à l'autre sans fichier ni Internet : sur l'un « 📶 Recevoir », sur l'autre « 📲 Envoyer ». Les deux appareils doivent être associés en Bluetooth (une seule fois, dans les paramètres d'Android)."))
        content.addView(buttonRow(
            actionButton("📲 Envoyer") { BtTransfer.send(this) },
            actionButton("📶 Recevoir") { BtTransfer.receive(this) { doRestore(it) } }
        ))
        tagList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(section("Tags"))
        content.addView(smallHint("Les tags servent à classer et filtrer la bibliothèque. Chaque tag a une icône et/ou un texte. Appui : modifier."))
        content.addView(tagList)
        content.addView(buttonRow(actionButton("＋ Nouveau tag", primary = true) { Tags.edit(this, null) { refreshTags() } }))
        content.apply {
            addView(section("Fond d'écran"))
            addView(smallHint("Le fond s'applique à l'accueil, à la bibliothèque et aux setlists. Appui long sur une image importée pour la supprimer."))
            addView(choices)
            addView(buttonRow(actionButton("＋ Importer une image", primary = true) { pickImage() }))
            addView(section("Taille"))
            addView(chips(Backgrounds.SIZE_LABELS, Backgrounds.size(this@SettingsActivity)) {
                Backgrounds.setSize(this@SettingsActivity, it); preview()
            })
            addView(section("Intensité"))
            addView(SeekBar(context).apply {
                max = 155
                progress = Backgrounds.intensity(this@SettingsActivity) - 5
                setPadding(dp(24), dp(12), dp(24), dp(12))
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                        if (fromUser) { Backgrounds.setIntensity(this@SettingsActivity, p + 5); preview() }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) {}
                })
            })
        }
        content.addView(section("Contacts : relances"))
        val months = listOf(0, 3, 6, 9, 12, 18, 24)
        fun monthsLabel(m: Int) = if (m == 0) "Jamais (seulement les relances programmées)" else "Après $m mois sans concert ni échange"
        val relBtn = actionButton("🔔 " + monthsLabel(Concerts.followupMonths(this))) {}
        relBtn.setOnClickListener {
            AlertDialog.Builder(this).setTitle("Proposer de relancer un contact…")
                .setItems(months.map { monthsLabel(it) }.toTypedArray()) { _, i ->
                    Concerts.setFollowupMonths(this, months[i]); relBtn.text = "🔔 " + monthsLabel(months[i])
                }.show()
        }
        relBtn.setMaxLines(2); relBtn.ellipsize = null
        content.addView(smallHint("Un contact passe « 🔔 À relancer » quand il n'y a eu ni concert ni échange depuis ce délai (et aucun concert prévu), ou à la date de relance programmée sur sa fiche.").apply { gravity = android.view.Gravity.START })
        content.addView(buttonRow(relBtn))
        content.addView(section("Compression des documents"))
        content.addView(smallHint("Réduit la taille des PDF (images réduites à 150 ppp, le texte reste net et cherchable) et des grosses images. L'original est gardé s'il n'y a rien à gagner."))
        content.addView(switchRow("Compresser automatiquement à l'import", Compressor.importEnabled(this)) { _, c -> Compressor.setImportEnabled(this, c) })
        content.addView(buttonRow(actionButton("🗜 Tout compresser") {
            confirm("Compresser les ${Store.songs.size} document(s) (bibliothèque et versions de setlist) ? Cela peut prendre quelques minutes.", "Compresser") {
                compressSongs(Store.songs.toList())
            }
        }))
        content.addView(section("À propos"))
        content.addView(smallHint("MusicManu — version ${appVersion()}\nApplication 100 % hors ligne (les lumières passent seulement par le Wi-Fi local). Lecture du texte des PDF : PdfBox-Android (licence Apache 2.0).\nMises à jour : github.com/Kringer/MusicManuApk (Releases), à suivre avec Obtainium.").apply {
            textSize = 14f; setTextColor(TEXT_COLOR)
        })
        intoPanels(content)
        val scroll = ScrollView(this).apply { addView(content) }
        setContentView(BottomNav.under(this, scroll, BottomNav.MORE))
        if (intent.getBooleanExtra(EXTRA_BACKUP, false)) {
            title = "Sauvegarde"
            scroll.post { scroll.scrollTo(0, backupSection.top) }
        }
        refreshTags()
        refreshChoices()
        preview()
        if (savedInstanceState == null && intent.getBooleanExtra(EXTRA_RESTORE, false)) pickRestore()
    }

    override fun onNavigateUp(): Boolean { finish(); return true }

    /** Aperçu en direct : le fond de cet écran suit les réglages. */
    private fun preview() = applyBackground(R.drawable.logo_poultries_hand)

    private fun section(t: String) = sectionTitle(t)

    private lateinit var tagList: LinearLayout

    private fun refreshTags() {
        tagList.removeAllViews()
        if (Store.tags.isEmpty()) tagList.addView(smallHint("Aucun tag pour l'instant."))
        for (t in Store.tags) {
            val count = Store.librarySongs().count { t.id in Store.tagIdsOf(it.id) }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(16), dp(10), dp(6), dp(10))
                addView(titleText(18f).apply { text = Tags.text(context, t, 18f) }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(subText().apply { text = if (count == 1) "1 document" else "$count documents"; setPadding(0, 0, dp(10), 0) })
                addView(IconText(context).apply {
                    text = "✕"; textSize = 20f; setTextColor(0xFFBDBDBD.toInt())
                    gravity = Gravity.CENTER
                    setOnClickListener {
                        confirm("Supprimer le tag « ${t.display} » ?\n(Les documents ne sont pas supprimés.)", "Supprimer") {
                            Store.deleteTag(t.id); refreshTags()
                        }
                    }
                }, LinearLayout.LayoutParams(dp(48), dp(48)))
            }
            val shell = cardShell(card, 3)
            shell.setOnClickListener { Tags.edit(this, t) { refreshTags() } }
            tagList.addView(shell)
        }
    }

    private fun refreshChoices() {
        choices.removeAllViews()
        val current = Backgrounds.choice(this)
        fun add(key: String, label: String, thumb: Bitmap?, onLong: (() -> Unit)? = null) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setGravity(Gravity.CENTER_VERTICAL)
                setPadding(dp(10), dp(8), dp(12), dp(8))
                addView(ImageView(context).apply {
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    setBackgroundColor(0xFF0D0D0D.toInt())
                    if (thumb != null) setImageBitmap(thumb)
                }, LinearLayout.LayoutParams(dp(64), dp(64)).apply { rightMargin = dp(14) })
                addView(titleText(16f).apply { text = label }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(IconText(context).apply {
                    text = if (key == current) "✓" else ""
                    textSize = 22f; setTextColor(RED)
                })
            }
            val shell = cardShell(card, 3)
            shell.isActivated = key == current
            shell.setOnClickListener {
                Backgrounds.setChoice(this, key); refreshChoices(); preview()
            }
            if (onLong != null) shell.setOnLongClickListener { onLong(); true }
            choices.addView(shell)
        }
        add("default", "Logos par défaut (un par écran)", Backgrounds.bitmapFor(this, "res:poultries_hand"))
        add("none", "Aucun (fond noir)", null)
        for (b in Backgrounds.builtins) add("res:" + b.key, b.label, Backgrounds.bitmapFor(this, "res:" + b.key))
        for (f in Backgrounds.customFiles(this)) {
            val key = "file:" + f.name
            add(key, "Image importée", Backgrounds.bitmapFor(this, key)) {
                confirm("Supprimer cette image ?", "Supprimer") {
                    f.delete(); Backgrounds.forget(key)
                    if (Backgrounds.choice(this) == key) Backgrounds.setChoice(this, "default")
                    refreshChoices(); preview()
                }
            }
        }
    }

    // ---------- Sauvegarde ----------

    private var exportParts: Set<String> = Backup.ALL

    private fun pickExport() = Backup.chooseParts(this, "Que voulez-vous exporter ?") { createBackup(it) }

    /** Choix de l'emplacement du fichier, puis export des [parts]. */
    private fun createBackup(parts: Set<String>) {
        exportParts = parts
        val date = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.FRENCH).format(java.util.Date())
        val what = if (parts == Backup.ALL) "sauvegarde" else parts.joinToString("-") {
            when (it) { Backup.LIBRARY -> "bibliotheque"; Backup.CONTACTS -> "contacts"; Backup.AGENDA -> "agenda"; Backup.BANDS -> "groupes"; else -> "reglages" }
        }
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("application/zip")
            .putExtra(Intent.EXTRA_TITLE, "MusicManu-$what-$date.zip")
            .showAllStorage()
        startActivityForResult(i, REQ_EXPORT)
    }

    private fun pickRestore() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("*/*")
            .putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"))
            .showAllStorage()
        startActivityForResult(i, REQ_RESTORE)
    }

    private fun doExport(uri: android.net.Uri) {
        val progress = android.app.ProgressDialog(this).apply {
            setTitle("Export en cours…"); setProgressStyle(android.app.ProgressDialog.STYLE_HORIZONTAL)
            setCancelable(false); show()
        }
        Thread {
            val msg = try {
                val parts = exportParts
                val r = Backup.export(this, uri, parts) { done, total -> runOnUiThread { progress.max = total; progress.progress = done } }
                val problems = r.problems
                val mo = String.format(java.util.Locale.FRANCE, "%.1f Mo", r.bytes / 1048576.0)
                val counts = parts.joinToString("\n") { "• " + Backup.partLabel(it) + when (it) {
                    Backup.LIBRARY -> " : ${Store.librarySongs().size} document(s), ${Store.setlists.size} setlist(s), ${Store.tags.size} tag(s)"
                    Backup.CONTACTS -> " : ${Store.contacts.size} contact(s)"
                    Backup.AGENDA -> " : ${Store.contactEvents.size} concert(s)"
                    Backup.BANDS -> " : ${Store.bands.size} groupe(s)"
                    else -> ""
                } } + "\nTaille du fichier : $mo"
                if (problems.isEmpty() && parts.containsAll(Backup.ALL)) Stage.markBackupDone(this)
                if (problems.isEmpty()) "✅ Sauvegarde créée et vérifiée (relue et comparée à l'application) :\n$counts" +
                    (if (r.lost.isEmpty()) "" else "\n\n⚠️ Sans leur document, qui n'est plus sur cette tablette :\n• " + r.lost.take(10).joinToString("\n• ") + "\nSupprimez ces titres, ou importez à nouveau leur fichier.")
                else "⚠️ Sauvegarde créée mais la vérification a trouvé des problèmes :\n• " + problems.take(10).joinToString("\n• ")
            } catch (e: Throwable) { "❌ Échec de l'export : ${e.message ?: e.javaClass.simpleName}\n\nAucune sauvegarde valide n'a été créée. Essayez un autre dossier (par ex. Téléchargements, sur la mémoire de la tablette)." }
            runOnUiThread {
                progress.dismiss()
                AlertDialog.Builder(this).setMessage(msg).setPositiveButton("OK", null).show()
            }
        }.start()
    }

    private fun doRestore(uri: android.net.Uri) {
        val progress = android.app.ProgressDialog(this).apply { setMessage("Lecture de la sauvegarde…"); setCancelable(false); show() }
        Thread {
            var why = "Ce fichier n'est pas une sauvegarde MusicManu, ou il est abîmé."
            val content = try { Backup.unpack(this, uri) } catch (e: Throwable) {
                File(cacheDir, "restore").deleteRecursively() // rend la place prise par le début du fichier
                if (e.toString().contains("ENOSPC")) why = "Il n'y a pas assez de place libre sur cet appareil pour ouvrir la sauvegarde. Libérez de la place, puis recommencez."
                null
            }
            runOnUiThread {
                progress.dismiss()
                if (content == null) { AlertDialog.Builder(this).setMessage(why).setPositiveButton("OK", null).show(); return@runOnUiThread }
                if (uri.scheme == "file") uri.path?.let { File(it).delete() } // reçu en Bluetooth : décompressé, plus utile
                val parts = content.parts
                val lost = content.missingDocs
                val warning = if (lost.isEmpty()) "" else "\n\n⚠️ Sauvegarde incomplète, il manque ${lost.size} document(s) : " + lost.take(5).joinToString(", ") + (if (lost.size > 5) "…" else "")
                val summary = parts.joinToString("\n") { "• " + Backup.partLabel(it) + when (it) {
                    Backup.LIBRARY -> " : ${content.songs} document(s), ${content.setlists} setlist(s), ${content.tags} tag(s)"
                    Backup.CONTACTS -> " : ${content.contacts} contact(s)"
                    Backup.AGENDA -> " : ${content.events} concert(s)"
                    Backup.BANDS -> " : ${content.bands} groupe(s)"
                    else -> ""
                } } + warning
                val empty = Store.songs.isEmpty() && Store.setlists.isEmpty() && Store.tags.isEmpty() && Store.contacts.isEmpty() &&
                    Store.contactEvents.isEmpty() && Store.bands.isEmpty()
                val b = AlertDialog.Builder(this).setTitle("Importer la sauvegarde ?")
                if (!content.whole) {
                    // export partiel : seules ces parties sont touchées, le reste de l'application ne change pas
                    val names = parts.joinToString(", ") { Backup.partLabel(it).substringAfter(" ") }
                    b.setTitle("Importer : $names ?")
                        .setMessage("Ce fichier contient seulement :\n$summary\n\nLe reste de l'application ne sera pas modifié.\n\n• Ajouter : ajoute et met à jour (rien n'est effacé).\n• Remplacer : remplace uniquement $names par le contenu reçu.")
                        .setPositiveButton("Ajouter") { _, _ -> applyRestore(content, false) }
                        .setNeutralButton("Remplacer") { _, _ ->
                            confirm("Remplacer $names par le contenu reçu ? (Le reste ne change pas.)", "Remplacer") { applyRestore(content, true) }
                        }
                } else if (empty) {
                    b.setMessage("Contenu :\n$summary")
                        .setPositiveButton("Importer") { _, _ -> applyRestore(content, true) }
                } else {
                    b.setMessage("Contenu :\n$summary\n\n• Tout remplacer : l'application devient identique à la sauvegarde (le contenu actuel est effacé).\n• Fusionner : ajoute la sauvegarde au contenu actuel (les éléments identiques sont mis à jour). Vos ambiances, scénarios, enchaînements et boutons de télécommande restent.")
                        .setPositiveButton("Tout remplacer") { _, _ ->
                            confirm("Effacer tout le contenu actuel et le remplacer par la sauvegarde ?", "Tout remplacer") { applyRestore(content, true) }
                        }
                        .setNeutralButton("Fusionner") { _, _ -> applyRestore(content, false) }
                }
                b.setNegativeButton("Annuler") { _, _ -> content.dir.deleteRecursively() }.setCancelable(false).show()
            }
        }.start()
    }

    private fun applyRestore(content: Backup.Content, replace: Boolean) {
        val progress = android.app.ProgressDialog(this).apply { setMessage("Import en cours…"); setCancelable(false); show() }
        Thread {
            val expected = content.data
            var savedRig: String? = null
            val error = try { savedRig = Backup.apply(this, content, replace); null } catch (e: Throwable) { e.message ?: e.toString() }
            runOnUiThread {
                progress.dismiss()
                Store.reload()
                Backgrounds.clearCache()
                Lights.Output.reconfigure(this) // lumières en cours : avec les réglages importés
                TextIndex.indexMissing(this)
                val problems = if (error != null) listOf(error) else Backup.checkImported(this, expected, replace)
                val msg = if (problems.isEmpty())
                    "✅ Sauvegarde importée et vérifiée : ${Store.librarySongs().size} document(s), ${Store.setlists.size} setlist(s), ${Store.tags.size} tag(s), ${Store.contacts.size} contact(s), ${Store.bands.size} groupe(s)." +
                        if (replace && content.whole) "\nL'application est identique à la sauvegarde." else ""
                else "⚠️ Import terminé avec des différences :\n• " + problems.take(10).joinToString("\n• ")
                val rig = savedRig?.let { "\n\n💡 Le boîtier et les appareils reçus remplacent les vôtres, qui restent disponibles dans Lumières › configurations enregistrées : « $it »." } ?: ""
                AlertDialog.Builder(this).setMessage(msg + rig).setPositiveButton("OK") { _, _ -> recreate() }.setCancelable(false).show()
            }
        }.start()
    }

    private fun pickImage() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .showAllStorage()
        startActivityForResult(i, REQ_IMAGE)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == BtTransfer.REQ_PERMISSION)
            BtTransfer.onPermission(this, grantResults.isNotEmpty() && grantResults.all { it == android.content.pm.PackageManager.PERMISSION_GRANTED })
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == BtTransfer.REQ_ENABLE) { BtTransfer.onEnable(this, resultCode == RESULT_OK); return }
        val uri = data?.data
        if (resultCode != RESULT_OK || uri == null) return
        if (requestCode == REQ_EXPORT) { doExport(uri); return }
        if (requestCode == REQ_RESTORE) { doRestore(uri); return }
        if (requestCode != REQ_IMAGE) return
        try {
            val dest = File(Backgrounds.dir(this), "bg_${System.currentTimeMillis()}.img")
            contentResolver.openInputStream(uri)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
            if (!Docs.isValidImage(dest)) { dest.delete(); toast("Image illisible."); return }
            val key = "file:" + dest.name
            Backgrounds.setChoice(this, key)
            // Une photo rend mieux en plein écran
            if (Backgrounds.size(this) == 0) Backgrounds.setSize(this, 2)
            recreate()
        } catch (e: Exception) {
            toast("Import impossible : ${e.message}")
        }
    }

    companion object {
        private const val REQ_IMAGE = 3
        const val EXTRA_BACKUP = "backup"
        /** Ouvre tout de suite le choix de la sauvegarde à restaurer. */
        const val EXTRA_RESTORE = "restore"
        private const val REQ_EXPORT = 6
        private const val REQ_RESTORE = 7
    }
}
