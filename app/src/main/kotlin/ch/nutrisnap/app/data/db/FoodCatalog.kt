package ch.nutrisnap.app.data.db

import android.content.Context
import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.SupportSQLiteStatement
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import ch.nutrisnap.app.data.model.FoodItem
import ch.nutrisnap.app.data.model.FoodSource
import ch.nutrisnap.app.domain.FoodSearchText
import ch.nutrisnap.app.domain.NutritionSanity
import org.json.JSONObject

/**
 * Mitgelieferter Lebensmittel-Katalog: rund 285 000 Produkte aus der Schweiz, Deutschland und
 * Österreich, durchsuchbar ohne Netz.
 *
 * Eigene Datenbank statt food_items: Der Aufbau sperrt die Nutzerdaten nicht, und die rund 55 MB
 * bleiben ausserhalb der Android-Sicherung, die oberhalb von 25 MB ganz ausfällt. Treffer haben
 * deshalb die id 0; eine eigene Zeile bekommen sie erst beim Verwenden (FoodItemRepository.stored).
 *
 * Daten: OpenFoodFacts, Open Database License (ODbL 1.0), https://world.openfoodfacts.org,
 * erzeugt von scripts/build_off_catalog.py.
 */
internal object FoodCatalog {
    /** Im Repo off_catalog.jsonl.gz: Beim Bauen entpackt Android solche Beilagen und streicht die Endung. */
    const val ASSET = "off_catalog.jsonl"
    private const val FILE = "food_catalog.db"

    /** Bei jeder Änderung am Tabellenaufbau erhöhen. */
    private const val SCHEMA = 1

    /** null, solange der Katalog noch aufgebaut wird; die Suche läuft dann ohne ihn. */
    @Volatile
    private var db: SupportSQLiteDatabase? = null

    /**
     * Öffnet den Katalog und baut ihn beim ersten Start oder bei einem neuen Katalog vorher auf. Der
     * Aufbau ist eine einzige Transaktion: Wird die App dabei beendet, beginnt der nächste Start neu.
     */
    fun open(context: Context) {
        // Die Dateigrösse dient als Version, ein neuer Katalog hat eine andere.
        val version = context.assets.open(ASSET).use { it.available() } + SCHEMA
        val callback = object : SupportSQLiteOpenHelper.Callback(version) {
            override fun onCreate(db: SupportSQLiteDatabase) = build(context, db)
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = build(context, db)
            override fun onDowngrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = build(context, db)
        }
        val config = SupportSQLiteOpenHelper.Configuration.builder(context)
            .name(FILE).callback(callback).noBackupDirectory(true).build()
        db = FrameworkSQLiteOpenHelperFactory().create(config).writableDatabase
    }

