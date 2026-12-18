package rocks.gorjan.gokixp.wp81

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable

/**
 * Turns an app's full-colour launcher icon into a one-colour Metro mark.
 *
 * The logo is kept; only its colour is taken away. An adaptive icon already separates the
 * two: the background layer is the plate, the foreground is the logo, so the foreground's
 * shape is the mark. A legacy icon has the plate baked in, so the plate is found by
 * flooding inwards from the outline of the artwork across pixels that change colour only
 * gently - which follows flat plates and gradients alike and stops at the logo's edge -
 * and what the flood did not reach is the mark.
 *
 * The result is white with the mark's shape in its alpha, for the caller to tint.
 */
object LogoStylizer {

    private const val SIZE = 192

    /** Least share of the artwork a plate must cover to be treated as one. */
    private const val MIN_PLATE = 0.25f

    /** Least share of the artwork the mark must keep once the plate is gone. */
    private const val MIN_MARK = 0.03f

    fun stylize(icon: Drawable): Bitmap? {
        if (icon is AdaptiveIconDrawable) {
            icon.foreground?.let { fg ->
                render(fg)?.let { px -> extract(px, allowSilhouette = true)?.let { return it } }
            }
        }
        val px = render(icon) ?: return null
        return extract(px, allowSilhouette = icon !is AdaptiveIconDrawable)
    }

