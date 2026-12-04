package fr.musicpdfs

import android.content.Context
import android.view.MotionEvent
import android.widget.ListView

/**
 * ListView qui permet de réordonner les lignes au doigt :
 * l'adaptateur appelle startDrag(position) quand on pose le doigt sur la poignée ≡,
 * puis chaque déplacement au-dessus d'une autre ligne appelle onMove(from, to).
 */
class DragListView(ctx: Context) : ListView(ctx) {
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
                val y = ev.y.toInt()
                var target = pointToPosition(width / 2, y)
                if (target == INVALID_POSITION) {
                    if (y < 0) target = firstVisiblePosition
                    else if (y > height) target = lastVisiblePosition
                }
                if (target != INVALID_POSITION && target != dragPosition && target < count) {
                    val from = dragPosition
                    dragPosition = target
                    onMove?.invoke(from, target)
                }
                // Défilement automatique près des bords
                val edge = height / 6
                val step = context.dp(14)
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
