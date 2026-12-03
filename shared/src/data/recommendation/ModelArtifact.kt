package nl.petrichor.app.data.recommendation

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import nl.petrichor.app.data.outfit.ModelState

/**
 * Compact schema v3 serialisable model payload persisted inside [ModelState.coefficientsJson].
 * Stores the explicit [featureSchemaVersion], reference [scaler], linear [ratingWeights] and
 * [thermalWeights], active per-garment IDs, and usable [observationCount].
 *
 * Legacy v3 payloads written before explicit schema encoding omitted [featureSchemaVersion];
 * decoding defaults a missing field to [LEGACY_UNVERSIONED_SCHEMA_VERSION] (`3`) rather than
 * inheriting [FeatureExtractor.FEATURE_SCHEMA_VERSION], so future schema bumps reject them.
 */
@Serializable
data class RecommendationModelArtifact(
    val featureSchemaVersion: Int = LEGACY_UNVERSIONED_SCHEMA_VERSION,
    val dataRevision: Long = 0L,
    val scaler: FeatureScaler,
    val ratingWeights: List<Double>,
    val thermalWeights: List<Double>,
    val activePieceIds: List<Long> = emptyList(),
    val observationCount: Int = 0,
) {
    companion object {
        /** Schema version assumed when decoding legacy payloads that omitted `featureSchemaVersion`. */
        internal const val LEGACY_UNVERSIONED_SCHEMA_VERSION = 3
    }
}

/**
 * In-memory decoded representation of a persisted [ModelState] (or a [ComfortPrior]),
 * parsed once per scoring run rather than per candidate.
 */
internal class DecodedModel(
    val dataRevision: Long,
    val scaler: FeatureScaler,
    val ratingWeights: DoubleArray,
    val thermalWeights: DoubleArray,
    val activePieceIds: List<Long>,
    val observationCount: Int,
) {
    val activePieceIndexById: Map<Long, Int> =
        activePieceIds.withIndex().associate { (index, pieceId) -> pieceId to index }

    val dimension: Int
        get() = ratingWeights.size

    companion object {
        private val artifactJson =
            Json {
                ignoreUnknownKeys = true
                encodeDefaults = true
            }

        /** Serialises [artifact] with default-valued fields (including `featureSchemaVersion`) preserved. */
        fun encode(artifact: RecommendationModelArtifact): String = artifactJson.encodeToString(artifact)

        /** Constructs a [DecodedModel] directly from a [ComfortPrior] with zero personal observations. */
        fun fromPrior(
            prior: ComfortPrior = DefaultComfortPrior.prior,
            dataRevision: Long = 0L,
        ): DecodedModel =
            DecodedModel(
                dataRevision = dataRevision,
                scaler = prior.scaler,
                ratingWeights = prior.ratingWeights.copyOf(),
                thermalWeights = prior.thermalWeights.copyOf(),
                activePieceIds = emptyList(),
                observationCount = 0,
            )

        @Suppress("TooGenericExceptionCaught") // malformed or legacy persisted JSON safely falls back rather than crashing ranking
        fun decode(
            state: ModelState?,
            expectedSchemaVersion: Int = FeatureExtractor.FEATURE_SCHEMA_VERSION,
        ): DecodedModel? {
            val validState = state?.takeIf { it.sampleCount > 0 && it.coefficientsJson.isNotBlank() }
            return validState?.let {
                try {
                    val artifact = artifactJson.decodeFromString<RecommendationModelArtifact>(it.coefficientsJson)
                    buildDecodedModel(artifact, expectedSchemaVersion)
                } catch (_: Exception) {
                    null
                }
            }
        }

        private fun buildDecodedModel(
            artifact: RecommendationModelArtifact,
            expectedSchemaVersion: Int,
        ): DecodedModel? =
            if (!isValidArtifact(artifact, expectedSchemaVersion)) {
                null
            } else {
                DecodedModel(
                    dataRevision = artifact.dataRevision,
                    scaler = artifact.scaler,
                    ratingWeights = artifact.ratingWeights.toDoubleArray(),
                    thermalWeights = artifact.thermalWeights.toDoubleArray(),
                    activePieceIds = artifact.activePieceIds,
                    observationCount = artifact.observationCount,
                )
            }

        private fun isValidArtifact(
            artifact: RecommendationModelArtifact,
            expectedSchemaVersion: Int,
        ): Boolean {
            val validPieces =
                artifact.activePieceIds.size <= FeatureExtractor.MAX_ACTIVE_PIECES &&
                    artifact.activePieceIds.all { it >= 0L } &&
                    artifact.activePieceIds.distinct().size == artifact.activePieceIds.size
            val dimension = FeatureExtractor.CORE_FEATURE_COUNT + artifact.activePieceIds.size
            return validPieces &&
                artifact.featureSchemaVersion == expectedSchemaVersion &&
                artifact.scaler.isValid() &&
                isValidVector(artifact.ratingWeights, dimension) &&
                isValidVector(artifact.thermalWeights, dimension) &&
                artifact.observationCount >= 0
        }

        private fun isValidVector(
            vector: List<Double>,
            dimension: Int,
        ): Boolean = vector.size == dimension && vector.all { it.isFinite() }
    }
}
