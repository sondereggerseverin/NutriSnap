package ch.nutrisnap.app.data.db

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import ch.nutrisnap.app.domain.FoodFuzzy
import ch.nutrisnap.app.domain.FoodSearchText
import ch.nutrisnap.app.data.model.FoodItem

/**
 * Volltext-Suchindex über food_items.
 *
 * Bevorzugt **FTS5**: nur dort gibt es `bm25()`, also eine echte Relevanz direkt in
 * SQL. Das löst den eigentlichen Fehler der alten Suche – FTS4 lieferte nur ja/nein,
 * sortiert wurde danach nach `popularity, LENGTH(name)`. Weil 78 876 Produkte
 * popularity 6 und 70 705 genau 15 haben, entschied praktisch der kürzeste Name, und
 * das `LIMIT` schnitt den besten Treffer ab, bevor `FoodRanker` ihn überhaupt sah.
 *
 * Jetzt wählt SQL die [CANDIDATE_LIMIT] **relevantesten** Zeilen aus, die endgültige
 * Reihenfolge macht weiterhin `FoodRanker` (Beliebtheit, eigene Nutzung, Favoriten,
 * Datenqualität) – Relevanz und Geschäftslogik bleiben getrennt.
 *
 * Spalten: name_norm, brand_norm, terms (Komposita/Synonyme, siehe [SearchVocab]
 * und [ch.nutrisnap.app.domain.GermanSearchTerms]).
 *
 * FTS5 ist nicht auf jedem SQLite-Build vorhanden (minSdk 26), deshalb wird beim
 * Anlegen geprüft und bei Bedarf auf FTS4 zurückgefallen – dann ohne bm25, aber
 * funktionsfähig. Alle Funktionen sind fehlertolerant: scheitert der Index, bleibt
 * die App mit der LIKE-Suche benutzbar.
 */
internal object FoodSearchIndex {
    const val TABLE = "food_search_fts"

    enum class Flavour { NONE, FTS4, FTS5 }

    @Volatile
    var flavour: Flavour = Flavour.NONE
        private set

    private fun norm(col: String) =
        "REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(COALESCE($col,''),'ä','a'),'Ä','a'),'ö','o'),'Ö','o'),'ü','u'),'Ü','u'),'ß','ss')"

    /**
     * Legt Tabelle + Trigger an (idempotent) und merkt sich, welche FTS-Variante
     * tatsächlich existiert. Füllt den Index NICHT.
     */
    fun createStructure(db: SupportSQLiteDatabase) {
        flavour = detectExisting(db) ?: createTable(db)
        if (flavour != Flavour.NONE) createTriggers(db)
    }

    /** Variante einer bereits vorhandenen Tabelle aus ihrem DDL ablesen. */
    private fun detectExisting(db: SupportSQLiteDatabase): Flavour? = runCatching {
        db.query("SELECT sql FROM sqlite_master WHERE type='table' AND name='$TABLE'").use { c ->
            if (!c.moveToFirst()) return@runCatching null
            val sql = c.getString(0)?.lowercase() ?: return@runCatching null
            when {
                sql.contains("fts5") -> Flavour.FTS5
                sql.contains("fts4") || sql.contains("fts3") -> Flavour.FTS4
                else -> null
            }
        }
    }.getOrNull()

    private fun createTable(db: SupportSQLiteDatabase): Flavour {
        // remove_diacritics 2 bräuchte SQLite 3.27 (API 30); 1 genügt für ä/ö/ü/é,
        // ß erledigt norm() in SQL.
        val fts5 = runCatching {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE USING fts5(" +
                    "name_norm, brand_norm, terms, " +
                    "tokenize = \"unicode61 remove_diacritics 1\", prefix = \"2 3 4\")"
            )
        }.isSuccess
        if (fts5) return Flavour.FTS5

        val fts4 = runCatching {
            db.execSQL(
                "CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE USING fts4(" +
                    "name_norm, brand_norm, terms, tokenize=unicode61, prefix=\"2,3,4\")"
            )
        }.isSuccess
        return if (fts4) Flavour.FTS4 else Flavour.NONE
    }

