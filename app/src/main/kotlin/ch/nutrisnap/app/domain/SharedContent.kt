package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.MealType

/** Was eine andere App, das Widget oder eine Erinnerung an NutriSnap übergeben hat. Wird genau einmal verarbeitet. */
data class SharedContent(
    val url: String? = null,
    val batchUrls: List<String> = emptyList(),
    val recipeJson: String? = null,
    val openQuickAdd: Boolean = false,
    /** Mahlzeit fürs Hinzufügen; null = nach Tageszeit. */
    val meal: MealType? = null
) {
    val isRecipeShare: Boolean
        get() = !url.isNullOrBlank() || batchUrls.isNotEmpty() || !recipeJson.isNullOrBlank()

    companion object {
        val EMPTY = SharedContent()

        fun fromUrls(urls: List<String>): SharedContent = when (urls.size) {
            0 -> EMPTY
            1 -> SharedContent(url = urls.first())
            else -> SharedContent(batchUrls = urls)
        }

        /** Link, der das Hinzufügen für diese Mahlzeit öffnet. */
        fun quickAddLink(meal: MealType) = "$QUICK_ADD_LINK?meal=${meal.name}"

        /** Deep-Link aus Widget oder Erinnerung oder ein http(s)-Link; alles andere wird ignoriert. */
        fun fromViewLink(data: String?): SharedContent {
            val link = data?.trim().orEmpty()
            return when {
                link.substringBefore('?').equals(QUICK_ADD_LINK, ignoreCase = true) -> SharedContent(
                    openQuickAdd = true,
                    meal = MealType.entries.firstOrNull { link.endsWith("?meal=${it.name}") }
                )
                link.startsWith("http://", ignoreCase = true) ||
                    link.startsWith("https://", ignoreCase = true) -> SharedContent(url = link)
                else -> EMPTY
            }
        }

        const val QUICK_ADD_LINK = "nutrisnap://quickadd"
    }
}
