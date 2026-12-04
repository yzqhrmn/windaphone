package rocks.gorjan.gokixp.wp81

import android.content.Context
import android.media.AudioManager

/**
 * Whether the phone has been told to keep quiet.
 *
 * Silent or vibrate on the ringer is the user saying no sounds, and the shell's own
 * noises - its clicks, chimes and keypad tones - honour that even where they play on a
 * stream the ringer does not govern. Alarms and music are not asked: an alarm that a
 * silenced phone swallowed would be a missed morning, and music is something the user
 * started on purpose.
 */
object PhoneSilence {
    fun isSilenced(context: Context): Boolean {
        val audio = context.getSystemService(AudioManager::class.java) ?: return false
        return audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
    }
}