    /**
     * FTS4 nutzt `docid`, FTS5 `rowid`; `INSERT OR REPLACE` kennt FTS5 nicht, dort
     * wird vorher gelöscht.
     */
    private fun createTriggers(db: SupportSQLiteDatabase) {
        val rowCol = if (flavour == Flavour.FTS5) "rowid" else "docid"
        val values =
            "(new.id, ${norm("new.name")}, ${norm("new.brand")}, ${norm("new.searchTerms")})"
        val insert = if (flavour == Flavour.FTS5) {
            "DELETE FROM $TABLE WHERE rowid = new.id; " +
                "INSERT INTO $TABLE(rowid, name_norm, brand_norm, terms) VALUES $values;"
        } else {
            "INSERT OR REPLACE INTO $TABLE(docid, name_norm, brand_norm, terms) VALUES $values;"
        }
        // Alte Trigger entfernen: sie schreiben noch die zweispaltige Fassung.
        for (t in listOf("food_search_ai", "food_search_ad", "food_search_au")) {
            runCatching { db.execSQL("DROP TRIGGER IF EXISTS $t") }
        }
        db.execSQL("CREATE TRIGGER food_search_ai AFTER INSERT ON food_items BEGIN $insert END")
        db.execSQL(
            "CREATE TRIGGER food_search_ad AFTER DELETE ON food_items BEGIN " +
                "DELETE FROM $TABLE WHERE $rowCol = old.id; END"
        )
        db.execSQL(
            "CREATE TRIGGER food_search_au AFTER UPDATE OF name, brand, searchTerms ON food_items BEGIN " +
                "DELETE FROM $TABLE WHERE $rowCol = old.id; $insert END"
        )
    }

    /** Baut den Index komplett aus food_items neu auf. */
    fun rebuild(db: SupportSQLiteDatabase) {
        if (flavour == Flavour.NONE) return
        val rowCol = if (flavour == Flavour.FTS5) "rowid" else "docid"
        db.execSQL("DELETE FROM $TABLE")
        db.execSQL(
            "INSERT INTO $TABLE($rowCol, name_norm, brand_norm, terms) " +
                "SELECT id, ${norm("name")}, ${norm("brand")}, ${norm("searchTerms")} FROM food_items"
        )
    }

    /**
     * Struktur anlegen und erkennen, ob die alte Fassung ersetzt werden muss.
     *
     * Läuft im Room-Callback, also auf dem öffnenden Thread: hier wird nur bei einem
     * kleinen Bestand gefüllt. Ein Katalog mit 285 000 Zeilen würde den App-Start
     * blockieren – den füllt [fillIfEmpty] im Hintergrund.
     */
    fun ensure(db: SupportSQLiteDatabase) {
        runCatching {
            if (needsUpgrade(db)) {
                runCatching { db.execSQL("DROP TABLE IF EXISTS $TABLE") }
                flavour = Flavour.NONE
            }
            createStructure(db)
            if (flavour == Flavour.NONE) return@runCatching
            SearchVocab.createStructure(db)
            if (!isEmpty(db)) return@runCatching
            val small = db.query("SELECT 1 FROM food_items LIMIT 1 OFFSET $INLINE_FILL_LIMIT")
                .use { !it.moveToFirst() }
            if (small) fill(db)
        }
    }

    fun isEmpty(db: SupportSQLiteDatabase): Boolean = runCatching {
        db.query("SELECT 1 FROM $TABLE LIMIT 1").use { !it.moveToFirst() }
    }.getOrDefault(false)

    /** Vokabular und Index gemeinsam aufbauen – das Vokabular muss zuerst stehen. */
    fun fill(db: SupportSQLiteDatabase) {
        if (flavour == Flavour.NONE) return
        if (SearchVocab.isEmpty(db)) SearchVocab.build(db)
        rebuild(db)
    }

    /**
     * Füllt einen leeren Index nach. Gehört in einen Hintergrund-Coroutine-Scope
     * (siehe [ch.nutrisnap.app.data.repository.SearchIndexMaintenance]).
     */
    fun fillIfEmpty(db: SupportSQLiteDatabase) {
        runCatching {
            createStructure(db)
            if (flavour == Flavour.NONE) return@runCatching
            SearchVocab.createStructure(db)
            if (isEmpty(db)) fill(db)
        }
    }

    /** Darüber dauert das Füllen zu lange für den öffnenden Thread. */
    private const val INLINE_FILL_LIMIT = 5_000

    /** Alte Fassung ohne `terms`-Spalte, oder FTS4 obwohl FTS5 verfügbar wäre. */
    private fun needsUpgrade(db: SupportSQLiteDatabase): Boolean = runCatching {
        db.query("SELECT sql FROM sqlite_master WHERE type='table' AND name='$TABLE'").use { c ->
            if (!c.moveToFirst()) return@runCatching false
            val sql = c.getString(0)?.lowercase() ?: return@runCatching false
            !sql.contains("terms")
        }
    }.getOrDefault(false)

