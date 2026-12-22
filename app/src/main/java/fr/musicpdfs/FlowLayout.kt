package fr.musicpdfs

import android.content.Context
import android.view.View
import android.view.ViewGroup

/**
 * Range ses enfants les uns après les autres et passe à la ligne quand la largeur est pleine
 * (pastilles des lumières dans le lecteur). Chaque ligne est centrée.
 */
class FlowLayout(ctx: Context) : ViewGroup(ctx) {
    companion object {
        /** Découpe des largeurs [widths] en lignes de largeur ≤ [maxW] (au moins un élément par ligne) : indices de chaque ligne. */
        fun breakLines(widths: List<Int>, maxW: Int, gap: Int): List<List<Int>> {
            val lines = ArrayList<List<Int>>()
            var cur = ArrayList<Int>(); var lineW = 0
            widths.forEachIndexed { i, w ->
                if (cur.isNotEmpty() && lineW + gap + w > maxW) { lines.add(cur); cur = ArrayList(); lineW = 0 }
                lineW += (if (cur.isNotEmpty()) gap else 0) + w
                cur.add(i)
            }
            if (cur.isNotEmpty()) lines.add(cur)
            return lines
        }
    }

    var hGap = ctx.dp(6)
    var vGap = ctx.dp(8)

    private fun visibleChildren() = (0 until childCount).map { getChildAt(it) }.filter { it.visibility != View.GONE }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val unbounded = MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED
        val maxW = if (unbounded) Int.MAX_VALUE / 2 else MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight
        val kids = visibleChildren()
        // chaque enfant garde la taille demandée dans ses LayoutParams (ex. 56 × 56 dp), sinon sa taille naturelle
        val wSpec = if (unbounded) MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED) else MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST)
        val hSpec = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        kids.forEach { measureChild(it, wSpec, hSpec) }
        val lines = breakLines(kids.map { it.measuredWidth }, maxW, hGap)
        val widest = lines.maxOfOrNull { l -> l.sumOf { kids[it].measuredWidth } + hGap * (l.size - 1) } ?: 0
        val totalH = lines.sumOf { l -> l.maxOf { kids[it].measuredHeight } } + vGap * maxOf(0, lines.size - 1)
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(widthMeasureSpec)
            else widest + paddingLeft + paddingRight
        setMeasuredDimension(w, resolveSize(totalH + paddingTop + paddingBottom, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val maxW = r - l - paddingLeft - paddingRight
        val kids = visibleChildren()
        var y = paddingTop
        // chaque ligne est centrée
        for (line in breakLines(kids.map { it.measuredWidth }, maxW, hGap)) {
            val w = line.sumOf { kids[it].measuredWidth } + hGap * (line.size - 1)
            var x = paddingLeft + maxOf(0, (maxW - w) / 2)
            for (i in line) {
                val c = kids[i]
                c.layout(x, y, x + c.measuredWidth, y + c.measuredHeight)
                x += c.measuredWidth + hGap
            }
            y += line.maxOf { kids[it].measuredHeight } + vGap
        }
    }
}
