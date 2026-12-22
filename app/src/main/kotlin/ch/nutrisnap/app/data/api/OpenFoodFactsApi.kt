package ch.nutrisnap.app.data.api

import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.FoodSource
import ch.nutrisnap.app.domain.await
import ch.nutrisnap.app.utils.RateLimiter
import ch.nutrisnap.app.utils.TtlCache
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Lightweight OpenFoodFacts name-search helper.
 * Used as the `openFoodFactsSearch` lambda in [FoodSearchRepository].
 */
object OpenFoodFactsApi {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(12, TimeUnit.SECONDS)
        .build()

    /** Gleiche Suche (Zurücktippen, Blatt neu öffnen) ohne neuen Request. */
    private val searchCache = TtlCache<String, List<FoodItem>>(maxEntries = 60, ttlMs = 30 * 60_000L)

    /** OFF erlaubt rund 10 Suchanfragen pro Minute und IP; darüber folgt eine Sperre. */
    private val searchLimiter = RateLimiter(maxCalls = 9, windowMs = 60_000L)

    /**
     * true, wenn die letzte Namenssuche an Netz, Sperre oder Limit gescheitert ist. Eine leere
     * Liste allein sagt nicht, ob es keine Treffer gab oder OFF nicht erreichbar war.
     */
    @Volatile
    var lastSearchFailed: Boolean = false
        private set

    /** Vor jeder Suche aufrufen: bei genug lokalen Treffern wird OFF gar nicht gefragt. */
    fun resetSearchStatus() { lastSearchFailed = false }

    /**
     * Searches OpenFoodFacts by product name and returns up to [limit] FoodItems.
     * For barcode lookups, pass "barcode:<code>" — the function detects this prefix
     * and hits the product lookup endpoint instead.
     */
    suspend fun search(query: String, limit: Int = 25): List<FoodItem> =
        withContext(Dispatchers.IO) {
            runCatching {
                // Barcode lookup
                if (query.startsWith("barcode:")) {
                    val code = query.removePrefix("barcode:")
                    // v2-Product-API (stabiler als v0); Namenssuche bleibt vorerst cgi/search.pl,
                    // weil api/v2/search aktuell oft 503 liefert.
                    val url = "https://world.openfoodfacts.org/api/v2/product/$code" +
                        "?fields=product_name,brands,nutriments,code,serving_size," +
                        "image_front_small_url,image_url,image_front_url"
                    val req = Request.Builder().url(url)
                        .header("User-Agent", "NutriSnap/1.0 (Android)").build()
                    val body = client.newCall(req).await { it.body?.string() } ?: return@runCatching emptyList()
                    val root = JSONObject(body)
                    if (root.optInt("status", 0) != 1) return@runCatching emptyList()
                    val p = root.optJSONObject("product") ?: return@runCatching emptyList()
                    productToFoodItem(p, barcode = code)?.let { listOf(it) } ?: emptyList()
                } else {
                    // DE zuerst (DACH-Marken), World nur nachladen wenn zu wenig Treffer.
                    // Früher DE+CH+World parallel → viele parallele Calls, OFF rate-limitet/timeoutet
                    // und die Suche fiel auf den KI-Fallback zurück.
                    val cacheKey = "$limit|${query.trim().lowercase()}"
                    searchCache.get(cacheKey)?.let {
                        lastSearchFailed = false
                        return@withContext it
                    }
                    lastSearchFailed = false
                    val de = searchOn("https://de.openfoodfacts.org", query, limit)
                    val merged = if (de.size >= 8) {
                        de
                    } else {
                        val world = searchOn("https://world.openfoodfacts.org", query, limit)
                        (de + world)
                    }
                    merged
                        .distinctBy {
                            it.barcode
                                ?: (it.name.lowercase().trim() + "|" + (it.brand?.lowercase()?.trim() ?: ""))
                        }
                        .take(limit.coerceAtLeast(10).coerceAtMost(limit * 2))
                        // Fehlgeschlagene Suchen nicht merken, sonst bliebe «keine Treffer» stehen.
                        .also { if (!lastSearchFailed) searchCache.put(cacheKey, it) }
                }
            }.getOrElse { e ->
                if (e is CancellationException) throw e
                emptyList()
            }
        }

