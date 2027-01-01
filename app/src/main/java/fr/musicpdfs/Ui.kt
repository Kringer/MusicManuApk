package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast

// ---------------------------------------------------------------------------
// Palette (thème sombre / rouge, d'après la maquette)
// ---------------------------------------------------------------------------
const val BG_COLOR = 0xFF0D0D0D.toInt()
const val CARD = 0xFF1A1A1A.toInt()
const val CARD_PRESSED = 0xFF2A1212.toInt()
const val BORDER = 0xFF2F2F2F.toInt()
const val RED = 0xFFE53935.toInt()
const val RED_DARK = 0xFF8E0000.toInt()
const val RED_TINT = 0xFF4A1010.toInt()
const val TEXT_COLOR = 0xFFF2F2F2.toInt()
const val SUB_COLOR = 0xFFA8A8A8.toInt()
const val BLUE = 0xFF1E88E5.toInt()

/** Petit écran (téléphone) : moins de 600 dp sur le plus petit côté. */
val Context.isPhone: Boolean get() = resources.configuration.smallestScreenWidthDp in 1..599

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()
fun Context.dpf(v: Float): Float = v * resources.displayMetrics.density

fun Context.toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

fun Context.roundRect(fill: Int, stroke: Int = 0, radiusDp: Int = 10, strokeDp: Int = 1, fillBottom: Int? = null): GradientDrawable =
    (if (fillBottom != null) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(fill, fillBottom))
     else GradientDrawable().apply { setColor(fill) }).apply {
        setCornerRadius(dpf(radiusDp.toFloat()))
        if (stroke != 0) setStroke(dp(strokeDp), stroke)
    }

/** Fond de carte : gris foncé, bordure rouge quand on appuie ou quand la ligne est sélectionnée. */
fun Context.cardBackground(): StateListDrawable = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_activated), roundRect(RED_TINT, RED, 12, 2))
    addState(intArrayOf(android.R.attr.state_pressed), roundRect(CARD_PRESSED, RED, 12, 2))
    addState(intArrayOf(android.R.attr.state_focused), roundRect(CARD_PRESSED, RED, 12, 2))
    addState(intArrayOf(), roundRect(PANEL_TOP, PANEL_LINE, 12, 1, PANEL_BOTTOM))
}

// ---------------------------------------------------------------------------
// Boutons
// ---------------------------------------------------------------------------

/** Bouton arrondi façon maquette : gris (secondaire) ou rouge (principal). */
fun Context.actionButton(label: String, primary: Boolean = false, onClick: () -> Unit): Button =
    IconTextButton(this, primary).apply {
        text = label
        setAllCaps(false)
        setTextColor(TEXT_COLOR)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 14f else 16f)
        setTypeface(Typeface.DEFAULT_BOLD)
        minHeight = dp(if (isPhone) 46 else 54)
        if (isPhone) { setMaxLines(1); ellipsize = android.text.TextUtils.TruncateAt.END }
        setPadding(dp(if (isPhone) 4 else 8), dp(6), dp(if (isPhone) 4 else 8), dp(6))
        stateListAnimator = null
        background = buttonBackground(primary)
        setOnClickListener { onClick() }
    }

fun Context.buttonRow(vararg buttons: View): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(10), dp(10), dp(10), dp(4))
        buttons.forEachIndexed { i, b ->
            // même hauteur pour tous les boutons de la rangée
            addView(b, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                if (i > 0) leftMargin = dp(8)
            })
        }
    }

fun Context.hint(text: String): TextView =
    IconText(this).apply {
        this.text = text
        gravity = Gravity.CENTER
        setPadding(dp(24), dp(48), dp(24), dp(24))
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setTextColor(0xFFBDBDBD.toInt())
    }

fun Context.smallHint(text: String): TextView =
    hint(text).apply { setPadding(dp(8), dp(6), dp(8), dp(4)); textSize = 12f; setTextColor(SUB_COLOR) }

// ---------------------------------------------------------------------------
// Recherche et filtres
// ---------------------------------------------------------------------------

fun Context.searchBox(hintText: String, onChange: (String) -> Unit): EditText =
    EditText(this).apply {
        hint = Glyphs.of(context, "🔍  $hintText")
        setHintTextColor(0xFF8A8A8A.toInt())
        setTextColor(TEXT_COLOR)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        setSingleLine()
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        background = fieldBackground(22)
        setPadding(dp(16), dp(10), dp(16), dp(10))
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { onChange(s?.toString() ?: "") }
        })
    }

