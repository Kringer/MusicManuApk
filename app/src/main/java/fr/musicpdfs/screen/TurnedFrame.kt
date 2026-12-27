package fr.musicpdfs.screen

import android.content.Context
import android.view.View.MeasureSpec.EXACTLY
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * Contenu tourné par l'application elle-même : un boîtier Android TV ignore souvent le sens demandé au système.
 * Le contenu est mis en page aux dimensions tournées (en portrait, le texte dispose de toute la hauteur).
 */
class TurnedFrame(ctx: Context) : ViewGroup(ctx) {
    val stage = FrameLayout(ctx).also { addView(it) }

    /** Sens voulu, en quarts de tour : 0 paysage, 1 portrait, 2 et 3 les mêmes à l'envers ; null : tel que l'appareil le donne. */
    var turn: Int? = 0
        set(v) { field = v; requestLayout() }

    /** Quarts de tour à faire : si l'écran n'est pas déjà dans la forme voulue, on le tourne. */
    private fun quarters(w: Int, h: Int): Int = turn?.let { t -> (t and 2) + (if ((t % 2 == 1) != (h > w)) 1 else 0) } ?: 0

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec); val h = MeasureSpec.getSize(hSpec)
        val side = quarters(w, h) % 2 == 1
        stage.measure(MeasureSpec.makeMeasureSpec(if (side) h else w, EXACTLY), MeasureSpec.makeMeasureSpec(if (side) w else h, EXACTLY))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t
        val x = (w - stage.measuredWidth) / 2; val y = (h - stage.measuredHeight) / 2
        stage.layout(x, y, x + stage.measuredWidth, y + stage.measuredHeight)
        stage.pivotX = stage.measuredWidth / 2f; stage.pivotY = stage.measuredHeight / 2f
        stage.rotation = quarters(w, h) * 90f
    }
}
