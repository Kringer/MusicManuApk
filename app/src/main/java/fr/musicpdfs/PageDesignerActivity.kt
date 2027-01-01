package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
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
 * Avec [EXTRA_INSERT] : la page est pour le PDF en cours de modification, elle n'entre pas dans la bibliothèque.
 * Avec [EXTRA_LIGHT] : une page d'ambiance, qui change l'éclairage quand on y arrive ([AmbiancePages]).
 */
class PageDesignerActivity : Activity() {
    // ---- Réglages de la page ----
    private var pageColor = Color.WHITE
    /** Page d'ambiance : la lumière choisie (null : pas encore). */
    private var forLight = false
    private var forInsert = false
    private var light: String? = null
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
    private lateinit var colorRow: LinearLayout
    private lateinit var textField: EditText
    private lateinit var lightLabel: TextView
    private lateinit var lightSwatch: View
    /** Texte proposé d'après la lumière : remplacé si on en choisit une autre, jamais si on a écrit le sien. */
    private var autoText = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Store.init(this)
        forLight = intent.getBooleanExtra(EXTRA_LIGHT, false)
        if (forLight) LightsPack.installOnce(this)
        forInsert = intent.getBooleanExtra(EXTRA_INSERT, false)
        title = if (forLight) "Page d'ambiance" else if (forInsert) "Nouvelle page du PDF" else "Créer une page"
        setupActionBar(true)

