package rocks.gorjan.gokixp.wp81

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator

/**
 * The Action Center's toggle grid, which keeps its tiles rather than rebuilding them.
 *
 * Every tile is added once and stays a child. [arrange] says which slot each one takes
 * (or none, for hidden); only what actually changes is animated - a tile that moved slides
 * from where it was, one that appears fades in, one that goes fades out - and everything
 * else stays exactly where it is.
 */
class ToggleGrid(context: Context) : ViewGroup(context) {

    var columns = 4
    var gapPx = 0
    var tileHeightPx = 0

    /** Slot per child; -1 = not shown. */
    private val slots = HashMap<View, Int>()
    private val oldPos = HashMap<View, Pair<Int, Int>>()
    private var animateNext = false

    fun addTile(v: View) {
        if (v.parent === this) return
        (v.parent as? ViewGroup)?.removeView(v)
        slots[v] = -1
        v.visibility = GONE
        addView(v)
    }

    /**
     * Places [order] in slots 0, 1, 2... and hides every other tile. [alphaOf] is each shown
     * tile's resting alpha (dimmed while hidden-in-edit-mode). Animated unless [animate] is false.
     */
    fun arrange(order: List<View>, alphaOf: (View) -> Float, animate: Boolean) {
        oldPos.clear()
        val wasShown = HashSet<View>()
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == VISIBLE && (slots[v] ?: -1) >= 0) {
                // Where it is on screen now, mid-slide included, so the next slide starts there.
                oldPos[v] = (v.left + v.translationX).toInt() to (v.top + v.translationY).toInt()
                wasShown += v
            }
        }
        val newSlots = HashMap<View, Int>()
        order.forEachIndexed { i, v -> newSlots[v] = i }
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val slot = newSlots[v] ?: -1
            slots[v] = slot
            v.animate().cancel()
            // A slide cut short must not leave the tile stuck part-way: the layout below
            // starts any new slide from where it was ([oldPos]).
            if (slot >= 0) {
                v.translationX = 0f
                v.translationY = 0f
            }
            if (slot >= 0) {
                val target = alphaOf(v)
                if (v.visibility != VISIBLE) {
                    v.visibility = VISIBLE
                    v.translationX = 0f
                    v.translationY = 0f
                    if (animate) {
                        v.alpha = 0f
                        v.animate().alpha(target).setDuration(FADE_MS).start()
                    } else v.alpha = target
                } else if (animate && v.alpha != target) {
                    v.animate().alpha(target).setDuration(FADE_MS).start()
                } else v.alpha = target
            } else if (v.visibility == VISIBLE) {
                if (animate) {
                    v.animate().alpha(0f).setDuration(FADE_MS)
                        .withEndAction { if ((slots[v] ?: -1) < 0) v.visibility = GONE }.start()
                } else v.visibility = GONE
            }
        }
        animateNext = animate
        requestLayout()
    }

    private fun rows(): Int {
        val shown = slots.values.count { it >= 0 }
        return (shown + columns - 1) / columns
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val cellW = (w - gapPx * (columns - 1)) / columns
        for (i in 0 until childCount) {
            getChildAt(i).measure(
                MeasureSpec.makeMeasureSpec(cellW, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(tileHeightPx, MeasureSpec.EXACTLY))
        }
        val r = rows()
        setMeasuredDimension(w, if (r == 0) 0 else r * tileHeightPx + (r - 1) * gapPx)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val cellW = (r - l - gapPx * (columns - 1)) / columns
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            val slot = slots[v] ?: -1
            if (slot < 0) {
                // Fading out: stays where it was until it is gone.
                continue
            }
            val x = (slot % columns) * (cellW + gapPx)
            val y = (slot / columns) * (tileHeightPx + gapPx)
            v.layout(x, y, x + cellW, y + tileHeightPx)
            val from = oldPos[v]
            if (from != null && (from.first != x || from.second != y) && animateNext) {
                // Moved: start where it was and slide to the new slot.
                v.translationX = (from.first - x).toFloat()
                v.translationY = (from.second - y).toFloat()
                v.animate().translationX(0f).translationY(0f).setDuration(MOVE_MS)
                    .setInterpolator(DecelerateInterpolator(1.6f)).start()
            } else if (from != null) {
                v.translationX = 0f
                v.translationY = 0f
            }
        }
        oldPos.clear()
        animateNext = false
    }

    private companion object {
        const val FADE_MS = 180L
        const val MOVE_MS = 240L
    }
}
