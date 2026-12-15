package nl.petrichor.app.ui.recommendation

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import kotlinx.collections.immutable.ImmutableMap
import nl.petrichor.app.data.recommendation.OutfitCandidate
import nl.petrichor.app.data.recommendation.RecommendationEngine
import nl.petrichor.app.data.wardrobe.ClothingPiece
import nl.petrichor.app.data.wardrobe.ClothingTypeWithSupertype
import nl.petrichor.app.ui.BoxMessage
import nl.petrichor.app.ui.ImageSize
import nl.petrichor.app.ui.icons.PhotoPlaceholderIcon
import nl.petrichor.app.ui.longLabel
import nl.petrichor.app.ui.rememberStoredImagePainter

private val SELFIE_BANNER_HEIGHT = 190.dp
private val SELFIE_ONLY_MAX_HEIGHT = 360.dp

/** One candidate card inside [CandidatePager], displaying optional journal header, selfie, and piece groups. */
@Composable
internal fun CandidateCard(
    candidate: OutfitCandidate,
    typeById: ImmutableMap<Long, ClothingTypeWithSupertype>,
    minHeight: Dp,
    onContentHeightMeasure: (Int) -> Unit,
    onMarkPieceLaundry: (ClothingPiece) -> Unit,
    modifier: Modifier = Modifier,
) {
    val groups = remember(candidate.pieces, typeById) { RecommendationEngine.groupsFor(candidate.pieces, typeById) }

    Card(
        modifier = modifier.fillMaxWidth().heightIn(min = minHeight),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.88f)),
    ) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .onSizeChanged { onContentHeightMeasure(it.height) }
                    .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            candidate.loggedEntry?.let { logged ->
                JournalCandidateHeader(dateLabel = logged.entry.wornOnDate.longLabel())
            }
            if (candidate.selfiePath != null) {
                SelfieBanner(photoPath = candidate.selfiePath, isSelfieOnly = groups.isEmpty())
            }
            if (groups.isEmpty() && candidate.selfiePath == null) {
                BoxMessage(
                    message = "No matching pieces in your wardrobe yet.",
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            groups.forEach { group ->
                CandidateGroupRow(
                    group = group,
                    onMarkLaundry = onMarkPieceLaundry,
                )
            }
        }
    }
}

@Composable
private fun JournalCandidateHeader(dateLabel: String) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MaterialSymbol(
            iconName = MaterialSymbols.BOOK,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(14.dp),
        )
        Text(
            text = "From your journal — $dateLabel",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun SelfieBanner(
    photoPath: String,
    isSelfieOnly: Boolean,
) {
    val sizeModifier =
        if (isSelfieOnly) {
            Modifier.widthIn(max = SELFIE_ONLY_MAX_HEIGHT * 4f / 3f).fillMaxWidth().aspectRatio(4f / 3f)
        } else {
            Modifier.fillMaxWidth().height(SELFIE_BANNER_HEIGHT)
        }
    Box(
        modifier =
            sizeModifier
                .clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainerLow),
        contentAlignment = Alignment.Center,
    ) {
        val painter = rememberStoredImagePainter(photoPath, ImageSize.FULL)
        if (painter != null) {
            Image(
                painter = painter,
                contentDescription = "Outfit selfie",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
            )
        } else {
            PhotoPlaceholderIcon(
                contentDescription = "Outfit selfie",
                modifier = Modifier.size(48.dp),
            )
        }
    }
}
