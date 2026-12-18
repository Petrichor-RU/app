package nl.petrichor.app.data.wardrobe

/**
 * Closed catalogue of sample garment illustrations.
 *
 * Each entry binds a stable [slug] to the virtual `"default:<slug>"` [imagePath] stored on
 * in-memory default [ClothingPiece]s. UI layers map [slug] to their bundled drawable resources.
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

    companion object {
        const val IMAGE_PATH_PREFIX = "default:"
        private val bySlug: Map<String, DefaultClothingIcon> = entries.associateBy { it.slug }

        fun fromImagePath(imagePath: String): DefaultClothingIcon? =
            if (imagePath.startsWith(IMAGE_PATH_PREFIX)) {
                bySlug[imagePath.removePrefix(IMAGE_PATH_PREFIX)]
            } else {
                null
            }
    }
}
