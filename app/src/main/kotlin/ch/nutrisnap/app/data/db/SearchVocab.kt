package ch.nutrisnap.app.data.db

import androidx.sqlite.db.SupportSQLiteDatabase
import ch.nutrisnap.app.domain.CompoundSplitter
import ch.nutrisnap.app.domain.FoodSearchText

/**
 * Wortschatz der Lebensmittel-Suche, gewonnen aus dem Katalog selbst.
 *
 * Ein Wort, das in vielen Produktnamen eigenständig vorkommt ("brot", "pommes",
 * "kase", "joghurt"), ist ein brauchbarer Trennpunkt für Komposita. Damit baut sich
 * das Vokabular aus den 285 000 Katalognamen auf, statt aus einer Liste im Code:
 * neue Produktgruppen im nächsten Katalog bringen ihre Begriffe mit.
 *
 * Nur Tokens ab [CompoundSplitter.MIN_SEGMENT] Zeichen und mit mindestens [MIN_DF]
 * Vorkommen – darunter sind es Tippfehler, Marken-Fragmente und Mengenangaben.
 */
internal object SearchVocab {
    const val TABLE = "search_vocab"

    /** Unter fünf Vorkommen ist ein Token kein Wort, sondern ein Ausrutscher. */
    private const val MIN_DF = 5

    /** Begrenzt den Speicher beim Laden; die seltensten tragen nichts zur Trennung bei. */
    private const val MAX_TOKENS = 20_000

    private const val MIN_LEN = CompoundSplitter.MIN_SEGMENT
    private const val MAX_LEN = 24

    @Volatile
    private var cached: Set<String>? = null

    fun createStructure(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $TABLE (" +
                "token TEXT NOT NULL PRIMARY KEY, df INTEGER NOT NULL)"
        )
    }

    /**
     * Zählt die Tokens eines Namens in [df]. Je Name zählt jedes Token nur einmal,
     * sonst zählt "Brot mit Brot" doppelt.
     */
    fun count(df: MutableMap<String, Int>, name: String) {
        for (t in FoodSearchText.tokens(name, max = 12).toSet()) {
            if (t.length in MIN_LEN..MAX_LEN && !t.all { it.isDigit() }) {
                df[t] = (df[t] ?: 0) + 1
            }
        }
    }

    /** Schreibt die häufigen Tokens aus [df] in [TABLE] und liefert sie als Vokabular. */
    fun persist(db: SupportSQLiteDatabase, df: Map<String, Int>): Set<String> {
        createStructure(db)
        val kept = df.entries.asSequence()
            .filter { it.value >= MIN_DF }
            .sortedByDescending { it.value }
            .take(MAX_TOKENS)
            .toList()
        db.beginTransaction()
        try {
            db.execSQL("DELETE FROM $TABLE")
            val stmt = db.compileStatement("INSERT OR REPLACE INTO $TABLE(token, df) VALUES (?, ?)")
            for ((token, n) in kept) {
                stmt.clearBindings()
                stmt.bindString(1, token)
                stmt.bindLong(2, n.toLong())
                stmt.executeInsert()
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val result = kept.map { it.key }.toHashSet()
        cached = result
        return result
    }

    /**
     * Baut das Vokabular aus den bereits importierten Produktnamen. Wird gebraucht,
     * wenn der Index neu aufgebaut werden muss, das Katalog-Asset aber nicht mehr
     * gelesen wird (z. B. nach einem App-Update).
     */
    fun build(db: SupportSQLiteDatabase): Set<String> {
        val df = HashMap<String, Int>(1 shl 16)
        db.query("SELECT name FROM food_items").use { c ->
            while (c.moveToNext()) c.getString(0)?.let { count(df, it) }
        }
        return persist(db, df)
    }

    /** Geladenes Vokabular (gecacht). Leer, wenn noch nichts gebaut wurde. */
    fun load(db: SupportSQLiteDatabase): Set<String> {
        cached?.let { return it }
        val out = HashSet<String>(1 shl 14)
        runCatching {
            db.query("SELECT token FROM $TABLE").use { c ->
                while (c.moveToNext()) c.getString(0)?.let { out += it }
            }
        }
        val result = if (out.isEmpty()) emptySet() else out
        cached = result
        return result
    }

    fun isEmpty(db: SupportSQLiteDatabase): Boolean = runCatching {
        db.query("SELECT 1 FROM $TABLE LIMIT 1").use { !it.moveToFirst() }
    }.getOrDefault(true)

    /** Nach Katalog-Import / Index-Neuaufbau: Cache verwerfen. */
    fun invalidate() {
        cached = null
    }
}