fun Context.padded(v: View, h: Int = 10, top: Int = 6, bottom: Int = 4): FrameLayout =
    FrameLayout(this).apply {
        setPadding(dp(h), dp(top), dp(h), dp(bottom))
        addView(v, FrameLayout.LayoutParams(-1, -2))
    }

/** Filtre par type de document. */
enum class KindFilter(val label: String, val help: String) {
    ALL("Tous", "Tous les documents"), PDF("📄", "PDF seulement"), IMAGE("📷", "Images seulement"),
    LIGHT("💡", "Pages d'ambiance lumière seulement");

    fun accepts(s: Song) = when (this) { ALL -> true; PDF -> s.isPdf && !AmbiancePages.isAmbiance(s); IMAGE -> !s.isPdf; LIGHT -> AmbiancePages.isAmbiance(s) }
}

/** Fond d'une puce : ardoise, ou rouge quand elle est choisie. */
fun Context.chipBackground(on: Boolean): StateListDrawable {
    val top = if (on) 0xFFD5342E.toInt() else 0xFF282D36.toInt(); val bottom = if (on) 0xFF7E0C0C.toInt() else 0xFF171A20.toInt()
    return StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_pressed), roundRect(bottom, 0xFFFF6B60.toInt(), 17, 2, top))
        addState(intArrayOf(android.R.attr.state_focused), roundRect(top, 0xFFFFFFFF.toInt(), 17, 2, bottom))
        addState(intArrayOf(), roundRect(top, if (on) 0xFFFF6B60.toInt() else PANEL_LINE, 17, 1, bottom))
    }
}

/** Champ de saisie : creux sombre, bord rouge quand on écrit dedans. */
fun Context.fieldBackground(radiusDp: Int = 12): StateListDrawable = StateListDrawable().apply {
    addState(intArrayOf(android.R.attr.state_focused), roundRect(0xFF12141A.toInt(), RED, radiusDp, 2))
    addState(intArrayOf(), roundRect(0xFF12141A.toInt(), PANEL_LINE, radiusDp, 1))
}

/** Pastille rouge sombre : initiales, date d'un concert. */
fun Context.badgeBackground(radiusDp: Int) = roundRect(0xFF8A1515.toInt(), 0xFFFF6B60.toInt(), radiusDp, 1, 0xFF3A0808.toInt())

// ---------------------------------------------------------------------------
// Pages de réglages et fiches
// ---------------------------------------------------------------------------

private const val SECTION = "section"

/** Titre d'une partie de page, à ranger avec [intoPanels]. */
fun Context.sectionTitle(t: String): TextView = IconText(this).apply {
    tag = SECTION; text = t
    setTextColor(TEXT_COLOR); setTypeface(Typeface.DEFAULT_BOLD); setTextSize(TypedValue.COMPLEX_UNIT_SP, if (isPhone) 16f else 18f)
    setPadding(dp(12), dp(6), dp(12), dp(4)); compoundDrawablePadding = dp(9)
    // trait rouge devant le titre
    setCompoundDrawables(roundRect(0xFFFF5A50.toInt(), 0, 2, 0, 0xFFB71C1C.toInt()).apply { setBounds(0, 0, dp(4), dp(17)) }, null, null, null)
}

/** Range chaque [sectionTitle] de [col] et ce qui le suit dans un cadre. Ce qui précède le premier titre ne bouge pas. */
fun Context.intoPanels(col: LinearLayout) {
    val views = (0 until col.childCount).map { col.getChildAt(it) to col.getChildAt(it).layoutParams }
    col.removeAllViews()
    var panel: LinearLayout? = null
    for ((v, lp) in views) {
        if (v.tag == SECTION) panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; background = panel()
            setPadding(0, dp(8), 0, dp(12))
            col.addView(this, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(10), dp(6), dp(10), dp(6)) })
        }
        // les explications se lisent à gauche, alignées sur le reste du cadre
        if (panel != null && v is TextView && v !is Button && v !is EditText && v.tag != SECTION) {
            v.gravity = Gravity.START or Gravity.CENTER_VERTICAL; v.setPadding(dp(16), v.paddingTop, dp(16), v.paddingBottom)
        }
        (panel ?: col).addView(v, lp)
    }
}

