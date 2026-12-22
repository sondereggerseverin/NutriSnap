package ch.nutrisnap.app.ui.screens.settings

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.DiaryEntry
import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.repository.DiaryRepository
import ch.nutrisnap.app.data.repository.RecipeRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * Zustand des Aufräum-Bereichs. Alle Zahlen stammen aus einer Prüfung, die nichts
 * verändert; gelöscht wird erst auf ausdrückliche Bestätigung.
 */
data class DataCleanupState(
    val checked: Boolean = false,
    val running: Boolean = false,
    /** Grenze der importierten Vorgeschichte; null = kein Import erkennbar. */
    val importUpTo: String? = null,
    val duplicates: Int = 0,
    val placeholders: Int = 0,
    val implausible: Int = 0,
    val implausibleSamples: List<DiaryEntry> = emptyList(),
    val duplicateRecipes: List<Recipe> = emptyList(),
    val lastResult: String? = null
)

class DataCleanupViewModel(app: Application) : AndroidViewModel(app) {
    private val db = NutriDatabase.getInstance(app)
    private val diaryDao = db.diaryDao()
    private val recipeDao = db.recipeDao()

    // Löschen immer über die Repositories: Sie löschen auch in der Cloud, sonst holt der nächste
    // Abgleich alles wieder zurück.
    private val diaryRepo = DiaryRepository(db)
    private val recipeRepo = RecipeRepository(db, app)

    private val _state = MutableStateFlow(DataCleanupState())
    val state: StateFlow<DataCleanupState> = _state

    fun check() {
        viewModelScope.launch {
            _state.value = _state.value.copy(running = true, lastResult = null)
            runCatching {
                val upTo = diaryDao.lastImportPlaceholderDate()
                DataCleanupState(
                    checked = true,
                    importUpTo = upTo,
                    duplicates = upTo?.let { diaryDao.countDuplicateEntries(it) } ?: 0,
                    placeholders = upTo?.let { diaryDao.countPlaceholderEntries(it) } ?: 0,
                    implausible = diaryDao.countImplausibleEntries(IMPLAUSIBLE_KCAL),
                    implausibleSamples = diaryDao.getImplausibleEntries(IMPLAUSIBLE_KCAL, SAMPLE_LIMIT),
                    duplicateRecipes = recipeDao.getRemovableDuplicateRecipes()
                )
            }.onSuccess { _state.value = it }
                .onFailure {
                    _state.value = _state.value.copy(
                        running = false,
                        lastResult = "Prüfung fehlgeschlagen"
                    )
                }
        }
    }

    /** Entfernt doppelte und namenlose Einträge der importierten Vorgeschichte. */
    fun cleanDiary() {
        val upTo = _state.value.importUpTo ?: return
        viewModelScope.launch {
            _state.value = _state.value.copy(running = true)
            val removed = runCatching {
                val ids = diaryDao.removableImportIds(upTo)
                diaryRepo.deleteEntries(ids)
                ids.size
            }.getOrNull()
            _state.value = _state.value.copy(
                running = false,
                lastResult = if (removed == null) "Aufräumen fehlgeschlagen"
                else "$removed Einträge entfernt"
            )
            if (removed != null) check()
        }
    }

    /** Löscht einen einzelnen, offensichtlich falsch gebuchten Eintrag. */
    fun deleteEntry(entry: DiaryEntry) {
        viewModelScope.launch {
            runCatching { diaryRepo.deleteEntry(entry) }
            check()
        }
    }

    /** Entfernt doppelte Rezepte; das älteste und alle im Tagebuch verwendeten bleiben. */
    fun removeDuplicateRecipes() {
        val recipes = _state.value.duplicateRecipes
        if (recipes.isEmpty()) return
        viewModelScope.launch {
            _state.value = _state.value.copy(running = true)
            var removed = 0
            for (recipe in recipes) {
                if (runCatching { recipeRepo.deleteRecipe(recipe) }.isSuccess) removed++
            }
            _state.value = _state.value.copy(running = false, lastResult = "$removed Rezepte entfernt")
            check()
        }
    }

    private companion object {
        /** Darüber ist ein einzelner Eintrag ohne Mengenangabe praktisch immer ein
         *  Rechenfehler – eine ganze Pfanne, die als Portion gebucht wurde. */
        const val IMPLAUSIBLE_KCAL = 3000f
        const val SAMPLE_LIMIT = 20
    }
}