        preview = PagePreview()
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8), 0, dp(40))
            addView(preview, LinearLayout.LayoutParams(-1, (resources.displayMetrics.heightPixels * 0.42f).toInt()))

            if (forLight) addLight(this)
            addView(section("Texte"))
            addView(padded(EditText(context).apply {
                textField = this
                hint = if (forLight) "Facultatif" else if (forInsert) "Ex : Fin du titre, SOLO, Reprise du refrain…" else "Ex : PAUSE, RAPPEL, Accordage en Drop D…"
                setHintTextColor(0xFF8A8A8A.toInt())
                setTextColor(TEXT_COLOR)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
                minLines = 2
                background = fieldBackground()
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
            addView(label("Couleur de la page"))
            colorRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(6), dp(10), dp(4)) }
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(colorRow) })
            addView(label("Image de fond (touchez pour choisir)"))
            bgRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(dp(10), dp(4), dp(10), dp(4)) }
            addView(HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(bgRow) })
            addView(label("Transparence de l'image"))
            addView(slider(5, 255, bgAlpha) { bgAlpha = it })
            addView(chips(listOf("Image ajustée", "Pleine page"), 0) { bgFill = it == 1; preview.invalidate() })

            addView(buttonRow(actionButton(if (forLight) "💡 Créer la page d'ambiance" else if (forInsert) "＋ Ajouter au PDF" else "📄 Créer le PDF", primary = true) { create() }).apply { setPadding(dp(10), dp(20), dp(10), dp(4)) })
        }
        intoPanels(content)
        setContentView(ScrollView(this).apply { addView(content) })
        applyBackground(R.drawable.logo_poultries_rooster)
        refreshBgRow()
        refreshColors()
        if (savedInstanceState != null) restore(savedInstanceState) else if (forLight) chooseLight()
    }

    // ---------- Lumière (page d'ambiance) ----------

    private fun addLight(box: LinearLayout) {
        box.addView(section("Lumière"))
        lightSwatch = View(this)
        lightLabel = titleText(16f)
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(lightSwatch, LinearLayout.LayoutParams(dp(40), dp(40)))
            addView(lightLabel, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12); rightMargin = dp(8) })
            addView(actionButton("Choisir…") { chooseLight() })
        }
        box.addView(padded(row))
        box.addView(buttonRow(actionButton("▶ Essayer") {
            val id = light
            if (id == null) toast("Choisissez d'abord une lumière.")
            else if (!Lights.enabled(this)) toast("L'envoi aux lumières est désactivé (écran Lumières).")
            else { tried = true; Lights.play(this, id) }
        }))
        box.addView(smallHint("Cette lumière part quand on arrive sur la page, et reste jusqu'à la prochaine page ou au prochain titre qui en change."))
        showLight()
    }

    private var tried = false

    override fun onStop() {
        super.onStop()
        if (tried) { tried = false; Lights.play(this, Lights.OFF, instant = true) }
    }

    private fun showLight() {
        lightSwatch.background = Lights.swatch(this, light)
        lightLabel.text = light?.let { plain(it) } ?: "Aucune lumière choisie"
    }

    private fun plain(id: String) = Lights.sceneLabel(this, id).removePrefix("🔁 ").removePrefix("🎛 ").removePrefix("🤖 ")

    private fun chooseLight() = Lights.chooseScene(this, "Lumière de la page", light, null) { id ->
        if (id == Lights.KEEP) { toast("Une page d'ambiance doit changer la lumière : choisissez-en une."); return@chooseScene }
        light = id
        AmbiancePages.colorOf(this, id)?.let { pageColor = it }
        if (textField.text.toString() == autoText) { autoText = plain(id); textField.setText(autoText) }
        showLight(); refreshColors(); preview.invalidate()
    }

    /** Rotation de l'écran : la lumière et la couleur choisies restent (le texte est gardé par Android). */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("light", light); outState.putInt("color", pageColor); outState.putString("text", text); outState.putString("auto", autoText)
    }

    private fun restore(b: Bundle) {
        light = b.getString("light"); pageColor = b.getInt("color", Color.WHITE); autoText = b.getString("auto").orEmpty()
        textField.setText(b.getString("text"))
        if (forLight) showLight()
        refreshColors(); preview.invalidate()
    }

    // ---------- Couleur de la page ----------

    private fun refreshColors() {
        colorRow.removeAllViews()
        fun add(name: String, fill: Int, on: Boolean, plus: Boolean = false, onClick: () -> Unit) = colorRow.addView(TextView(this).apply {
            background = roundRect(fill, if (on) Color.WHITE else 0xFF666666.toInt(), 22, if (on) 4 else 1)
            gravity = Gravity.CENTER; textSize = 18f; setTextColor(AmbiancePages.inkOn(fill))
            text = if (on) "✓" else if (plus) "＋" else ""
            contentDescription = name; isFocusable = true; isSelected = on
            setOnClickListener { onClick() }
        }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(8) })
        for ((name, c) in COLORS) add(name, c, c == pageColor) { pageColor = c; refreshColors(); preview.invalidate() }
        val custom = COLORS.none { it.second == pageColor }
        add("Autre couleur", if (custom) pageColor else 0xFF2A2F3A.toInt(), custom, plus = true) { customColor() }
    }

    private fun customColor() {
        val rgb = intArrayOf(Color.red(pageColor), Color.green(pageColor), Color.blue(pageColor))
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(8)) }
        val sample = View(this); box.addView(sample, LinearLayout.LayoutParams(-1, dp(44)))
        fun color() = Color.rgb(rgb[0], rgb[1], rgb[2])
        fun show() { sample.background = roundRect(color(), 0xFF666666.toInt(), 8, 1) }
        listOf("Rouge", "Vert", "Bleu").forEachIndexed { i, n -> box.addView(label(n)); box.addView(slider(0, 255, rgb[i]) { rgb[i] = it; show() }) }
        show()
        AlertDialog.Builder(this).setTitle("Couleur de la page").setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton("OK") { _, _ -> pageColor = color(); refreshColors(); preview.invalidate() }
            .setNegativeButton("Annuler", null).show()
    }

    override fun onNavigateUp(): Boolean { finish(); return true }

    /** Page pour un PDF : « Ajouter » reste en haut, sans descendre jusqu'au bout des réglages. */
    override fun onCreateOptionsMenu(menu: android.view.Menu): Boolean {
        if (forInsert) menu.add(0, 1, 0, "Ajouter").setIcon(icon(R.drawable.ic_check)).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS or android.view.MenuItem.SHOW_AS_ACTION_WITH_TEXT)
        return true
    }

    override fun onOptionsItemSelected(item: android.view.MenuItem): Boolean {
        if (item.itemId == 1) { create(); return true }
        return super.onOptionsItemSelected(item)
    }

    private fun section(t: String) = sectionTitle(t)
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
        c.drawColor(pageColor)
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
                else -> AmbiancePages.inkOn(pageColor)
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
        if (forLight && light == null) { toast("Choisissez d'abord une lumière."); chooseLight(); return }
        if (!forLight && text.isBlank() && bgBitmap == null) { toast("Ajoutez un texte ou une image de fond."); return }
        if (forInsert) { insert(); return }
        val suggestion = if (forLight) "Ambiance " + plain(light!!).replaceFirstChar { it.lowercase() } else text.trim().lineSequence().firstOrNull()?.take(40)?.ifBlank { null } ?: "Nouvelle page"
        askText("Nom du document", suggestion, "Créer") { name ->
            try {
                val song = Song(Store.newId(), name, "pdf")
                writePdf(Store.file(song)) { drawPage(it, 595f, 842f) }
                Store.saveSong(song)
                light?.let { AmbiancePages.mark(song, setOf(0)); Lights.save(this, song.id, Lights.Config(it)) }
                TextIndex.indexMissing(this)
                setResult(RESULT_OK, Intent().putExtra(EXTRA_CREATED, song.id))
                toast("« $name » ajouté à la bibliothèque.")
                finish()
            } catch (e: Exception) {
                toast("Échec de la création : ${e.message}")
            }
        }
    }

    /** Rend la page à « Modifier le PDF », qui demande où la mettre. */
    private fun insert() = try {
        val f = File(cacheDir, "page_${System.currentTimeMillis()}.pdf")
        writePdf(f) { drawPage(it, 595f, 842f) }
        setResult(RESULT_OK, Intent().putExtra(EXTRA_FILE, f.path))
        finish()
    } catch (e: Exception) {
        toast("Échec de la création : ${e.message}")
    }

    companion object {
        private const val REQ_IMAGE = 8
        const val EXTRA_LIGHT = "for_light"
        const val EXTRA_INSERT = "for_insert"
        /** Résultat avec [EXTRA_INSERT] : chemin du PDF d'une page. */
        const val EXTRA_FILE = "page_file"
        /** Écrit une page A4 (remplacé dans les tests : pas de moteur PDF sur l'ordinateur). */
        internal var writePdf: (File, (Canvas) -> Unit) -> Unit = { f, draw ->
            val doc = PdfDocument()
            val page = doc.startPage(PdfDocument.PageInfo.Builder(595, 842, 1).create())
            draw(page.canvas)
            doc.finishPage(page)
            FileOutputStream(f).use { doc.writeTo(it) }
            doc.close()
        }
        /** Résultat : identifiant du document créé. */
        const val EXTRA_CREATED = "created_id"
        private val COLORS = listOf("Blanc" to Color.WHITE, "Noir" to Color.BLACK, "Rouge" to 0xFFD50000.toInt(), "Orange" to 0xFFFF6E00.toInt(),
            "Jaune" to 0xFFFFD600.toInt(), "Vert" to 0xFF00A329.toInt(), "Turquoise" to 0xFF00B8D4.toInt(), "Bleu" to 0xFF0028FF.toInt(),
            "Violet" to 0xFF7B1FE0.toInt(), "Rose" to 0xFFFF1E78.toInt())
    }
}
