package rocks.gorjan.gokixp.wp81

import kotlin.math.pow

/**
 * How fast the shell's turnstiles run - the wall leaving and coming back, and pages turning
 * in and out. One number for the whole process, set from the "animation speed" slider.
 */
object MetroMotion {

    /** What every duration and stagger is multiplied by. 1 is the phone's own pace. */
    @Volatile
    var durationScale = 1f
        private set

    /**
     * From the slider's 0..1: the middle is normal, the left end three times slower, the
     * right end three times faster. Even steps either side, so halfway to an end is the
     * same change both ways.
     */
    fun setSpeed(slider: Float) {
        this.slider = slider.coerceIn(0f, 1f)
        durationScale = SPAN.pow(1f - 2f * slider.coerceIn(0f, 1f))
    }

    /** Where the slider stands, for the settings page to show whichever way it was opened. */
    @Volatile
    var slider = DEFAULT_SLIDER
        private set

    fun ms(base: Long): Long = (base * durationScale).toLong().coerceAtLeast(0L)

    /** The slider position put into words: how many times faster or slower than normal. */
    fun describe(slider: Float): String {
        val factor = SPAN.pow(2f * slider.coerceIn(0f, 1f) - 1f)
        return when {
            kotlin.math.abs(factor - 1f) < 0.05f -> "normal"
            factor > 1f -> "%.1f× faster".format(factor)
            else -> "%.1f× slower".format(1f / factor)
        }
    }

    const val DEFAULT_SLIDER = 0.5f
    private const val SPAN = 3f
}