    /** Fuehrt eine Namenssuche gegen die angegebene OFF-Subdomain aus (z.B. de./world.). */
    private suspend fun searchOn(baseHost: String, query: String, limit: Int): List<FoodItem> {
        val encoded = java.net.URLEncoder.encode(query.take(60), "UTF-8")
        // countries= nur auf der DE-Instanz: DACH-Produkte priorisieren.
        // Auf world.openfoodfacts.org darf der Filter nicht gesetzt werden — sonst
        // kommen bei englischen Begriffen (z.B. "french dressing") 0 Treffer,
        // weil fast alle relevanten Produkte aus UK/US/etc. stammen.
        val countriesParam = if (baseHost.contains("de.openfoodfacts")) {
            "&countries=Germany,Switzerland,Austria"
        } else {
            ""
        }
        val url = "$baseHost/cgi/search.pl" +
                "?search_terms=$encoded&search_simple=1&action=process&json=1" +
                "&page_size=$limit" +
                // Beliebteste Produkte zuerst (OFF liefert sonst keine feste Reihenfolge)
                "&sort_by=unique_scans_n" +
                countriesParam +
                "&fields=product_name,brands,nutriments,code,serving_size,image_front_small_url,image_url,image_front_url,unique_scans_n"
        val req = Request.Builder().url(url)
            .header("User-Agent", "NutriSnap/1.0 (Android)").build()
        if (!searchLimiter.tryAcquire()) {
            lastSearchFailed = true
            return emptyList()
        }
        val body = try {
            // await statt execute: Weitertippen bricht den alten Request sofort ab.
            client.newCall(req).await { resp ->
                if (resp.code == 429 || resp.code == 503) searchLimiter.blockFor(60_000L)
                if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code}")
                resp.body?.string()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastSearchFailed = true
            ch.nutrisnap.app.utils.AppLog.warn("OpenFoodFactsApi", "Suche fehlgeschlagen (Netzwerk): ${e.javaClass.simpleName}", e)
            return emptyList()
        } ?: return emptyList()
        val products = try {
            JSONObject(body).optJSONArray("products")
        } catch (e: Exception) {
            lastSearchFailed = true
            ch.nutrisnap.app.utils.AppLog.warn("OpenFoodFactsApi", "Antwort nicht lesbar (JSON)", e)
            return emptyList()
        } ?: return emptyList()
        return (0 until products.length())
            .mapNotNull { productToFoodItem(products.getJSONObject(it)) }
    }

