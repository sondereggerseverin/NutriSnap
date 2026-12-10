package ch.nutrisnap.app.data.repository

import android.content.Context
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.FoodSource
import org.json.JSONObject
import java.util.zip.GZIPInputStream

/**
 * Importiert den mitgelieferten OpenFoodFacts-Katalog (assets/off_catalog.jsonl.gz,
 * erzeugt von scripts/build_off_catalog.py) in die lokale food_items-Tabelle.
 *
 * - Idempotent: Dedup über Barcode und name|brand (lowercase) gegen den Bestand.
 *   Bestehende Einträge (z. B. eigene Produkte) werden nie überschrieben.
 * - Wiederaufsetzbar: der Zeilenstand wird pro Batch gesichert. Bei ~285 000 Zeilen
 *   dauert der Durchlauf lange genug, dass die App zwischendurch beendet werden kann –
 *   ohne Zeilenstand hätte der nächste Start wieder bei Null angefangen.
 * - Fehlt die Asset-Datei (Katalog noch nicht gebaut), passiert nichts.
 * - Über einen Versions-Marker (Dateigrösse) wird nur bei neuem Katalog erneut importiert.
 *
 * Daten: OpenFoodFacts, Open Database License (ODbL 1.0), https://world.openfoodfacts.org
 */
object OffCatalogImporter {
    const val ASSET_NAME = "off_catalog.jsonl.gz"
    private const val PREFS = "off_catalog"
    private const val KEY_VERSION = "imported_version"
    private const val KEY_PROGRESS_LINES = "imported_lines"
    private const val KEY_PROGRESS_VERSION = "imported_lines_version"
    // 400k Zeilen in 500er-Schritten wären 800 Transaktionen; jede Insert-Zeile zieht
    // zusätzlich den FTS-Trigger nach sich.
    private const val BATCH = 2000

    /** Gibt die Anzahl neu importierter Produkte zurück (0 = nichts zu tun). */
    suspend fun importIfNeeded(context: Context): Int {
        val version = assetVersion(context) ?: return 0 // Katalog nicht vorhanden
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (prefs.getLong(KEY_VERSION, -1L) == version) return 0

        // Zeilenstand nur übernehmen, wenn er zum selben Asset gehört.
        val skipLines = if (prefs.getLong(KEY_PROGRESS_VERSION, -1L) == version) {
            prefs.getInt(KEY_PROGRESS_LINES, 0)
        } else 0

        val dao = NutriDatabase.getInstance(context).foodItemDao()
        val barcodes = dao.getAllBarcodes().toHashSet()
        val keys = dao.getAllNameBrandKeys().toHashSet()

        var imported = 0
        var lineNo = 0
        val batch = ArrayList<FoodItem>(BATCH)
        context.assets.open(ASSET_NAME).use { raw ->
            GZIPInputStream(raw).bufferedReader(Charsets.UTF_8).useLines { lines ->
                for (line in lines) {
                    lineNo++
                    if (lineNo <= skipLines) continue
                    val item = parseLine(line) ?: continue
                    val bc = item.barcode
                    if (bc != null && !barcodes.add(bc)) continue
                    if (!keys.add(dedupKey(item.name, item.brand))) continue
                    batch.add(item)
                    if (batch.size >= BATCH) {
                        dao.insertAll(batch.toList())
                        imported += batch.size
                        batch.clear()
                        prefs.edit()
                            .putInt(KEY_PROGRESS_LINES, lineNo)
                            .putLong(KEY_PROGRESS_VERSION, version)
                            .apply()
                    }
                }
            }
        }
        if (batch.isNotEmpty()) {
            dao.insertAll(batch.toList())
            imported += batch.size
        }
        prefs.edit()
            .putLong(KEY_VERSION, version)
            .remove(KEY_PROGRESS_LINES)
            .remove(KEY_PROGRESS_VERSION)
            .apply()
        return imported
    }

    internal fun dedupKey(name: String, brand: String?): String =
        "${name.lowercase()}|${(brand ?: "").lowercase()}"

    internal fun parseLine(line: String): FoodItem? {
        if (line.isBlank()) return null
        val o = runCatching { JSONObject(line) }.getOrNull() ?: return null
        val name = o.str("name") ?: return null
        if (!o.has("caloriesPer100g")) return null
        val servingSize = o.optDouble("servingSize", 100.0).toFloat().let {
            if (it > 0f && it <= 5000f) it else 100f
        }
        val servingUnit = o.str("servingUnit")?.lowercase()?.takeIf { it in setOf("g", "ml", "kg", "l") } ?: "g"
        return FoodItem(
            name = name,
            brand = o.str("brand"),
            barcode = o.str("barcode"),
            calories = o.optDouble("caloriesPer100g", 0.0).toFloat(),
            // optDouble ohne Default liefert NaN, wenn der Schlüssel fehlt – das würde
            // als Nährwert in die DB wandern.
            protein = o.optDouble("proteinPer100g", 0.0).toFloat(),
            carbs = o.optDouble("carbsPer100g", 0.0).toFloat(),
            fat = o.optDouble("fatPer100g", 0.0).toFloat(),
            fiber = o.optDouble("fiberPer100g", 0.0).toFloat(),
            sugar = o.optDouble("sugarPer100g", 0.0).toFloat(),
            salt = o.optDouble("saltPer100g", 0.0).toFloat(),
            servingSize = servingSize,
            servingUnit = servingUnit,
            source = FoodSource.OPEN_FOOD_FACTS,
            popularity = o.optInt("popularity", 0).coerceIn(0, 100)
        )
    }

    // org.json liefert bei JSON-null den String "null" -> explizit abfangen.
    private fun JSONObject.str(key: String): String? =
        if (isNull(key)) null else optString(key, "").trim().ifEmpty { null }

    private fun assetVersion(context: Context): Long? = runCatching {
        context.assets.open(ASSET_NAME).use { it.available().toLong().coerceAtLeast(1L) }
    }.getOrNull()
}
