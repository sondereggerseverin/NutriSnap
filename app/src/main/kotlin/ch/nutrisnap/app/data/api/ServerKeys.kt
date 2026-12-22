package ch.nutrisnap.app.data.api

import ch.nutrisnap.app.BuildConfig
import ch.nutrisnap.app.data.supabase.SupabaseClient
import io.github.jan.supabase.auth.auth
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * API-Keys gehören nicht in die APK: Jeder kann sie daraus auslesen. Fehlt ein Key im Build,
 * steht hier der Platzhalter [VIA_SERVER], und die Anfrage läuft über die Edge Function
 * `ai-proxy`, die den Key auf dem Server einsetzt. Ist ein Key im Build (oder ein eigener
 * Groq-Key) vorhanden, geht die Anfrage wie bisher direkt zum Anbieter.
 */
object ServerKeys {
    const val VIA_SERVER = "via-server"

    val gemini get() = orServer(BuildConfig.GEMINI_API_KEY)
    val grok get() = orServer(BuildConfig.GROK_API_KEY)
    val zenmux get() = orServer(BuildConfig.ZENMUX_API_KEY)
    val usda get() = orServer(BuildConfig.USDA_API_KEY)

    /** Zwei Werte, die zusammengehören: nur gemeinsam aus dem Build, sonst beide vom Server. */
    private val cloudflareInBuild
        get() = BuildConfig.CLOUDFLARE_API_TOKEN.isNotBlank() && BuildConfig.CLOUDFLARE_ACCOUNT_ID.isNotBlank()
    val cloudflareToken get() = orServer(if (cloudflareInBuild) BuildConfig.CLOUDFLARE_API_TOKEN else "")
    val cloudflareAccount get() = orServer(if (cloudflareInBuild) BuildConfig.CLOUDFLARE_ACCOUNT_ID else "")

    private val nutritionixInBuild
        get() = BuildConfig.NUTRITIONIX_API_KEY.isNotBlank() && BuildConfig.NUTRITIONIX_APP_ID.isNotBlank()
    val nutritionixKey get() = orServer(if (nutritionixInBuild) BuildConfig.NUTRITIONIX_API_KEY else "")
    val nutritionixApp get() = orServer(if (nutritionixInBuild) BuildConfig.NUTRITIONIX_APP_ID else "")

    fun orServer(buildKey: String): String = buildKey.ifBlank {
        if (BuildConfig.SUPABASE_URL.isNotBlank() && BuildConfig.SUPABASE_ANON_KEY.isNotBlank()) VIA_SERVER else ""
    }

    private val providers = mapOf(
        "api.groq.com" to "groq",
        "generativelanguage.googleapis.com" to "gemini",
        "api.x.ai" to "grok",
        "zenmux.ai" to "zenmux",
        "api.cloudflare.com" to "cloudflare",
        "api.nal.usda.gov" to "usda",
        "trackapi.nutritionix.com" to "nutritionix"
    )

    /** Adresse beim Vermittler; null, wenn der Dienst dort nicht bekannt ist. */
    internal fun proxyUrl(original: HttpUrl, supabaseUrl: String): HttpUrl? {
        val provider = providers[original.host] ?: return null
        return supabaseUrl.trimEnd('/').toHttpUrl().newBuilder()
            .addEncodedPathSegments("functions/v1/ai-proxy/$provider${original.encodedPath}")
            .encodedQuery(original.encodedQuery)
            .removeAllQueryParameters("key")
            .removeAllQueryParameters("api_key")
            .build()
    }

    /** Leitet nur Anfragen um, die den Platzhalter tragen; alles andere bleibt unverändert. */
    internal fun rewrite(request: Request, supabaseUrl: String, anonKey: String, token: () -> String): Request {
        val marked = request.header("Authorization") == "Bearer $VIA_SERVER" ||
            request.header("x-goog-api-key") == VIA_SERVER ||
            request.url.queryParameter("key") == VIA_SERVER
        if (!marked) return request
        val url = proxyUrl(request.url, supabaseUrl) ?: return request
        return request.newBuilder()
            .url(url)
            .removeHeader("x-goog-api-key")
            .header("Authorization", "Bearer ${token()}")
            .header("apikey", anonKey)
            .build()
    }

    private fun sessionToken(): String =
        SupabaseClient.client.auth.currentAccessTokenOrNull()
            ?: throw IOException("Für die KI-Funktionen bitte zuerst anmelden.")

    internal val interceptor = object : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response = chain.proceed(
            rewrite(chain.request(), BuildConfig.SUPABASE_URL, BuildConfig.SUPABASE_ANON_KEY, ::sessionToken)
        )
    }

    /** Wie [URL.openConnection], bei [key] = [VIA_SERVER] über den Vermittler. */
    fun open(url: URL, key: String): HttpURLConnection {
        val proxied = if (key == VIA_SERVER) proxyUrl(url.toString().toHttpUrl(), BuildConfig.SUPABASE_URL) else null
        if (proxied == null) return url.openConnection() as HttpURLConnection
        return (URL(proxied.toString()).openConnection() as HttpURLConnection).apply {
            setRequestProperty("Authorization", "Bearer ${sessionToken()}")
            setRequestProperty("apikey", BuildConfig.SUPABASE_ANON_KEY)
        }
    }
}

/** Für jeden Client, der KI-Dienste aufruft, siehe [ServerKeys]. */
fun OkHttpClient.Builder.withServerKeys(): OkHttpClient.Builder = addInterceptor(ServerKeys.interceptor)