/** Réglage oui / non : le texte à gauche, l'interrupteur à droite. */
fun Context.switchRow(label: String, on: Boolean, onChange: (android.widget.CompoundButton, Boolean) -> Unit): android.widget.Switch =
    android.widget.Switch(this).apply {
        text = label; setTextColor(TEXT_COLOR); setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        isChecked = on; minHeight = dp(46); switchPadding = dp(10)
        setPadding(dp(16), dp(4), dp(14), dp(4))
        setOnCheckedChangeListener { b, c -> onChange(b, c) }
    }

/** Rangée de « puces », une seule active à la fois. */
fun Context.chips(labels: List<String>, selected: Int = 0, helps: List<String>? = null, onChange: (Int) -> Unit): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(10), dp(4), dp(10), dp(4))
    }
    val chips = labels.map { l ->
        IconText(this).apply {
            isFocusable = true
            text = l
            val iconOnly = l.length <= 2
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (iconOnly) 16f else 14f)
            setTypeface(Typeface.DEFAULT_BOLD)
            val h = if (isPhone) 10 else 14
            if (iconOnly) setPadding(dp(h - 2), dp(4), dp(h - 2), dp(4)) else setPadding(dp(h), dp(6), dp(h), dp(6))
        }
    }
    helps?.forEachIndexed { i, h -> chips[i].helpTip(h) }
    fun select(sel: Int) = chips.forEachIndexed { i, c ->
        c.setTextColor(if (i == sel) TEXT_COLOR else SUB_COLOR)
        c.background = chipBackground(i == sel); c.isSelected = i == sel
    }
    chips.forEachIndexed { i, c ->
        c.setOnClickListener { select(i); onChange(i) }
        row.addView(c, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(if (isPhone) 5 else 8) })
    }
    select(selected)
    return row
}

/** Puces Tous / PDF / Images. */
fun Context.kindChips(onChange: (KindFilter) -> Unit): LinearLayout =
    chips(KindFilter.values().map { it.label }, helps = KindFilter.values().map { it.help }) { onChange(KindFilter.values()[it]) }

/** Bulle d'aide sur appui long (pour les boutons réduits à une icône). */
fun View.helpTip(text: String) {
    contentDescription = text
    setOnLongClickListener { android.widget.Toast.makeText(context, text, android.widget.Toast.LENGTH_SHORT).show(); true }
}

/** Recherche tolérante : tous les mots, sans tenir compte des accents ni des majuscules. */
fun matches(text: String, query: String): Boolean {
    if (query.isBlank()) return true
    val t = normalize(text)
    return query.trim().split(Regex("\\s+")).all { t.contains(normalize(it)) }
}

private fun normalize(s: String): String =
    java.text.Normalizer.normalize(s.lowercase(), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")

// ---------------------------------------------------------------------------
// Icônes dessinées en code
// ---------------------------------------------------------------------------

/** Icône de document : feuille rouge « PDF » ou bleue « JPG / PNG ». */
class DocIconDrawable(private val ctx: Context, private val kind: String) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val b = bounds
        val w = b.width().toFloat(); val h = b.height().toFloat()
        val fold = w * 0.32f
        val left = b.left + w * 0.06f
        val path = Path().apply {
            moveTo(left, b.top.toFloat())
            lineTo(b.right - fold, b.top.toFloat())
            lineTo(b.right.toFloat(), b.top + fold)
            lineTo(b.right.toFloat(), b.bottom.toFloat())
            lineTo(left, b.bottom.toFloat())
            close()
        }
        val color = if (kind == "pdf") RED else BLUE
        paint.style = Paint.Style.FILL
        paint.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), color, darker(color), Shader.TileMode.CLAMP)
        c.drawPath(path, paint)
        paint.shader = null
        paint.color = 0x66FFFFFF
        c.drawPath(Path().apply {
            moveTo(b.right - fold, b.top.toFloat()); lineTo(b.right - fold, b.top + fold); lineTo(b.right.toFloat(), b.top + fold); close()
        }, paint)
        paint.color = 0xFFFFFFFF.toInt()
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textAlign = Paint.Align.CENTER
        val label = kind.uppercase().take(4)
        paint.textSize = w * (if (label.length > 3) 0.27f else 0.33f)
        c.drawText(label, (left + b.right) / 2f, b.top + h * 0.8f, paint)
    }
    private fun darker(c: Int): Int {
        val r = (c shr 16 and 0xFF) * 6 / 10; val g = (c shr 8 and 0xFF) * 6 / 10; val bl = (c and 0xFF) * 6 / 10
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
    }
    override fun getIntrinsicWidth() = ctx.dp(26)
    override fun getIntrinsicHeight() = ctx.dp(32)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Icône de calendrier (traits clairs) pour les setlists. */
