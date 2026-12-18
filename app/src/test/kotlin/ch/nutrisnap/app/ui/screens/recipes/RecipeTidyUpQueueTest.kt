package ch.nutrisnap.app.ui.screens.recipes

import ch.nutrisnap.app.data.model.Recipe
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipeTidyUpQueueTest {

    @Test
    fun onlyUnreviewedUncookedActive_oldestFirst() {
        val list = listOf(
            Recipe(id = 1, title = "Neu", savedAt = 300),
            Recipe(id = 2, title = "Alt", savedAt = 100),
            Recipe(id = 3, title = "Gekocht", savedAt = 50, timesCooked = 2),
            Recipe(id = 4, title = "Archiv", savedAt = 60, isArchived = true),
            Recipe(id = 5, title = "Gesichtet", savedAt = 70, reviewedAt = 1)
        )
        assertEquals(listOf(2L, 1L), tidyUpQueue(list).map { it.id })
    }
}
