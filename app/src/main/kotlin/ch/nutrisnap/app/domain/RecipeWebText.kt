package ch.nutrisnap.app.domain

import java.io.IOException
import java.io.InterruptedIOException
import java.net.UnknownHostException

/** Seite geladen, aber mit HTTP-Fehler beantwortet. Fehlerseiten sind keine Rezepte. */
class HttpStatusException(val code: Int, url: String) : IOException("HTTP $code: $url")

/** Seite geladen, enthält aber keine erkennbaren Zutaten. */
class NoRecipeFoundException(url: String) : Exception("Kein Rezept erkannt: $url")

/** Reine Text- und Fehlerlogik des Web-Imports, ohne Android-Abhängigkeit testbar. */
object RecipeWebText {

    /**
     * Entfernt den Seitennamen hinter « - », « | » usw. Nur Trennzeichen mit Leerraum davor und
     * danach zählen: «Low-Carb-Brot» und «One-Pot-Pasta» blieben sonst als «Low» und «One» übrig.
     */
    fun cleanTitle(raw: String): String {
        val title = raw.trim()
        val cut = Regex("""\s+[-–—|]\s+""").find(title)?.range?.first ?: return title.trimEnd('|', ' ')
        return title.substring(0, cut).trim().ifBlank { title }
    }

    /** Menge + Einheit oder Zahl am Anfang: grobe Unterscheidung von Zutat und Menüpunkt. */
    private val quantity = Regex(
        """(?i)(^\s*[\d½¼¾⅓⅔]|\d+[.,]?\d*\s*(g|kg|mg|ml|cl|dl|l|el|tl|msp|prise|bund|dose|stk|stück|cup|cups|tbsp|tsp|oz|lb)\b)"""
    )

    /**
     * Zutaten aus beliebigen Listen einer Seite. Liefert nur dann etwas, wenn mindestens drei
     * Zeilen Mengen enthalten; sonst wurde die Navigation der Seite als Zutatenliste gespeichert.
     */
    fun ingredientsFromLists(lists: List<List<String>>): List<String> =
        lists.map { list -> list.map { it.trim() }.filter { it.length in 3..120 } }
            .maxByOrNull { list -> list.count { quantity.containsMatchIn(it) } }
            ?.takeIf { list -> list.count { quantity.containsMatchIn(it) } >= 3 }
            .orEmpty()

    /** Verständliche Meldung statt «Fehler: Unable to resolve host …». */
    fun errorMessage(t: Throwable): String = when {
        t is NoRecipeFoundException ->
            "Auf dieser Seite wurden keine Zutaten gefunden. Füge den Rezepttext von Hand ein oder nutze einen Screenshot."
        t is HttpStatusException && (t.code == 404 || t.code == 410) ->
            "Seite nicht gefunden – ist der Link noch gültig?"
        t is HttpStatusException && t.code in setOf(401, 402, 403, 429, 451) ->
            "Die Seite blockiert den automatischen Abruf. Füge den Rezepttext von Hand ein oder nutze einen Screenshot."
        t is HttpStatusException && t.code >= 500 ->
            "Die Seite ist gerade gestört – bitte später erneut versuchen."
        t is UnknownHostException -> "Keine Verbindung zur Seite – Internet und Link prüfen."
        t is InterruptedIOException -> "Zeitüberschreitung – bitte erneut versuchen."
        t is IOException -> "Seite konnte nicht geladen werden – Verbindung prüfen und erneut versuchen."
        t is IllegalArgumentException -> "Das ist kein gültiger Link."
        else -> "Import fehlgeschlagen – bitte erneut versuchen."
    }
}