class CalendarDrawable(private val ctx: Context) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE0E0E0.toInt() }
    override fun draw(c: Canvas) {
        val b = bounds
        val s = b.width().toFloat()
        val sw = s * 0.07f
        p.style = Paint.Style.STROKE; p.strokeWidth = sw
        val r = RectF(b.left + sw, b.top + s * 0.14f, b.right - sw, b.bottom - sw)
        c.drawRoundRect(r, s * 0.1f, s * 0.1f, p)
        c.drawLine(r.left, r.top + s * 0.2f, r.right, r.top + s * 0.2f, p)
        c.drawLine(b.left + s * 0.3f, b.top + sw, b.left + s * 0.3f, b.top + s * 0.26f, p)
        c.drawLine(b.left + s * 0.7f, b.top + sw, b.left + s * 0.7f, b.top + s * 0.26f, p)
        p.style = Paint.Style.FILL
        for (row in 0..1) for (col in 0..2) {
            val cx = r.left + r.width() * (0.25f + col * 0.25f)
            val cy = r.top + s * 0.38f + row * s * 0.2f
            c.drawRect(cx - s * 0.06f, cy - s * 0.05f, cx + s * 0.06f, cy + s * 0.05f, p)
        }
    }
    override fun getIntrinsicWidth() = ctx.dp(30)
    override fun getIntrinsicHeight() = ctx.dp(30)
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
}

// ---------------------------------------------------------------------------
// Lignes de liste (cartes)
// ---------------------------------------------------------------------------

/** Conteneur de carte : marge extérieure + carte arrondie qui suit l'état de la ligne. */
fun Context.cardShell(content: View, vMargin: Int = 4): FrameLayout =
    FrameLayout(this).apply {
        setPadding(dp(10), dp(vMargin), dp(10), dp(vMargin))
        content.background = cardBackground()
        content.isDuplicateParentStateEnabled = true
        addView(content, FrameLayout.LayoutParams(-1, -2))
    }

fun Context.titleText(sizeSp: Float = 18f): TextView = TextView(this).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTypeface(Typeface.DEFAULT_BOLD)
    setTextColor(TEXT_COLOR)
}

fun Context.subText(): TextView = IconText(this).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
    setTextColor(SUB_COLOR)
}

/** Titre qui commence par une icône. */
fun Context.iconTitle(sizeSp: Float, t: String): TextView = IconText(this).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp); setTypeface(Typeface.DEFAULT_BOLD); setTextColor(TEXT_COLOR); text = t
}

/**
 * Ligne « document » : icône du type + titre + bouton ⋮ optionnel.
 * Avec [thumbs] : miniatures à droite (l'image, ou la première et la dernière page du PDF).
 */
