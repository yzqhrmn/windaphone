package rocks.gorjan.gokixp.wp81

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View

/**
 * What the shell says through the motor, and how each kind of event feels.
 *
 * One vocabulary for the whole launcher, so the same kind of event feels the same
 * wherever it happens, and different kinds can be told apart without looking:
 *
 *  - [tap]      a command: a button, a menu row, a hold claimed.
 *  - [key]      a key on a keypad, light enough to be pressed twenty times in a row.
 *  - [scroll]   a detent felt while a list moves under the finger, the lightest of all.
 *  - [tick]     a step under a moving finger: a slot passed in a drag, a size snapped
 *               to, a picture crossed in a swipe, a grid gaining a column.
 *  - [pickUp] / [drop]  something lifted off the wall, and let go again.
 *  - [toggle]   a switch: rising for on, falling for off.
 *  - [success]  something good finished: pinned, added, saved, unlocked, won.
 *  - [failure]  something refused or wrong: a bad password, a thing that cannot be done,
 *               a game lost.
 *  - [remove]   something taken away: deleted, unpinned, taken out of a folder. Heavier
 *               and lower than a failure - it is not a mistake, but it should be felt.
 *
 * Every one goes through the view where the platform has a waveform for it, so it picks
 * up the device's own tuning and stays silent when touch feedback is off. The few with no
 * platform constant are composed from primitives, behind the same switch.
 *
 * A view that answers a hold by returning true from its long-click listener must NOT
 * call [tap]: the framework already gives it the long-press tick, and a second one makes
 * a hold feel like two knocks.
 */
object Haptics {

    private val sdk = Build.VERSION.SDK_INT

    /** A command. */
    fun tap(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    /** A key on a keypad: the faintest waveform the framework has. */
    fun key(view: View) {
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
    }

    /** A detent under a scrolling finger: lighter than [tick], since it comes in runs. */
    fun scroll(view: View) {
        // A short pulse of its own rather than the platform's tick: Samsung plays its
        // frequent tick as a long, faint hum that cannot be felt through a scroll.
        compose(view, fallbackMs = longArrayOf(0, 8)) {
            VibrationEffect.createOneShot(10, 95)
        }
    }

    /**
     * A page arrived at: Start to the app list and back, or a section of a program. Its
     * own crisp pulse, a notch firmer than a scroll click, since Samsung plays the
     * platform's light ticks too faintly to feel at the end of a swipe.
     */
    fun page(view: View) {
        compose(view, fallbackMs = longArrayOf(0, 14)) {
            VibrationEffect.createOneShot(14, 150)
        }
    }

    /** One step under a moving finger. */
    fun tick(view: View) {
        view.performHapticFeedback(
            if (sdk >= 34) HapticFeedbackConstants.SEGMENT_TICK
            else HapticFeedbackConstants.CLOCK_TICK
        )
    }

    /** Something lifted to be carried. */
    fun pickUp(view: View) {
        view.performHapticFeedback(
            if (sdk >= 34) HapticFeedbackConstants.DRAG_START
            else HapticFeedbackConstants.LONG_PRESS
        )
    }

    /** Something carried, let go. */
    fun drop(view: View) {
        view.performHapticFeedback(
            if (sdk >= 30) HapticFeedbackConstants.GESTURE_END
            else HapticFeedbackConstants.CONTEXT_CLICK
        )
    }

    /** A switch thrown: rising for on, falling for off. */
    fun toggle(view: View, on: Boolean) {
        val constant = when {
            sdk >= 34 && on -> HapticFeedbackConstants.TOGGLE_ON
            sdk >= 34 -> HapticFeedbackConstants.TOGGLE_OFF
            else -> HapticFeedbackConstants.CONTEXT_CLICK
        }
        view.performHapticFeedback(constant)
    }

    /** Something good finished. */
    fun success(view: View) {
        if (sdk >= 30) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            return
        }
        compose(view, fallbackMs = longArrayOf(0, 20, 60, 30)) { null }
    }

    /** Something refused, or wrong. */
    fun failure(view: View) {
        if (sdk >= 30) {
            view.performHapticFeedback(HapticFeedbackConstants.REJECT)
            return
        }
        compose(view, fallbackMs = longArrayOf(0, 50, 70, 50)) { null }
    }

    /**
     * Something taken away. A quick fall into a thud: heavier and lower than [failure],
     * which buzzes twice, so a deletion is never mistaken for an error.
     */
    fun remove(view: View) {
        compose(view, fallbackMs = longArrayOf(0, 70)) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@compose null
            val fall = VibrationEffect.Composition.PRIMITIVE_QUICK_FALL
            val thud = VibrationEffect.Composition.PRIMITIVE_THUD
            if (!it.areAllPrimitivesSupported(fall, thud)) return@compose null
            VibrationEffect.startComposition()
                .addPrimitive(fall, 0.7f)
                .addPrimitive(thud, 1f, 20)
                .compose()
        }
    }

    /**
     * Plays a composed effect, or a plain pattern where the motor cannot compose, as long
     * as touch feedback is on for the phone and for [view].
     */
    private fun compose(view: View, fallbackMs: LongArray, build: (Vibrator) -> VibrationEffect?) {
        if (!view.isHapticFeedbackEnabled || !systemFeedbackOn(view.context)) return
        val vibrator = vibratorOf(view.context) ?: return
        if (!vibrator.hasVibrator()) return
        val effect = try { build(vibrator) } catch (e: Exception) { null }
            ?: VibrationEffect.createWaveform(fallbackMs, -1)
        try { vibrator.vibrate(effect) } catch (_: Exception) {}
    }

    private fun systemFeedbackOn(context: Context): Boolean =
        Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0

    private fun vibratorOf(context: Context): Vibrator? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        else @Suppress("DEPRECATION") context.getSystemService(Vibrator::class.java)
}
