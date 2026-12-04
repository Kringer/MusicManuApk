package fr.musicpdfs

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.io.FileOutputStream

/**
 * « Créer une page » : une page PDF avec un fond (couleur + image en transparence)
 * et un gros texte centré. Le PDF est ajouté à la bibliothèque.
 */
class PageDesignerActivity : Activity() {
    // ---- Réglages de la page ----
    private var pageDark = false                 // fond noir ou blanc
    private var bgKey = "none"                   // "none", "res:<clé>", "file:<nom>"
    private var bgBitmap: Bitmap? = null
    private var bgAlpha = 60                     // 0..255
    private var bgFill = false                   // image ajustée (false) ou pleine page (true)
    private var text = ""
    private var textScale = 10                   // taille du texte, en % de la largeur
    private var textColor = 0                    // 0 auto, 1 noir, 2 blanc, 3 rouge
    private var bold = true

    private lateinit var preview: PagePreview
    private lateinit var bgRow: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        title = "Créer une page"
        setupActionBar(true)

        preview = PagePreview()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(40))
            addView(preview, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.42f).toInt()))

            addView(section("Texte"))
            addView(padded(EditText(context).apply {
                hint = "Ex : PAUSE, RAPPEL, Accordage en Drop D…"
                setHintTextColor(0xFF8A8A8A.toInt())
                setTextColor(TEXT_COLOR)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = 2
                background = roundRect(0xFF1E1E1E.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                    override fun afterTextChanged(s: Editable?) { this@PageDesignerActivity.text = s?.toString() ?: ""; preview.invalidate() }
                })
            }))
            addView(label("Taille du texte"))
            addView(slider(3, 30, textScale) { textScale = it })
            addView(chips(listOf("Couleur auto", "Noir", "Blanc", "Rouge"), textColor) { textColor = it; preview.invalidate() })
            addView(chips(listOf("Gras", "Normal"), 0) { bold = it == 0; preview.invalidate() })

            addView(section("Fond"))
            addView(chips(listOf("Page blanche", "Page noire"), 0) { pageDark = it == 1; preview.invalidate() })
            addView(label("Image de fond (touchez pour choisir)"))
            bgRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(4), dp(10), dp(4)) }
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(bgRow) })
            addView(label("Transparence de l'image"))
            addView(slider(5, 255, bgAlpha) { bgAlpha = it })
            addView(chips(listOf("Image ajustée", "Pleine page"), 0) { bgFill = it == 1; preview.invalidate() })

            addView(buttonRow(actionButton("📄 Créer le PDF", primary = true) { create() }).apply { setPadding(dp(10), dp(20), dp(10), dp(4)) })
        }
        setContentView(ScrollView(this).apply { addView(content) })
        applyBackground(R.drawable.logo_poultries_rooster)
        refreshBgRow()
    }

    override fun onNavigateUp(): Boolean { finish(); return true }

    private fun section(t: String) = titleText(18f).apply { text = t; setTextColor(RED); setPadding(dp(16), dp(16), dp(16), dp(2)) }
    private fun label(t: String) = subText().apply { text = t; setPadding(dp(16), dp(8), dp(16), 0) }

    private fun slider(min: Int, max: Int, value: Int, onChange: (Int) -> Unit) = SeekBar(this).apply {
        this.max = max - min
        progress = value - min
        setPadding(dp(24), dp(10), dp(24), dp(10))
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) { onChange(p + min); preview.invalidate() }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
    }

    // ---------- Choix du fond ----------

    private fun refreshBgRow() {
        bgRow.removeAllViews()
        fun add(key: String, thumb: Bitmap?, label: String?) {
            val v = FrameLayout(this).apply {
                setPadding(dp(4), dp(4), dp(4), dp(4))
                background = if (key == bgKey) roundRect(RED_TINT, RED, 10, 2) else roundRect(0xFF1E1E1E.toInt(), 0xFF3A3A3A.toInt(), 10, 1)
                if (thumb != null) addView(ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageBitmap(thumb) })
                else addView(TextView(context).apply {
                    text = label; gravity = Gravity.CENTER; setTextColor(TEXT_COLOR); textSize = 13f
                })
                setOnClickListener {
                    if (key == "+") { pickImage(); return@setOnClickListener }
                    bgKey = key
                    bgBitmap = if (key == "none") null else Backgrounds.bitmapFor(this@PageDesignerActivity, key)
                    refreshBgRow(); preview.invalidate()
                }
            }
            bgRow.addView(v, LinearLayout.LayoutParams(dp(72), dp(72)).apply { rightMargin = dp(8) })
        }
        add("none", null, "Aucune")
        for (b in Backgrounds.builtins) add("res:" + b.key, Backgrounds.bitmapFor(this, "res:" + b.key), null)
        for (f in Backgrounds.customFiles(this)) add("file:" + f.name, Backgrounds.bitmapFor(this, "file:" + f.name), null)
        add("+", null, "＋\nImage")
    }

    private fun pickImage() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("image/*")
            .showAllStorage()
        startActivityForResult(i, REQ_IMAGE)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_IMAGE || resultCode != RESULT_OK || uri == null) return
        try {
            // l'image rejoint aussi la liste des fonds (Réglages)
            val dest = File(Backgrounds.dir(this), "bg_${System.currentTimeMillis()}.img")
            contentResolver.openInputStream(uri)!!.use { input -> dest.outputStream().use { input.copyTo(it) } }
            if (!Docs.isValidImage(dest)) { dest.delete(); toast("Image illisible."); return }
            bgKey = "file:" + dest.name
            bgBitmap = Backgrounds.bitmapFor(this, bgKey)
            refreshBgRow(); preview.invalidate()
        } catch (e: Exception) { toast("Import impossible.") }
    }

    // ---------- Dessin (aperçu et PDF utilisent le même code) ----------

    private fun drawPage(c: Canvas, w: Float, h: Float) {
        c.drawColor(if (pageDark) Color.BLACK else Color.WHITE)
        bgBitmap?.let { bmp ->
            val s = if (bgFill) maxOf(w / bmp.width, h / bmp.height) else minOf(w * 0.9f / bmp.width, h * 0.9f / bmp.height)
            val bw = bmp.width * s; val bh = bmp.height * s
            c.save()
            c.clipRect(0f, 0f, w, h)
            c.drawBitmap(bmp, null, RectF((w - bw) / 2, (h - bh) / 2, (w + bw) / 2, (h + bh) / 2),
                Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG).apply { alpha = bgAlpha })
            c.restore()
        }
        if (text.isBlank()) return
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when (textColor) {
                1 -> Color.BLACK; 2 -> Color.WHITE; 3 -> 0xFFD32F2F.toInt()
                else -> if (pageDark) Color.WHITE else Color.BLACK
            }
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            textSize = w * textScale / 100f
        }
        val width = (w * 0.88f).toInt()
        @Suppress("DEPRECATION")
        val layout = StaticLayout(text.trim(), tp, width, Layout.Alignment.ALIGN_CENTER, 1.05f, 0f, false)
        c.save()
        c.translate((w - width) / 2f, (h - layout.height) / 2f)
        layout.draw(c)
        c.restore()
    }

    /** Aperçu au format A4, centré. */
    private inner class PagePreview : View(this@PageDesignerActivity) {
        override fun onDraw(canvas: Canvas) {
            val ratio = 842f / 595f
            var ph = height * 0.96f; var pw = ph / ratio
            if (pw > width * 0.96f) { pw = width * 0.96f; ph = pw * ratio }
            canvas.save()
            canvas.translate((width - pw) / 2f, (height - ph) / 2f)
            canvas.drawRect(-2f, -2f, pw + 2f, ph + 2f, Paint().apply { color = 0xFF555555.toInt() })
            canvas.clipRect(0f, 0f, pw, ph)
            drawPage(canvas, pw, ph)
            canvas.restore()
        }
    }

    // ---------- Création du PDF ----------

    private fun create() {
        if (text.isBlank() && bgBitmap == null) { toast("Ajoutez un texte ou une image de fond."); return }
        val suggestion = text.trim().lineSequence().firstOrNull()?.take(40)?.ifBlank { null } ?: "Nouvelle page"
        askText("Nom du document", suggestion, "Créer") { name ->
            try {
                val song = Song(Store.newId(), name, "pdf")
                val doc = PdfDocument()
                val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
                drawPage(page.canvas, 595f, 842f)
                doc.finishPage(page)
                FileOutputStream(Store.file(song)).use { doc.writeTo(it) }
                doc.close()
                Store.saveSong(song)
                TextIndex.indexMissing(this)
                toast("« $name » ajouté à la bibliothèque.")
                finish()
            } catch (e: Exception) {
                toast("Échec de la création : ${e.message}")
            }
        }
    }

    companion object { private const val REQ_IMAGE = 8 }
}