    private fun productToFoodItem(p: org.json.JSONObject, barcode: String? = null): FoodItem? {
        val n = p.optJSONObject("nutriments") ?: return null
        val rawKcal = (n.optDouble("energy-kcal_100g", -1.0).toFloat().takeIf { it > 0 }
            ?: n.optDouble("energy_kcal_100g", -1.0).toFloat().takeIf { it > 0 })
            ?: return null
        // kJ-statt-kcal-Fehler in OFF abfangen (z. B. Honig 1284 "kcal")
        val kcal = ch.nutrisnap.app.domain.NutritionSanity.fixKcal(
            rawKcal, n.g("proteins_100g"), n.g("carbohydrates_100g"), n.g("fat_100g")
        ) ?: return null
        // kcal passen nicht zu Protein/Kohlenhydraten/Fett (z. B. Pulver vs. zubereitet) → verwerfen
        if (ch.nutrisnap.app.domain.NutritionSanity.isMacroInconsistent(
                kcal, n.g("proteins_100g"), n.g("carbohydrates_100g"), n.g("fat_100g"), n.g("alcohol_100g")
            )
        ) return null
        val name = p.optString("product_name", "").ifBlank { return null }
        val (servingSize, servingUnit) = parseServingSize(p.optString("serving_size", ""))
        return FoodItem(
            name              = name,
            brand             = p.optString("brands", "").ifBlank { null },
            barcode           = barcode ?: p.optString("code", "").ifBlank { null },
            calories          = kcal,
            protein           = n.g("proteins_100g"),
            carbs             = n.g("carbohydrates_100g"),
            fat               = n.g("fat_100g"),
            servingSize       = servingSize,
            servingUnit       = servingUnit,
            fiber             = n.g("fiber_100g"),
            sugar             = n.g("sugars_100g"),
            addedSugars       = n.g("added-sugars_100g"),
            saturatedFat      = n.g("saturated-fat_100g"),
            monoFat           = n.g("monounsaturated-fat_100g"),
            polyFat           = n.g("polyunsaturated-fat_100g"),
            transFat          = n.g("trans-fat_100g"),
            salt              = n.g("salt_100g"),
            sodium            = n.g("sodium_100g"),
            alcohol           = n.g("alcohol_100g"),
            cholesterol       = n.g("cholesterol_100g"),
            water             = n.g("water_100g"),
            vitaminA          = n.g("vitamin-a_100g"),
            vitaminB1         = n.g("vitamin-b1_100g"),
            vitaminB2         = n.g("vitamin-b2_100g"),
            vitaminB3         = n.g("vitamin-pp_100g"),
            vitaminB5         = n.g("pantothenic-acid_100g"),
            vitaminB6         = n.g("vitamin-b6_100g"),
            vitaminB7         = n.g("biotin_100g"),
            vitaminB11        = n.g("vitamin-b9_100g"),
            vitaminB12        = n.g("vitamin-b12_100g"),
            vitaminC          = n.g("vitamin-c_100g"),
            vitaminD          = n.g("vitamin-d_100g"),
            vitaminE          = n.g("vitamin-e_100g"),
            vitaminK          = n.g("vitamin-k_100g"),
            potassium         = n.g("potassium_100g"),
            calcium           = n.g("calcium_100g"),
            iron              = n.g("iron_100g"),
            magnesium         = n.g("magnesium_100g"),
            zinc              = n.g("zinc_100g"),
            phosphorus        = n.g("phosphorus_100g"),
            copper            = n.g("copper_100g"),
            manganese         = n.g("manganese_100g"),
            fluoride          = n.g("fluoride_100g"),
            iodine            = n.g("iodine_100g"),
            selenium          = n.g("selenium_100g"),
            chromium          = n.g("chromium_100g"),
            molybdenum        = n.g("molybdenum_100g"),
            chloride          = n.g("chloride_100g"),
            choline           = n.g("choline_100g"),
            imageUrl          = listOf(
                p.optString("image_front_small_url", ""),
                p.optString("image_url", ""),
                p.optString("image_front_url", "")
            ).firstOrNull { it.isNotBlank() },
            source            = FoodSource.OPEN_FOOD_FACTS,
            completenessScore = 50,
            popularity        = popularityFromScans(p.optLong("unique_scans_n", 0L))
        )
    }

    /** Liest ein _100g-Nutriment als Float, oder null wenn nicht vorhanden. */
    private fun JSONObject.g(key: String): Float? =
        if (has(key)) optDouble(key, Double.NaN).toFloat().takeIf { !it.isNaN() } else null

    /** Log-skalierte Beliebtheit 0–100 (10^5 Scans ≈ 100), wie im Katalog-Skript. */
    private fun popularityFromScans(scans: Long): Int {
        if (scans <= 0L) return 0
        val score = (20.0 * kotlin.math.log10(1.0 + scans.toDouble())).toInt()
        return score.coerceIn(0, 100)
    }

    /** Parst OFFs freitextiges serving_size-Feld (z.B. "50 g", "1 riegel (40g)") zu (Menge, Einheit). */
    private fun parseServingSize(raw: String): Pair<Float, String> {
        val m = Regex("""(\d+(?:[.,]\d+)?)\s*(g|ml|kg|l)\b""", RegexOption.IGNORE_CASE).find(raw)
            ?: return 100f to "g"
        val amount = m.groupValues[1].replace(",", ".").toFloatOrNull() ?: return 100f to "g"
        return amount to m.groupValues[2].lowercase()
    }
}
