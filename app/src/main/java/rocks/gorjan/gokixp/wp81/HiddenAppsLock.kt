package rocks.gorjan.gokixp.wp81

import android.content.Context
import android.hardware.biometrics.BiometricManager
import android.os.Build
import androidx.core.content.edit
import rocks.gorjan.gokixp.MainActivity
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * The password in front of the hidden apps.
 *
 * The launcher's own, not the phone's: kept as a salted PBKDF2 hash, never as the
 * password itself. A fingerprint or face can stand in for it where the phone has one and
 * the user has left that on; the password is always the way in when it does not.
 */
object HiddenAppsLock {

    /** What has to be typed into the app list's search for the hidden apps to be offered. */
    const val QUERY = "hidden apps"

    private const val KEY_HASH = "wp81_hidden_lock_hash"
    private const val KEY_SALT = "wp81_hidden_lock_salt"
    private const val KEY_BIOMETRIC = "wp81_hidden_lock_biometric"
    private const val ITERATIONS = 20_000
    private const val KEY_BITS = 256

    private fun prefs(context: Context) =
        context.getSharedPreferences(MainActivity.PREFS_NAME, Context.MODE_PRIVATE)

    fun hasPassword(context: Context): Boolean = prefs(context).getString(KEY_HASH, null) != null

    fun setPassword(context: Context, password: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs(context).edit {
            putString(KEY_SALT, hex(salt))
            putString(KEY_HASH, hex(derive(password, salt)))
        }
    }

    fun clearPassword(context: Context) {
        prefs(context).edit { remove(KEY_HASH); remove(KEY_SALT) }
    }

    fun check(context: Context, password: String): Boolean {
        val p = prefs(context)
        val hash = p.getString(KEY_HASH, null) ?: return false
        val salt = p.getString(KEY_SALT, null)?.let { unhex(it) } ?: return false
        return MessageDigest.isEqual(unhex(hash), derive(password, salt))
    }

    fun biometricOn(context: Context): Boolean = prefs(context).getBoolean(KEY_BIOMETRIC, true)

    fun setBiometricOn(context: Context, on: Boolean) =
        prefs(context).edit { putBoolean(KEY_BIOMETRIC, on) }

    /** Whether the phone has a fingerprint or face enrolled that can be asked for. */
    fun biometricAvailable(context: Context): Boolean {
        val manager = context.getSystemService(BiometricManager::class.java) ?: return false
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK)
        else @Suppress("DEPRECATION") manager.canAuthenticate()
        return result == BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun derive(password: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS))
            .encoded

    private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }

    private fun unhex(s: String) = ByteArray(s.length / 2) { s.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
}