    private fun render(d: Drawable): IntArray? = try {
        val bmp = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val old = d.copyBounds()
        d.setBounds(0, 0, SIZE, SIZE)
        d.draw(Canvas(bmp))
        d.bounds = old
        IntArray(SIZE * SIZE).also { bmp.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE); bmp.recycle() }
    } catch (e: Exception) {
        null
    }

    private fun extract(px: IntArray, allowSilhouette: Boolean): Bitmap? {
        val n = SIZE * SIZE
        val opaque = BooleanArray(n) { (px[it] ushr 24) > 128 }
        val opaqueCount = opaque.count { it }
        if (opaqueCount < n * 0.01f) return null

        // Seeds: opaque pixels on the outline of the artwork.
        val plate = BooleanArray(n)
        val queue = IntArray(n)
        var head = 0; var tail = 0
        for (i in 0 until n) {
            if (!opaque[i]) continue
            val x = i % SIZE; val y = i / SIZE
            val edge = x == 0 || y == 0 || x == SIZE - 1 || y == SIZE - 1 ||
                !opaque[i - 1] || !opaque[i + 1] || !opaque[i - SIZE] || !opaque[i + SIZE]
            if (edge) { plate[i] = true; queue[tail++] = i }
        }
        // Flood across gentle colour steps; a logo's edge is a sharp one.
        while (head < tail) {
            val i = queue[head++]
            val x = i % SIZE; val y = i / SIZE
            for (j in intArrayOf(
                if (x > 0) i - 1 else -1, if (x < SIZE - 1) i + 1 else -1,
                if (y > 0) i - SIZE else -1, if (y < SIZE - 1) i + SIZE else -1
            )) {
                if (j < 0 || plate[j] || !opaque[j]) continue
                if (dist(px[i], px[j]) > 24) continue
                // Never onto an edge pixel. Along a curved logo edge the anti-aliased fringe
                // is a chain of in-between colours, each a gentle step from the last, and the
                // flood would walk it from the plate into the logo (McDonald's yellow M on red).
                if (isFringe(px, opaque, j)) continue
                plate[j] = true
                queue[tail++] = j
            }
        }
        val plateCount = tail
        val plateShare = plateCount / opaqueCount.toFloat()

        val out = IntArray(n)
        // Only artwork that fills most of its canvas can be standing on a plate; a logo
        // floating on transparency (most adaptive foregrounds) is the mark as it is, even
        // when it is drawn in several colours.
        val filled = opaqueCount > n * 0.45f
        if (filled && plateShare in MIN_PLATE..0.97f) {
            // Mean plate colour, and how flat it is: a flat plate also gives away the holes
            // inside letters, which the flood from outside could not reach.
            var r = 0L; var g = 0L; var b = 0L
            for (k in 0 until plateCount) {
                val c = px[queue[k]]
                r += (c shr 16) and 0xFF; g += (c shr 8) and 0xFF; b += c and 0xFF
            }
            val mean = (0xFF shl 24) or ((r / plateCount).toInt() shl 16) or
                ((g / plateCount).toInt() shl 8) or (b / plateCount).toInt()
            var spread = 0L
            for (k in 0 until plateCount step 7) spread += dist(px[queue[k]], mean)
            val flat = spread / ((plateCount + 6) / 7).coerceAtLeast(1) < 24

            var mark = 0
            for (i in 0 until n) {
                if (!opaque[i] || plate[i]) continue
                var a = (px[i] ushr 24)
                if (flat) {
                    // Anti-aliased fringe and enclosed holes fade with closeness to the plate.
                    val d = dist(px[i], mean)
                    // Up to a clear step away: long shadows are the plate a shade darker.
                    a = (a * ((d - 60).coerceIn(0, 60) / 60f)).toInt()
                }
                if (a > 0) { out[i] = (a shl 24) or 0xFFFFFF; if (a > 128) mark++ }
            }
            if (mark >= opaqueCount * MIN_MARK) {
                despeckle(out, mark)
                if (!isSlab(out)) return toBitmap(out)
            }
        }
        if (!allowSilhouette) return null
        // No plate: the artwork is the mark itself.
        for (i in 0 until n) {
            val a = px[i] ushr 24
            out[i] = if (a > 0) (a shl 24) or 0xFFFFFF else 0
        }
        return if (isSlab(out)) null else toBitmap(out)
    }

    /**
     * Drops stray islands of ink - the steps of a gradient plate the flood would not cross -
     * keeping every piece of at least 1% of the mark, so dots and accents survive.
     */
    private fun despeckle(out: IntArray, mark: Int) {
        val n = SIZE * SIZE
        val minPiece = maxOf(12, mark / 100)
        val seen = BooleanArray(n)
        val stack = IntArray(n)
        val piece = IntArray(n)
        for (start in 0 until n) {
            if (seen[start] || (out[start] ushr 24) == 0) continue
            var sp = 0; var count = 0
            stack[sp++] = start; seen[start] = true
            while (sp > 0) {
                val i = stack[--sp]
                piece[count++] = i
                val x = i % SIZE; val y = i / SIZE
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy
                    if (nx < 0 || ny < 0 || nx >= SIZE || ny >= SIZE) continue
                    val j = ny * SIZE + nx
                    if (!seen[j] && (out[j] ushr 24) != 0) { seen[j] = true; stack[sp++] = j }
                }
            }
            if (count < minPiece) for (k in 0 until count) out[piece[k]] = 0
        }
    }

    /**
     * A big filled block - a plate the logo could not be told apart from - is no mark:
     * the ink covers most of a box that itself covers most of the canvas.
     */
    private fun isSlab(out: IntArray): Boolean {
        var l = SIZE; var t = SIZE; var r = -1; var b = -1; var ink = 0
        for (i in out.indices) {
            if ((out[i] ushr 24) <= 128) continue
            ink++
            val x = i % SIZE; val y = i / SIZE
            if (x < l) l = x; if (x > r) r = x; if (y < t) t = y; if (y > b) b = y
        }
        if (r < l) return true
        val box = (r - l + 1) * (b - t + 1)
        return box > SIZE * SIZE * 0.3f && ink > box * 0.82f
    }

    /** Whether a pixel sits on a sharp colour edge: an opaque neighbour differs from it a lot. */
    private fun isFringe(px: IntArray, opaque: BooleanArray, i: Int): Boolean {
        val x = i % SIZE; val y = i / SIZE
        val c = px[i]
        if (x > 0 && opaque[i - 1] && dist(px[i - 1], c) > 60) return true
        if (x < SIZE - 1 && opaque[i + 1] && dist(px[i + 1], c) > 60) return true
        if (y > 0 && opaque[i - SIZE] && dist(px[i - SIZE], c) > 60) return true
        if (y < SIZE - 1 && opaque[i + SIZE] && dist(px[i + SIZE], c) > 60) return true
        return false
    }

    private fun toBitmap(px: IntArray): Bitmap =
        Bitmap.createBitmap(px, SIZE, SIZE, Bitmap.Config.ARGB_8888)

    private fun dist(a: Int, b: Int): Int =
        Math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
            Math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) +
            Math.abs((a and 0xFF) - (b and 0xFF))
}
