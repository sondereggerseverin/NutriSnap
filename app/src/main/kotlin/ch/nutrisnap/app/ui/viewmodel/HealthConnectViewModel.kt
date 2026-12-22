package ch.nutrisnap.app.ui.viewmodel

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import ch.nutrisnap.app.data.db.NutriDatabase
import ch.nutrisnap.app.data.model.HealthConnectCache
import ch.nutrisnap.app.data.repository.DailyTargetRepository
import ch.nutrisnap.app.data.repository.HealthConnectRepository
import ch.nutrisnap.app.data.repository.UserProfileRepository
import ch.nutrisnap.app.data.supabase.SupabaseSync
import ch.nutrisnap.app.domain.AdaptiveCalorieTarget
import ch.nutrisnap.app.health.HealthConnectManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import java.time.LocalDate

data class HealthConnectUiState(
    val todayData: HealthConnectCache? = null,
    val weeklyData: List<HealthConnectCache> = emptyList(),
    val isLoading: Boolean = false,
    val isHistoricalSyncing: Boolean = false,
    val hasPermission: Boolean = false,
    val isAvailable: Boolean = false,
    val syncError: String? = null
)

data class WeeklyStats(
    val avgWeightKg: Double?,       // null if no data
    val weightTrend: Double?,       // kg change vs previous week (negative = lost weight)
    val avgActiveKcal: Double,      // average activity calories this week
    val kcalTrend: Double?,         // kcal change vs previous week
    val daysWithWeight: Int,
    val daysWithKcal: Int
)

class HealthConnectViewModel(app: Application) : AndroidViewModel(app) {

    private val db = NutriDatabase.getInstance(app)
    private val manager = HealthConnectManager(app)
    private val profileRepo = UserProfileRepository(db)
    private val repository = HealthConnectRepository(manager, db.healthConnectDao(), profileRepo)

    private val prefs = app.getSharedPreferences("health_connect", Application.MODE_PRIVATE)

    private val _uiState = MutableStateFlow(HealthConnectUiState())
    val uiState: StateFlow<HealthConnectUiState> = _uiState.asStateFlow()

    /** Tagesziel wie auf Start und im Tagebuch. */
    private val todayTarget = DailyTargetRepository(app, db).observe(LocalDate.now())

