package fr.musicpdfs

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Sauvegarde complète dans un seul fichier .zip :
 *   data.json        titres, setlists (et leur ordre), tags, contacts et leurs concerts, réglages
 *   pdfs/...         tous les documents (PDF et images)
 *   backgrounds/...  les fonds d'écran importés
 *   contacts/...     photos et logos des contacts
 * Le texte des PDF (recherche) n'est pas sauvegardé : il est relu automatiquement après l'import.
 */
object Backup {
    /** Tous les réglages (fond, taille, intensité, affichage par tag, groupes repliés…), avec leur type. */
    private fun settingsJson(ctx: Context): JSONObject {
        val o = JSONObject()
        for ((k, v) in ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).all) {
            val e = when (v) {
                is String -> JSONObject().put("s", v)
                is Int -> JSONObject().put("i", v)
                is Boolean -> JSONObject().put("b", v)
                is Long -> JSONObject().put("l", v)
                is Float -> JSONObject().put("f", v.toDouble())
                is Set<*> -> JSONObject().put("set", org.json.JSONArray(v.map { it.toString() }.sorted()))
                else -> null
            }
            if (e != null) o.put(k, e)
        }
        return o
    }

    private fun restoreSettings(ctx: Context, s: JSONObject, replace: Boolean) {
        val e = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
        if (replace) e.clear()
        val keys = s.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = s.get(k)
            if (v is JSONObject) when {
                v.has("s") -> e.putString(k, v.getString("s"))
                v.has("i") -> e.putInt(k, v.getInt("i"))
                v.has("b") -> e.putBoolean(k, v.getBoolean("b"))
                v.has("l") -> e.putLong(k, v.getLong("l"))
                v.has("f") -> e.putFloat(k, v.getDouble("f").toFloat())
                v.has("set") -> {
                    val a = v.getJSONArray("set")
                    e.putStringSet(k, (0 until a.length()).map { a.getString(it) }.toSet())
                }
            } else when (v) { // ancien format (v2.1)
                is String -> e.putString(k, v)
                is Boolean -> e.putBoolean(k, v)
                is Int -> e.putInt(k, v)
            }
        }
        e.apply()
    }

    class ExportResult(val bytes: Long, val problems: List<String>)

    /**
     * Écrit la sauvegarde (thread d'arrière-plan). progress(fait, total).
     * 1) le .zip est d'abord construit dans un fichier local et vérifié ;
     * 2) il est ensuite copié vers le fichier choisi, puis relu depuis cet emplacement
     *    (taille exacte + contenu). Si la copie est vide ou incomplète : erreur, et le fichier vide est supprimé.
     */
    /** Construit la sauvegarde dans [dest] et la vérifie (thread d'arrière-plan). Renvoie la taille. */
    fun buildFile(ctx: Context, dest: File, parts: Set<String> = ALL, progress: (Int, Int) -> Unit): Built {
        Store.init(ctx)
        val data = Store.exportJson()
        data.put("settings", settingsJson(ctx))
        // export partiel : on ne garde que les parties choisies
        for ((part, keys) in KEYS) if (part !in parts) keys.forEach { data.remove(it) }
        data.put("parts", org.json.JSONArray(PART_ORDER.filter { it in parts }))
        fun dir(d: File, prefix: String) = d.listFiles()?.filter { it.isFile }?.map { prefix + it.name to it } ?: emptyList()
        val files = (if (LIBRARY in parts) dir(Store.pdfDir(), "pdfs/") else emptyList()) +
            (if (SETTINGS in parts) dir(Backgrounds.dir(ctx), "backgrounds/") else emptyList()) +
            (if (CONTACTS in parts) dir(Store.contactDir(), "contacts/") else emptyList()) +
            (if (BANDS in parts) dir(Store.bandDir(), "bands/") else emptyList())
        val sizes = files.associate { (name, f) -> name to f.length() }
        dest.delete()
        java.io.FileOutputStream(dest).use { fos ->
            ZipOutputStream(java.io.BufferedOutputStream(fos, 256 * 1024)).use { zip ->
                zip.setLevel(Deflater.BEST_SPEED)
                zip.putNextEntry(ZipEntry("data.json"))
                zip.write(data.toString(1).toByteArray(Charsets.UTF_8))
                zip.closeEntry()
                files.forEachIndexed { i, (name, f) ->
                    zip.putNextEntry(ZipEntry(name))
                    f.inputStream().use { it.copyTo(zip) }
                    zip.closeEntry()
                    progress(i + 1, files.size + 1)
                }
                zip.finish()
            }
        }
        if (dest.length() <= 0) throw java.io.IOException("la sauvegarde construite est vide")
        val local = dest.inputStream().use { verify(it, data, sizes) }
        if (local.isNotEmpty()) throw java.io.IOException("sauvegarde incorrecte : " + local.joinToString(", "))
        return Built(data, sizes, files.size + 1)
    }

    class Built(val data: JSONObject, val sizes: Map<String, Long>, val steps: Int)

    fun export(ctx: Context, out: Uri, parts: Set<String> = ALL, progress: (Int, Int) -> Unit): ExportResult {
        val tmp = File(ctx.cacheDir, "export.zip")
        try {
            val b = buildFile(ctx, tmp, parts, progress)
            val data = b.data; val sizes = b.sizes
            val size = tmp.length()

            // Copie vers le fichier choisi (descripteur de fichier + synchronisation sur le disque)
            copyTo(ctx, tmp, out)
            progress(b.steps, b.steps)

            // Relecture depuis l'emplacement final
            var written = 0L
            ctx.contentResolver.openInputStream(out)!!.use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) { val r = input.read(buf); if (r < 0) break; written += r }
            }
            if (written != size) {
                deleteQuietly(ctx, out)
                throw java.io.IOException("le fichier enregistré fait $written octets au lieu de $size")
            }
            val problems = ctx.contentResolver.openInputStream(out)!!.use { verify(it, data, sizes) }
            return ExportResult(size, problems)
        } catch (e: Throwable) {
            if (e !is java.io.IOException || e.message?.startsWith("le fichier enregistré") != true) deleteQuietly(ctx, out)
            throw e
        } finally {
            tmp.delete()
        }
    }

    private fun copyTo(ctx: Context, src: File, out: Uri) {
        val pfd = try { ctx.contentResolver.openFileDescriptor(out, "rwt") } catch (e: Exception) { null }
            ?: try { ctx.contentResolver.openFileDescriptor(out, "wt") } catch (e: Exception) { null }
        if (pfd != null) {
            pfd.use { fd ->
                java.io.FileOutputStream(fd.fileDescriptor).use { fos ->
                    src.inputStream().use { it.copyTo(fos, 256 * 1024) }
                    fos.flush()
                    try { fos.fd.sync() } catch (e: Exception) {}
                }
            }
        } else {
            val os = (try { ctx.contentResolver.openOutputStream(out, "wt") } catch (e: Exception) { null })
                ?: ctx.contentResolver.openOutputStream(out, "w")
                ?: throw java.io.IOException("impossible d'écrire dans le fichier choisi")
            os.use { o -> src.inputStream().use { it.copyTo(o, 256 * 1024) }; o.flush() }
        }
    }

    private fun deleteQuietly(ctx: Context, uri: Uri) {
        try { android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, uri) } catch (e: Exception) {}
    }

    /**
     * Relit la sauvegarde qui vient d'être écrite et la compare à l'application :
     * mêmes données (titres, setlists et ordre, tags et leurs attributions, réglages)
     * et tous les fichiers présents avec la bonne taille. Renvoie la liste des problèmes (vide = OK).
     */
    fun verify(input: java.io.InputStream, expected: JSONObject, files: Map<String, Long>): List<String> {
        val problems = ArrayList<String>()
        val seen = HashMap<String, Long>()
        var json: JSONObject? = null
        run {
            ZipInputStream(input.buffered()).use { zip ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.name == "data.json") json = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                    else {
                        var n = 0L
                        while (true) { val r = zip.read(buf); if (r < 0) break; n += r }
                        seen[e.name] = n
                    }
                }
            }
        }
        val got = json
        if (got == null) return listOf("data.json absent")
        for (key in listOf("songs", "setlists", "tags", "song_tags", "contacts", "contact_events", "bands", "settings")) {
            if (expected.opt(key)?.toString() != got.opt(key)?.toString()) problems.add("données « $key » différentes")
        }
        for ((name, size) in files) {
            val s = seen[name]
            if (s == null) problems.add("fichier manquant : $name") else if (s != size) problems.add("fichier tronqué : $name")
        }
        // chaque document de la bibliothèque doit avoir son fichier dans la sauvegarde
        val songs = got.optJSONArray("songs") ?: org.json.JSONArray()
        for (i in 0 until songs.length()) {
            val j = songs.getJSONObject(i)
            val name = "pdfs/${j.getString("id")}.${j.optString("kind", "pdf")}"
            if (!seen.containsKey(name)) problems.add("fichier absent pour « ${j.optString("title")} »")
        }
        return problems
    }

    // ---------- Parties d'une sauvegarde (export partiel) ----------

    const val LIBRARY = "library"
    const val CONTACTS = "contacts"
    const val AGENDA = "agenda"
    const val SETTINGS = "settings"
    const val BANDS = "bands"
    val PART_ORDER = listOf(LIBRARY, CONTACTS, AGENDA, BANDS, SETTINGS)
    val ALL = PART_ORDER.toSet()
    private val KEYS = mapOf(
        LIBRARY to listOf("songs", "setlists", "tags", "song_tags"),
        CONTACTS to listOf("contacts"),
        AGENDA to listOf("contact_events"),
        BANDS to listOf("bands"),
        SETTINGS to listOf("settings")
    )

    /** Parties contenues dans une sauvegarde (les anciennes sauvegardes contiennent tout). */
    fun partsOf(data: JSONObject): Set<String> =
        data.optJSONArray("parts")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
            ?: (ALL - BANDS + (if (data.has("bands")) setOf(BANDS) else emptySet()))

    fun partLabel(p: String) = when (p) {
        LIBRARY -> "📚 Bibliothèque et setlists"; CONTACTS -> "👥 Contacts"; AGENDA -> "📅 Concerts (agenda)"; BANDS -> "🎸 Groupes"; else -> "⚙ Réglages et fonds d'écran"
    }

    /** Fenêtre « Que voulez-vous exporter ? » (cases à cocher, tout coché par défaut). */
    fun chooseParts(a: android.app.Activity, title: String, onOk: (Set<String>) -> Unit) {
        Store.init(a)
        val detail = mapOf(
            LIBRARY to "${Store.librarySongs().size} documents, ${Store.setlists.size} setlists, ${Store.tags.size} tags",
            CONTACTS to "${Store.contacts.size} contacts : photos, logos, statuts, badges, relances",
            AGENDA to "${Store.contactEvents.size} concerts : cachets, paiements, groupes, setlists",
            BANDS to "${Store.bands.size} groupes : membres, photos, notes, statuts, tarifs, liens",
            SETTINGS to "fond d'écran, lecteur, relances…"
        )
        val labels = PART_ORDER.map { "${partLabel(it)}  (${detail[it]})" }.toTypedArray()
        val checked = BooleanArray(PART_ORDER.size) { true }
        android.app.AlertDialog.Builder(a).setTitle(title)
            .setMultiChoiceItems(labels, checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Continuer") { _, _ ->
                val parts = PART_ORDER.filterIndexed { i, _ -> checked[i] }.toSet()
                if (parts.isEmpty()) a.toast("Cochez au moins une partie.") else onOk(parts)
            }
            .setNegativeButton("Annuler", null).show()
    }

    class Content(val dir: File, val data: JSONObject) {
        val parts get() = partsOf(data)
        val events get() = data.optJSONArray("contact_events")?.length() ?: 0
        val songs get() = data.optJSONArray("songs")?.length() ?: 0
        val setlists get() = data.optJSONArray("setlists")?.length() ?: 0
        val tags get() = data.optJSONArray("tags")?.length() ?: 0
        val contacts get() = data.optJSONArray("contacts")?.length() ?: 0
        val bands get() = data.optJSONArray("bands")?.length() ?: 0
    }

    /** Décompresse une sauvegarde dans un dossier temporaire (thread d'arrière-plan). */
    fun unpack(ctx: Context, uri: Uri): Content {
        val dir = File(ctx.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        var json: JSONObject? = null
        ctx.contentResolver.openInputStream(uri)!!.use { input ->
            ZipInputStream(input.buffered()).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    val name = e.name
                    if (e.isDirectory || name.contains("..")) continue
                    when {
                        name == "data.json" -> json = JSONObject(zip.readBytes().toString(Charsets.UTF_8))
                        name.startsWith("pdfs/") || name.startsWith("backgrounds/") || name.startsWith("contacts/") || name.startsWith("bands/") -> {
                            val f = File(dir, name); f.parentFile?.mkdirs()
                            f.outputStream().use { zip.copyTo(it) }
                        }
                    }
                }
            }
        }
        val data = json ?: throw IllegalArgumentException("Ce fichier n'est pas une sauvegarde MusicManu.")
        return Content(dir, data)
    }

    /** Applique une sauvegarde décompressée (thread d'arrière-plan ; appeler ensuite Store.reload()). */
    fun apply(ctx: Context, c: Content, replace: Boolean) {
        val parts = partsOf(c.data)
        if (replace) { // on ne remplace que les parties contenues dans le fichier
            if (LIBRARY in parts) Store.pdfDir().listFiles()?.forEach { it.delete() }
            if (SETTINGS in parts) Backgrounds.dir(ctx).listFiles()?.forEach { it.delete() }
            if (CONTACTS in parts) Store.contactDir().listFiles()?.forEach { it.delete() }
            if (BANDS in parts) Store.bandDir().listFiles()?.forEach { it.delete() }
        }
        Store.importJson(c.data, replace, parts)
        moveAll(File(c.dir, "pdfs"), Store.pdfDir())
        moveAll(File(c.dir, "backgrounds"), Backgrounds.dir(ctx))
        moveAll(File(c.dir, "contacts"), Store.contactDir())
        moveAll(File(c.dir, "bands"), Store.bandDir())
        c.data.optJSONObject("settings")?.let { restoreSettings(ctx, it, replace) }
        c.dir.deleteRecursively()
    }

    /** Après un import : compare l'application à la sauvegarde (données, fichiers, réglages). */
    fun checkImported(ctx: Context, expected: JSONObject, replace: Boolean): List<String> {
        val problems = ArrayList<String>()
        val now = Store.exportJson()
        fun ids(o: JSONObject, key: String, field: String = "id"): Set<String> {
            val a = o.optJSONArray(key) ?: return emptySet()
            return (0 until a.length()).map { a.getJSONObject(it).optString(field) }.toSet()
        }
        val parts = partsOf(expected)
        val keys = listOf("songs", "setlists", "tags", "contacts", "contact_events", "bands").filter { k -> KEYS.any { (p, ks) -> p in parts && k in ks } }
        if (replace) {
            for (key in keys) {
                // même contenu, quel que soit l'ordre des lignes en base
                val a = expected.optJSONArray(key)?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).toString() }.sorted() } ?: emptyList()
                val b = now.optJSONArray(key)?.let { arr -> (0 until arr.length()).map { arr.getJSONObject(it).toString() }.sorted() } ?: emptyList()
                if (a != b) problems.add("« $key » différent de la sauvegarde")
            }
            val st = { o: JSONObject -> o.optJSONArray("song_tags")?.let { a -> (0 until a.length()).map { a.getJSONArray(it).toString() }.sorted() } ?: emptyList() }
            if (LIBRARY in parts && st(expected) != st(now)) problems.add("attributions de tags différentes")
            val es = expected.optJSONObject("settings")
            if (es != null && es.toString() != settingsJson(ctx).toString()) problems.add("réglages différents")
        } else {
            for (key in keys) {
                val missing = ids(expected, key) - ids(now, key)
                if (missing.isNotEmpty()) problems.add("${missing.size} élément(s) « $key » non importé(s)")
            }
        }
        val songs = now.optJSONArray("songs") ?: org.json.JSONArray()
        for (i in 0 until songs.length()) {
            val j = songs.getJSONObject(i)
            val f = File(Store.pdfDir(), "${j.getString("id")}.${j.optString("kind", "pdf")}")
            if (!f.exists() || f.length() == 0L) problems.add("fichier manquant : ${j.optString("title")}")
        }
        return problems
    }

    private fun moveAll(from: File, to: File) {
        to.mkdirs()
        from.listFiles()?.forEach { f ->
            val dest = File(to, f.name)
            dest.delete()
            if (!f.renameTo(dest)) { f.copyTo(dest, overwrite = true); f.delete() }
        }
    }
}
