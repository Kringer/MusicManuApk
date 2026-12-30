package fr.musicpdfs

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.widget.EditText
import android.widget.GridLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Tags : création / modification (Réglages) et attribution aux documents (Bibliothèque). */
object Tags {
    /** Icônes proposées (emojis, affichés par Android sans rien télécharger). */
    val ICONS = listOf(
        "@pdf", "@paroles", "@accordage", "@desaccordage",
        "🎤", "🎸", "🥁", "🎹", "🎺", "🎷", "🎻", "🎧", "🔊", "📢", "🎵", "🎶",
        "⭐", "❤", "🔥", "⚡", "💀", "👑", "🎉", "🍺", "🎃", "🎄", "🌙", "☀",
        "🎬", "📌", "✅", "❗", "🆕", "💃", "🐔", "🚀", "🌍", "🏠", "🎼", "🔔",
        "💡", "🎯", "🔴", "🔵", "⚫", "⚪"
    )

    /** Icônes dessinées par l'application (pas d'emoji équivalent). */
    val CUSTOM_LABELS = mapOf(
        "@pdf" to "PDF", "@paroles" to "Paroles",
        "@accordage" to "Accordage", "@desaccordage" to "Désaccordage"
    )

    /** Icône seule, prête à afficher dans un texte (emoji ou icône dessinée). */
    fun iconText(ctx: android.content.Context, icon: String, sizePx: Int): CharSequence {
        if (!icon.startsWith("@")) return icon
        val sp = android.text.SpannableString(" ")
        val d = TagIconDrawable(icon).apply { setBounds(0, 0, sizePx, sizePx) }
        sp.setSpan(android.text.style.ImageSpan(d, android.text.style.DynamicDrawableSpan.ALIGN_BOTTOM), 0, 1, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return sp
    }

    /** « icône texte » d'un tag, pour une ligne de texte de taille [textSp]. */
    fun text(ctx: android.content.Context, t: Tag, textSp: Float = 16f): CharSequence {
        val size = (textSp * 1.25f * ctx.resources.displayMetrics.scaledDensity).toInt()
        val b = android.text.SpannableStringBuilder()
        if (t.icon.isNotBlank()) {
            b.append(iconText(ctx, t.icon, size))
            b.setSpan(Glyphs.Keep(), 0, b.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) // l'icône choisie reste la sienne
        }
        if (t.icon.isNotBlank() && t.label.isNotBlank()) b.append(" ")
        b.append(t.label)
        return b
    }

    /** Fenêtre de création / modification d'un tag : choix d'une icône et/ou d'un texte. */
    fun edit(a: Activity, tag: Tag?, onDone: () -> Unit) {
        var icon = tag?.icon ?: ""
        val preview = a.titleText(22f).apply { gravity = Gravity.CENTER; setPadding(0, a.dp(4), 0, a.dp(8)) }
        val label = EditText(a).apply {
            hint = "Texte (facultatif), ex : Rock, Slow, Rappel…"
            setText(tag?.label ?: "")
            setSingleLine()
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        }
        fun refresh() {
            val l = label.text.toString().trim()
            preview.text = if (icon.isEmpty() && l.isEmpty()) "(choisissez une icône et/ou un texte)"
                else android.text.SpannableStringBuilder("Aperçu : ").append(text(a, Tag("", icon, l), 22f))
        }
        label.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, af: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = refresh()
        })
        val cells = ArrayList<TextView>()
        val grid = GridLayout(a).apply { columnCount = 6 }
        fun paint() = cells.forEachIndexed { i, c ->
            val v = if (i == 0) "" else ICONS[i - 1]
            c.background = if (v == icon) a.roundRect(RED_TINT, RED, 8, 2) else a.roundRect(0xFF222222.toInt(), 0xFF3A3A3A.toInt(), 8, 1)
        }
        (listOf("∅") + ICONS).forEachIndexed { i, ic ->
            val cell = TextView(a).apply {
                text = if (i == 0) ic else iconText(a, ic, a.dp(30))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
                setTextColor(TEXT_COLOR)
                gravity = Gravity.CENTER
                setOnClickListener {
                    icon = if (i == 0) "" else ic; paint(); refresh()
                    // Icône dessinée : propose son nom comme texte si le champ est vide
                    CUSTOM_LABELS[ic]?.let { if (label.text.isBlank()) label.setText(it) }
                }
            }
            cells.add(cell)
            grid.addView(cell, GridLayout.LayoutParams().apply {
                width = a.dp(46); height = a.dp(46); setMargins(a.dp(3), a.dp(3), a.dp(3), a.dp(3))
            })
        }
        paint(); refresh()
        val content = LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(a.dp(18), a.dp(8), a.dp(18), 0)
            addView(preview)
            addView(label)
            addView(a.smallHint("Icône (∅ = pas d'icône) :").apply { gravity = Gravity.START })
            addView(android.widget.HorizontalScrollView(a).apply { addView(grid) })
        }
        AlertDialog.Builder(a)
            .setTitle(if (tag == null) "Nouveau tag" else "Modifier le tag")
            .setView(android.widget.ScrollView(a).apply { addView(content) })
            .setPositiveButton("OK") { _, _ ->
                val l = label.text.toString().trim()
                if (icon.isEmpty() && l.isEmpty()) { a.toast("Il faut une icône ou un texte."); return@setPositiveButton }
                val t = tag ?: Tag(Store.newId(), "", "")
                t.icon = icon; t.label = l
                Store.saveTag(t)
                onDone()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    /** Aucun tag encore créé : proposer d'aller dans les Réglages. */
    private fun noTags(a: Activity): Boolean {
        if (Store.tags.isNotEmpty()) return false
        AlertDialog.Builder(a)
            .setMessage("Aucun tag pour l'instant. Créez vos tags dans les Réglages (section « Tags »).")
            .setPositiveButton("Ouvrir les Réglages") { _, _ -> a.startActivity(Intent(a, SettingsActivity::class.java)) }
            .setNegativeButton("Annuler", null)
            .show()
        return true
    }

    /** Choisir les tags d'un document. */
    fun assign(a: Activity, s: Song, onDone: () -> Unit) {
        if (noTags(a)) return
        val current = Store.tagIdsOf(s.id)
        val checked = BooleanArray(Store.tags.size) { Store.tags[it].id in current }
        AlertDialog.Builder(a)
            .setTitle("Tags de « ${s.title} »")
            .setMultiChoiceItems(Store.tags.map { text(a, it) }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("OK") { _, _ ->
                Store.setTags(s.id, Store.tags.filterIndexed { i, _ -> checked[i] }.map { it.id })
                onDone()
            }
            .setNegativeButton("Annuler", null)
            .show()
    }

    /** Ajouter ou retirer des tags sur plusieurs documents à la fois. */
    fun assignMany(a: Activity, songs: List<Song>, onDone: () -> Unit) {
        if (noTags(a)) return
        val checked = BooleanArray(Store.tags.size)
        fun apply(add: Boolean) {
            val chosen = Store.tags.filterIndexed { i, _ -> checked[i] }.map { it.id }
            for (s in songs) {
                val set = LinkedHashSet(Store.tagIdsOf(s.id))
                if (add) set.addAll(chosen) else set.removeAll(chosen.toSet())
                Store.setTags(s.id, set)
            }
            onDone()
        }
        AlertDialog.Builder(a)
            .setTitle("Tags pour ${songs.size} document(s)")
            .setMultiChoiceItems(Store.tags.map { text(a, it) }.toTypedArray(), checked) { _, i, c -> checked[i] = c }
            .setPositiveButton("Ajouter") { _, _ -> apply(true) }
            .setNeutralButton("Retirer") { _, _ -> apply(false) }
            .setNegativeButton("Annuler", null)
            .show()
    }
}

/** Icônes de tags dessinées en code : PDF, paroles, accordage, désaccordage. */
class TagIconDrawable(private val code: String) : android.graphics.drawable.Drawable() {
    private val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        val s = b.width().toFloat()
        val l = b.left.toFloat(); val t = b.top.toFloat()
        when (code) {
            "@pdf", "@paroles" -> {
                // feuille avec coin plié
                val path = android.graphics.Path().apply {
                    moveTo(l + s * 0.18f, t + s * 0.05f); lineTo(l + s * 0.62f, t + s * 0.05f)
                    lineTo(l + s * 0.84f, t + s * 0.27f); lineTo(l + s * 0.84f, t + s * 0.95f)
                    lineTo(l + s * 0.18f, t + s * 0.95f); close()
                }
                p.style = android.graphics.Paint.Style.FILL
                p.color = if (code == "@pdf") RED else 0xFFF5F5F5.toInt()
                c.drawPath(path, p)
                p.color = 0x55000000
                c.drawPath(android.graphics.Path().apply {
                    moveTo(l + s * 0.62f, t + s * 0.05f); lineTo(l + s * 0.62f, t + s * 0.27f); lineTo(l + s * 0.84f, t + s * 0.27f); close()
                }, p)
                if (code == "@pdf") {
                    p.color = 0xFFFFFFFF.toInt(); p.typeface = android.graphics.Typeface.DEFAULT_BOLD
                    p.textAlign = android.graphics.Paint.Align.CENTER; p.textSize = s * 0.27f
                    c.drawText("PDF", l + s * 0.51f, t + s * 0.72f, p)
                } else {
                    // lignes de texte + note de musique
                    p.color = 0xFF616161.toInt()
                    for (k in 0..3) c.drawRect(l + s * 0.28f, t + s * (0.36f + k * 0.13f), l + s * (if (k % 2 == 0) 0.74f else 0.56f), t + s * (0.41f + k * 0.13f), p)
                    p.color = RED
                    c.drawCircle(l + s * 0.66f, t + s * 0.8f, s * 0.07f, p)
                    c.drawRect(l + s * 0.71f, t + s * 0.55f, l + s * 0.74f, t + s * 0.8f, p)
                }
            }
            "@accordage", "@desaccordage" -> {
                // cadran d'accordeur : arc gradué + aiguille
                val tuned = code == "@accordage"
                val cx = l + s / 2f; val cy = t + s * 0.78f; val r = s * 0.42f
                p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = s * 0.08f
                p.strokeCap = android.graphics.Paint.Cap.ROUND
                p.color = 0xFFBDBDBD.toInt()
                c.drawArc(android.graphics.RectF(cx - r, cy - r, cx + r, cy + r), 200f, 140f, false, p)
                p.color = if (tuned) 0xFF43A047.toInt() else 0xFFFB8C00.toInt()
                c.drawArc(android.graphics.RectF(cx - r, cy - r, cx + r, cy + r), 262f, 16f, false, p)
                val angle = Math.toRadians(if (tuned) -90.0 else -140.0)
                p.strokeWidth = s * 0.07f
                p.color = if (tuned) 0xFF43A047.toInt() else 0xFFFB8C00.toInt()
                c.drawLine(cx, cy, cx + (r * 0.95f * Math.cos(angle)).toFloat(), cy + (r * 0.95f * Math.sin(angle)).toFloat(), p)
                p.style = android.graphics.Paint.Style.FILL
                c.drawCircle(cx, cy, s * 0.07f, p)
                // ♭ pour le désaccordage
                if (!tuned) {
                    p.color = 0xFFFFFFFF.toInt(); p.textSize = s * 0.42f; p.typeface = android.graphics.Typeface.DEFAULT_BOLD
                    p.textAlign = android.graphics.Paint.Align.CENTER
                    c.drawText("♭", l + s * 0.8f, t + s * 0.42f, p)
                }
            }
        }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(colorFilter: android.graphics.ColorFilter?) {}
    @Suppress("OVERRIDE_DEPRECATION")
    override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
}
