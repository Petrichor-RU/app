package nl.petrichor.app.ui

/**
 * How large a stored photo is decoded: small for grids and list rows, large for detail views.
 * Decoding to the size actually shown keeps memory and decode time down.
 */
internal enum class ImageSize(
    val maxDimension: Int,
) {
    THUMBNAIL(512),
    FULL(2048),
}
