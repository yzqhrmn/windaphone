package rocks.gorjan.gokixp

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/**
 * Hands a settings file to the system share sheet - mail, a messenger, Drive, Nearby Share.
 *
 * Written to the cache first and offered through the app's FileProvider, so whatever takes it
 * gets a read grant for that one file and nothing else.
 */
object ShareFile {

    fun share(context: Context, fileName: String, text: String, title: String) {
        val dir = File(context.cacheDir, "share").apply { mkdirs() }
        // Only the newest share is kept: older ones are settings nobody needs a second copy of.
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, fileName)
        file.writeText(text)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, fileName)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val chooser = Intent.createChooser(send, title).apply {
            if (context !is android.app.Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }
}
