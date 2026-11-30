package rocks.gorjan.gokixp.wp81

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import android.util.Log
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The screen recorder behind the Action Center's toggle.
 *
 * Android asks the user's consent for every recording ([ScreenRecordActivity]); the recording
 * itself runs in a foreground service, as the platform requires, and lands in
 * Movies/Screen recordings. Video only.
 */
object ScreenRecorder {
    @Volatile
    var isRecording = false
        internal set

    /** Starts a recording (after Android's consent prompt), or stops the running one. */
    fun toggle(context: Context) {
        if (isRecording) {
            context.startService(Intent(context, ScreenRecordService::class.java).setAction(ACTION_STOP))
        } else {
            context.startActivity(Intent(context, ScreenRecordActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    internal const val ACTION_START = "rocks.gorjan.gokiwp.SCREEN_RECORD_START"
    internal const val ACTION_STOP = "rocks.gorjan.gokiwp.SCREEN_RECORD_STOP"
    internal const val EXTRA_CODE = "code"
    internal const val EXTRA_DATA = "data"
}

/** Invisible: only there to ask Android for permission to capture the screen. */
class ScreenRecordActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val mpm = getSystemService(MediaProjectionManager::class.java)
        @Suppress("DEPRECATION")
        startActivityForResult(mpm.createScreenCaptureIntent(), REQUEST)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQUEST && resultCode == RESULT_OK && data != null) {
            startForegroundService(Intent(this, ScreenRecordService::class.java)
                .setAction(ScreenRecorder.ACTION_START)
                .putExtra(ScreenRecorder.EXTRA_CODE, resultCode)
                .putExtra(ScreenRecorder.EXTRA_DATA, data))
        }
        finish()
    }

    private companion object { const val REQUEST = 7001 }
}

class ScreenRecordService : Service() {

    private var projection: MediaProjection? = null
    private var recorder: MediaRecorder? = null
    private var display: VirtualDisplay? = null
    private var output: Uri? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ScreenRecorder.ACTION_START -> start(intent)
            ScreenRecorder.ACTION_STOP -> stopRecording()
        }
        return START_NOT_STICKY
    }

    private fun start(intent: Intent) {
        // Foreground, with the media-projection type, before the projection is taken.
        startForeground(NOTIFICATION_ID, notification(),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0)
        try {
            val code = intent.getIntExtra(ScreenRecorder.EXTRA_CODE, 0)
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>(ScreenRecorder.EXTRA_DATA) ?: return stopRecording()
            val mpm = getSystemService(MediaProjectionManager::class.java)
            val mp = mpm.getMediaProjection(code, data) ?: return stopRecording()
            projection = mp
            mp.registerCallback(object : MediaProjection.Callback() {
                override fun onStop() { stopRecording() }
            }, null)

            val metrics = resources.displayMetrics
            // Encoders want even sizes; keep the long side within what they all handle.
            var w = metrics.widthPixels
            var h = metrics.heightPixels
            val scale = minOf(1f, 1920f / maxOf(w, h))
            w = ((w * scale).toInt() / 2) * 2
            h = ((h * scale).toInt() / 2) * 2

            val uri = contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                ContentValues().apply {
                    put(MediaStore.Video.Media.DISPLAY_NAME, "Screen_" +
                        SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4")
                    put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
                    put(MediaStore.Video.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_MOVIES + "/Screen recordings")
                    put(MediaStore.Video.Media.IS_PENDING, 1)
                }) ?: return stopRecording()
            output = uri
            val fd = contentResolver.openFileDescriptor(uri, "w") ?: return stopRecording()

            val rec = (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(this)
                else @Suppress("DEPRECATION") MediaRecorder()).apply {
                setVideoSource(MediaRecorder.VideoSource.SURFACE)
                setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                setOutputFile(fd.fileDescriptor)
                setVideoEncoder(MediaRecorder.VideoEncoder.H264)
                setVideoSize(w, h)
                setVideoFrameRate(30)
                setVideoEncodingBitRate(8_000_000)
                prepare()
            }
            fd.close()
            recorder = rec
            display = mp.createVirtualDisplay("wp81-screen-record", w, h, metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, rec.surface, null, null)
            rec.start()
            ScreenRecorder.isRecording = true
        } catch (e: Exception) {
            Log.w(TAG, "Could not start recording", e)
            Toast.makeText(this, "Screen recording could not start", Toast.LENGTH_SHORT).show()
            stopRecording()
        }
    }

    private fun stopRecording() {
        val wasRecording = ScreenRecorder.isRecording
        ScreenRecorder.isRecording = false
        try { recorder?.stop() } catch (e: Exception) { /* nothing recorded */ }
        recorder?.release()
        recorder = null
        display?.release()
        display = null
        projection?.stop()
        projection = null
        output?.let { uri ->
            if (wasRecording) {
                contentResolver.update(uri,
                    ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                Toast.makeText(this, "Saved to Movies/Screen recordings", Toast.LENGTH_SHORT).show()
            } else {
                contentResolver.delete(uri, null, null)
            }
        }
        output = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun notification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Screen recording", NotificationManager.IMPORTANCE_LOW))
        val stop = PendingIntent.getService(this, 0,
            Intent(this, ScreenRecordService::class.java).setAction(ScreenRecorder.ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.presence_video_online)
            .setContentTitle("Recording the screen")
            .setContentText("Tap to stop")
            .setContentIntent(stop)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
    }

    private companion object {
        const val TAG = "WP81ScreenRecord"
        const val CHANNEL = "wp81_screen_record"
        const val NOTIFICATION_ID = 8101
    }
}
