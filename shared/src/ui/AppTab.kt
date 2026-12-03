package nl.petrichor.app.ui

import dev.catbit.material_symbols.MaterialSymbols

/**
 * The bottom-bar tabs, in display order; the app opens on the first one. Each tab sets its own
 * scrim strength, so it can be tuned per tab and stays with that tab when the order changes.
 *
 * @param scrimAlpha surface overlay between the park scene and this tab's content. Higher dims the
 *   scene more, for tabs with text drawn straight on it; the scene stays most visible on Weather.
 *   The current values fall linearly along the bar.
 */
internal enum class AppTab(
    val label: String,
    val icon: String,
    val scrimAlpha: Float,
) {
    SUGGESTIONS("Suggestions", MaterialSymbols.FOR_YOU, 0.60f),
    WARDROBE("Wardrobe", MaterialSymbols.CHECKROOM, 0.43f),
    JOURNAL("Journal", MaterialSymbols.BOOK, 0.27f),
    WEATHER("Weather", MaterialSymbols.CLOUD, 0.10f),
}
