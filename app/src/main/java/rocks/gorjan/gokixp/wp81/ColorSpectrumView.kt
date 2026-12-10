package rocks.gorjan.gokixp.wp81

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View

/**
 * Any colour at all: a square of saturation across and brightness down, and a strip of
 * hues under it.
 *
 * For when none of the twenty accents is the one. Drawn flat - no rounded corners, no
 * shadow - so it sits on the page the way the swatches above it do.
 */
@SuppressLint("ViewConstructor")
class ColorSpectrumView(context: Context) : View(context) {

    /** Fired as the finger moves, with the colour under it. */
    var onColorChanged: ((Int) -> Unit)? = null

    private val hsv = floatArrayOf(0f, 1f, 1f)

    /** The colour picked now, fully opaque. */
    val color: Int get() = Color.HSVToColor(hsv)

    fun setColor(c: Int) {
        Color.colorToHSV(c, hsv)
        squareShader = null
        invalidate()
    }

    private val density = resources.displayMetrics.density
    private val gap = 14 * density
    private val hueHeight = 36 * density
    private val ring = 3 * density

    private val square = RectF()
    private val hueBar = RectF()
    private var squareShader: Shader? = null
    private var hueShader: Shader? = null

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val markPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = ring
    }

    /** Which part the finger came down on, and keeps for the whole drag. */
    private var dragging = NONE

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // A share of the width on a phone; on a wide screen that share is most of the
        // screen's height and pushed the hue bar and "use this color" off the bottom, so
        // it stops at a third of the screen's height.
        val squareHeight = minOf(w * 0.62f, resources.displayMetrics.heightPixels * 0.3f)
        setMeasuredDimension(w, (squareHeight + gap + hueHeight).toInt())
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        square.set(0f, 0f, w.toFloat(), h - gap - hueHeight)
        hueBar.set(0f, h - hueHeight, w.toFloat(), h.toFloat())
        squareShader = null
        hueShader = null
    }

    override fun onDraw(canvas: Canvas) {
        if (square.width() <= 0f) return

        val shader = squareShader ?: ComposeShader(
            LinearGradient(square.left, 0f, square.right, 0f,
                Color.WHITE, Color.HSVToColor(floatArrayOf(hsv[0], 1f, 1f)), Shader.TileMode.CLAMP),
            LinearGradient(0f, square.top, 0f, square.bottom,
                Color.TRANSPARENT, Color.BLACK, Shader.TileMode.CLAMP),
            PorterDuff.Mode.SRC_OVER
        ).also { squareShader = it }
        fillPaint.shader = shader
        canvas.drawRect(square, fillPaint)

        val hues = hueShader ?: LinearGradient(
            hueBar.left, 0f, hueBar.right, 0f,
            IntArray(7) { Color.HSVToColor(floatArrayOf(it * 60f % 360f, 1f, 1f)) }
                .also { it[6] = Color.RED },
            null, Shader.TileMode.CLAMP
        ).also { hueShader = it }
        fillPaint.shader = hues
        canvas.drawRect(hueBar, fillPaint)
        fillPaint.shader = null

        // Where the finger is: a ring on the square, a bar on the strip. White with a black
        // edge, which reads on any colour either part can show.
        val sx = square.left + hsv[1] * square.width()
        val sy = square.top + (1f - hsv[2]) * square.height()
        drawMark(canvas) { canvas.drawCircle(sx, sy, 10 * density, it) }
        val hx = hueBar.left + hsv[0] / 360f * hueBar.width()
        drawMark(canvas) {
            canvas.drawRect(hx - 4 * density, hueBar.top, hx + 4 * density, hueBar.bottom, it)
        }
    }

    private inline fun drawMark(canvas: Canvas, shape: (Paint) -> Unit) {
        markPaint.color = Color.BLACK
        markPaint.strokeWidth = ring + 2 * density
        shape(markPaint)
        markPaint.color = Color.WHITE
        markPaint.strokeWidth = ring
        shape(markPaint)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragging = when {
                    event.y <= square.bottom + gap / 2 -> SQUARE
                    else -> HUE
                }
                // A drag across the square is a choice, not a scroll of the page under it.
                parent?.requestDisallowInterceptTouchEvent(true)
                apply(event.x, event.y)
            }
            MotionEvent.ACTION_MOVE -> apply(event.x, event.y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragging = NONE
                parent?.requestDisallowInterceptTouchEvent(false)
            }
        }
        return true
    }

    private fun apply(x: Float, y: Float) {
        when (dragging) {
            SQUARE -> {
                hsv[1] = ((x - square.left) / square.width()).coerceIn(0f, 1f)
                hsv[2] = 1f - ((y - square.top) / square.height()).coerceIn(0f, 1f)
            }
            HUE -> {
                hsv[0] = ((x - hueBar.left) / hueBar.width()).coerceIn(0f, 1f) * 359.9f
                squareShader = null
            }
            else -> return
        }
        invalidate()
        onColorChanged?.invoke(color)
    }

    private companion object {
        const val NONE = 0
        const val SQUARE = 1
        const val HUE = 2
    }
}