    /**
     * Die [limit] relevantesten Kandidaten. Bei FTS5 entscheidet `bm25()`
     * (Name 10×, terms 3×, Marke 1×); selbst getrackte Lebensmittel bekommen einen
     * kleinen Bonus, damit sie nicht aus dem Fenster fallen. Fehlertolerant: bei
     * jedem Fehler leere Liste, der Aufrufer fällt auf die bisherige Suche zurück.
     */
    suspend fun candidates(
        dao: FoodItemDao,
        query: String,
        limit: Int = CANDIDATE_LIMIT,
        allowInfix: Boolean = true
    ): List<FoodItem> {
        val found = LinkedHashMap<Int, FoodItem>()
        for (m in FoodSearchText.matchQueries(query)) {
            runCatching { dao.rawFoodQuery(SimpleSQLiteQuery(matchSql(limit), arrayOf<Any>(m))) }
                .getOrDefault(emptyList()).forEach { found.putIfAbsent(it.id, it) }
            if (found.size >= limit) break
        }
        val tokens = FoodSearchText.tokens(query)
        if (allowInfix && found.size < MIN_BEFORE_INFIX && tokens.isNotEmpty() && tokens.sumOf { it.length } >= 3) {
            val where = tokens.joinToString(" AND ") {
                "($TABLE.name_norm || ' ' || $TABLE.brand_norm || ' ' || $TABLE.terms) LIKE ?"
            }
            val sql = "SELECT food_items.* FROM $TABLE JOIN food_items ON food_items.id = $TABLE.${rowCol()} " +
                "WHERE $where ORDER BY food_items.timesUsed DESC, food_items.popularity DESC LIMIT $limit"
            runCatching { dao.rawFoodQuery(SimpleSQLiteQuery(sql, tokens.map { "%$it%" }.toTypedArray<Any>())) }
                .getOrDefault(emptyList()).forEach { found.putIfAbsent(it.id, it) }
        }
        return found.values.toList()
    }

    /**
     * Tippfehler-Pfad: verkürzte Präfixe („brokoli" → „bro*") holen Kandidaten, die
     * Editierdistanz entscheidet.
     */
    suspend fun fuzzyCandidates(
        dao: FoodItemDao,
        query: String,
        limit: Int = CANDIDATE_LIMIT
    ): List<FoodItem> {
        val tokens = FoodSearchText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val found = LinkedHashMap<Int, FoodItem>()
        for (prefixLen in intArrayOf(3, 2)) {
            val match = FoodSearchText.fuzzyPrefixQuery(query, prefixLen) ?: continue
            runCatching { dao.rawFoodQuery(SimpleSQLiteQuery(matchSql(limit), arrayOf<Any>(match))) }
                .getOrDefault(emptyList())
                .filter { FoodFuzzy.matchesAll(tokens, it.name) }
                .forEach { found.putIfAbsent(it.id, it) }
            if (found.size >= MIN_BEFORE_INFIX) break
        }
        return found.values.toList()
    }

    private fun rowCol(): String = if (flavour == Flavour.FTS5) "rowid" else "docid"

    /**
     * FTS5: Relevanz entscheidet die Auswahl. bm25() ist negativ (kleiner = besser),
     * der timesUsed-Bonus wird deshalb abgezogen und ist bewusst klein – er soll
     * Reihenfolge nicht umdrehen, nur das Abschneiden verhindern.
     *
     * FTS4 hat kein bm25: dort bleibt es bei der alten Sortierung, aber mit
     * grösserem Fenster, damit `FoodRanker` genug Material hat.
     */
    private fun matchSql(limit: Int): String {
        val base = "SELECT food_items.* FROM $TABLE " +
            "JOIN food_items ON food_items.id = $TABLE.${rowCol()} WHERE $TABLE MATCH ? "
        return if (flavour == Flavour.FTS5) {
            base + "ORDER BY (bm25($TABLE, 10.0, 1.0, 3.0) " +
                "- min(food_items.timesUsed, 20) * $USAGE_BONUS) ASC LIMIT $limit"
        } else {
            base + "ORDER BY food_items.timesUsed DESC, food_items.popularity DESC, " +
                "LENGTH(food_items.name) ASC LIMIT $limit"
        }
    }

    /** Pro Tracking-Vorgang; 20 Vorgänge ≈ 1.0 bm25-Punkt, also klar unter einem Textmatch. */
    private const val USAGE_BONUS = 0.05

    private const val MIN_BEFORE_INFIX = 15

    /**
     * Mit echter Relevanzsortierung stehen die brauchbaren Zeilen vorn, aber das
     * Fenster darf nicht zu knapp sein: `FoodRanker` sortiert anschliessend nach
     * Beliebtheit und eigener Nutzung um.
     */
    private const val CANDIDATE_LIMIT = 250
}
