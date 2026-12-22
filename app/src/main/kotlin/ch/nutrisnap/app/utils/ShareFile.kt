package ch.nutrisnap.app.utils

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Ordner für Dateien zum Teilen; Android räumt ihn bei Platzmangel selbst auf. */
fun shareDir(context: Context): File = File(context.cacheDir, "exports").apply { mkdirs() }

/**
 * Teilen-Dialog für eine Datei. Als Datei statt als Text: Mehr als etwa 1 MB im Intent
 * beendet die App mit einem Absturz, beim Tagebuch also ab einigen Tausend Einträgen.
 */
fun shareFileIntent(context: Context, file: File, mimeType: String): Intent {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = mimeType
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, file.name)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, "Teilen")
}
