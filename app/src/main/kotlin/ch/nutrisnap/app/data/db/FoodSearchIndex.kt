package ch.nutrisnap.app.data.db

import androidx.sqlite.db.SimpleSQLiteQuery
import androidx.sqlite.db.SupportSQLiteDatabase
import ch.nutrisnap.app.domain.FoodFuzzy
import ch.nutrisnap.app.domain.FoodSearchText
import ch.nutrisnap.app.data.model.FoodItem

/**
 * Normalisierter Volltext-Suchindex über food_items (FTS4, unabhängig von Rooms eigenem
 * food_items_fts-Index).
 *
 * - name_norm/brand_norm: ä/ö/ü/Ä/Ö/Ü → a/o/u, ß → ss (Diakritik-Entfernung). Weitere
 *   Akzente (é, è, …) und Gross-/Kleinschreibung erledigt der unicode61-Tokenizer.
 *   So finden "Rüebli", "ruebli" und "RÜEBLI" denselben Eintrag.
 * - prefix="2,3,4": schnelle Präfixsuche beim Tippen.
 * - Trigger halten den Index bei INSERT/UPDATE/DELETE von food_items synchron.
 *
 * Room kennt diese Tabelle nicht (kein @Entity) und validiert sie deshalb nicht; Zugriff nur
 * über @RawQuery. Alle Funktionen sind fehlertolerant: scheitert der Index, bleibt die App
 * mit der bisherigen Suche funktionsfähig.
 */
internal object FoodSearchIndex {
    const val TABLE = "food_search_fts"

    private fun norm(col: String) =
        "REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(REPLACE(COALESCE($col,''),'ä','a'),'Ä','a'),'ö','o'),'Ö','o'),'ü','u'),'Ü','u'),'ß','ss')"

    fun createTable(db: SupportSQLiteDatabase, prefixIndex: Boolean = true) {
        val prefix = if (prefixIndex) ", prefix=\"2,3,4\"" else ""
        db.execSQL(
            "CREATE VIRTUAL TABLE IF NOT EXISTS $TABLE USING fts4(" +
                "name_norm, brand_norm, tokenize=unicode61$prefix)"
        )
    }

    /** Legt Tabelle + Trigger an (idempotent). Füllt den Index NICHT. */
    fun createStructure(db: SupportSQLiteDatabase) {
        createTable(db)
        db.execSQL(
            """CREATE TRIGGER IF NOT EXISTS food_search_ai AFTER INSERT ON food_items BEGIN
                INSERT OR REPLACE INTO $TABLE(docid, name_norm, brand_norm)
                VALUES (new.id, ${norm("new.name")}, ${norm("new.brand")});
            END""".trimIndent()
        )
        db.execSQL(
            """CREATE TRIGGER IF NOT EXISTS food_search_ad AFTER DELETE ON food_items BEGIN
                DELETE FROM $TABLE WHERE docid = old.id;
            END""".trimIndent()
        )
        db.execSQL(
            """CREATE TRIGGER IF NOT EXISTS food_search_au AFTER UPDATE OF name, brand ON food_items BEGIN
                DELETE FROM $TABLE WHERE docid = old.id;
                INSERT OR REPLACE INTO $TABLE(docid, name_norm, brand_norm)
                VALUES (new.id, ${norm("new.name")}, ${norm("new.brand")});
            END""".trimIndent()
        )
    }

    /** Baut den Index komplett aus food_items neu auf. */
    fun rebuild(db: SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM $TABLE")
        db.execSQL(
            "INSERT INTO $TABLE(docid, name_norm, brand_norm) " +
                "SELECT id, ${norm("name")}, ${norm("brand")} FROM food_items"
        )
    }

    /** Struktur anlegen und bei leerem Index (aber vorhandenen Produkten) neu aufbauen. */
    fun ensure(db: SupportSQLiteDatabase) {
        runCatching {
            createStructure(db)
            val indexEmpty = db.query("SELECT 1 FROM $TABLE LIMIT 1").use { !it.moveToFirst() }
            if (indexEmpty) {
                val hasItems = db.query("SELECT 1 FROM food_items LIMIT 1").use { it.moveToFirst() }
                if (hasItems) rebuild(db)
            }
        }
    }

    /** Führt eine Suchabfrage aus: auf den eigenen Lebensmitteln oder auf dem mitgelieferten Katalog. */
    private fun interface Source {
        suspend fun run(sql: String, args: Array<String>): List<FoodItem>
    }

    private fun ownFoods(dao: FoodItemDao) = Source { sql, args -> dao.rawFoodQuery(SimpleSQLiteQuery(sql, args)) }
    private val catalog = Source { sql, args -> FoodCatalog.query(sql, args) }

    /** Die IDs des Katalogs gelten nur dort. */
    private fun List<FoodItem>.withoutIds() = map { it.copy(id = 0) }