    val adjustedCalorieGoal: StateFlow<Int> = todayTarget.map { it.kcal }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 2000)

    /** Weekly stats computed from the last 30 days of data */
    val weeklyStats: StateFlow<WeeklyStats?> = repository.getLast30Days()
        .map { all ->
            if (all.isEmpty()) return@map null
            val sorted = all.sortedBy { it.date }
            val thisWeek  = sorted.takeLast(7)
            val prevWeek  = sorted.dropLast(7).takeLast(7)

            // Weight averages
            val thisWeekWeights = thisWeek.mapNotNull { it.weightKg }
            val prevWeekWeights = prevWeek.mapNotNull { it.weightKg }
            val avgWeight = if (thisWeekWeights.isNotEmpty()) thisWeekWeights.average() else null
            val weightTrend = if (thisWeekWeights.isNotEmpty() && prevWeekWeights.isNotEmpty())
                thisWeekWeights.average() - prevWeekWeights.average() else null

            // Calorie averages (only days with actual activity > 0 and real data)
            val thisWeekKcal = thisWeek.mapNotNull { it.activeCaloriesKcal }.filter { it > 10.0 }
            val prevWeekKcal = prevWeek.mapNotNull { it.activeCaloriesKcal }.filter { it > 10.0 }
            val avgKcal = if (thisWeekKcal.isNotEmpty()) thisWeekKcal.average() else 0.0
            val kcalTrend = if (thisWeekKcal.isNotEmpty() && prevWeekKcal.isNotEmpty())
                thisWeekKcal.average() - prevWeekKcal.average() else null

            WeeklyStats(
                avgWeightKg = avgWeight,
                weightTrend = weightTrend,
                avgActiveKcal = avgKcal,
                kcalTrend = kcalTrend,
                daysWithWeight = thisWeekWeights.size,
                daysWithKcal = thisWeekKcal.size
            )
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** Rechenweg zum Tagesziel; null bei fixem Ziel oder unvollständigem Profil. */
    val adaptiveDailyTarget: StateFlow<AdaptiveCalorieTarget?> = todayTarget.map { it.adaptive }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    init {
        val available = HealthConnectManager.isAvailable(app)
        _uiState.update { it.copy(isAvailable = available) }
        if (available) {
            observeData()
            checkPermissionsAndSync()
        }
    }

    private fun observeData() {
        viewModelScope.launch {
            repository.getTodayData().collect { cache ->
                _uiState.update { it.copy(todayData = cache) }
            }
        }
        viewModelScope.launch {
            repository.getLast7Days().collect { list ->
                _uiState.update { it.copy(weeklyData = list) }
            }
        }
    }

    private fun checkPermissionsAndSync() {
        viewModelScope.launch {
            val hasPerm = runCatching { repository.hasPermissions() }.getOrDefault(false)
            _uiState.update { it.copy(hasPermission = hasPerm) }
            if (hasPerm) {
                syncNow()
                // Also kick off historical sync in background
                syncHistorical()
            }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, syncError = null) }
            repository.syncToday()
                .onSuccess { cache ->
                    _uiState.update { it.copy(isLoading = false, todayData = cache, syncError = null) }
                    pushHealthDaily(cache)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            syncError = "${err::class.simpleName}: ${err.message ?: "Unbekannter Fehler"}"
                        )
                    }
                }
        }
    }

    /**
     * Pusht Aktivkalorien/Schritte eines Tages nach Supabase (health_daily), damit die
     * Web-App den Sport-Bonus im adaptiven Kalorienziel mitberechnen kann. Android bleibt
     * die alleinige Quelle (Health Connect / Samsung Health SDK); Fehler sind nicht
     * kritisch fuer die App-Funktion und werden nur geloggt.
     */
    private fun pushHealthDaily(cache: HealthConnectCache) {
        viewModelScope.launch {
            runCatching { SupabaseSync.upsertHealthDaily(listOf(cache)) }
                .onFailure { android.util.Log.w("HealthConnect", "Push health_daily fehlgeschlagen: ${it.message}") }
        }
    }

    private fun pushHistoricalHealthDaily() {
        viewModelScope.launch {
            runCatching {
                val days = repository.getLast30Days().firstOrNull().orEmpty()
                    .filter { it.activeCaloriesKcal != null || it.steps > 0 || it.weightKg != null }
                if (days.isNotEmpty()) SupabaseSync.upsertHealthDaily(days)
            }.onFailure { android.util.Log.w("HealthConnect", "Push historical health_daily fehlgeschlagen: ${it.message}") }
        }
    }

    /**
     * Ein halbes Jahr nur einmal am Tag: Tage ganz ohne Uhr-Daten würden sonst bei jedem Start
     * einzeln neu abgefragt. Dazwischen genügen die letzten Tage, für die noch Werte nachkommen.
     */
    fun syncHistorical() {
        viewModelScope.launch {
            _uiState.update { it.copy(isHistoricalSyncing = true) }
            val today = LocalDate.now().toString()
            val scanned = prefs.getString(KEY_HISTORY_SCANNED, null) == today
            repository.syncHistorical(if (scanned) HealthConnectRepository.RECENT_REFRESH_DAYS else HISTORY_DAYS)
                .onSuccess {
                    prefs.edit().putString(KEY_HISTORY_SCANNED, today).apply()
                    pushHistoricalHealthDaily()
                }
                .onFailure { err ->
                    // Historical sync errors are silent (non-blocking)
                    android.util.Log.w("HealthConnect", "Historical sync failed: ${err.message}")
                }
            _uiState.update { it.copy(isHistoricalSyncing = false) }
        }
    }

    fun onPermissionGranted() {
        viewModelScope.launch {
            delay(500)
            val hasPerm = runCatching { repository.hasPermissions() }.getOrDefault(false)
            _uiState.update { it.copy(hasPermission = hasPerm) }
            if (hasPerm) {
                syncNow()
                // Vielleicht ist jetzt mehr freigegeben als beim letzten Durchlauf von heute.
                prefs.edit().remove(KEY_HISTORY_SCANNED).apply()
                syncHistorical()
            }
        }
    }

    fun retrySync() {
        viewModelScope.launch {
            _uiState.update { it.copy(syncError = null) }
            checkPermissionsAndSync()
        }
    }

    private companion object {
        const val HISTORY_DAYS = 180
        const val KEY_HISTORY_SCANNED = "history_scanned_on"
    }
}
