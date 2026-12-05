package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.app.ProgressDialog
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File

/**
 * Donne accès (en lecture seule, le temps du partage) aux fichiers préparés dans cache/partage,
 * pour les envoyer par WhatsApp, e-mail, Bluetooth, Drive… (équivalent minimal de FileProvider).
 */
class ShareProvider : ContentProvider() {
    override fun onCreate() = true

    private fun fileFor(uri: Uri): File? {
        val dir = Sharing.dir(context!!)
        val f = File(dir, uri.lastPathSegment ?: return null)
        return if (f.canonicalPath.startsWith(dir.canonicalPath + File.separator) && f.exists()) f else null
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = fileFor(uri) ?: throw java.io.FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val f = fileFor(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val c = MatrixCursor(cols)
        c.addRow(cols.map { when (it) { OpenableColumns.DISPLAY_NAME -> f.name; OpenableColumns.SIZE -> f.length(); else -> null } }.toTypedArray())
        return c
    }

    override fun getType(uri: Uri): String = Sharing.mime(uri.lastPathSegment ?: "")
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
}

/** Partage de documents et de setlists avec le menu de partage d'Android. */
object Sharing {
    private const val AUTHORITY = "fr.musicpdfs.share"

    fun dir(ctx: android.content.Context) = File(ctx.cacheDir, "partage").apply { mkdirs() }

    fun mime(name: String): String = when (name.substringAfterLast('.', "").lowercase()) {
        "pdf" -> "application/pdf"; "png" -> "image/png"; "jpg", "jpeg" -> "image/jpeg"; "webp" -> "image/webp"
        else -> "application/octet-stream"
    }

    private fun safe(name: String) = name.replace(Regex("[\\\\/:*?\"<>|\\n\\r]"), "-").trim().ifEmpty { "document" }.take(80)

    fun uriFor(f: File): Uri = Uri.parse("content://$AUTHORITY/" + Uri.encode(f.name))

    /** Copie une image (photo / logo enregistrés en « .img ») dans cache/partage avec la bonne extension. */
    fun prepareImage(ctx: android.content.Context, src: File, name: String): File? {
        if (!src.exists()) return null
        val head = ByteArray(4); src.inputStream().use { it.read(head) }
        val ext = if (head[0] == 0x89.toByte() && head[1] == 'P'.code.toByte()) "png" else "jpg"
        return File(dir(ctx), safe(name) + "." + ext).also { src.copyTo(it, overwrite = true) }
    }

    /** Copie les documents sous leur vrai titre (« Hotel California.pdf ») et ouvre le partage. */
    fun shareSongs(a: Activity, songs: List<Song>) {
        if (songs.isEmpty()) return
        val d = dir(a); d.listFiles()?.forEach { it.delete() }
        val used = HashSet<String>()
        val files = songs.mapNotNull { s ->
            val src = Store.file(s); if (!src.exists()) return@mapNotNull null
            var base = safe(s.title); var n = 2
            while (!used.add("$base.${s.kind}".lowercase())) base = safe(s.title) + " ($n)".also { n++ }
            File(d, "$base.${s.kind}").also { src.copyTo(it, overwrite = true) }
        }
        send(a, files, if (songs.size == 1) songs[0].title else "${songs.size} documents")
    }

    /** Setlist : un seul PDF (tous les titres dans l'ordre) ou les fichiers séparés. */
    fun shareSetlist(a: Activity, sl: Setlist) {
        val songs = sl.songIds.mapNotNull { Store.song(it) }
        if (songs.isEmpty()) { a.toast("Cette setlist est vide."); return }
        AlertDialog.Builder(a)
            .setTitle("Partager « ${sl.name} »")
            .setItems(arrayOf(
                "📄  Un seul PDF (tous les titres, dans l'ordre)",
                "🗂  Les fichiers séparés (${songs.size})",
                "📝  La liste des titres (texte)"
            )) { _, w ->
                when (w) {
                    0 -> mergedPdf(a, sl, songs)
                    1 -> shareSongs(a, songs)
                    else -> {
                        val text = sl.name + "\n\n" + songs.mapIndexed { i, s -> "${i + 1}. ${s.title}" }.joinToString("\n")
                        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, sl.name).putExtra(Intent.EXTRA_TEXT, text)
                        start(a, Intent.createChooser(i, "Partager la liste des titres"))
                    }
                }
            }
            .setNegativeButton("Annuler", null).show()
    }

    private fun mergedPdf(a: Activity, sl: Setlist, songs: List<Song>) {
        val progress = ProgressDialog(a).apply {
            setTitle("Préparation du PDF…"); setProgressStyle(ProgressDialog.STYLE_HORIZONTAL); setCancelable(false); show()
        }
        Thread {
            val d = dir(a); d.listFiles()?.forEach { it.delete() }
            val f = File(d, safe(sl.name) + ".pdf")
            val err = try {
                PdfExport.merge(a, songs.map { it.id }, Uri.fromFile(f)) { done, total -> a.runOnUiThread { progress.max = total; progress.progress = done } }
                null
            } catch (e: Throwable) { e.message ?: e.toString() }
            a.runOnUiThread {
                progress.dismiss()
                if (err != null || !f.exists() || f.length() == 0L) a.toast("Impossible de préparer le PDF : ${err ?: "fichier vide"}")
                else send(a, listOf(f), sl.name)
            }
        }.start()
    }

    private fun send(a: Activity, files: List<File>, title: String) {
        if (files.isEmpty()) { a.toast("Aucun fichier à partager."); return }
        val uris = files.map { uriFor(it) }
        val type = files.map { mime(it.name) }.distinct().let { if (it.size == 1) it[0] else if (it.all { t -> t.startsWith("image/") }) "image/*" else "*/*" }
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
                else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        i.setType(type).putExtra(Intent.EXTRA_SUBJECT, title).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val clip = ClipData.newUri(a.contentResolver, title, uris[0])
        for (u in uris.drop(1)) clip.addItem(ClipData.Item(u))
        i.clipData = clip
        start(a, Intent.createChooser(i, "Partager").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    private fun start(a: Activity, i: Intent) {
        try { a.startActivity(i) } catch (e: Exception) { a.toast("Aucune application de partage disponible.") }
    }
}
