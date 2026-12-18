package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.Recipe
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecipeCleanupPlanTest {

    private val plan = RecipeCleanupPlan(
        version = 1,
        renames = listOf(
            RecipeCleanupPlan.Rename(1, "Marry me Hähnchen 💍 Ingredients (serves 2):", "Marry-me-Hähnchen"),
            RecipeCleanupPlan.Rename(2, "Comment “RECIPE”", "Hüttenkäse-Zimtschnecken")
        ),
        archive = listOf(RecipeCleanupPlan.Archive(3, "Recipe? It’s at the end"))
    )

    @Test
    fun renamesAndArchivesMatchingRecipes() {
        val out = plan.applyTo(
            listOf(
                Recipe(id = 1, title = "Marry me Hähnchen 💍  Ingredients (serves 2):"),
                Recipe(id = 3, title = "Recipe? It’s at the end")
            )
        )
        assertEquals("Marry-me-Hähnchen", out.first { it.id == 1L }.title)
        assertTrue(out.first { it.id == 3L }.isArchived)
    }

    @Test
    fun skipsRecipesTheUserRenamedHimself() {
        val out = plan.applyTo(listOf(Recipe(id = 2, title = "Meine Zimtrollen")))
        assertTrue(out.isEmpty())
    }

    @Test
    fun secondRunChangesNothing() {
        val first = plan.applyTo(listOf(Recipe(id = 1, title = "Marry me Hähnchen 💍 Ingredients (serves 2):")))
        assertEquals(0, plan.pendingCount(first))
    }
}
