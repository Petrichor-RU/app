package nl.petrichor.app.data.wardrobe

/**
 * Body coverage zone of a clothing supertype, used by the recommendation engine to group and
 * score pieces. Display-only group zones: a full-body piece forms its own group and accessories
 * are shown separately — neither carries warmth on its own.
 */
enum class CoverageZone {
    HEAD,
    UPPER,
    LOWER,
    FEET,
    FULL_BODY,
    ACCESSORIES,
}
