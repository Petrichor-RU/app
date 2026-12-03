package nl.petrichor.app.ui

import dev.catbit.material_symbols.MaterialSymbols

/** Scrim on the first tab: the park scene is dimmed most, behind the most text drawn straight on it. */
private const val FIRST_TAB_SCRIM = 0.60f

/** Scrim on the last tab: the scene stays almost fully visible behind the weather. */
private const val LAST_TAB_SCRIM = 0.10f

/** The bottom-bar tabs, in display order; the app opens on the first one. */
internal enum class AppTab(
    val label: String,
    val icon: String,
) {
    SUGGESTIONS("Suggestions", MaterialSymbols.FOR_YOU),
    WARDROBE("Wardrobe", MaterialSymbols.CHECKROOM),
    JOURNAL("Journal", MaterialSymbols.BOOK),
    WEATHER("Weather", MaterialSymbols.CLOUD),
    ;

    /**
     * Surface overlay between the park scene and this tab's content. It falls linearly along the
     * bar from [FIRST_TAB_SCRIM] to [LAST_TAB_SCRIM], so the scene steadily emerges towards the
     * Weather tab. Derived from the position rather than set per tab, so reordering the tabs
     * keeps the steps even.
     */
    val scrimAlpha: Float
        get() = FIRST_TAB_SCRIM - (FIRST_TAB_SCRIM - LAST_TAB_SCRIM) * ordinal / (entries.size - 1)
}
