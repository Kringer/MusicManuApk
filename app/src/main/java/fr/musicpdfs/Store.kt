package fr.musicpdfs

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File
import java.util.UUID

/**
 * Un document de la bibliothèque : un PDF de paroles ou une image.
 * kind = "pdf", "png", "jpg" ou "webp".
 */
class Song(val id: String, var title: String, var kind: String = "pdf") {
    /** Si non nul : version propre à cette setlist (copie modifiée), absente de la bibliothèque. */
    var owner: String? = null
    /** Pour une version de setlist : le document de la bibliothèque dont elle est issue. */
    var origin: String? = null
    val isLocal get() = owner != null
    val isPdf get() = kind == "pdf"
    val label get() = kind.uppercase()
    /** Appréciation du public, 0 (non noté) à 5 étoiles. */
    var rating = 0

    /** Nombre de pages (gardé en mémoire ; 1 pour une image). */
    private var pagesCache = -1
    private var pagesStamp = 0L
    fun pageCount(): Int {
        val stamp = Store.file(this).lastModified()
        if (pagesCache < 0 || stamp != pagesStamp) { pagesCache = Thumbs.pageCount(this); pagesStamp = stamp }
        return pagesCache
    }
}

/** Un tag : icône (emoji) et/ou texte. */
class Tag(val id: String, var icon: String, var label: String) {
    /** Texte simple (sans icône dessinée), ex. pour les messages. */
    val display get() = listOf(if (icon.startsWith("@")) "" else icon, label).filter { it.isNotBlank() }.joinToString(" ")
}

/** Un contact (organisateur, salle, technicien…) du module Contacts. */
class Contact(
    val id: String, var name: String, var organisation: String = "", var phone: String = "",
    var email: String = "", var address: String = "", var rating: Int = 0, var notes: String = "",
    var created: Long = System.currentTimeMillis(), var messenger: String = "",
    /** Relance : date prévue (AAAA-MM-JJ, vide = aucune) et date du dernier échange. */
    var followup: String = "", var lastContact: String = "",
    /** Cachet habituel dans ce lieu, saisi à la main (texte libre : « 250 € », « 200 à 300 € »…). */
    var usualFee: String = "",
    /** Contact clôturé (lieu fermé, ne fait plus de concerts) et pourquoi. */
    var inactive: Boolean = false, var inactiveReason: String = "",
    /** Chance d'être programmé : "" (non précisé), "sure", "possible", "hard", "never". */
    var chance: String = ""
)

/** Un concert fait avec un contact : date (AAAA-MM-JJ), lieu, remarques. */
class ContactEvent(
    val id: String, var contactId: String, var date: String, var place: String, var notes: String,
    /** Heure « HH:MM » (vide = non précisée), cachet en euros (null = non renseigné), mode de paiement, setlist jouée. */
    var time: String = "", var fee: Double? = null, var payment: String = "", var setlistId: String = "",
    /** Groupes qui ont joué ce soir-là (un ou plusieurs). */
    var bandIds: MutableList<String> = mutableListOf()
)

/** Une formule de tarif d'un groupe (montant null = « sur devis »). */
class BandRate(var label: String, var amount: Double? = null)

/** Un membre d'un groupe. */
class BandMember(var name: String, var instrument: String = "", var phone: String = "")

/** Un groupe de musique (module Groupes) : nom, membres, remarques ; photo et logo en fichiers. */
class Band(val id: String, var name: String, var notes: String = "", val members: MutableList<BandMember> = mutableListOf(),
           var created: Long = System.currentTimeMillis(),
           /** Note en étoiles (0 = aucune), groupe inactif (séparé, en pause…) et pourquoi. */
           var rating: Int = 0, var inactive: Boolean = false, var inactiveReason: String = "",
           /** Tarifs demandés par le groupe : formules « libellé + montant » (set 1 h, avec sono…). */
           val rates: MutableList<BandRate> = mutableListOf(),
           /** Liens : Facebook, Instagram, YouTube, site web… (clé -> adresse). */
           val links: MutableMap<String, String> = linkedMapOf()) {
    fun linksJson(): String = org.json.JSONObject().apply { links.forEach { (k, v) -> if (v.isNotBlank()) put(k, v) } }.toString()
    fun ratesJson(): String = org.json.JSONArray().apply {
        rates.forEach { put(org.json.JSONObject().put("label", it.label).apply { it.amount?.let { a -> put("amount", a) } }) }
    }.toString()
    fun membersJson(): String = org.json.JSONArray().apply {
        members.forEach { put(org.json.JSONObject().put("name", it.name).put("instrument", it.instrument).put("phone", it.phone)) }
    }.toString()
    companion object {
        val LINKS = listOf("facebook" to "Facebook", "instagram" to "Instagram", "youtube" to "YouTube", "site" to "Site web")
        /** Coordonnées de contact du groupe (rangées avec les liens). */
        val CONTACT = listOf("phone" to "Téléphone", "email" to "E-mail")
        fun parseLinks(s: String): MutableMap<String, String> = try {
            val o = org.json.JSONObject(s); val m = linkedMapOf<String, String>()
            o.keys().forEach { k -> m[k] = o.optString(k) }; m
        } catch (e: Exception) { linkedMapOf() }
        fun parseRates(s: String): MutableList<BandRate> = try {
            val a = org.json.JSONArray(s)
            (0 until a.length()).map { a.getJSONObject(it).let { j -> BandRate(j.optString("label"), if (j.has("amount") && !j.isNull("amount")) j.getDouble("amount") else null) } }.toMutableList()
        } catch (e: Exception) { mutableListOf() }
        fun parseMembers(s: String): MutableList<BandMember> = try {
            val a = org.json.JSONArray(s)
            (0 until a.length()).map { a.getJSONObject(it).let { j -> BandMember(j.optString("name"), j.optString("instrument"), j.optString("phone")) } }.toMutableList()
        } catch (e: Exception) { mutableListOf() }
    }
}

