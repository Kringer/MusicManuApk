package fr.musicpdfs

import android.content.Context
import android.view.MotionEvent
import android.widget.GridView

/**
 * Grille dont on réordonne les cases au doigt :
 * appui long sur une case pour la saisir, puis glisser ; elle prend la place de la case survolée.
 */
class DragGridView(ctx: Context) : GridView(ctx) {
    var onMove: ((from: Int, to: Int) -> Unit)? = null
    var onDrop: (() -> Unit)? = null
    var dragPosition = -1
        private set

    fun startDrag(position: Int) {
        dragPosition = position
        parent?.requestDisallowInterceptTouchEvent(true)
        invalidateViews()
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean =
        if (dragPosition >= 0) true else super.onInterceptTouchEvent(ev)

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (dragPosition < 0) return super.onTouchEvent(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val x = ev.x.toInt(); val y = ev.y.toInt()
                val target = pointToPosition(x, y)
                if (target != INVALID_POSITION && target != dragPosition && target < count) {
                    val from = dragPosition
                    dragPosition = target
                    onMove?.invoke(from, target)
                }
                val edge = height / 7
                val step = context.dp(16)
                if (y < edge) smoothScrollBy(-step, 0)
                else if (y > height - edge) smoothScrollBy(step, 0)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragPosition = -1
                invalidateViews()
                onDrop?.invoke()
            }
        }
        return true
    }
}
