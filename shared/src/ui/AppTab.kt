package nl.petrichor.app.ui

import dev.catbit.material_symbols.MaterialSymbols

/**
 * The bottom-bar tabs, in display order; the app opens on the first one. Each tab carries its
 * own scrim strength (how much the park scene behind it is dimmed), so reordering the tabs can
 * never mismatch a tab with another tab's scrim.
 *
 * @param scrimAlpha surface overlay between the park scene and the tab content: the scene stays
 *   most visible on Weather and is dimmed most on Wardrobe so grid text stays readable.
 */
internal enum class AppTab(
    val label: String,
    val icon: String,
    val scrimAlpha: Float,
) {
    SUGGESTIONS("Suggestions", MaterialSymbols.FOR_YOU, 0.35f),
    WARDROBE("Wardrobe", MaterialSymbols.CHECKROOM, 0.60f),
    JOURNAL("Journal", MaterialSymbols.BOOK, 0.50f),
    WEATHER("Weather", MaterialSymbols.CLOUD, 0.10f),
}
