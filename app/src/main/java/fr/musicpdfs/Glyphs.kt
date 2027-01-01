package fr.musicpdfs

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ReplacementSpan
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckedTextView
import android.widget.TextView

/**
 * Les symboles écrits dans les textes (📚, 🗑, ▶…) s'affichent avec les icônes de l'application, partout
 * pareil et quel que soit l'appareil. Le texte lui-même ne change pas : seul le dessin est remplacé.
 */
object Glyphs {
    private const val GREEN = 0xFF4ADE80.toInt()
    private const val AMBER = 0xFFFFC107.toInt()
    private const val ORANGE = 0xFFFB923C.toInt()
    private const val CORAL = 0xFFFF6B60.toInt()
    private const val SKY = 0xFF60A5FA.toInt()
    private const val TEAL = 0xFF2DD4BF.toInt()
    private const val VIOLET = 0xFFC084FC.toInt()

    /** Symbole : icône et couleur (0 = celle du texte). */
    private val MAP: Map<String, Pair<Int, Int>> = mapOf(
        "＋" to (R.drawable.ic_plus to 0), "✕" to (R.drawable.ic_close to 0), "✓" to (R.drawable.ic_check to 0), "✂" to (R.drawable.ic_cut to 0),
        "▶" to (R.drawable.ic_play to 0), "≡" to (R.drawable.ic_drag to 0), "⋮" to (R.drawable.ic_kebab to 0),
        "▾" to (R.drawable.ic_down to 0), "⚙" to (R.drawable.ic_cog to 0),
        "▦" to (R.drawable.ic_grid to 0), "☰" to (R.drawable.ic_rows to 0), "▤" to (R.drawable.ic_groups to 0),
        "⊞" to (R.drawable.ic_unfold to 0), "⊟" to (R.drawable.ic_fold to 0), "⇅" to (R.drawable.ic_swap to 0),
        "↕" to (R.drawable.ic_swap to SKY), "⤒" to (R.drawable.ic_top to SKY), "⤓" to (R.drawable.ic_bottom to SKY),
        "↗" to (R.drawable.ic_open_out to 0), "↶" to (R.drawable.ic_undo to 0), "↷" to (R.drawable.ic_redo to 0), "↩" to (R.drawable.ic_undo to 0), "↺" to (R.drawable.ic_undo to 0),
        "🔍" to (R.drawable.ic_search to 0), "🔎" to (R.drawable.ic_search to 0), "❓" to (R.drawable.ic_help to 0),
        "✎" to (R.drawable.ic_pencil to AMBER), "✏" to (R.drawable.ic_pencil to AMBER), "📝" to (R.drawable.ic_pencil to AMBER),
        "🗑" to (R.drawable.ic_trash to CORAL), "🔗" to (R.drawable.ic_share to SKY), "👁" to (R.drawable.ic_eye to SKY),
        "📚" to (R.drawable.ic_library to SKY), "🎵" to (R.drawable.ic_music to CORAL), "🎸" to (R.drawable.ic_guitar to SKY), "🔊" to (R.drawable.ic_speaker to TEAL), "📻" to (R.drawable.ic_amp to GREEN),
        "🎤" to (R.drawable.ic_mic to VIOLET), "📅" to (R.drawable.ic_calendar_line to ORANGE), "🗓" to (R.drawable.ic_calendar_line to ORANGE),
        "🕗" to (R.drawable.ic_clock to ORANGE), "⏱" to (R.drawable.ic_timer to ORANGE), "🔔" to (R.drawable.ic_bell to AMBER),
        "💶" to (R.drawable.ic_euro to AMBER), "💳" to (R.drawable.ic_card to TEAL), "👤" to (R.drawable.ic_person to SKY),
        "👥" to (R.drawable.ic_people to SKY), "📇" to (R.drawable.ic_vcard to SKY), "🏛" to (R.drawable.ic_venue to VIOLET), "🏢" to (R.drawable.ic_venue to VIOLET),
        "📞" to (R.drawable.ic_phone to GREEN), "💬" to (R.drawable.ic_message to SKY), "💭" to (R.drawable.ic_messenger to VIOLET),
        "✉" to (R.drawable.ic_mail to AMBER), "📍" to (R.drawable.ic_pin to CORAL), "🌐" to (R.drawable.ic_web to SKY),
        "✅" to (R.drawable.ic_check_circle to GREEN), "⚠" to (R.drawable.ic_alert to AMBER), "❌" to (R.drawable.ic_close_circle to CORAL),
        "⛔" to (R.drawable.ic_cancel to CORAL), "🚫" to (R.drawable.ic_cancel to CORAL), "➖" to (R.drawable.ic_minus to SUB_COLOR),
        "🟢" to (R.drawable.ic_circle to GREEN), "🔵" to (R.drawable.ic_circle to SKY), "🟠" to (R.drawable.ic_circle to ORANGE), "🔴" to (R.drawable.ic_circle to 0xFFEF4444.toInt()),
        "🏷" to (R.drawable.ic_tag to VIOLET), "🗜" to (R.drawable.ic_compress to TEAL), "📄" to (R.drawable.ic_file to CORAL),
        "📷" to (R.drawable.ic_camera to SKY), "🖼" to (R.drawable.ic_image to SKY), "📁" to (R.drawable.ic_folder to AMBER), "🗂" to (R.drawable.ic_folders to AMBER),
        "💾" to (R.drawable.ic_save to SKY), "📤" to (R.drawable.ic_upload to SKY), "📥" to (R.drawable.ic_download to GREEN),
        "📲" to (R.drawable.ic_send to SKY), "📶" to (R.drawable.ic_signal to GREEN), "📋" to (R.drawable.ic_clipboard to SKY), "📦" to (R.drawable.ic_box to ORANGE),
        "📺" to (R.drawable.ic_tv to TEAL), "🖥" to (R.drawable.ic_monitor to TEAL), "🎬" to (R.drawable.ic_movie to TEAL),
        "🔄" to (R.drawable.ic_rotate to SKY), "↻" to (R.drawable.ic_refresh to 0), "🔁" to (R.drawable.ic_repeat to SKY), "🩺" to (R.drawable.ic_checkup to GREEN), "⬛" to (R.drawable.ic_square to 0xFF6B7280.toInt()),
        "💡" to (R.drawable.ic_bulb_line to AMBER), "🎛" to (R.drawable.ic_sliders to SKY), "🎨" to (R.drawable.ic_palette to VIOLET), "⚡" to (R.drawable.ic_flash to AMBER),
        "🌈" to (R.drawable.ic_rainbow to VIOLET), "🤖" to (R.drawable.ic_robot to TEAL), "🥁" to (R.drawable.ic_metronome to ORANGE), "✨" to (R.drawable.ic_sparkle to AMBER),
        "☀" to (R.drawable.ic_sun to AMBER), "🌙" to (R.drawable.ic_moon to SKY), "🔒" to (R.drawable.ic_lock to AMBER), "🔓" to (R.drawable.ic_unlock to GREEN),
        "⏮" to (R.drawable.ic_previous to 0), "⏭" to (R.drawable.ic_next to 0), "⏯" to (R.drawable.ic_play_pause to 0), "⏹" to (R.drawable.ic_stop to 0)
    )

