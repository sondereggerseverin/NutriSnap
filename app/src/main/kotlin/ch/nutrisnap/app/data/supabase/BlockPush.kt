package ch.nutrisnap.app.data.supabase

/**
 * Lädt [rows] mit einer Anfrage hoch. Lehnt die Cloud den Block wegen seines Inhalts ab, wird er
 * halbiert, bis nur die fehlerhaften Zeilen übrig sind. Sonst hielte ein einziger kaputter
 * Eintrag alle anderen auf.
 *
 * @param isContentError true, wenn es an den Daten liegt. Andere Fehler (Netz, Anmeldung) betreffen
 *   alle Zeilen und werden geworfen.
 * @return die einzeln abgelehnten Zeilen mit dem Grund
 */
internal suspend fun <T> pushBlock(
    rows: List<T>,
    isContentError: (Throwable) -> Boolean,
    push: suspend (List<T>) -> Unit
): List<Pair<T, Throwable>> {
    val error = runCatching { push(rows) }.exceptionOrNull() ?: return emptyList()
    if (!isContentError(error)) throw error
    if (rows.size == 1) return listOf(rows.single() to error)
    val middle = rows.size / 2
    return pushBlock(rows.subList(0, middle), isContentError, push) +
        pushBlock(rows.subList(middle, rows.size), isContentError, push)
}
