package nl.petrichor.app.data.recommendation

/**
 * Closed catalogue of sample garment illustrations.
 *
 * Each entry binds the virtual `"default:<slug>"` [imagePath] stored on in-memory default
 * [nl.petrichor.app.data.wardrobe.ClothingPiece]s to the Compose Multiplatform drawable resource
 * name `"default_<slug>"` in `shared/composeResources/drawable/`.
 */
enum class DefaultClothingIcon(
    val slug: String,
) {
    T_SHIRT("t_shirt"),
    SHIRT("shirt"),
    LONGSLEEVE("longsleeve"),
    SWEATER("sweater"),
    HOODIE("hoodie"),
    VEST("vest"),
    JACKET("jacket"),
    COAT("coat"),
    JEANS("jeans"),
    TROUSERS("trousers"),
    SHORTS("shorts"),
    CAP("cap"),
    BEANIE("beanie"),
    SCARF("scarf"),
    GLOVES("gloves"),
    ;

    /** Virtual `"default:<slug>"` image path stored on in-memory default pieces. */
    val imagePath: String
        get() = "$IMAGE_PATH_PREFIX$slug"

    /** Expected Compose Multiplatform drawable resource name (`"default_<slug>"`). */
    val drawableName: String
        get() = "$DRAWABLE_PREFIX$slug"

    companion object {
        const val IMAGE_PATH_PREFIX = "default:"
        const val DRAWABLE_PREFIX = "default_"
        private val bySlug: Map<String, DefaultClothingIcon> = entries.associateBy { it.slug }

        fun fromImagePath(imagePath: String): DefaultClothingIcon? =
            if (imagePath.startsWith(IMAGE_PATH_PREFIX)) {
                bySlug[imagePath.removePrefix(IMAGE_PATH_PREFIX)]
            } else {
                null
            }
    }
}