fun Context.docRow(convert: View?, song: Song, onMenu: ((Song) -> Unit)?, thumbs: Boolean = false): View {
    val shell = (convert as? FrameLayout) ?: run {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setGravity(Gravity.CENTER_VERTICAL)
            setPadding(dp(12), dp(8), dp(2), dp(8))
            addView(ImageView(context), LinearLayout.LayoutParams(dp(26), dp(32)).apply { rightMargin = dp(14) })
            addView(LinearLayout(context).apply {             // titre + tags
                orientation = LinearLayout.VERTICAL
                addView(titleText(17f).apply { setPadding(0, dp(6), 0, dp(2)) })
                addView(tagLine())
                addView(subText().apply { setTextColor(Tuning.ORANGE); setPadding(0, 0, 0, dp(4)) }) // accordage particulier
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(thumbStrip()) // miniatures (cachées si non demandées)
            addView(IconText(context).apply {
                text = "⋮"
                setTextColor(0xFFD0D0D0.toInt())
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setTypeface(Typeface.DEFAULT_BOLD)
                gravity = Gravity.CENTER
                background = buttonBackground(false)
            }, LinearLayout.LayoutParams(dp(if (isPhone) 46 else 52), dp(if (isPhone) 46 else 52)).apply { leftMargin = dp(8); rightMargin = dp(6) })
        }
        cardShell(card, 3)
    }
    val card = shell.getChildAt(0) as LinearLayout
    (card.getChildAt(0) as ImageView).setImageDrawable(docIcon(song))
    val texts = card.getChildAt(1) as LinearLayout
    (texts.getChildAt(0) as TextView).text = titleWithSize(song.title, song).let { t ->
        if (song.rating <= 0) t else android.text.SpannableStringBuilder(t).apply {
            val st = length
            append("  ").append("★".repeat(song.rating))
            setSpan(android.text.style.ForegroundColorSpan(0xFFFFC107.toInt()), st, length, 0)
            setSpan(android.text.style.RelativeSizeSpan(0.8f), st, length, 0)
        }
    }
        .let { t ->
            val secs = SetTime.secs(this, song)
            if (secs == 0) t else android.text.SpannableStringBuilder(t).apply {
                val st = length
                append("  ").append(SetTime.clock(secs))
                setSpan(android.text.style.ForegroundColorSpan(0xFFFB923C.toInt()), st, length, 0)
                setSpan(android.text.style.RelativeSizeSpan(0.8f), st, length, 0)
            }
        }
    fillTagLine(texts.getChildAt(1) as LinearLayout, Store.tagsOf(song.id))
    val notes = listOfNotNull(SoundCue.label(song)?.let { "🔊 $it" }, AmpRig.label(song)?.let { "📻 $it" }, Tuning.of(song)?.takeIf { !it.isDefault }?.let { "🎸 " + Tuning.label(it) })
    (texts.getChildAt(2) as TextView).apply { visibility = if (notes.isEmpty()) View.GONE else View.VISIBLE; text = notes.joinToString("\n") }
    val strip = card.getChildAt(2) as LinearLayout
    if (thumbs) fillThumbStrip(strip, song, song) else strip.visibility = View.GONE
    val menu = card.getChildAt(3)
    if (onMenu == null) menu.visibility = View.GONE
    else { menu.visibility = View.VISIBLE; menu.setOnClickListener { onMenu(song) } }
    return shell
}

// ---------------------------------------------------------------------------
// Divers
// ---------------------------------------------------------------------------

/** Ligne de petites pastilles de tags (icône + texte, ou icône seule). */
fun Context.tagLine(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    setPadding(0, 0, 0, dp(4))
}

fun Context.fillTagLine(line: LinearLayout, tags: List<Tag>) {
    line.removeAllViews()
    line.visibility = if (tags.isEmpty()) View.GONE else View.VISIBLE
    for (t in tags.take(5)) line.addView(TextView(this).apply {
        text = Tags.text(context, t, 13f)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(TEXT_COLOR)
        setSingleLine()
        setPadding(dp(8), dp(1), dp(8), dp(2))
        background = roundRect(0xFF3A1414.toInt(), 0xFF7A2A2A.toInt(), 10, 1)
    }, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(6) })
    if (tags.size > 5) line.addView(TextView(this).apply { text = "+${tags.size - 5}"; setTextColor(SUB_COLOR) })
}