    /** À poser sur un texte dont les symboles sont ceux de l'utilisateur (icônes des tags) : ils restent tels quels. */
    class Keep

    /** [text] avec les symboles connus dessinés en icônes. [mono] : toutes de la couleur du texte. */
    fun of(ctx: Context, text: CharSequence?, mono: Boolean = false): CharSequence? {
        if (text == null || text.none { it.code >= 0x203A }) return text
        var out: SpannableString? = null
        var i = 0
        while (i < text.length) {
            val n = Character.charCount(Character.codePointAt(text, i))
            val hit = if (text[i].code < 0x203A) null else MAP[text.subSequence(i, i + n).toString()]
            var end = i + n
            if (hit != null) {
                if (end < text.length && text[end] == '\uFE0F') end++
                val kept = (text as? Spanned)?.getSpans(i, end, Keep::class.java)?.isNotEmpty() == true
                val done = (text as? Spanned)?.getSpans(i, end, GlyphSpan::class.java)?.isNotEmpty() == true
                if (!kept && !done) {
                    val s = out ?: SpannableString(text).also { out = it }
                    s.setSpan(GlyphSpan(ctx.getDrawable(hit.first)!!.mutate(), if (mono) 0 else hit.second), i, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            i = end
        }
        return out ?: text
    }

    /** Les listes et messages des fenêtres d'Android prennent aussi les icônes. À appeler au début de chaque écran. */
    fun install(a: android.app.Activity) {
        val inflater = a.layoutInflater
        if (inflater.factory2 != null || inflater.factory != null) return
        inflater.factory2 = object : LayoutInflater.Factory2 {
            override fun onCreateView(parent: View?, name: String, c: Context, attrs: AttributeSet) = onCreateView(name, c, attrs)
            override fun onCreateView(name: String, c: Context, attrs: AttributeSet): View? = when (name) {
                "TextView" -> IconText(c, attrs)
                "CheckedTextView" -> IconCheckedText(c, attrs)
                else -> null
            }
        }
    }
}

/** Icône dans une ligne de texte, un peu plus haute que les lettres et centrée sur elles. */
private class GlyphSpan(private val icon: Drawable, private val color: Int) : ReplacementSpan() {
    private fun side(p: Paint) = (p.textSize * 1.25f + 0.5f).toInt()
    override fun getSize(p: Paint, t: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.let { p.getFontMetricsInt(it) }
        return side(p)
    }
    override fun draw(c: Canvas, t: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
        val s = side(p)
        val mid = y + (p.ascent() + p.descent()) / 2f
        icon.setTint(if (color == 0) p.color else color)
        icon.alpha = p.alpha
        icon.setBounds(0, 0, s, s)
        c.save(); c.translate(x, mid - s / 2f); icon.draw(c); c.restore()
    }
}

/** Texte dont les symboles sont dessinés avec les icônes de l'application. */
class IconText : TextView {
    constructor(c: Context) : super(c)
    constructor(c: Context, a: AttributeSet?) : super(c, a)
    override fun setText(t: CharSequence?, type: BufferType?) = super.setText(Glyphs.of(context, t), type)
}

class IconCheckedText(c: Context, a: AttributeSet?) : CheckedTextView(c, a) {
    override fun setText(t: CharSequence?, type: BufferType?) = super.setText(Glyphs.of(context, t), type)
}

/** Bouton : sur fond rouge ([mono]), les icônes sont blanches comme le texte. */
class IconTextButton(c: Context, private val mono: Boolean) : Button(c) {
    override fun setText(t: CharSequence?, type: BufferType?) = super.setText(Glyphs.of(context, t, mono), type)
}
