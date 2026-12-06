package nl.petrichor.app.data.wardrobe

/**
 * Optional per-piece thermal warmth scale (`1..5`), capturing insulation/thickness independently
 * of clothing type and material.
 */
object WarmthLevel {
    const val MIN: Int = 1
    const val MAX: Int = 5
    val RANGE: IntRange = MIN..MAX

    private val labels: List<String> =
        listOf(
            "Very light",
            "Light",
            "Medium",
            "Warm",
            "Very warm",
        )

    /** Returns true when [level] is a valid warmth level in `1..5`. */
    fun isValid(level: Int?): Boolean = level != null && level in RANGE

    /** Human-readable label for a warmth level in `1..5`, or null if out of range. */
    fun label(level: Int): String? = labels.getOrNull(level - MIN)

    /** Numbered option label for selection dropdowns (e.g. `"3 — Medium"`). */
    fun optionLabel(level: Int): String? = label(level)?.let { "$level — $it" }
}
