package rocks.gorjan.gokixp.apps.files

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Matrix
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.animation.DecelerateInterpolator
import android.widget.ImageView
import android.widget.OverScroller
import kotlin.math.abs

/**
 * A picture that can be pinched, double-tapped and dragged about.
 *
 * Fits the picture to the view at rest, exactly as FIT_CENTER would. Zoomed in, a drag
 * pans it; once the picture's edge reaches the side of the screen, the drag is handed
 * back to whatever holds this view - the pager - so the same gesture that pans to the
 * edge of a photograph carries on into the next one, the way every phone's gallery does.
 */
@SuppressLint("ClickableViewAccessibility")
class ZoomImageView(context: Context) : ImageView(context) {

    private val drawMatrix = Matrix()
    private val bounds = RectF()
    private val values = FloatArray(9)

    /** The scale at which the picture just fits, which counts as 1x. */
    private var fitScale = 1f
    private var animator: ValueAnimator? = null
    private val scroller = OverScroller(context)

    /** Tapped once, not as the first half of a double tap. */
    var onSingleTap: (() -> Unit)? = null

    init {
        scaleType = ScaleType.MATRIX
    }

    /** How far in, where 1 is fitted to the view. */
    val zoom: Float
        get() {
            drawMatrix.getValues(values)
            return if (fitScale > 0f) values[Matrix.MSCALE_X] / fitScale else 1f
        }

    val isZoomed: Boolean get() = zoom > 1.01f

    fun resetZoom() {
        stopMotion()
        fit()
    }

    override fun setImageDrawable(drawable: Drawable?) {
        // The full picture arriving over its thumbnail keeps whatever zoom and place the
        // user had already reached on the thumbnail, rather than jumping back out.
        val keep = if (isZoomed && getDrawable() != null) placeNow() else null
        super.setImageDrawable(drawable)
        fit()
        if (keep != null) restorePlace(keep)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        fit()
    }

    // ------------------------------------------------------------------ layout

    private fun fit() {
        val d = drawable
        val vw = width.toFloat()
        val vh = height.toFloat()
        drawMatrix.reset()
        if (d == null || vw <= 0f || vh <= 0f || d.intrinsicWidth <= 0 || d.intrinsicHeight <= 0) {
            fitScale = 1f
            imageMatrix = drawMatrix
            return
        }
        val dw = d.intrinsicWidth.toFloat()
        val dh = d.intrinsicHeight.toFloat()
        fitScale = minOf(vw / dw, vh / dh)
        drawMatrix.setScale(fitScale, fitScale)
        drawMatrix.postTranslate((vw - dw * fitScale) / 2f, (vh - dh * fitScale) / 2f)
        imageMatrix = drawMatrix
    }

    /** Zoom and the point of the picture (0..1 across each side) under the view's centre. */
    private fun placeNow(): FloatArray {
        val r = mapped() ?: return floatArrayOf(1f, 0.5f, 0.5f)
        val cx = (width / 2f - r.left) / r.width()
        val cy = (height / 2f - r.top) / r.height()
        return floatArrayOf(zoom, cx, cy)
    }

    private fun restorePlace(p: FloatArray) {
        val r0 = mapped() ?: return
        drawMatrix.postScale(p[0], p[0], r0.centerX(), r0.centerY())
        val r = mapped() ?: return
        drawMatrix.postTranslate(width / 2f - (r.left + p[1] * r.width()), height / 2f - (r.top + p[2] * r.height()))
        settle()
    }

    private fun mapped(): RectF? {
        val d = drawable ?: return null
        bounds.set(0f, 0f, d.intrinsicWidth.toFloat(), d.intrinsicHeight.toFloat())
        drawMatrix.mapRect(bounds)
        return bounds
    }

    /** Keeps the picture centred where it is narrower than the view and gapless where wider. */
    private fun settle() {
        val r = mapped() ?: return
        val dx = when {
            r.width() <= width -> width / 2f - r.centerX()
            r.left > 0f -> -r.left
            r.right < width -> width - r.right
            else -> 0f
        }
        val dy = when {
            r.height() <= height -> height / 2f - r.centerY()
            r.top > 0f -> -r.top
            r.bottom < height -> height - r.bottom
            else -> 0f
        }
        drawMatrix.postTranslate(dx, dy)
        imageMatrix = drawMatrix
    }