/** Un regroupement de titres ordonnés (une setlist, ex : « Setlist du 12 décembre »). */
class Setlist(val id: String, var name: String, val songIds: MutableList<String>)

/**
 * Stockage 100 % local, sans Internet :
 *  - les documents sont copiés dans le dossier privé de l'application (files/pdfs/<id>.<type>) ;
 *  - la liste des titres et des regroupements est dans une base SQLite (intégrée à Android, gratuite).
 */
object Store {
    private lateinit var db: SQLiteDatabase
    private lateinit var pdfDir: File
    private lateinit var contactDir: File
    val songs = mutableListOf<Song>()
    val setlists = mutableListOf<Setlist>()
    val tags = mutableListOf<Tag>()
    val contacts = mutableListOf<Contact>()
    val contactEvents = mutableListOf<ContactEvent>()
    val bands = mutableListOf<Band>()
    private val songTags = HashMap<String, MutableSet<String>>()
    private var loaded = false

    private class Helper(ctx: Context) : SQLiteOpenHelper(ctx, "musicpdfs.db", null, 13) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE songs (id TEXT PRIMARY KEY, title TEXT NOT NULL, kind TEXT NOT NULL DEFAULT 'pdf', owner TEXT, origin TEXT, rating INTEGER NOT NULL DEFAULT 0)")
            db.execSQL("CREATE TABLE setlists (id TEXT PRIMARY KEY, name TEXT NOT NULL, created INTEGER NOT NULL)")
            db.execSQL(
                "CREATE TABLE setlist_items (setlist_id TEXT NOT NULL, position INTEGER NOT NULL, " +
                    "song_id TEXT NOT NULL, PRIMARY KEY (setlist_id, position))"
            )
            createTextTables(db)
            createTagTables(db)
            createContactTables(db)
        }

        private fun createContactTables(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS contacts (id TEXT PRIMARY KEY, name TEXT NOT NULL, organisation TEXT NOT NULL DEFAULT '', " +
                "phone TEXT NOT NULL DEFAULT '', email TEXT NOT NULL DEFAULT '', address TEXT NOT NULL DEFAULT '', " +
                "rating INTEGER NOT NULL DEFAULT 0, notes TEXT NOT NULL DEFAULT '', created INTEGER NOT NULL, messenger TEXT NOT NULL DEFAULT '', " +
                "followup TEXT NOT NULL DEFAULT '', last_contact TEXT NOT NULL DEFAULT '', usual_fee TEXT NOT NULL DEFAULT '', " +
                "inactive INTEGER NOT NULL DEFAULT 0, inactive_reason TEXT NOT NULL DEFAULT '', chance TEXT NOT NULL DEFAULT '')")
            db.execSQL("CREATE TABLE IF NOT EXISTS contact_events (id TEXT PRIMARY KEY, contact_id TEXT NOT NULL, date TEXT NOT NULL, " +
                "place TEXT NOT NULL DEFAULT '', notes TEXT NOT NULL DEFAULT '', time TEXT NOT NULL DEFAULT '', fee REAL, " +
                "payment TEXT NOT NULL DEFAULT '', setlist_id TEXT NOT NULL DEFAULT '', band_ids TEXT NOT NULL DEFAULT '')")
            createBandTables(db)
        }

        private fun createBandTables(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS bands (id TEXT PRIMARY KEY, name TEXT NOT NULL, notes TEXT NOT NULL DEFAULT '', " +
                "members TEXT NOT NULL DEFAULT '[]', created INTEGER NOT NULL, rating INTEGER NOT NULL DEFAULT 0, " +
                "inactive INTEGER NOT NULL DEFAULT 0, inactive_reason TEXT NOT NULL DEFAULT '', rates TEXT NOT NULL DEFAULT '[]', links TEXT NOT NULL DEFAULT '{}')")
        }

        private fun createTagTables(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS tags (id TEXT PRIMARY KEY, icon TEXT NOT NULL, label TEXT NOT NULL, position INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE IF NOT EXISTS song_tags (song_id TEXT NOT NULL, tag_id TEXT NOT NULL, PRIMARY KEY (song_id, tag_id))")
        }

        /** Texte des pages des PDF (normalisé), pour la recherche dans le lecteur. */
        private fun createTextTables(db: SQLiteDatabase) {
            db.execSQL("CREATE TABLE IF NOT EXISTS page_text (song_id TEXT NOT NULL, page INTEGER NOT NULL, text TEXT NOT NULL, PRIMARY KEY (song_id, page))")
            db.execSQL("CREATE TABLE IF NOT EXISTS text_indexed (song_id TEXT PRIMARY KEY)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // v1 -> v2 : ajout du type de document (les anciens sont tous des PDF)
            if (oldVersion < 2) db.execSQL("ALTER TABLE songs ADD COLUMN kind TEXT NOT NULL DEFAULT 'pdf'")
            // v2 -> v3 : index du texte des pages (rempli en arrière-plan)
            if (oldVersion < 3) createTextTables(db)
            // v3 -> v4 : tags
            if (oldVersion < 4) createTagTables(db)
            // v4 -> v5 : versions de document propres à une setlist
            // v5 -> v6 : module Contacts
            if (oldVersion < 6) createContactTables(db)
            // v6 -> v7 : Messenger (les tables créées en v6 n'ont pas la colonne)
            else if (oldVersion < 7) db.execSQL("ALTER TABLE contacts ADD COLUMN messenger TEXT NOT NULL DEFAULT ''")
            if (oldVersion < 5) {
                db.execSQL("ALTER TABLE songs ADD COLUMN owner TEXT")
                db.execSQL("ALTER TABLE songs ADD COLUMN origin TEXT")
            }
            // v9 -> v10 : module Groupes, groupes d'un concert
            if (oldVersion in 6..9) db.execSQL("ALTER TABLE contact_events ADD COLUMN band_ids TEXT NOT NULL DEFAULT ''")
            if (oldVersion < 10) createBandTables(db)
            // v11 -> v12 : note et statut des groupes
            if (oldVersion in 10..11) {
                db.execSQL("ALTER TABLE bands ADD COLUMN rating INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE bands ADD COLUMN inactive INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE bands ADD COLUMN inactive_reason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE bands ADD COLUMN rates TEXT NOT NULL DEFAULT '[]'")
            }
            // v12 -> v13 : liens du groupe (Facebook, site…)
            if (oldVersion in 10..12) db.execSQL("ALTER TABLE bands ADD COLUMN links TEXT NOT NULL DEFAULT '{}'")
            // v10 -> v11 : contact actif / inactif, chance d'être programmé
            if (oldVersion in 6..10) {
                db.execSQL("ALTER TABLE contacts ADD COLUMN inactive INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE contacts ADD COLUMN inactive_reason TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE contacts ADD COLUMN chance TEXT NOT NULL DEFAULT ''")
            }
            // v8 -> v9 : cachet habituel d'un contact
            if (oldVersion in 6..8) db.execSQL("ALTER TABLE contacts ADD COLUMN usual_fee TEXT NOT NULL DEFAULT ''")
            // v7 -> v8 : étoiles des titres, cachets / paiement / heure / setlist des concerts, relances
            if (oldVersion < 8) {
                db.execSQL("ALTER TABLE songs ADD COLUMN rating INTEGER NOT NULL DEFAULT 0")
                if (oldVersion >= 6) { // tables contacts créées avant la v8
                    db.execSQL("ALTER TABLE contacts ADD COLUMN followup TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE contacts ADD COLUMN last_contact TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE contact_events ADD COLUMN time TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE contact_events ADD COLUMN fee REAL")
                    db.execSQL("ALTER TABLE contact_events ADD COLUMN payment TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE contact_events ADD COLUMN setlist_id TEXT NOT NULL DEFAULT ''")
                }
            }
        }
    }

    /** Pour les réglages par titre rangés dans les préférences (lumières, projection). */
    private var appCtx: Context? = null
    internal fun settings() = appCtx?.getSharedPreferences("settings", Context.MODE_PRIVATE)

    @Synchronized
    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        if (loaded) return
        db = Helper(ctx.applicationContext).writableDatabase
        pdfDir = File(ctx.filesDir, "pdfs").apply { mkdirs() }
        contactDir = File(ctx.filesDir, "contacts").apply { mkdirs() }
        loadAll()
        loaded = true
    }

    /** Relit tout depuis la base (après l'import d'une sauvegarde). Thread principal. */
    fun reload() {
        songs.clear(); setlists.clear(); tags.clear(); songTags.clear(); contacts.clear(); contactEvents.clear(); bands.clear()
        loadAll()
    }

    private fun loadAll() {
        db.rawQuery("SELECT id, title, kind, owner, origin, rating FROM songs", null).use { c ->
            while (c.moveToNext()) songs.add(Song(c.getString(0), c.getString(1), c.getString(2)).apply {
                rating = c.getInt(5)
                owner = if (c.isNull(3)) null else c.getString(3)
                origin = if (c.isNull(4)) null else c.getString(4)
            })
        }
        db.rawQuery("SELECT id, name FROM setlists ORDER BY created DESC", null).use { c ->
            while (c.moveToNext()) setlists.add(Setlist(c.getString(0), c.getString(1), mutableListOf()))
        }
        db.rawQuery("SELECT id, icon, label FROM tags ORDER BY position", null).use { c ->
            while (c.moveToNext()) tags.add(Tag(c.getString(0), c.getString(1), c.getString(2)))
        }
        db.rawQuery("SELECT song_id, tag_id FROM song_tags", null).use { c ->
            while (c.moveToNext()) songTags.getOrPut(c.getString(0)) { LinkedHashSet() }.add(c.getString(1))
        }
        db.rawQuery("SELECT id, name, organisation, phone, email, address, rating, notes, created, messenger, followup, last_contact, usual_fee, inactive, inactive_reason, chance FROM contacts", null).use { c ->
            while (c.moveToNext()) contacts.add(Contact(c.getString(0), c.getString(1), c.getString(2), c.getString(3),
                c.getString(4), c.getString(5), c.getInt(6), c.getString(7), c.getLong(8), c.getString(9), c.getString(10), c.getString(11), c.getString(12),
                c.getInt(13) != 0, c.getString(14), c.getString(15)))
        }
        db.rawQuery("SELECT id, contact_id, date, place, notes, time, fee, payment, setlist_id, band_ids FROM contact_events", null).use { c ->
            while (c.moveToNext()) contactEvents.add(ContactEvent(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getString(4),
                c.getString(5), if (c.isNull(6)) null else c.getDouble(6), c.getString(7), c.getString(8),
                c.getString(9).split(",").filter { it.isNotBlank() }.toMutableList()))
        }
        db.rawQuery("SELECT id, name, notes, members, created, rating, inactive, inactive_reason, rates, links FROM bands", null).use { c ->
            while (c.moveToNext()) bands.add(Band(c.getString(0), c.getString(1), c.getString(2), Band.parseMembers(c.getString(3)), c.getLong(4),
                c.getInt(5), c.getInt(6) != 0, c.getString(7), Band.parseRates(c.getString(8)), Band.parseLinks(c.getString(9))))
        }
        for (s in setlists) {
            db.rawQuery(
                "SELECT song_id FROM setlist_items WHERE setlist_id = ? ORDER BY position",
                arrayOf(s.id)
            ).use { c -> while (c.moveToNext()) s.songIds.add(c.getString(0)) }
        }
    }

    fun pdfDir(): File = pdfDir
    fun contactDir(): File = contactDir.apply { mkdirs() }

    /** Miniature d'un contact : kind = "photo" (la personne) ou "logo" (le lieu, l'organisation). */
    fun contactImage(id: String, kind: String) = File(contactDir(), "${id}_$kind.img")

    // ---------- Sauvegarde (export / import) ----------

    /** Toutes les données (hors fichiers) en JSON. */
    fun exportJson(): org.json.JSONObject {
        val o = org.json.JSONObject()
        o.put("format", 1)
        o.put("songs", org.json.JSONArray().apply {
            db.rawQuery("SELECT id, title, kind, owner, origin, rating FROM songs", null).use { c ->
                while (c.moveToNext()) put(org.json.JSONObject().put("id", c.getString(0)).put("title", c.getString(1)).put("kind", c.getString(2)).apply {
                    if (!c.isNull(3)) put("owner", c.getString(3))
                    if (!c.isNull(4)) put("origin", c.getString(4))
                    if (c.getInt(5) > 0) put("rating", c.getInt(5))
                })
            }
        })
        o.put("setlists", org.json.JSONArray().apply {
            db.rawQuery("SELECT id, name, created FROM setlists", null).use { c ->
                while (c.moveToNext()) {
                    val items = org.json.JSONArray()
                    db.rawQuery("SELECT song_id FROM setlist_items WHERE setlist_id = ? ORDER BY position", arrayOf(c.getString(0))).use { i ->
                        while (i.moveToNext()) items.put(i.getString(0))
                    }
                    put(org.json.JSONObject().put("id", c.getString(0)).put("name", c.getString(1)).put("created", c.getLong(2)).put("songs", items))
                }
            }
        })
        o.put("tags", org.json.JSONArray().apply {
            db.rawQuery("SELECT id, icon, label, position FROM tags ORDER BY position", null).use { c ->
                while (c.moveToNext()) put(org.json.JSONObject().put("id", c.getString(0)).put("icon", c.getString(1)).put("label", c.getString(2)).put("position", c.getInt(3)))
            }
        })
        o.put("contacts", org.json.JSONArray().apply {
            db.rawQuery("SELECT id, name, organisation, phone, email, address, rating, notes, created, messenger, followup, last_contact, usual_fee, inactive, inactive_reason, chance FROM contacts", null).use { c ->
                while (c.moveToNext()) put(org.json.JSONObject().put("id", c.getString(0)).put("name", c.getString(1))
                    .put("organisation", c.getString(2)).put("phone", c.getString(3)).put("email", c.getString(4))
                    .put("address", c.getString(5)).put("rating", c.getInt(6)).put("notes", c.getString(7)).put("created", c.getLong(8))
                    .put("messenger", c.getString(9)).put("followup", c.getString(10)).put("last_contact", c.getString(11)).put("usual_fee", c.getString(12))
                    .put("inactive", c.getInt(13) != 0).put("inactive_reason", c.getString(14)).put("chance", c.getString(15)))
            }
        })
        o.put("contact_events", org.json.JSONArray().apply {
            db.rawQuery("SELECT id, contact_id, date, place, notes, time, fee, payment, setlist_id, band_ids FROM contact_events", null).use { c ->
                while (c.moveToNext()) put(org.json.JSONObject().put("id", c.getString(0)).put("contact_id", c.getString(1))
                    .put("date", c.getString(2)).put("place", c.getString(3)).put("notes", c.getString(4))
                    .put("time", c.getString(5)).put("payment", c.getString(7)).put("setlist_id", c.getString(8)).put("band_ids", c.getString(9)).apply {
                        if (!c.isNull(6)) put("fee", c.getDouble(6))
                    })
            }
        })
        o.put("bands", org.json.JSONArray().apply {
            db.rawQuery("SELECT id, name, notes, members, created, rating, inactive, inactive_reason, rates, links FROM bands", null).use { c ->
                while (c.moveToNext()) put(org.json.JSONObject().put("id", c.getString(0)).put("name", c.getString(1))
                    .put("notes", c.getString(2)).put("members", c.getString(3)).put("created", c.getLong(4))
                    .put("rating", c.getInt(5)).put("inactive", c.getInt(6) != 0).put("inactive_reason", c.getString(7)).put("rates", c.getString(8)).put("links", c.getString(9)))
            }
        })
        o.put("song_tags", org.json.JSONArray().apply {
            db.rawQuery("SELECT song_id, tag_id FROM song_tags", null).use { c ->
                while (c.moveToNext()) put(org.json.JSONArray().put(c.getString(0)).put(c.getString(1)))
            }
        })
        return o
    }

    /**
     * Écrit les données d'une sauvegarde dans la base (thread d'arrière-plan, puis appeler reload()).
     * replace = true : on efface tout avant ; sinon on fusionne (même identifiant = remplacé).
     */
    fun importJson(o: org.json.JSONObject, replace: Boolean, parts: Set<String> = Backup.ALL) {
        db.beginTransaction()
        try {
            if (replace) { // on n'efface que les parties contenues dans la sauvegarde
                if (Backup.LIBRARY in parts) for (t in listOf("songs", "setlists", "setlist_items", "tags", "song_tags", "page_text", "text_indexed")) db.delete(t, null, null)
                if (Backup.CONTACTS in parts) db.delete("contacts", null, null)
                if (Backup.AGENDA in parts) db.delete("contact_events", null, null)
                if (Backup.BANDS in parts) db.delete("bands", null, null)
            }
            val songsA = o.optJSONArray("songs") ?: org.json.JSONArray()
            for (i in 0 until songsA.length()) {
                val j = songsA.getJSONObject(i)
                db.insertWithOnConflict("songs", null, ContentValues().apply {
                    put("id", j.getString("id")); put("title", j.getString("title")); put("kind", j.optString("kind", "pdf"))
                    if (j.has("owner") && !j.isNull("owner")) put("owner", j.getString("owner")) else putNull("owner")
                    if (j.has("origin") && !j.isNull("origin")) put("origin", j.getString("origin")) else putNull("origin")
                    put("rating", j.optInt("rating", 0))
                }, SQLiteDatabase.CONFLICT_REPLACE)
                db.delete("page_text", "song_id = ?", arrayOf(j.getString("id")))
                db.delete("text_indexed", "song_id = ?", arrayOf(j.getString("id")))
            }
            val setA = o.optJSONArray("setlists") ?: org.json.JSONArray()
            for (i in 0 until setA.length()) {
                val j = setA.getJSONObject(i)
                val id = j.getString("id")
                db.insertWithOnConflict("setlists", null, ContentValues().apply {
                    put("id", id); put("name", j.getString("name")); put("created", j.optLong("created", System.currentTimeMillis()))
                }, SQLiteDatabase.CONFLICT_REPLACE)
                db.delete("setlist_items", "setlist_id = ?", arrayOf(id))
                val items = j.optJSONArray("songs") ?: org.json.JSONArray()
                for (k in 0 until items.length()) db.insert("setlist_items", null, ContentValues().apply {
                    put("setlist_id", id); put("position", k); put("song_id", items.getString(k))
                })
            }
            val tagA = o.optJSONArray("tags") ?: org.json.JSONArray()
            for (i in 0 until tagA.length()) {
                val j = tagA.getJSONObject(i)
                db.insertWithOnConflict("tags", null, ContentValues().apply {
                    put("id", j.getString("id")); put("icon", j.optString("icon")); put("label", j.optString("label")); put("position", j.optInt("position", i))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val cA = o.optJSONArray("contacts") ?: org.json.JSONArray()
            for (i in 0 until cA.length()) {
                val j = cA.getJSONObject(i)
                db.insertWithOnConflict("contacts", null, ContentValues().apply {
                    put("id", j.getString("id")); put("name", j.optString("name")); put("organisation", j.optString("organisation"))
                    put("phone", j.optString("phone")); put("email", j.optString("email")); put("address", j.optString("address"))
                    put("rating", j.optInt("rating")); put("notes", j.optString("notes")); put("created", j.optLong("created", System.currentTimeMillis()))
                    put("messenger", j.optString("messenger")); put("followup", j.optString("followup")); put("last_contact", j.optString("last_contact")); put("usual_fee", j.optString("usual_fee"))
                    put("inactive", if (j.optBoolean("inactive")) 1 else 0); put("inactive_reason", j.optString("inactive_reason")); put("chance", j.optString("chance"))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val eA = o.optJSONArray("contact_events") ?: org.json.JSONArray()
            for (i in 0 until eA.length()) {
                val j = eA.getJSONObject(i)
                db.insertWithOnConflict("contact_events", null, ContentValues().apply {
                    put("id", j.getString("id")); put("contact_id", j.getString("contact_id")); put("date", j.optString("date"))
                    put("place", j.optString("place")); put("notes", j.optString("notes"))
                    put("time", j.optString("time")); put("payment", j.optString("payment")); put("setlist_id", j.optString("setlist_id"))
                    put("band_ids", j.optString("band_ids"))
                    if (j.has("fee") && !j.isNull("fee")) put("fee", j.getDouble("fee")) else putNull("fee")
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val bA = o.optJSONArray("bands") ?: org.json.JSONArray()
            for (i in 0 until bA.length()) {
                val j = bA.getJSONObject(i)
                db.insertWithOnConflict("bands", null, ContentValues().apply {
                    put("id", j.getString("id")); put("name", j.optString("name")); put("notes", j.optString("notes"))
                    put("members", j.optString("members", "[]")); put("created", j.optLong("created", System.currentTimeMillis()))
                    put("rating", j.optInt("rating")); put("inactive", if (j.optBoolean("inactive")) 1 else 0); put("inactive_reason", j.optString("inactive_reason")); put("rates", j.optString("rates", "[]")); put("links", j.optString("links", "{}"))
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            val stA = o.optJSONArray("song_tags") ?: org.json.JSONArray()
            for (i in 0 until stA.length()) {
                val j = stA.getJSONArray(i)
                db.insertWithOnConflict("song_tags", null, ContentValues().apply {
                    put("song_id", j.getString(0)); put("tag_id", j.getString(1))
                }, SQLiteDatabase.CONFLICT_IGNORE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun newId(): String = UUID.randomUUID().toString()
    fun file(s: Song) = File(pdfDir, "${s.id}.${s.kind}")
    fun file(id: String): File? = song(id)?.let { file(it) }
    fun song(id: String): Song? = songs.firstOrNull { it.id == id }
    fun setlist(id: String?): Setlist? = setlists.firstOrNull { it.id == id }
    /** Documents de la bibliothèque (sans les versions propres à une setlist). */
    fun librarySongs(): List<Song> = songs.filter { !it.isLocal }
    fun sortedSongs(): List<Song> = librarySongs().sortedBy { it.title.lowercase() }
    fun findSame(title: String, kind: String): Song? =
        songs.firstOrNull { !it.isLocal && it.title.equals(title, ignoreCase = true) && it.kind == kind }

    // ---------- Titres ----------

    fun saveSong(s: Song) {
        if (songs.none { it.id == s.id }) songs.add(s)
        val v = ContentValues().apply {
            put("id", s.id); put("title", s.title); put("kind", s.kind)
            if (s.owner != null) put("owner", s.owner) else putNull("owner")
            if (s.origin != null) put("origin", s.origin) else putNull("origin")
            put("rating", s.rating)
        }
        db.insertWithOnConflict("songs", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteSong(id: String) {
        song(id)?.let { s -> localCopiesOf(id).forEach { freeze(s, it, SONG_KEYS) } } // avant de perdre l'original
        file(id)?.delete()
        songs.removeAll { it.id == id }
        clearText(id)
        songTags.remove(id)
        db.delete("song_tags", "song_id = ?", arrayOf(id))
        db.delete("songs", "id = ?", arrayOf(id))
        for (s in setlists) if (s.songIds.removeAll { it == id }) saveSetlist(s)
        // les versions de setlist issues de ce document sont conservées (elles deviennent indépendantes)
        val p = appCtx?.getSharedPreferences("settings", Context.MODE_PRIVATE)
        val time = p?.getString("time_song_$id", null) // leur durée était celle de l'original
        for (c in songs.filter { it.origin == id }) { c.origin = null; saveSong(c); if (time != null) p.edit().putString("time_song_${c.id}", time).apply() }
        // ses réglages partent avec lui, y compris ceux propres à une setlist
        p?.edit()?.apply {
            SONG_KEYS.forEach { remove(it + id) }
            p.all.keys.filter { it.startsWith("dmx_sl_") && it.endsWith("_$id") }.forEach { remove(it) }
        }?.apply()
    }

    /** Réglages d'un titre, chacun sous sa clé « début + identifiant » (les sauvegardes s'en servent aussi : voir [SettingsMerge]). */
    internal val SONG_KEYS = listOf("dmx_song_", "dmx_bpm_", "dmx_style_", "dmx_amb_", "proj_song_", "tempo_pages_", "time_song_", "tuning_", "cue_song_", "rig_song_")
    /** Ceux qui sont rangés par page. */
    private val PAGE_KEYS = listOf("dmx_song_", "dmx_amb_", "proj_song_", "tempo_pages_", "cue_song_", "rig_song_")

    /** La version de setlist [to] suivait [from] : elle garde ce qu'il a maintenant, sauf là où elle a déjà son propre réglage. */
    private fun freeze(from: Song, to: Song, keys: List<String>) {
        val p = settings() ?: return
        val e = p.edit()
        for (k in keys) if (!p.contains(k + to.id)) p.getString(k + from.id, null)?.let { e.putString(k + to.id, it) }
        e.apply()
    }

    /** Les pages de [s] vont changer : ses versions de setlist, dont les pages ne bougent pas, gardent leurs réglages d'avant. */
    fun freezeCopies(s: Song) = localCopiesOf(s.id).forEach { freeze(s, it, PAGE_KEYS) }

    // ---------- Contacts ----------

    fun contact(id: String?): Contact? = contacts.firstOrNull { it.id == id }

    fun saveContact(c: Contact) {
        if (contacts.none { it.id == c.id }) contacts.add(c)
        db.insertWithOnConflict("contacts", null, ContentValues().apply {
            put("id", c.id); put("name", c.name); put("organisation", c.organisation); put("phone", c.phone)
            put("email", c.email); put("address", c.address); put("rating", c.rating); put("notes", c.notes); put("created", c.created)
            put("messenger", c.messenger); put("followup", c.followup); put("last_contact", c.lastContact); put("usual_fee", c.usualFee)
            put("inactive", if (c.inactive) 1 else 0); put("inactive_reason", c.inactiveReason); put("chance", c.chance)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteContact(id: String) {
        contactImage(id, "photo").delete(); contactImage(id, "logo").delete()
        // les concerts restent dans l'agenda, sans contact (le lieu est conservé)
        contactEvents.filter { it.contactId == id }.forEach { e ->
            if (e.place.isBlank()) e.place = contacts.firstOrNull { it.id == id }?.name ?: ""
            e.contactId = ""; saveEvent(e)
        }
        contacts.removeAll { it.id == id }
        db.delete("contacts", "id = ?", arrayOf(id))
    }

    /** Concerts d'un contact, du plus récent au plus ancien. */
    fun eventsOf(contactId: String): List<ContactEvent> =
        contactEvents.filter { it.contactId == contactId }.sortedByDescending { it.date }

    fun saveEvent(e: ContactEvent) {
        if (contactEvents.none { it.id == e.id }) contactEvents.add(e)
        db.insertWithOnConflict("contact_events", null, ContentValues().apply {
            put("id", e.id); put("contact_id", e.contactId); put("date", e.date); put("place", e.place); put("notes", e.notes)
            put("time", e.time); put("payment", e.payment); put("setlist_id", e.setlistId); put("band_ids", e.bandIds.joinToString(","))
            if (e.fee != null) put("fee", e.fee) else putNull("fee")
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    // ---------- Groupes ----------

    fun band(id: String?): Band? = bands.firstOrNull { it.id == id }
    fun bandDir(): File = File(contactDir.parentFile, "bands").apply { mkdirs() }
    fun bandImage(id: String, kind: String) = File(bandDir(), "${id}_$kind.img")

    fun saveBand(b: Band) {
        if (bands.none { it.id == b.id }) bands.add(b)
        db.insertWithOnConflict("bands", null, ContentValues().apply {
            put("id", b.id); put("name", b.name); put("notes", b.notes); put("members", b.membersJson()); put("created", b.created)
            put("rating", b.rating); put("inactive", if (b.inactive) 1 else 0); put("inactive_reason", b.inactiveReason); put("rates", b.ratesJson()); put("links", b.linksJson())
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteBand(id: String) {
        bandImage(id, "photo").delete(); bandImage(id, "logo").delete()
        bands.removeAll { it.id == id }
        db.delete("bands", "id = ?", arrayOf(id))
        contactEvents.filter { id in it.bandIds }.forEach { it.bandIds.remove(id); saveEvent(it) }
    }

    /** Concerts d'un groupe, du plus récent au plus ancien. */
    fun eventsOfBand(bandId: String): List<ContactEvent> =
        contactEvents.filter { bandId in it.bandIds }.sortedByDescending { it.date }

    /** Cachet moyen des concerts d'un contact (null si aucun cachet renseigné) et nombre de cachets. */
    fun averageFee(contactId: String): Pair<Double, Int>? {
        val fees = contactEvents.filter { it.contactId == contactId && it.fee != null }.map { it.fee!! }
        return if (fees.isEmpty()) null else Pair(fees.average(), fees.size)
    }

    fun deleteEvent(id: String) {
        contactEvents.removeAll { it.id == id }
        db.delete("contact_events", "id = ?", arrayOf(id))
    }

    // ---------- Versions propres à une setlist ----------

    /** Setlists qui utilisent directement ce document de la bibliothèque (pas une copie). */
    fun setlistsLinkedTo(id: String): List<Setlist> = setlists.filter { id in it.songIds }

    /** Nombre de versions de setlist issues de ce document. */
    fun localCopiesOf(id: String): List<Song> = songs.filter { it.origin == id }

    /** Copie [src] (fichier + tags) en une version propre à la setlist [owner]. */
    fun makeCopy(src: Song, owner: String, origin: String?): Song {
        val c = Song(newId(), src.title, src.kind).apply { this.owner = owner; this.origin = origin; rating = src.rating }
        file(src).copyTo(file(c), overwrite = true)
        saveSong(c)
        val t = tagIdsOf(src.id)
        if (t.isNotEmpty()) setTags(c.id, t)
        return c
    }

    /**
     * Dans [sl], à la position [pos] : remplace le document de la bibliothèque par une version propre
     * à cette setlist (si ce n'est pas déjà le cas). Renvoie la version de la setlist.
     */
    fun detach(sl: Setlist, pos: Int): Song? {
        val s = song(sl.songIds.getOrNull(pos) ?: return null) ?: return null
        if (s.owner == sl.id) return s
        val c = makeCopy(s, sl.id, if (s.isLocal) s.origin else s.id)
        // les lumières de ce titre dans cette setlist suivent ; celles de l'original restent, pour « Revenir à la bibliothèque »
        appCtx?.let { Lights.copySetlistConfig(it, sl.id, s.id, c.id) }
        sl.songIds[pos] = c.id
        saveSetlist(sl)
        return c
    }

    /** Revient à la version de la bibliothèque : la copie de la setlist est supprimée. */
    fun reattach(sl: Setlist, pos: Int): Boolean {
        val c = song(sl.songIds.getOrNull(pos) ?: return false) ?: return false
        val o = c.origin?.let { song(it) } ?: return false
        sl.songIds[pos] = o.id
        saveSetlist(sl)
        deleteSong(c.id)
        return true
    }

    /**
     * Ajoute [ids] à [sl], à partir de la position [at]. Un titre qui n'y était pas prend les lumières de la bibliothèque :
     * celles d'un passage précédent dans cette setlist sont oubliées.
     */
    fun addToSetlist(sl: Setlist, ids: List<String>, at: Int = sl.songIds.size) {
        appCtx?.let { ctx -> ids.filter { it !in sl.songIds }.forEach { Lights.dropSetlistConfig(ctx, sl.id, it) } }
        sl.songIds.addAll(at, ids)
        saveSetlist(sl)
    }

    /** Retire l'élément [pos] de [sl] ; s'il n'y est plus du tout, sa version et ses lumières propres à la setlist partent avec. */
    fun removeFromSetlist(sl: Setlist, pos: Int) {
        val id = sl.songIds.getOrNull(pos) ?: return
        sl.songIds.removeAt(pos)
        saveSetlist(sl)
        if (id in sl.songIds) return
        appCtx?.let { Lights.dropSetlistConfig(it, sl.id, id) }
        if (song(id)?.owner == sl.id) deleteSong(id)
    }

    // ---------- Tags ----------

    fun tag(id: String): Tag? = tags.firstOrNull { it.id == id }

    /** Tags d'un document, dans l'ordre de la liste des tags. */
    fun tagsOf(songId: String): List<Tag> {
        val ids = songTags[songId] ?: return emptyList()
        return tags.filter { it.id in ids }
    }

    fun saveTag(t: Tag) {
        if (tags.none { it.id == t.id }) tags.add(t)
        val v = ContentValues().apply {
            put("id", t.id); put("icon", t.icon); put("label", t.label); put("position", tags.indexOf(t))
        }
        db.insertWithOnConflict("tags", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun deleteTag(id: String) {
        tags.removeAll { it.id == id }
        songTags.values.forEach { it.remove(id) }
        db.delete("song_tags", "tag_id = ?", arrayOf(id))
        db.delete("tags", "id = ?", arrayOf(id))
    }

    fun setTags(songId: String, tagIds: Collection<String>) {
        songTags[songId] = LinkedHashSet(tagIds)
        db.beginTransaction()
        try {
            db.delete("song_tags", "song_id = ?", arrayOf(songId))
            for (t in tagIds) db.insert("song_tags", null, ContentValues().apply { put("song_id", songId); put("tag_id", t) })
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    fun tagIdsOf(songId: String): Set<String> = songTags[songId] ?: emptySet()

    // ---------- Texte des pages (recherche) ----------

    fun isTextIndexed(id: String): Boolean =
        db.rawQuery("SELECT 1 FROM text_indexed WHERE song_id = ?", arrayOf(id)).use { it.moveToFirst() }

    fun clearText(id: String) {
        db.delete("page_text", "song_id = ?", arrayOf(id))
        db.delete("text_indexed", "song_id = ?", arrayOf(id))
    }

    /** pages[i] = texte normalisé de la page i (0 = première page). */
    fun saveText(id: String, pages: List<String>) {
        db.beginTransaction()
        try {
            db.delete("page_text", "song_id = ?", arrayOf(id))
            pages.forEachIndexed { i, t ->
                if (t.isNotBlank()) db.insert("page_text", null, ContentValues().apply {
                    put("song_id", id); put("page", i); put("text", t)
                })
            }
            db.insertWithOnConflict("text_indexed", null, ContentValues().apply { put("song_id", id) }, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Pages (0 = première) du document qui contiennent le texte normalisé [q]. */
    fun searchText(id: String, q: String): List<Int> {
        val like = "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"
        val out = ArrayList<Int>()
        db.rawQuery("SELECT page FROM page_text WHERE song_id = ? AND text LIKE ? ESCAPE '\\' ORDER BY page", arrayOf(id, like)).use { c ->
            while (c.moveToNext()) out.add(c.getInt(0))
        }
        return out
    }

    // ---------- Regroupements ----------

    /** Duplique une setlist ; ses versions propres sont copiées aussi. */
    fun duplicateSetlist(src: Setlist, name: String): Setlist {
        val d = createSetlist(name)
        val ids = ArrayList<Pair<String, String>>()
        for (id in src.songIds) {
            val s = song(id) ?: continue
            val nid = if (s.owner == src.id) makeCopy(s, d.id, s.origin).also { copySongSettings(s.id, it.id) }.id else id
            d.songIds.add(nid)
            ids.add(id to nid)
        }
        // lumières propres à la setlist : le double les garde
        appCtx?.let { Lights.copySetlistConfigs(it, src.id, d.id, ids) }
        saveSetlist(d)
        return d
    }

    /** Les lumières et la projection propres à [from] passent aussi à sa copie [to] (duplication d'une setlist). */
    private fun copySongSettings(from: String, to: String) {
        val p = appCtx?.getSharedPreferences("settings", Context.MODE_PRIVATE) ?: return
        val e = p.edit()
        for (k in SONG_KEYS) p.getString(k + from, null)?.let { e.putString(k + to, it) }
        e.apply()
    }

    fun createSetlist(name: String, songIds: List<String> = emptyList()): Setlist {
        val s = Setlist(newId(), name, songIds.toMutableList())
        setlists.add(0, s)
        val v = ContentValues().apply {
            put("id", s.id); put("name", s.name); put("created", System.currentTimeMillis())
        }
        db.insert("setlists", null, v)
        saveSetlist(s)
        return s
    }

    /** Enregistre le nom et l'ordre des titres d'un regroupement. */
    fun saveSetlist(s: Setlist) {
        db.beginTransaction()
        try {
            val v = ContentValues().apply { put("name", s.name) }
            db.update("setlists", v, "id = ?", arrayOf(s.id))
            db.delete("setlist_items", "setlist_id = ?", arrayOf(s.id))
            s.songIds.forEachIndexed { i, songId ->
                val iv = ContentValues().apply {
                    put("setlist_id", s.id); put("position", i); put("song_id", songId)
                }
                db.insert("setlist_items", null, iv)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun deleteSetlist(id: String) {
        setlists.removeAll { it.id == id }
        for (c in songs.filter { it.owner == id }) deleteSong(c.id)
        db.delete("setlist_items", "setlist_id = ?", arrayOf(id))
        db.delete("setlists", "id = ?", arrayOf(id))
        settings()?.let { p -> p.edit().apply { p.all.keys.filter { it == "dmx_fx_$id" || it.startsWith("dmx_sl_${id}_") }.forEach { remove(it) } }.apply() }
    }
}
