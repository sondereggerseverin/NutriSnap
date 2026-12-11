package ch.nutrisnap.app.data.repository

import android.content.Context
import androidx.sqlite.db.SupportSQLiteDatabase
import ch.nutrisnap.app.data.db.FoodSearchIndex
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.db.SearchVocab
import ch.nutrisnap.app.domain.GermanSearchTerms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

/**
 * Baut Wortschatz und Volltextindex der Lebensmittelsuche im Hintergrund auf.
 *
 * Der Room-Callback kann das nicht leisten: er läuft auf dem Thread, der die
 * Datenbank öffnet, und ein Index über 285 000 Produkte dauert dort zu lange.
 * Deshalb legt der Callback nur Tabelle und Trigger an, gefüllt wird hier –
 * direkt nach dem Katalog-Import, im selben IO-Scope.
 */
object SearchIndexMaintenance {

    /** Zeilen pro Transaktion beim Nachtragen der Suchbegriffe. */
    private const val BACKFILL_BATCH = 2_000

    /**
     * Index füllen, falls leer, und anschliessend fehlende Suchbegriffe nachtragen.
     * Idempotent und fehlertolerant – scheitert etwas, bleibt die Suche auf dem
     * bisherigen Stand benutzbar.
     */
    suspend fun ensureFilled(context: Context) = withContext(Dispatchers.IO) {
        val db = runCatching {
            NutriDatabase.getInstance(context).openHelper.writableDatabase
        }.getOrNull() ?: return@withContext
        runCatching { FoodSearchIndex.fillIfEmpty(db) }
        runCatching { backfillSearchTerms(db) }
        Unit
    }

    /**
     * Trägt die Suchbegriffe für Zeilen nach, die aus einer älteren App-Version
     * stammen (searchTerms IS NULL). Das UPDATE löst den FTS-Trigger aus, die Zeile
     * landet also direkt mit ihren Komposita im Index – ein zweiter Index-Neuaufbau
     * ist nicht nötig.
     *
     * Läuft in Stapeln und gibt zwischendurch ab, damit der Import-Scope nicht
     * minutenlang blockiert.
     */
    private suspend fun backfillSearchTerms(db: SupportSQLiteDatabase) {
        val vocab = SearchVocab.load(db)
        while (true) {
            val rows = ArrayList<Triple<Int, String, String?>>(BACKFILL_BATCH)
            db.query(
                "SELECT id, name, brand FROM food_items WHERE searchTerms IS NULL LIMIT $BACKFILL_BATCH"
            ).use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(1) ?: continue
                    rows += Triple(c.getInt(0), name, if (c.isNull(2)) null else c.getString(2))
                }
            }
            if (rows.isEmpty()) return
            db.beginTransaction()
            try {
                val stmt = db.compileStatement("UPDATE food_items SET searchTerms = ? WHERE id = ?")
                for ((id, name, brand) in rows) {
                    stmt.clearBindings()
                    stmt.bindString(1, GermanSearchTerms.forItem(name, brand, vocab))
                    stmt.bindLong(2, id.toLong())
                    stmt.executeUpdateDelete()
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            // Weniger als ein voller Stapel: das war der Rest.
            if (rows.size < BACKFILL_BATCH) return
            yield()
        }
    }

    /**
     * Erzwingt den Neuaufbau von Vokabular und Index. Für den Fall, dass der Katalog
     * ausgetauscht wurde und die Wortstatistik nicht mehr passt.
     */
    suspend fun rebuild(context: Context) = withContext(Dispatchers.IO) {
        runCatching {
            val db = NutriDatabase.getInstance(context).openHelper.writableDatabase
            SearchVocab.invalidate()
            FoodSearchIndex.fill(db)
            backfillSearchTerms(db)
        }
        Unit
    }
}
