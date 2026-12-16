package nl.petrichor.app.ui.weather

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.catbit.material_symbols.MaterialSymbol
import dev.catbit.material_symbols.MaterialSymbols
import kotlinx.collections.immutable.ImmutableList
import kotlinx.collections.immutable.toImmutableList
import nl.petrichor.app.data.guide.AdviceKind
import nl.petrichor.app.data.guide.ClimateProfile
import nl.petrichor.app.data.guide.GuideEngine
import nl.petrichor.app.data.guide.HandWrittenGuide
import nl.petrichor.app.data.guide.Season
import kotlin.math.roundToInt

/**
 * The guide's advice cards: a "General" card first when that section has anything to show, then
 * one lightly season-tinted card per meteorological season (Winter → Autumn). These are the
 * only components in the guide with a background colour.
 *
 * When a bundled hand-written [guide] applies to the displayed place, every section comes from
 * the guide and overrides the automatic [GuideEngine] advice (a present-but-empty section shows
 * no advice rows). Without a guide, the [GuideEngine] advice is used and kinds already shown in
 * the General card are not repeated on the season cards. Temperature and rain always come from
 * the place's own [profile].
 */
@Composable
internal fun GuideSeasonCards(
    profile: ClimateProfile,
    guide: HandWrittenGuide? = null,
    modifier: Modifier = Modifier,
) {
    val generalAdvice = guide?.general?.adviceKinds ?: GuideEngine.generalAdvice(profile)
    val generalNote = guide?.general?.note
    val generalExcluded = if (guide == null) generalAdvice.toSet() else emptySet()
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (generalAdvice.isNotEmpty() || !generalNote.isNullOrBlank()) {
            GuideGeneralCard(advice = generalAdvice.toImmutableList(), note = generalNote)
        }
        Season.all.forEach { season ->
            val section = guide?.sectionFor(season)
            val advice =
                section?.adviceKinds
                    ?: GuideEngine.seasonAdvice(profile, season).filterNot { it in generalExcluded }
            SeasonCard(
                profile = profile,
                season = season,
                advice = advice.toImmutableList(),
                note = section?.note,
            )
        }
    }
}

@Composable
private fun SeasonCard(
    profile: ClimateProfile,
    season: Season,
    advice: ImmutableList<AdviceKind>,
    note: String?,
) {
    val summary = GuideEngine.seasonSummary(profile, season)
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = seasonCardColor(season)),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = season.displayName,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = "• ${summary.meanHigh.roundToInt()}° / ${summary.meanLow.roundToInt()}°",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.weight(1f))
                RainDrops(summary.meanPrecipitationMm)
            }
            if (advice.isNotEmpty()) {
                Spacer(Modifier.height(10.dp))
                advice.forEach { kind -> AdviceRow(kind) }
            }
            if (!note.isNullOrBlank()) {
                Spacer(Modifier.height(if (advice.isEmpty()) 10.dp else 6.dp))
                GuideNoteRow(note)
            }
        }
    }
}

/** One icon + sentence row per advice kind; everything shows at once, no second-level fold-outs. */
@Composable
internal fun AdviceRow(kind: AdviceKind) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        MaterialSymbol(
            iconName = kind.icon,
            contentDescription = null,
            size = 20.dp,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(text = kind.template, style = MaterialTheme.typography.bodyMedium)
    }
}

/** The hand-written note of a guide section, marked with an information icon. */
@Composable
internal fun GuideNoteRow(note: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.padding(vertical = 4.dp),
    ) {
        MaterialSymbol(
            iconName = MaterialSymbols.INFO,
            contentDescription = null,
            size = 20.dp,
            tint = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.width(8.dp))
        Text(text = note, style = MaterialTheme.typography.bodyMedium)
    }
}
