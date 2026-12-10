package nl.petrichor.app.data.guide

/**
 * One hand-written section of a location guide ("General" or one season): the manually chosen
 * [adviceKinds] plus an optional free-text [note] that the UI shows with an information icon.
 *
 * A section that is present in a [HandWrittenGuide] always overrides the automatic
 * [GuideEngine] advice for that part of the guide — even when both [adviceKinds] and [note]
 * are empty, in which case the section simply shows no advice rows.
 */
data class GuideSection(
    val adviceKinds: List<AdviceKind> = emptyList(),
    val note: String? = null,
) {
    /** True when the section carries nothing to show (no advice rows, no note). */
    val isEmpty: Boolean
        get() = adviceKinds.isEmpty() && note.isNullOrBlank()
}

/**
 * A bundled hand-written location guide for one GeoJSON area (see [BundledGuideAreas] and
 * [BundledLocationGuides]). All five sections are always defined; [areaName] is shown as a
 * subtitle under the "Location guide" header when the guide applies to the displayed place.
 */
data class HandWrittenGuide(
    val areaId: String,
    val areaName: String,
    val general: GuideSection,
    val winter: GuideSection,
    val spring: GuideSection,
    val summer: GuideSection,
    val autumn: GuideSection,
) {
    /** The hand-written section for [season]. */
    fun sectionFor(season: Season): GuideSection =
        when (season) {
            Season.WINTER -> winter
            Season.SPRING -> spring
            Season.SUMMER -> summer
            Season.AUTUMN -> autumn
        }
}
