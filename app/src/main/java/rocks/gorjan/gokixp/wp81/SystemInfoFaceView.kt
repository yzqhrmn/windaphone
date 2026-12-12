package rocks.gorjan.gokixp.wp81

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.View
import androidx.core.content.res.ResourcesCompat
import rocks.gorjan.gokixp.R
import java.util.Locale

/**
 * The System Info tile's face, in Metro's terms: the tile's own colour, white type, no
 * boxes and no graphs. Each reading is a lowercase name, a big light figure and, where
 * there is room, a second line, laid straight onto the tile with space as the only divider.
 *
 * A 1x1 has room for one reading (CPU); a one-row strip lays them side by side; anything
 * two rows deep gets a 2x2 grid of CPU, RAM, temperature and storage.
 *
 * Takes its own readings every [SystemInfo.SAMPLE_MS] while on screen, so the figures
 * stay current; the launcher's slower tick only says whether to show it.
 */
@SuppressLint("ViewConstructor")
class SystemInfoFaceView(
    context: Context,
    private var palette: WP81Palette
) : View(context) {

    private var reading: SystemInfo.Reading? = null

    /** One cell of the wall, in pixels, which is what says how much a tile has room for. */
    var cell: Int = 0
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    private val light = ResourcesCompat.getFont(context, R.font.segoeui_light)
    private val regular = ResourcesCompat.getFont(context, R.font.segoeui_regular)

    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = regular }
    private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = light }
    private val unitPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = light }
    private val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = regular }

    private val box = RectF()

    private val tick = object : Runnable {
        override fun run() {
            if (!isShown) return
            setReading(SystemInfo.sample(context))
            postDelayed(this, SystemInfo.SAMPLE_MS)
        }
    }

    fun setReading(reading: SystemInfo.Reading?) {
        if (reading == this.reading) return
        this.reading = reading
        invalidate()
    }

    fun applyPalette(p: WP81Palette) {
        palette = p
        invalidate()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        restartTick()
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        restartTick()
    }

    override fun onWindowVisibilityChanged(visibility: Int) {
        super.onWindowVisibilityChanged(visibility)
        restartTick()
    }

    private fun restartTick() {
        removeCallbacks(tick)
        if (isAttachedToWindow && isShown) post(tick)
    }

    // ------------------------------------------------------------------ the readings

    private enum class Metric(val label: String) {
        CPU("cpu"), RAM("ram"), TEMP("temperature"), STORAGE("storage")
    }

    private fun value(m: Metric, r: SystemInfo.Reading): Pair<String, String> = when (m) {
        Metric.CPU -> "${r.cpuPercent}" to "%"
        Metric.RAM -> gb(r.ramUsed) to "GB"
        Metric.TEMP -> (r.tempC?.let { "%.0f".format(Locale.US, it) } ?: "–") to "°C"
        Metric.STORAGE -> "${r.storagePercent}" to "%"
    }

    private fun subline(m: Metric, r: SystemInfo.Reading): String? = when (m) {
        Metric.CPU -> if (r.cpuGhz > 0f) "%.1f GHz".format(Locale.US, r.cpuGhz) else null
        Metric.RAM -> "of ${gb(r.ramTotal)} GB"
        Metric.TEMP -> r.batteryTempC?.let { "battery %.0f°C".format(Locale.US, it) }
        Metric.STORAGE -> "${gb(r.storageUsed, 0)} of ${gb(r.storageTotal, 0)} GB"
    }

    private fun gb(bytes: Long, decimals: Int = 1) =
        "%.${decimals}f".format(Locale.US, bytes / 1_073_741_824f)

    /** White, or dark on an accent too light for white. See WP81Palette.onAccent. */
    private var ink = Color.WHITE

    override fun onDraw(canvas: Canvas) {
        val r = reading ?: return
        if (width == 0 || height == 0) return

        ink = palette.onAccent()
        labelPaint.color = withAlpha(ink, SUBTLE_ALPHA)
        subPaint.color = withAlpha(ink, SUBTLE_ALPHA)
        valuePaint.color = ink
        unitPaint.color = withAlpha(ink, SUBTLE_ALPHA)

        val pad = dp(10f)
        val gap = dp(14f)
        val left = pad
        val top = pad
        val right = width - pad
        // The foot belongs to the tile's own name, which is drawn over this view.
        val bottom = height - paddingBottom - (if (paddingBottom > 0) 0f else pad)
        if (right <= left || bottom <= top) return

        val c = if (cell > 0) cell.toFloat() else minOf(width, height).toFloat()
        val small = width < 1.6f * c
        val wide = width >= 3f * c
        val rows = if (!small && height >= 1.6f * c) 2 else 1
        val cols = when {
            small -> 1
            rows == 1 -> if (wide) 4 else 2
            else -> 2
        }
        val cw = (right - left - gap * (cols - 1)) / cols
        val ch = (bottom - top - gap * (rows - 1)) / rows

        Metric.values().take(rows * cols).forEachIndexed { i, m ->
            val x = left + (i % cols) * (cw + gap)
            val y = top + (i / cols) * (ch + gap)
            box.set(x, y, x + cw, y + ch)
            drawReading(canvas, m, r, box)
        }
    }

    private fun drawReading(canvas: Canvas, m: Metric, r: SystemInfo.Reading, b: RectF) {
        val room = b.width()

        // The name, lowercase, as Metro labels its parts.
        labelPaint.textSize = (b.height() * 0.17f).coerceIn(sp(11f), sp(17f))
        fitWidth(labelPaint, m.label, room)
        var y = b.top + labelPaint.textSize
        canvas.drawText(m.label, b.left, y, labelPaint)

        // The figure, as big as the space allows, unit beside it.
        val (figure, unit) = value(m, r)
        valuePaint.textSize = (b.height() * 0.46f).coerceIn(sp(18f), sp(60f))
        unitPaint.textSize = valuePaint.textSize * 0.42f
        val need = valuePaint.measureText(figure) + dp(4f) + unitPaint.measureText(unit)
        if (need > room) {
            val k = room / need
            valuePaint.textSize *= k
            unitPaint.textSize *= k
        }
        y += valuePaint.textSize * 0.9f
        canvas.drawText(figure, b.left, y, valuePaint)
        canvas.drawText(unit, b.left + valuePaint.measureText(figure) + dp(4f), y, unitPaint)

        // The second line, when there is room under the figure.
        val sub = subline(m, r) ?: return
        subPaint.textSize = (b.height() * 0.14f).coerceIn(sp(10f), sp(15f))
        fitWidth(subPaint, sub, room)
        if (y + dp(4f) + subPaint.textSize <= b.bottom) {
            canvas.drawText(sub, b.left, y + dp(4f) + subPaint.textSize, subPaint)
        }
    }

    /** Shrinks [paint] until [text] fits across [room]. */
    private fun fitWidth(paint: Paint, text: String, room: Float) {
        val w = paint.measureText(text)
        if (w > room) paint.textSize *= room / w
    }

    private fun withAlpha(color: Int, alpha: Int) =
        Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))

    private fun dp(v: Float) = v * resources.displayMetrics.density

    private fun sp(v: Float) = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    private companion object {
        /** Labels, units and second lines: the tile's ink, held back. */
        const val SUBTLE_ALPHA = 200
    }
}
