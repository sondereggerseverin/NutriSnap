package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.Recipe
import org.json.JSONObject

/**
 * Einmalige, von Claude kuratierte Aufräumung der Rezeptbibliothek (assets/recipe_cleanup_vN.json):
 * saubere deutsche Titel statt Social-Media-Captions und Archivierung leerer Fehlimporte.
 *
 * Sicherheitsnetz: Eine Änderung greift nur, wenn das Rezept (per Room-ID) noch den
 * Titel hat, von dem die Aufräumung ausging. Hat Severin es inzwischen selbst
 * umbenannt, bleibt es unangetastet.
 */
data class RecipeCleanupPlan(
    val version: Int,
    val renames: List<Rename>,
    val archive: List<Archive>
) {
    data class Rename(val id: Long, val from: String, val to: String)
    data class Archive(val id: Long, val from: String)

    /** Liefert die geänderten Rezepte (nur die, bei denen sich wirklich etwas ändert). */
    fun applyTo(recipes: List<Recipe>): List<Recipe> {
        val byId = recipes.associateBy { it.id }
        val changed = linkedMapOf<Long, Recipe>()
        for (r in renames) {
            val cur = changed[r.id] ?: byId[r.id] ?: continue
            if (!sameTitle(cur.title, r.from) || cur.title == r.to) continue
            changed[r.id] = cur.copy(title = r.to)
        }
        for (a in archive) {
            val cur = changed[a.id] ?: byId[a.id] ?: continue
            if (cur.isArchived || !sameTitle(cur.title, a.from)) continue
            changed[a.id] = cur.copy(isArchived = true, reviewedAt = cur.reviewedAt ?: System.currentTimeMillis())
        }
        return changed.values.toList()
    }

    /** Wie viele Rezepte [applyTo] ändern würde – für den Hinweis in der UI. */
    fun pendingCount(recipes: List<Recipe>): Int = applyTo(recipes).size

    companion object {
        private fun norm(s: String) = s.trim().replace(Regex("""\s+"""), " ")
        private fun sameTitle(a: String, b: String) = norm(a) == norm(b)

        fun parse(json: String): RecipeCleanupPlan {
            val o = JSONObject(json)
            val ren = o.optJSONArray("renames")
            val arc = o.optJSONArray("archive")
            return RecipeCleanupPlan(
                version = o.optInt("version", 1),
                renames = (0 until (ren?.length() ?: 0)).map { i ->
                    val r = ren!!.getJSONObject(i)
                    Rename(r.getLong("id"), r.getString("from"), r.getString("to"))
                },
                archive = (0 until (arc?.length() ?: 0)).map { i ->
                    val a = arc!!.getJSONObject(i)
                    Archive(a.getLong("id"), a.getString("from"))
                }
            )
        }
    }
}
