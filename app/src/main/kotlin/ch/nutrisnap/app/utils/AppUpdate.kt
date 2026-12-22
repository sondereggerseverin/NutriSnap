package ch.nutrisnap.app.utils

import android.content.Context
import ch.nutrisnap.app.R
import ch.nutrisnap.app.domain.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Sagt, ob es einen neueren Build gibt. Sonst lässt sich nicht erkennen, ob ein Fehler noch besteht
 * oder nur die installierte App alt ist. Die CI veröffentlicht jeden Stand von main als Release
 * «debug-latest» mit dem Titel «Debug Build #1350».
 */
object AppUpdate {
    const val DOWNLOAD_URL =
        "https://github.com/sondereggerseverin/NutriSnap/releases/download/debug-latest/app-debug.apk"
    private const val RELEASE_API =
        "https://api.github.com/repos/sondereggerseverin/NutriSnap/releases/tags/debug-latest"
    private const val CHECK_INTERVAL_MS = 60 * 60_000L

    private val client by lazy { OkHttpClient.Builder().callTimeout(10, TimeUnit.SECONDS).build() }

    private val _latestBuild = MutableStateFlow<Int?>(null)

    /** Nummer des neuesten veröffentlichten Builds; null = noch nicht geprüft oder nicht erreichbar. */
    val latestBuild: StateFlow<Int?> = _latestBuild

    @Volatile
    private var checkedAt = 0L

    /** 0 = lokal gebaut. */
    fun installedBuild(context: Context): Int = context.resources.getInteger(R.integer.build_number)

    /** Höchstens einmal pro Stunde; ohne Netz passiert nichts. */
    suspend fun check() {
        if (System.currentTimeMillis() - checkedAt < CHECK_INTERVAL_MS) return
        try {
            val title = client.newCall(Request.Builder().url(RELEASE_API).build()).await { response ->
                if (response.isSuccessful) JSONObject(response.body!!.string()).optString("name") else null
            } ?: return
            _latestBuild.value = parseBuildNumber(title)
            checkedAt = System.currentTimeMillis()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            AppLog.warn("AppUpdate", "Prüfung auf neuen Build fehlgeschlagen", e)
        }
    }

    internal fun parseBuildNumber(title: String): Int? =
        Regex("""#(\d+)""").find(title)?.groupValues?.get(1)?.toIntOrNull()
}
