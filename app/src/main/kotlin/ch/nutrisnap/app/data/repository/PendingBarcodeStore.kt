package ch.nutrisnap.app.data.repository

import android.content.Context

/**
 * Barcodes, die ohne Netz gescannt wurden. Im Laden ist der Empfang oft weg –
 * statt den Scan verfallen zu lassen, wird der Code gemerkt und beim nächsten
 * Mal mit Verbindung nachgeladen. Danach liegt das Produkt lokal und der
 * nächste Scan trifft sofort.
 *
 * Bewusst SharedPreferences statt einer Tabelle: eine Handvoll Zahlen ohne
 * Beziehungen, die nach dem Nachladen wieder verschwinden.
 */
object PendingBarcodeStore {
    private const val PREFS = "pending_barcodes"
    private const val KEY = "codes"
    /** Mehr als das sammelt sich nur an, wenn das Nachladen dauerhaft scheitert. */
    private const val MAX = 50

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(context: Context): Set<String> =
        prefs(context).getStringSet(KEY, emptySet())?.toSet() ?: emptySet()

    fun add(context: Context, barcode: String) {
        val code = barcode.trim()
        if (code.isBlank()) return
        val next = (all(context) + code).toList().takeLast(MAX).toSet()
        // getStringSet liefert eine Instanz, die nicht veraendert werden darf -> neue Menge.
        prefs(context).edit().putStringSet(KEY, next).apply()
    }

    fun remove(context: Context, barcode: String) {
        val next = all(context) - barcode.trim()
        prefs(context).edit().putStringSet(KEY, next).apply()
    }
}
