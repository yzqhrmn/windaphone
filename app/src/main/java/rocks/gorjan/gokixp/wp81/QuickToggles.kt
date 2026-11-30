package rocks.gorjan.gokixp.wp81

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.location.LocationManager
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings

/**
 * What the Action Center's toggles read and do.
 *
 * Without system privileges an app may switch the torch, auto-rotate, brightness, volume and
 * the ringer itself; the radios (Wi-Fi, Bluetooth, data, flight mode, location, hotspot) it may
 * only read, and their toggles open Android's own sheet for them.
 */
internal object QuickToggles {

    // ------------------------------------------------------------------ radios, read only

    fun mobileDataOn(context: Context): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return false
        // Whether mobile data is enabled is not readable without phone-state permission;
        // whether a cellular network is up is, and is what the tile can honestly show.
        return cm.allNetworks.any {
            cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) == true
        }
    }

    fun locationOn(context: Context): Boolean =
        context.getSystemService(LocationManager::class.java)?.isLocationEnabled == true

    fun hotspotOn(context: Context): Boolean = try {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE)
        wifi.javaClass.getMethod("isWifiApEnabled").invoke(wifi) as Boolean
    } catch (e: Throwable) {
        false
    }

    /** The tethering screen where this build has it under that name, else the wireless page. */
    fun hotspotIntent(context: Context): Intent {
        val tether = Intent().setComponent(
            ComponentName("com.android.settings", "com.android.settings.TetherSettings"))
        return if (tether.resolveActivity(context.packageManager) != null) tether
        else Intent(Settings.ACTION_WIRELESS_SETTINGS)
    }

    fun powerSaveOn(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    /** Samsung's eye comfort shield keeps its state in a system setting of its own. */
    fun eyeComfortOn(context: Context): Boolean = try {
        Settings.System.getInt(context.contentResolver, "blue_light_filter", 0) == 1
    } catch (e: Exception) {
        false
    }

    /**
     * Where eye comfort is switched: Display settings, where Samsung's switch is.
     *
     * It cannot be flipped from here. `blue_light_filter` is a private system key, and
     * Android refuses it to any app targeting API 23+ - "You cannot change private secure
     * settings" - even one holding WRITE_SECURE_SETTINGS; only system and the adb shell
     * may write it. Eye comfort's own page cannot be opened either: it is guarded by a
     * Samsung-only permission.
     */
    fun eyeComfortIntent(): Intent = Intent(Settings.ACTION_DISPLAY_SETTINGS)

    /**
     * Where dark mode is switched. It cannot be switched from here: Android locks the
     * night mode to system apps (MODIFY_DAY_NIGHT_MODE is not grantable, even over adb),
     * and the stored setting is only read at boot. So this is the dark theme page -
     * Samsung sends it to the top of Display, where the Light/Dark choice is.
     */
    fun darkModeIntent(context: Context): Intent {
        // Settings.ACTION_DARK_THEME_SETTINGS is hidden from the SDK; the action is public.
        val dark = Intent("android.settings.DARK_THEME_SETTINGS")
        return if (dark.resolveActivity(context.packageManager) != null) dark
        else Intent(Settings.ACTION_DISPLAY_SETTINGS)
    }

    fun darkModeOn(context: Context): Boolean =
        (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    // ------------------------------------------------------------------ auto-rotate

    fun autoRotateOn(context: Context): Boolean =
        Settings.System.getInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 0) == 1

    /** Flips auto-rotate, or asks for permission to modify system settings first. */
    fun toggleAutoRotate(context: Context, start: (Intent) -> Unit) {
        if (!Settings.System.canWrite(context)) {
            start(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
            return
        }
        Settings.System.putInt(context.contentResolver, Settings.System.ACCELEROMETER_ROTATION,
            if (autoRotateOn(context)) 0 else 1)
    }

    // ------------------------------------------------------------------ torch

    @Volatile
    var torchOn = false
        private set
    private var torchWatched = false

    fun watchTorch(context: Context, onChange: () -> Unit) {
        if (torchWatched) return
        torchWatched = true
        val cm = context.getSystemService(CameraManager::class.java) ?: return
        cm.registerTorchCallback(object : CameraManager.TorchCallback() {
            override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
                if (cameraId == torchCamera(context)) {
                    torchOn = enabled
                    onChange()
                }
            }
        }, null)
    }

    private fun torchCamera(context: Context): String? {
        val cm = context.getSystemService(CameraManager::class.java) ?: return null
        return cm.cameraIdList.firstOrNull { id ->
            val c = cm.getCameraCharacteristics(id)
            c.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true &&
                c.get(CameraCharacteristics.LENS_FACING) == CameraCharacteristics.LENS_FACING_BACK
        }
    }

    fun toggleTorch(context: Context) {
        try {
            val cm = context.getSystemService(CameraManager::class.java) ?: return
            val id = torchCamera(context) ?: return
            cm.setTorchMode(id, !torchOn)
        } catch (e: Exception) {
            // The camera is in use by something else.
        }
    }

    // ------------------------------------------------------------------ ringer

    fun ringerMode(context: Context): Int =
        context.getSystemService(AudioManager::class.java)?.ringerMode ?: AudioManager.RINGER_MODE_NORMAL

    fun ringerLabel(context: Context): String = when (ringerMode(context)) {
        AudioManager.RINGER_MODE_NORMAL -> "sound"
        AudioManager.RINGER_MODE_VIBRATE -> "vibrate"
        else -> "mute"
    }

    /** Sound, then vibrate, then mute where do-not-disturb access allows it, then sound. */
    fun cycleRinger(context: Context) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val nm = context.getSystemService(NotificationManager::class.java)
        val mayMute = nm?.isNotificationPolicyAccessGranted == true
        val next = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_NORMAL -> AudioManager.RINGER_MODE_VIBRATE
            AudioManager.RINGER_MODE_VIBRATE ->
                if (mayMute) AudioManager.RINGER_MODE_SILENT else AudioManager.RINGER_MODE_NORMAL
            else -> AudioManager.RINGER_MODE_NORMAL
        }
        try {
            audio.ringerMode = next
        } catch (e: SecurityException) {
            // Leaving silent needs do-not-disturb access too on some builds.
        }
    }

    // ------------------------------------------------------------------ sliders

    /** Brightness as 0..1, on a curve that feels even to the eye. */
    fun brightness(context: Context): Float {
        val raw = Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        return kotlin.math.sqrt((raw.coerceIn(0, 255)) / 255f)
    }

    /** Sets brightness; false when permission to modify system settings is missing. */
    fun setBrightness(context: Context, value: Float): Boolean {
        if (!Settings.System.canWrite(context)) return false
        val cr = context.contentResolver
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS_MODE,
            Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        val v = value.coerceIn(0f, 1f)
        Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, (v * v * 254).toInt() + 1)
        return true
    }

    fun volume(context: Context): Float {
        val audio = context.getSystemService(AudioManager::class.java) ?: return 0f
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        return audio.getStreamVolume(AudioManager.STREAM_MUSIC) / max.toFloat()
    }

    fun setVolume(context: Context, value: Float) {
        val audio = context.getSystemService(AudioManager::class.java) ?: return
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value.coerceIn(0f, 1f) * max).toInt(), 0)
    }
}
