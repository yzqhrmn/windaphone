package rocks.gorjan.gokixp.wp81

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.SystemClock
import android.os.Environment
import android.os.StatFs
import java.io.File

/**
 * What the phone's hardware is doing right now, for the System Info tile.
 *
 * Android stopped letting apps read /proc/stat in 8.0, so there is no honest "CPU busy"
 * figure to be had. What is readable is how fast each core is clocked against the most it
 * can be, and the governor raises the clock with the work - so that ratio, averaged across
 * the cores, is the CPU figure here. shortcut: clock-based load, not time-based; it reads
 * high on a phone pinned to performance mode.
 */
object SystemInfo {

    data class Reading(
        /** 0-100, how hard the cores are clocked against their maximum. */
        val cpuPercent: Int,
        /** The fastest core's clock right now, in GHz, or 0 when unreadable. */
        val cpuGhz: Float,
        val ramUsed: Long,
        val ramTotal: Long,
        /** The hottest CPU sensor, else the battery, in degrees C; null when neither reads. */
        val tempC: Float?,
        val batteryTempC: Float?,
        val storageUsed: Long,
        val storageTotal: Long
    ) {
        val ramPercent: Int get() = percent(ramUsed, ramTotal)
        val storagePercent: Int get() = percent(storageUsed, storageTotal)

        private fun percent(used: Long, total: Long) =
            if (total > 0) (used * 100 / total).toInt().coerceIn(0, 100) else 0
    }

    private var last: Reading? = null
    private var lastAt = 0L

    /** A reading at most [SAMPLE_MS] old. Several tiles asking at once share one read. */
    fun sample(context: Context): Reading {
        val now = SystemClock.elapsedRealtime()
        last?.let { if (now - lastAt < SAMPLE_MS) return it }
        return read(context).also {
            last = it
            lastAt = now
        }
    }

    fun read(context: Context): Reading {
        val (cpu, ghz) = cpu()
        val mem = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(mem)
        val stat = try {
            StatFs(Environment.getDataDirectory().path)
        } catch (e: Exception) {
            null
        }
        val total = stat?.totalBytes ?: 0L
        val battery = batteryTemp(context)
        return Reading(
            cpuPercent = cpu,
            cpuGhz = ghz,
            ramUsed = mem.totalMem - mem.availMem,
            ramTotal = mem.totalMem,
            tempC = cpuTemp() ?: battery,
            batteryTempC = battery,
            storageUsed = total - (stat?.availableBytes ?: 0L),
            storageTotal = total
        )
    }

    private fun cpu(): Pair<Int, Float> {
        var sum = 0f
        var cores = 0
        var fastest = 0L
        for (i in 0 until MAX_CORES) {
            val dir = "/sys/devices/system/cpu/cpu$i/cpufreq"
            val cur = readLong("$dir/scaling_cur_freq") ?: continue
            val max = readLong("$dir/cpuinfo_max_freq")?.takeIf { it > 0 } ?: continue
            sum += cur.toFloat() / max
            cores++
            fastest = maxOf(fastest, cur)
        }
        if (cores == 0) return 0 to 0f
        return (sum / cores * 100).toInt().coerceIn(0, 100) to fastest / 1_000_000f
    }

    /** The hottest zone whose name says it is a CPU, in degrees C. */
    private fun cpuTemp(): Float? {
        val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
            ?: return null
        var hottest: Float? = null
        for (z in zones) {
            val type = try {
                File(z, "type").readText().trim().lowercase()
            } catch (e: Exception) {
                continue
            }
            if (!type.startsWith("cpu") || "trip" in type) continue
            // A disabled zone holds a fixed threshold, not a reading (105°C on Snapdragons).
            val mode = try { File(z, "mode").readText().trim() } catch (e: Exception) { "" }
            if (mode == "disabled") continue
            val raw = readLong("${z.path}/temp") ?: continue
            // Most kernels report millidegrees; a few report whole degrees.
            val c = if (raw > 1000) raw / 1000f else raw.toFloat()
            if (c in 1f..150f) hottest = maxOf(hottest ?: c, c)
        }
        return hottest
    }

    private fun batteryTemp(context: Context): Float? {
        val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = sticky?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        return tenths?.takeIf { it != Int.MIN_VALUE }?.let { it / 10f }
    }

    private fun readLong(path: String): Long? = try {
        File(path).readText().trim().toLong()
    } catch (e: Exception) {
        null
    }

    private const val MAX_CORES = 16

    /** How often an on-screen tile takes a fresh reading. */
    const val SAMPLE_MS = 2_000L
}
