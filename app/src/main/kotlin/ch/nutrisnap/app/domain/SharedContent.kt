package ch.nutrisnap.app.domain

/** Was eine andere App oder das Widget an NutriSnap übergeben hat. Wird genau einmal verarbeitet. */
data class SharedContent(
    val url: String? = null,
    val batchUrls: List<String> = emptyList(),
    val recipeJson: String? = null,
    val openQuickAdd: Boolean = false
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

        /** Deep-Link aus dem Widget oder ein http(s)-Link; alles andere wird ignoriert. */
        fun fromViewLink(data: String?): SharedContent {
            val link = data?.trim().orEmpty()
            return when {
                link.equals(QUICK_ADD_LINK, ignoreCase = true) -> SharedContent(openQuickAdd = true)
                link.startsWith("http://", ignoreCase = true) ||
                    link.startsWith("https://", ignoreCase = true) -> SharedContent(url = link)
                else -> EMPTY
            }
        }

        const val QUICK_ADD_LINK = "nutrisnap://quickadd"
    }
}