/** Adaptateur générique très simple pour ListView. */
class SimpleAdapter<T>(
    private val items: () -> List<T>,
    private val bind: (convert: View?, item: T, position: Int) -> View
) : BaseAdapter() {
    override fun getCount() = items().size
    override fun getItem(position: Int): T = items()[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View =
        bind(convertView, getItem(position), position)
}

fun Context.styledList(): ListView = ListView(this).apply { styleList(this) }

fun styleList(l: ListView) {
    l.cacheColorHint = 0
    l.divider = null
    l.dividerHeight = 0
    l.selector = ColorDrawable(0)
    l.clipToPadding = false
    l.setPadding(0, l.context.dp(4), 0, l.context.dp(110))
}

/**
 * Barre de défilement rapide pour les longues listes, dans une marge à droite réservée :
 * elle capte les appuis sur ~48 dp depuis le bord, les lignes s'arrêtent donc avant
 * (sinon le bouton ⋮ devient impossible à toucher).
 */
fun enableFastScroll(l: ListView) {
    l.scrollBarStyle = View.SCROLLBARS_OUTSIDE_OVERLAY
    l.setPadding(0, l.paddingTop, l.context.dp(42), l.paddingBottom)
    l.isFastScrollEnabled = true
}

fun Context.askText(title: String, initial: String, ok: String, onOk: (String) -> Unit) {
    val input = EditText(this).apply {
        setText(initial)
        setSelection(initial.length)
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setSingleLine()
    }
    val box = LinearLayout(this).apply {
        setPadding(dp(20), dp(8), dp(20), 0)
        addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }
    AlertDialog.Builder(this)
        .setTitle(title)
        .setView(box)
        .setPositiveButton(ok) { _, _ ->
            val t = input.text.toString().trim()
            if (t.isNotEmpty()) onOk(t)
        }
        .setNegativeButton("Annuler", null)
        .show()
}

fun Context.confirm(message: String, ok: String, onOk: () -> Unit) {
    AlertDialog.Builder(this)
        .setMessage(message)
        .setPositiveButton(ok) { _, _ -> onOk() }
        .setNegativeButton("Annuler", null)
        .show()
}

fun pagesLabel(n: Int) = if (n <= 1) "$n titre" else "$n titres"

/** Résumé « 8 PDF, 2 images ». */
fun kindsSummary(ids: List<String>): String {
    val songs = ids.mapNotNull { Store.song(it) }
    val amb = songs.count { AmbiancePages.isAmbiance(it) }; val pdf = songs.count { it.isPdf } - amb; val img = songs.size - pdf - amb
    val parts = mutableListOf<String>()
    if (pdf > 0) parts.add("$pdf PDF")
    if (img > 0) parts.add(if (img == 1) "1 image" else "$img images")
    if (amb > 0) parts.add(if (amb == 1) "1 ambiance" else "$amb ambiances")
    return if (parts.isEmpty()) "vide" else parts.joinToString(", ")
}

/**
 * Fond sombre, lueur rouge discrète et image en filigrane.
 * mode 0 : petite, en bas (comme sur la maquette) ; 1 : grande, au centre ; 2 : plein écran.
 */
class WatermarkDrawable(private val logo: Bitmap?, private val logoAlpha: Int = 40, private val mode: Int = 0) : Drawable() {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint()
    override fun draw(canvas: Canvas) {
        val b = bounds
        canvas.drawColor(BG_COLOR)
        val bmp = logo
        if (bmp != null) {
            paint.alpha = logoAlpha.coerceIn(0, 255)
            val dst: RectF = when (mode) {
                2 -> { // plein écran, recadré
                    val s = maxOf(b.width().toFloat() / bmp.width, b.height().toFloat() / bmp.height)
                    val w = bmp.width * s; val h = bmp.height * s
                    RectF(b.exactCenterX() - w / 2, b.exactCenterY() - h / 2, b.exactCenterX() + w / 2, b.exactCenterY() + h / 2)
                }
                1 -> {
                    val s = minOf(b.width() * 0.85f / bmp.width, b.height() * 0.6f / bmp.height)
                    val w = bmp.width * s; val h = bmp.height * s
                    val cy = b.top + b.height() * 0.58f
                    RectF(b.exactCenterX() - w / 2, cy - h / 2, b.exactCenterX() + w / 2, cy + h / 2)
                }
                else -> {
                    val s = minOf(b.width() * 0.55f / bmp.width, b.height() * 0.24f / bmp.height)
                    val w = bmp.width * s; val h = bmp.height * s
                    val bottom = b.bottom - b.height() * 0.04f
                    RectF(b.exactCenterX() - w / 2, bottom - h, b.exactCenterX() + w / 2, bottom)
                }
            }
            canvas.drawBitmap(bmp, null, dst, paint)
        }
        val glowTop = b.bottom - b.height() * 0.35f
        glow.shader = LinearGradient(0f, glowTop, 0f, b.bottom.toFloat(), 0x00000000, 0x38B71C1C, Shader.TileMode.CLAMP)
        canvas.drawRect(b.left.toFloat(), glowTop, b.right.toFloat(), b.bottom.toFloat(), glow)
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/** Applique le fond choisi dans les Réglages (ou le logo par défaut de l'écran). */
fun Activity.applyBackground(defaultLogoRes: Int) {
    val root = (findViewById(android.R.id.content) as ViewGroup).getChildAt(0) ?: return
    root.background = Backgrounds.drawable(this, defaultLogoRes)
}

/** Barre de titre avec l'icône du module, dans sa couleur. */
fun Activity.setupActionBar(up: Boolean) {
    Glyphs.install(this)
    val bar = actionBar ?: return
    bar.setDisplayHomeAsUpEnabled(up)
    val module = Module.of(this)
    // téléphone : dans une fiche, la place est pour son nom
    bar.setDisplayShowHomeEnabled(!isPhone || module?.second == true)
    bar.setDisplayUseLogoEnabled(true)
    if (module != null) bar.setLogo(module.first.let { glowIcon(it.icon, it.light, it.accent, if (isPhone) 24 else 30) })
    else bar.setLogo(R.drawable.app_logo_small)
}

/** Ouvre l'éditeur de pages d'un PDF. */
fun editPages(a: Activity, s: Song) {
    if (!s.isPdf) { a.toast("Seuls les PDF peuvent être modifiés."); return }
    a.startActivity(android.content.Intent(a, PageEditorActivity::class.java).putExtra(PageEditorActivity.EXTRA_ID, s.id))
}

/**
 * Demande au sélecteur de fichiers d'Android d'afficher toute la mémoire de la tablette
 * (sinon certains appareils ne montrent que « Récents », « Images », « Téléchargements »).
 */
fun android.content.Intent.showAllStorage(): android.content.Intent = apply {
    putExtra("android.content.extra.SHOW_ADVANCED", true)
    putExtra("android.content.extra.FANCY", true)
    putExtra("android.content.extra.SHOW_FILESIZE", true)
}

/** Bandeau de 2 miniatures (première / dernière page), à placer dans une ligne. */
fun Context.thumbStrip(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    setGravity(Gravity.CENTER_VERTICAL)
    for (k in 0..1) addView(ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_CENTER
        setBackgroundColor(0xFF2A2A2A.toInt())
    }, (if (isPhone) LinearLayout.LayoutParams(dp(32), dp(44)) else LinearLayout.LayoutParams(dp(42), dp(58))).apply { leftMargin = dp(if (isPhone) 4 else 6) })
}

/** Remplit le bandeau : début de [first] et fin de [last] (une seule miniature si c'est la même page). */
fun Context.fillThumbStrip(strip: LinearLayout, first: Song?, last: Song?) {
    val a = strip.getChildAt(0) as ImageView
    val b = strip.getChildAt(1) as ImageView
    if (first == null || last == null) { strip.visibility = View.GONE; return }
    strip.visibility = View.VISIBLE
    Thumbs.load(this, first, Thumbs.FIRST, a)
    val samePage = first.id == last.id && (!last.isPdf || last.pageCount() <= 1)
    if (samePage) { b.visibility = View.GONE; b.tag = null }
    else { b.visibility = View.VISIBLE; Thumbs.load(this, last, if (last.isPdf) Thumbs.LAST else Thumbs.FIRST, b) }
}

/** Version de l'application, ex : « 2.2 (13) ». */
fun Context.appVersion(): String = try {
    val p = packageManager.getPackageInfo(packageName, 0)
    "${p.versionName} (${p.versionCode})"
} catch (e: Exception) { "?" }

/** Taille du fichier d'un document, ex. « 1,2 Mo » ou « 350 Ko ». */
fun sizeLabel(s: Song): String = Compressor.mo(Store.file(s).length())

/** Taille totale des documents d'une setlist. */
fun setlistSize(ids: List<String>): String = Compressor.mo(ids.mapNotNull { Store.song(it) }.sumOf { Store.file(it).length() })

/** Titre suivi de la taille du fichier, en petit et en gris. */
fun titleWithSize(title: CharSequence, s: Song): CharSequence = android.text.SpannableStringBuilder(title).apply {
    val st = length
    append("  ").append(sizeLabel(s))
    setSpan(android.text.style.RelativeSizeSpan(0.7f), st, length, 0)
    setSpan(android.text.style.ForegroundColorSpan(SUB_COLOR), st, length, 0)
}

/** En-tête : une seule icône ⚙ (Réglages et sauvegarde), le titre à gauche reste lisible. */
fun Activity.addSettingsMenu(menu: android.view.Menu) {
    menu.add(0, 901, 2, "Réglages").setIcon(icon(R.drawable.ic_cog)).apply {
        setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
    }
}

fun Activity.handleSettingsMenu(item: android.view.MenuItem): Boolean = when (item.itemId) {
    901 -> { startActivity(android.content.Intent(this, SettingsActivity::class.java)); true }
    902 -> { startActivity(android.content.Intent(this, SettingsActivity::class.java).putExtra(SettingsActivity.EXTRA_BACKUP, true)); true }
    else -> false
}

/** Icône de partage classique d'Android : trois points reliés par deux traits. */
class ShareIconDrawable(private val ctx: Context, private val color: Int = TEXT_COLOR) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { this.color = this@ShareIconDrawable.color }
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()).toFloat()
        val ox = b.left + (b.width() - s) / 2f; val oy = b.top + (b.height() - s) / 2f
        val r = s * 0.13f
        val ax = ox + s * 0.74f; val ay = oy + s * 0.20f   // haut droite
        val bx = ox + s * 0.26f; val by = oy + s * 0.50f   // gauche
        val cx = ox + s * 0.74f; val cy = oy + s * 0.80f   // bas droite
        p.strokeWidth = s * 0.07f
        c.drawLine(bx, by, ax, ay, p); c.drawLine(bx, by, cx, cy, p)
        c.drawCircle(ax, ay, r, p); c.drawCircle(bx, by, r, p); c.drawCircle(cx, cy, r, p)
    }
    override fun getIntrinsicWidth() = ctx.dp(24)
    override fun getIntrinsicHeight() = ctx.dp(24)
    override fun setAlpha(alpha: Int) { p.alpha = alpha }
    override fun setColorFilter(cf: android.graphics.ColorFilter?) { p.colorFilter = cf }
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}


