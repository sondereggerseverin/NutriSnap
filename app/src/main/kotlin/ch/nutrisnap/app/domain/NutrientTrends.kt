package ch.nutrisnap.app.domain

// ============================================================
// Nährstoffmangel-Trend: Vitamin-/Mineralstoff-Zufuhr der letzten Tage gegen die
// EU-NRV-Referenzwerte (siehe NutrientReferenceData.kt), ohne Datenbankzugriff.
//
// Die meisten Produkte nennen kaum Vitamine und Mineralstoffe. Ein fehlender Wert heisst
// «unbekannt», nicht «0». Früher zählte er als 0, und fast alles galt als kritisch.
// ============================================================

enum class DeficiencySeverity { NIEDRIG, KRITISCH }

data class NutrientDeficiencyTrend(
    val key: String,
    val label: String,
    val unit: String,
    /** Durchschnittliche Tages-Zufuhr in % der EU-NRV, über alle bewertbaren Tage. */
    val avgPctOfNrv: Int,
    /** Tage, an denen für diesen Nährstoff genug Angaben vorlagen. */
    val daysTracked: Int,
    /** Anzahl Tage mit < 25% NRV an diesem einzelnen Tag. */
    val daysCritical: Int,
    val severity: DeficiencySeverity
)

data class NutrientDeficiencyResult(
    /** Anzahl abgeschlossener Tage im Analysezeitraum mit mind. einem Tagebuch-Eintrag. */
    val trackedDays: Int,
    val minDaysRequired: Int,
    /** Nur Nährstoffe unter dem Schwellenwert, aufsteigend nach avgPctOfNrv sortiert. */
    val trends: List<NutrientDeficiencyTrend>,
    /** Nährstoffe mit genug Angaben für ein Urteil. */
    val ratedCount: Int = 0,
    /** Nährstoffe, zu denen die gegessenen Lebensmittel zu selten Angaben haben. */
    val unknownCount: Int = 0
) {
    val hasEnoughData: Boolean get() = trackedDays >= minDaysRequired
}

/** Ein Tagebuch-Eintrag: kcal und die bekannten Mikronährstoffe in Gramm. */
internal data class MicroIntake(val calories: Float, val micros: Map<String, Float>)

internal object NutrientTrends {
    const val MIN_TRACKED_DAYS = 5
    private const val LOW_THRESHOLD_PCT = 80
    private const val CRITICAL_THRESHOLD_PCT = 25

    /** So viel der Tageskalorien muss aus Einträgen mit bekanntem Wert stammen, sonst zählt der Tag nicht. */
    private const val MIN_COVERAGE = 0.7f

    /** @param days Einträge je abgeschlossenem Tag */
    fun analyze(days: List<List<MicroIntake>>): NutrientDeficiencyResult {
        if (days.size < MIN_TRACKED_DAYS) return NutrientDeficiencyResult(days.size, MIN_TRACKED_DAYS, emptyList())

        val rated = NRV_REFERENCE.mapNotNull { (key, reference) ->
            val percents = days.mapNotNull { percentOfReference(it, key, reference) }
            if (percents.size < MIN_TRACKED_DAYS) null else key to percents
        }
        val low = rated.mapNotNull { (key, percents) ->
            val average = percents.average().toInt()
            if (average >= LOW_THRESHOLD_PCT) return@mapNotNull null
            val (label, unit, _) = MICRO_META.getValue(key)
            NutrientDeficiencyTrend(
                key = key,
                label = label,
                unit = unit,
                avgPctOfNrv = average,
                daysTracked = percents.size,
                daysCritical = percents.count { it < CRITICAL_THRESHOLD_PCT },
                severity = if (average < CRITICAL_THRESHOLD_PCT) DeficiencySeverity.KRITISCH else DeficiencySeverity.NIEDRIG
            )
        }
        return NutrientDeficiencyResult(
            trackedDays = days.size,
            minDaysRequired = MIN_TRACKED_DAYS,
            trends = low.sortedBy { it.avgPctOfNrv },
            ratedCount = rated.size,
            unknownCount = NRV_REFERENCE.size - rated.size
        )
    }

    /**
     * Zufuhr eines Tages in % der Referenz, auf den ganzen Tag hochgerechnet. null, wenn zu wenig
     * davon bekannt ist.
     */
    private fun percentOfReference(day: List<MicroIntake>, key: String, reference: Float): Double? {
        val total = day.sumOf { it.calories.toDouble() }
        val known = day.filter { key in it.micros }
        val coverage = if (total > 0) known.sumOf { it.calories.toDouble() } / total else 0.0
        if (coverage < MIN_COVERAGE) return null
        return known.sumOf { it.micros.getValue(key).toDouble() } / coverage / reference * 100
    }
}
