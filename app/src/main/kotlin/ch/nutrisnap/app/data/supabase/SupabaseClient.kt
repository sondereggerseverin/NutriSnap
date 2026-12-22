package ch.nutrisnap.app.data.supabase

import ch.nutrisnap.app.BuildConfig
import io.github.jan.supabase.auth.Auth
import io.github.jan.supabase.createSupabaseClient
import io.github.jan.supabase.postgrest.Postgrest
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.serializer.KotlinXSerializer
import kotlinx.serialization.json.Json

/**
 * JSON für alle Cloud-Tabellen. Standardwerte werden bewusst mitgeschickt: Ein Upsert ändert nur
 * Spalten, die im JSON stehen. Ohne [Json] `encodeDefaults` fehlte dort alles, was zufällig dem
 * Standardwert des DTO entspricht – ein Kalorienziel von genau 2000, ein geleertes Zielgewicht
 * oder ein entfernter Favorit. Die Cloud behielt den alten Wert, und der nächste Pull holte ihn
 * zurück. Felder, die nie als Standardwert gesendet werden dürfen, tragen `@EncodeDefault(NEVER)`.
 */
internal val cloudJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

object SupabaseClient {
    val client = createSupabaseClient(
        supabaseUrl = BuildConfig.SUPABASE_URL,
        supabaseKey = BuildConfig.SUPABASE_ANON_KEY
    ) {
        defaultSerializer = KotlinXSerializer(cloudJson)
        install(Auth) {
            // Session automatisch in SharedPreferences speichern und beim Start wiederherstellen
            autoLoadFromStorage = true
            autoSaveToStorage = true
            alwaysAutoRefresh = true
        }
        install(Postgrest)
        install(Realtime)
    }
}