    private fun scaleBy(factor: Float, fx: Float, fy: Float) {
        val target = (zoom * factor).coerceIn(MIN_ZOOM, MAX_ZOOM)
        val f = target / zoom
        drawMatrix.postScale(f, f, fx, fy)
        settle()
    }

    /** Whether the picture can still move further in the direction a finger drags by [dx]. */
    private fun canPan(dx: Float): Boolean {
        val r = mapped() ?: return false
        if (r.width() <= width + 1f) return false
        return if (dx > 0f) r.left < -0.5f else r.right > width + 0.5f
    }

    private fun animateZoomTo(target: Float, fx: Float, fy: Float) {
        stopMotion()
        val start = zoom
        animator = ValueAnimator.ofFloat(start, target).apply {
            duration = ZOOM_MS
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                val want = it.animatedValue as Float
                val f = want / zoom
                drawMatrix.postScale(f, f, fx, fy)
                settle()
            }
            start()
        }
    }

    private fun stopMotion() {
        animator?.cancel()
        animator = null
        scroller.forceFinished(true)
    }

    override fun computeScroll() {
        if (!scroller.isFinished && scroller.computeScrollOffset()) {
            val r = mapped() ?: return
            // The scroller runs in "where the picture's left/top edge is" coordinates.
            drawMatrix.postTranslate(scroller.currX - r.left, scroller.currY - r.top)
            settle()
            postInvalidateOnAnimation()
        }
    }

    // ------------------------------------------------------------------ touch

    private val scaleDetector = ScaleGestureDetector(context,
        object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
                stopMotion()
                parent?.requestDisallowInterceptTouchEvent(true)
                return true
            }

            override fun onScale(detector: ScaleGestureDetector): Boolean {
                scaleBy(detector.scaleFactor, detector.focusX, detector.focusY)
                return true
            }
        }).apply { isQuickScaleEnabled = true }

    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean {
            stopMotion()
            return true
        }

        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onSingleTap?.invoke()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (isZoomed) animateZoomTo(1f, e.x, e.y)
            else animateZoomTo(DOUBLE_TAP_ZOOM, e.x, e.y)
            return true
        }

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!isZoomed || scaleDetector.isInProgress) return false
            // Mostly sideways, and already at the edge that way: let the pager take it.
            if (abs(distanceX) > abs(distanceY) && !canPan(-distanceX)) {
                parent?.requestDisallowInterceptTouchEvent(false)
                return false
            }
            drawMatrix.postTranslate(-distanceX, -distanceY)
            settle()
            return true
        }

        override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
            if (!isZoomed || scaleDetector.isInProgress) return false
            val r = mapped() ?: return false
            // Along a side where the picture is narrower than the view it stays put.
            val wide = r.width() > width
            val tall = r.height() > height
            val minX = if (wide) (width - r.width()).toInt() else r.left.toInt()
            val maxX = if (wide) 0 else r.left.toInt()
            val minY = if (tall) (height - r.height()).toInt() else r.top.toInt()
            val maxY = if (tall) 0 else r.top.toInt()
            scroller.fling(
                r.left.toInt(), r.top.toInt(),
                if (wide) velocityX.toInt() else 0, if (tall) velocityY.toInt() else 0,
                minX, maxX, minY, maxY
            )
            postInvalidateOnAnimation()
            return true
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            // Zoomed in, the drag belongs to the picture until it reaches an edge (see
            // onScroll). At rest, the pager is free to take a sideways drag.
            MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(isZoomed)
            MotionEvent.ACTION_POINTER_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
        }
        scaleDetector.onTouchEvent(event)
        gestures.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            // Pinched out past the fit: spring back to it.
            if (zoom < 1f) animateZoomTo(1f, width / 2f, height / 2f)
        }
        return true
    }

    private companion object {
        private const val MIN_ZOOM = 0.75f
        private const val MAX_ZOOM = 6f
        private const val DOUBLE_TAP_ZOOM = 2.5f
        private const val ZOOM_MS = 220L
    }
}