    /**
     * Kandidaten für die Suche, eigene Lebensmittel vor dem Katalog: erst Präfix-Treffer über den
     * FTS-Index (schnell), bei zu wenig Treffern zusätzlich Teilstring-Treffer (z. B. "brot" →
     * "Vollkornbrot"). Fehlertolerant: bei jedem Fehler leere Liste, der Aufrufer fällt dann auf die
     * bisherige Suche zurück.
     */
    suspend fun candidates(
        dao: FoodItemDao,
        query: String,
        limit: Int = CANDIDATE_LIMIT,
        allowInfix: Boolean = true
    ): List<FoodItem> {
        val own = search(ownFoods(dao), query, limit, allowInfix)
        return own + search(catalog, query, limit, allowInfix && own.size < MIN_BEFORE_INFIX).withoutIds()
    }

    private suspend fun search(source: Source, query: String, limit: Int, allowInfix: Boolean): List<FoodItem> {
        val found = LinkedHashMap<Int, FoodItem>()
        for (m in FoodSearchText.matchQueries(query)) {
            runCatching { source.run(matchSql(limit), arrayOf(m)) }
                .getOrDefault(emptyList()).forEach { found.putIfAbsent(it.id, it) }
        }
        val tokens = FoodSearchText.tokens(query)
        if (allowInfix && found.size < MIN_BEFORE_INFIX && tokens.isNotEmpty() && tokens.sumOf { it.length } >= 3) {
            val where = tokens.joinToString(" AND ") { "($TABLE.name_norm || ' ' || $TABLE.brand_norm) LIKE ?" }
            val sql = "SELECT food_items.* FROM $TABLE JOIN food_items ON food_items.id = $TABLE.docid " +
                "WHERE $where $ORDER LIMIT $limit"
            runCatching { source.run(sql, tokens.map { "%$it%" }.toTypedArray()) }
                .getOrDefault(emptyList()).forEach { found.putIfAbsent(it.id, it) }
        }
        return found.values.toList()
    }

    /**
     * Tippfehler-Pfad: verkürzte Präfixe („brokoli" → „bro*") holen Kandidaten, die
     * Editierdistanz entscheidet. Läuft nur, wenn der normale Weg zu wenig gefunden hat –
     * die FTS-Anfrage ist indexiert, das Nachfiltern passiert auf höchstens [limit] Zeilen.
     */
    suspend fun fuzzyCandidates(
        dao: FoodItemDao,
        query: String,
        limit: Int = CANDIDATE_LIMIT
    ): List<FoodItem> {
        return fuzzySearch(ownFoods(dao), query, limit) + fuzzySearch(catalog, query, limit).withoutIds()
    }

    private suspend fun fuzzySearch(source: Source, query: String, limit: Int): List<FoodItem> {
        val tokens = FoodSearchText.tokens(query)
        if (tokens.isEmpty()) return emptyList()
        val found = LinkedHashMap<Int, FoodItem>()
        // 3 Zeichen deckt Tippfehler ab Position 4 ab; 2 Zeichen fängt Dreher im
        // dritten Buchstaben ("spagetti" vs. "spaghetti") noch mit.
        for (prefixLen in intArrayOf(3, 2)) {
            val match = FoodSearchText.fuzzyPrefixQuery(query, prefixLen) ?: continue
            runCatching { source.run(matchSql(limit), arrayOf(match)) }
                .getOrDefault(emptyList())
                .filter { FoodFuzzy.matchesAll(tokens, it.name) }
                .forEach { found.putIfAbsent(it.id, it) }
            if (found.size >= MIN_BEFORE_INFIX) break
        }
        return found.values.toList()
    }

    /**
     * Ohne Sortierung schneidet LIMIT bei einem grossen Katalog willkürlich ab – dann
     * fehlt die naheliegende Zeile in der Auswahl, die anschliessend gerankt wird.
     * Selbst getrackte und viel gescannte Produkte zuerst, danach der kürzere Name.
     */
    private const val ORDER =
        "ORDER BY food_items.timesUsed DESC, food_items.popularity DESC, LENGTH(food_items.name) ASC"

    private fun matchSql(limit: Int) =
        "SELECT food_items.* FROM $TABLE JOIN food_items ON food_items.id = $TABLE.docid " +
            "WHERE $TABLE MATCH ? $ORDER LIMIT $limit"

    private const val MIN_BEFORE_INFIX = 15

    /**
     * Mit der Sortierung oben stehen die brauchbaren Zeilen vorn, deshalb reicht ein
     * kleineres Fenster als ohne. Bei bis zu sechs Anfrage-Varianten je Tastenanschlag
     * entscheidet dieser Wert direkt, wie viele FoodItem-Objekte pro Suche entstehen.
     */
    private const val CANDIDATE_LIMIT = 250
}