    /** Suchabfrage aus [FoodSearchIndex]; Tabellen und Spalten heissen hier gleich wie in der Hauptdatenbank. */
    fun query(sql: String, args: Array<String>): List<FoodItem> {
        val catalog = db ?: return emptyList()
        return catalog.query(sql, args).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.toFoodItem()) }
        }
    }

    fun byBarcode(barcode: String): FoodItem? =
        query("SELECT * FROM food_items WHERE barcode = ? LIMIT 1", arrayOf(barcode)).firstOrNull()?.copy(id = 0)

    /**
     * Übliche Nährwerte einer Zutat: der mittlere Wert aller Produkte, die genau so heissen. Einzelne
     * Ausreisser fallen damit weg. Mit weniger als drei Produkten zählt nur ein markenloser Eintrag.
     */
    fun typical(name: String): FoodItem? {
        val words = FoodSearchText.tokens(name, max = 8)
        val wanted = words.joinToString(" ")
        if (wanted.length < 3) return null
        val same = query(
            "SELECT food_items.* FROM ${FoodSearchIndex.TABLE} " +
                "JOIN food_items ON food_items.id = ${FoodSearchIndex.TABLE}.docid " +
                "WHERE ${FoodSearchIndex.TABLE} MATCH ? AND LENGTH(food_items.name) <= ${wanted.length + 4} LIMIT 500",
            arrayOf(words.joinToString(" ") { "name_norm:$it" })
        ).filter { food ->
            FoodSearchText.tokens(food.name, max = 8) == words &&
                with(NutritionSanity) { food.hasSearchableNutrition() && !food.looksInconsistent() }
        }.sortedBy { it.calories }
        val pick = if (same.size >= 3) same[same.size / 2]
        else same.firstOrNull { it.brand == null && it.barcode == null }
        return pick?.copy(id = 0, name = name, brand = null, barcode = null)
    }

    private fun build(context: Context, db: SupportSQLiteDatabase) {
        db.execSQL("DROP TABLE IF EXISTS food_items")
        db.execSQL("DROP TABLE IF EXISTS ${FoodSearchIndex.TABLE}")
        db.execSQL(
            "CREATE TABLE food_items(id INTEGER PRIMARY KEY, name TEXT NOT NULL, brand TEXT, barcode TEXT, " +
                "calories REAL, protein REAL, carbs REAL, fat REAL, fiber REAL, sugar REAL, salt REAL, " +
                "servingSize REAL, servingUnit TEXT, popularity INTEGER, timesUsed INTEGER)"
        )
        db.compileStatement("INSERT INTO food_items VALUES(NULL,?,?,?,?,?,?,?,?,?,?,?,?,?,0)").use { insert ->
            context.assets.open(ASSET).bufferedReader().useLines { lines ->
                for (line in lines) {
                    if (line.isBlank()) continue
                    insert.bindProduct(JSONObject(line))
                    insert.executeInsert()
                }
            }
        }
        db.execSQL("CREATE INDEX food_barcode ON food_items(barcode)")
        // Ohne Präfix-Index: 15 MB weniger, bei diesen Mengen kaum langsamer.
        FoodSearchIndex.createTable(db, prefixIndex = false)
        FoodSearchIndex.rebuild(db)
        db.execSQL("INSERT INTO ${FoodSearchIndex.TABLE}(${FoodSearchIndex.TABLE}) VALUES('optimize')")
    }

    /** Fehlende Angaben bleiben leer: unbekannt ist nicht null Gramm. */
    private fun SupportSQLiteStatement.bindProduct(product: JSONObject) {
        clearBindings()
        fun text(index: Int, key: String) {
            if (!product.isNull(key)) product.optString(key).trim().ifEmpty { null }?.let { bindString(index, it) }
        }
        bindString(1, product.getString("name"))
        text(2, "brand")
        text(3, "barcode")
        NUMBERS.forEachIndexed { i, key -> if (!product.isNull(key)) bindDouble(4 + i, product.getDouble(key)) }
        text(12, "servingUnit")
        bindLong(13, product.optLong("popularity"))
    }

    private val NUMBERS = listOf(
        "caloriesPer100g", "proteinPer100g", "carbsPer100g", "fatPer100g",
        "fiberPer100g", "sugarPer100g", "saltPer100g", "servingSize"
    )

    private fun Cursor.toFoodItem(): FoodItem {
        fun number(column: Int): Float? = if (isNull(column)) null else getFloat(column)
        return FoodItem(
            id = getInt(0),
            name = getString(1),
            brand = getString(2),
            barcode = getString(3),
            calories = number(4),
            protein = number(5),
            carbs = number(6),
            fat = number(7),
            fiber = number(8),
            sugar = number(9),
            salt = number(10),
            servingSize = number(11)?.takeIf { it > 0f && it <= 5000f } ?: 100f,
            servingUnit = getString(12)?.lowercase()?.takeIf { it in setOf("g", "ml", "kg", "l") } ?: "g",
            source = FoodSource.OPEN_FOOD_FACTS,
            popularity = getInt(13).coerceIn(0, 100)
        )
    }
}
