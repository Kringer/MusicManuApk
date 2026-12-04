package fr.musicpdfs

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File
import java.text.Normalizer
import java.util.concurrent.Executors

/**
 * Lecture du texte des PDF (bibliothèque gratuite PdfBox-Android, licence Apache 2.0, hors ligne).
 * Le texte de chaque page est extrait une seule fois, en arrière-plan, et rangé dans la base SQLite :
 * la recherche dans le lecteur est ensuite instantanée.
 * Les images (PNG / JPEG) ne contiennent pas de texte lisible : elles ne sont trouvées que par leur titre.
 */
object TextIndex {
    private val executor = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var initialized = false
    @Volatile var pending = 0
        private set

    fun normalize(s: String): String =
        Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .replace(Regex("\\p{M}+"), "")
            .replace('’', '\'')
            .replace(Regex("\\s+"), " ")
            .trim()

    /** PdfBox doit être initialisé une fois avant toute utilisation. */
    @Synchronized
    fun ensureInit(ctx: Context) {
        if (!initialized) { PDFBoxResourceLoader.init(ctx.applicationContext); initialized = true }
    }

    /** Lance l'indexation des PDF qui ne le sont pas encore. À appeler depuis le thread principal. */
    fun indexMissing(ctx: Context, onDone: (() -> Unit)? = null) {
        val app = ctx.applicationContext
        val todo = Store.songs.filter { it.isPdf }.map { it.id to Store.file(it) }
        pending++
        executor.execute {
            try {
                ensureInit(app)
                for ((id, f) in todo) {
                    if (Store.isTextIndexed(id) || !f.exists()) continue
                    val pages = try { extract(f) } catch (e: Throwable) { emptyList() }
                    // Le document a pu être supprimé entre-temps
                    main.post { if (Store.song(id) != null) Store.saveText(id, pages) }
                }
            } finally {
                main.post { pending--; onDone?.invoke() }
            }
        }
    }

    private fun extract(f: File): List<String> {
        val doc = PDDocument.load(f)
        try {
            val stripper = PDFTextStripper()
            val out = ArrayList<String>()
            for (p in 1..doc.numberOfPages) {
                stripper.startPage = p
                stripper.endPage = p
                out.add(normalize(stripper.getText(doc)))
            }
            return out
        } finally {
            doc.close()
        }
    }
}