/** Lecteur en mode sombre (couleurs inversées, comme dans Adobe) : activé par défaut. */
fun readerDark(ctx: Context) = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).getBoolean("reader_dark", true)
fun setReaderDark(ctx: Context, on: Boolean) =
    ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("reader_dark", on).apply()

/**
 * Inversion « intelligente » : le blanc devient noir et le noir devient blanc, mais les couleurs
 * gardent leur teinte (inversion puis rotation de teinte de 180°) : un surlignage jaune reste jaune.
 */
fun darkFilter() = android.graphics.ColorMatrixColorFilter(floatArrayOf(
    0.574f, -1.430f, -0.144f, 0f, 255f,
    -0.426f, -0.430f, -0.144f, 0f, 255f,
    -0.426f, -1.430f, 0.856f, 0f, 255f,
    0f, 0f, 0f, 1f, 0f
))

/**
 * Fenêtre de saisie avec ses boutons sur une seule ligne en bas : [🗑 Supprimer] [Annuler] [Enregistrer].
 * [onOk] renvoie false pour garder la fenêtre ouverte (saisie incomplète).
 */
fun android.app.Activity.formDialog(title: String, content: View, okLabel: String = "Enregistrer",
                                    deleteLabel: String? = null, onDelete: (() -> Unit)? = null, onOk: () -> Boolean) {
    var dlg: android.app.AlertDialog? = null
    val buttons = ArrayList<View>()
    if (onDelete != null) buttons.add(actionButton(deleteLabel ?: if (isPhone) "🗑" else "🗑 Supprimer") { dlg?.dismiss(); onDelete() }.apply { helpTip("Supprimer") })
    buttons.add(actionButton("Annuler") { dlg?.dismiss() })
    buttons.add(actionButton(okLabel, primary = true) { if (onOk()) dlg?.dismiss() })
    val box = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(android.widget.ScrollView(context).apply { addView(content) }, LinearLayout.LayoutParams(-1, -2, 1f))
        addView(buttonRow(*buttons.toTypedArray()).apply { setPadding(dp(12), dp(8), dp(12), dp(12)) })
    }
    dlg = android.app.AlertDialog.Builder(this).setTitle(title).setView(box).create()
    dlg.show()
}

// ---------- Barre de titre : « ＋ Nouveau » et « ? » (aide) pour gagner de la place au-dessus des listes ----------

const val MENU_NEW = 9001
const val MENU_HELP = 9002

fun android.app.Activity.addNewAndHelpMenu(menu: android.view.Menu, newLabel: String?) {
    // au téléphone, seule l'icône : le titre de l'écran garde sa place
    if (newLabel != null) menu.add(0, MENU_NEW, 0, newLabel).setIcon(icon(R.drawable.ic_plus))
        .setShowAsAction(if (isPhone) android.view.MenuItem.SHOW_AS_ACTION_ALWAYS else android.view.MenuItem.SHOW_AS_ACTION_ALWAYS or android.view.MenuItem.SHOW_AS_ACTION_WITH_TEXT)
    menu.add(0, MENU_HELP, 1, "Aide").setIcon(icon(R.drawable.ic_help)).setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
}

/** Fenêtre d'aide : une ligne par conseil. */
fun android.app.Activity.showHelp(title: String, lines: List<String>) {
    android.app.AlertDialog.Builder(this).setTitle(title)
        .setMessage(lines.joinToString("\n\n") { "• $it" })
        .setPositiveButton("OK", null).show()
}
