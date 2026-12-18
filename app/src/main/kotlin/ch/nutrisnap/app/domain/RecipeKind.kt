package ch.nutrisnap.app.domain

import ch.nutrisnap.app.data.model.Recipe
import ch.nutrisnap.app.data.model.RecipeCategory

/** Grobe Art der Zubereitung für den Schnellumschalter „Kochen / Backen“. */
enum class RecipeKind(val label: String) {
    ALL("Alles"),
    COOK("🍳 Kochen"),
    BAKE("🧁 Backen");

    fun matches(recipe: Recipe): Boolean = when (this) {
        ALL -> true
        BAKE -> RecipeKindDetector.isBaking(recipe)
        COOK -> !RecipeKindDetector.isBaking(recipe) &&
            recipe.category() != RecipeCategory.DRINK
    }
}

/**
 * Heuristik ohne KI: Backrezept = typisches Backwerk im Titel, oder Backofen/Backzeit
 * in der Anleitung zusammen mit Mehl/Backpulver/Teig. Ein Ofengemüse ist damit kein
 * Backrezept, ein Bananenbrot schon.
 */
object RecipeKindDetector {

    private val bakedGoods = listOf(
        "kuchen", "torte", "brot", "brötchen", "muffin", "brownie", "cookie", "keks",
        "plätzchen", "guetzli", "zopf", "pizza", "waffel", "scone", "cheesecake",
        "tarte", "strudel", "croissant", "zimtschnecke", "zimtschnitte", "cinnamon roll",
        "banana bread", "bananenbrot", "blondie", "biscuit", "cake", "bread", "bagel",
        "donut", "krapfen", "gebäck", "baked oats"
    )
    /** Pfannengerichte, die sonst über „cake“/„kuchen“ fälschlich als Backen gälten. */
    private val panExceptions = listOf("pancake", "pfannkuchen", "omelett")
    private val ovenHints = listOf(
        "backofen", "ofen", "backen", "°c", "umluft", "oberhitze", "bake", "oven", "preheat"
    )
    private val doughHints = listOf(
        "mehl", "backpulver", "hefe", "teig", "flour", "baking powder", "yeast", "dough"
    )

    fun isBaking(recipe: Recipe): Boolean {
        val title = recipe.title.lowercase()
        if (panExceptions.any { it in title }) return false
        if (bakedGoods.any { it in title }) return true
        val text = "${recipe.instructions}\n${recipe.ingredients}".lowercase()
        return ovenHints.any { it in text } && doughHints.any { it in text }
    }
}
