# PET-45 default dataset and first outfit recommendations

## Decision

Keep PET-49’s recommendation algorithm. PET-45 supplies a population estimate of comfort before the wearer gives feedback, and illustrated garments for roles the available wardrobe cannot fill. These solve independent problems. A person with a full wardrobe and zero surveys needs the prior. A person with survey history and a missing jacket may still need a sample jacket.

The project owner confirmed that the population prior should remain the starting point for PET-49’s personal ridge fit after the first usable survey. The wearer’s own ratings and thermal verdicts then adjust that fit. The owner also confirmed that owning a complete outfit should still allow a sample layer when the forecast calls for one.

## What the branch comparison establishes

Reviewed PET-45 at `53b753a` against its ancestor PET-49 at `c4c68cf`. The two additions fit PET-49’s design. Some PET-45 changes also alter which personal outfits can reach the scorer. Those changes need narrowing before accepting the branch.

| Area | PET-49 baseline | PET-45 implementation and assessment |
| --- | --- | --- |
| Comfort | Both recommendation entry points already support an injectable prior. The in-memory ridge fit combines predicted rating with thermal comfort and can rank outfits at zero surveys. | Both production entry points now supply `PopulationPrior.prior`. Its scaler and two ten-element weight vectors fit the existing interface. Keep this integration through personalisation. |
| Candidate construction | Clean personal garments feed separate logged and constructed paths. Base, mid and outer layers, full-body alternatives and distinct body combinations already exist. | `DefaultWardrobeCatalogue` augments only the constructed pool when temperature is available. That boundary keeps sample garments out of logged outfits and laundry replacements. Keep it. |
| Ranking | PET-49 estimates ideal warmth, scores the available combinations and selects up to three deterministically. | PET-45 changes the warmth scan, filters shorts in the cold, can require three upper layers and suppress full-body alternatives, and requires available footwear when the augmented pool contains a sample. These decisions can remove outfits before personal preferences are scored. |
| Presentation | The existing pager renders grouped pieces and weather advice. | PET-45 adds the forecast summary to the first result after selection at zero usable surveys. Sample cards use eight bundled PNGs derived from SVGs, carry a sample badge and omit the laundry action. Reuse this flow. |

The old plan prescribed a Bayesian trainer, persisted model state, explicit recommendation modes and a new slate selector. PET-49 already supplies the required fitting, scoring and selection behaviour. Its analytical prior also already accounts for temperature and rain, and its warmth encoding includes shorts. The old verification totals refer to revision `7b2df6a` on a different history.

## Implementation plan

### 1. Keep one population starting point

Use the existing offline fitter to join the 1,000 synthetic walk reviews to their source outfits. Keep matched comparisons together in the seed-42 split. Fit the scaler on training data and select regularisation and the ordinal thermal threshold on validation data. The inputs available to the app on day one are temperature, rain, garment warmth by body zone and upper layer count. Ship the scaler, direct rating weights and thermal weights with the analytical thermal baseline and threshold conversion folded in. Personal identifiers and synthetic observations stay outside the app.

Run both the synchronous and suspending engine paths with this prior. At zero usable surveys, it supplies the whole prediction. After feedback, PET-49 fits deviations about the same prior using its existing eligibility, regularisation and feature selection rules. A usable observation has known pieces, a usable temperature and a feeling score. A thermal verdict contributes to the thermal fit when present. The displayed first-use summary depends on the count of usable observations.

### 2. Fill missing roles using the available wardrobe

Use the forecast and PET-49’s layer eligibility rules to identify missing roles after filtering out archived garments and garments still in the laundry. With a known temperature, apply the following rules to constructed outfits.

| Available garments | Expected behaviour |
| --- | --- |
| None, including an entirely unavailable wardrobe | Offer the eight sample pieces to the generator. Resolve their garment types even before built-in types have loaded. Rank complete outfits for the weather. |
| One personal top | Keep that top as the base and supply sample bottoms. Retire both sample base tops. |
| Personal top and trousers | Keep the owned outfit eligible. Offer a sample mid or outer layer where the forecast calls for one. When both layers are appropriate and one is owned, fill the missing role. |
| A full-body piece | Count it as upper and lower coverage. Keep eligible personal split outfits and weather-appropriate layers available to the scorer. |
| All weather-relevant roles covered | Generate from personal garments alone. Sample headwear is optional in the empty catalogue and need not be added to a populated wardrobe. |

Use the eight existing negative-ID templates and the existing drawable mapping. Keep their lifetime within recommendations. Wardrobe storage, journal selection, logged laundry replacements and personal garment learning use genuine pieces. With missing temperature, preserve PET-49’s logged-outfit and textual fallback behaviour.

### 3. Preserve PET-49’s choices for the wearer

Restore PET-49’s candidate options before measuring the effect of the fitted prior. Specifically, keep shorter stacks, shorts and eligible full-body outfits available under PET-49’s existing rules. A sample elsewhere in the pool should leave footwear optional. Use the existing warmth scan as the comparison point for the changed lower-body assumption and zero-crossing rule. If a day-one outfit is unsuitable, first establish whether the alternative reached scoring, what score it received and whether it survived the candidate budget. Correct the demonstrated cold-start issue without imposing a new rule on all personal wardrobes.

Prefer personal garments through role coverage. Test mixed slates with and without the branch’s 0.02 penalty per sample and its fewer-samples tie-break. A penalty can favour an outfit missing the layer that backfill was meant to supply. Retain a sample preference only where it improves mixed slates and preserves the ordering among personal candidates. Keep the existing selector, logged outfit treatment, diversity and novelty rules.

### 4. Verify the added value against PET-49

The existing shared JVM and Android test suites and repository lint passed on `53b753a`. The offline fitter also reproduced the checked-in scaler and both sets of weights to six decimal places. Of 834 independent groups, 584 went to training, 125 to validation and 125 to test, giving 700, 150 and 150 walks respectively.

| Fitter benchmark on 150 test walks | Rating MAE | Ordinal log loss | Brier score | One-layer pairs ranked correctly |
| --- | ---: | ---: | ---: | ---: |
| Population prior | 0.8542 | 0.6803 | 0.4218 | 8/10 |
| Legacy hand-tuned formula | 1.5243 | 2.4533 | 0.9504 | 4/10 |
| Neutral fallback proxy | 1.0400 | 1.0986 | 0.6667 | 0/10 |

Log loss and Brier score describe the offline fitter’s ordinal probabilities. The app ranks candidates using a continuous thermal comfort score.

#### Direct comparison on the same held-out outfits

Both priors scored the same 150 synthetic walks in 125 held-out groups from the fitter’s seed-42 split. For each walk, the JVM production scorer received the original temperature, rain flag and garments with their recorded types, supertypes and materials. Each model started with zero personal observations and its own checked-in scaler and weights. PET-49’s analytical prior and the scoring implementation are identical at `c4c68cf` and `53b753a`. This comparison holds the outfit fixed so that candidate generation and slate selection cannot affect the result.

| Zero-survey result | PET-49 analytical prior | Population prior |
| --- | ---: | ---: |
| Mean absolute rating error (1–5 scale, lower is better) | 1.5626 | **0.8542** |
| Correct thermal verdicts | 104/150 (69.3%) | 106/150 (70.7%) |
| One-layer pairs ranked correctly | 9/10 | 8/10 |
| Precipitation pairs ranked correctly | 4/5 | 5/5 |

The population prior reduced mean absolute error by **0.7084 rating points (45.3%)**. A paired bootstrap that resampled whole comparison groups gave a 95% percentile interval of 0.50 to 0.91 points for that reduction (10,000 resamples, seed 42). This supports using the population prior for first-use rating predictions on outfits like these.

Thermal accuracy improved by two walks overall. Correct verdicts rose from 38 to 40 of 59 comfortable walks and from 39 to 41 of 53 overly warm walks, but fell from 27 to 25 of 38 overly cold walks. The two pair categories moved in opposite directions, leaving both priors at 13/15 overall. These data give no clear winner for ranking outfit alternatives.

To reproduce the comparison, take the test partition from the fitter’s `stratified_group_split` and call `ComfortModel.predict` on each outfit with `FittedComfortModel.fromPrior` for each prior. Compare the predicted rating with the review’s feeling score. Classify thermal sensation below −0.45 as too cold, above +0.45 as too warm, and the inclusive middle band as comfortable. For each matched pair with different observed ratings, count a success when the production combined score orders the walks in the same direction. Across all 150 walks, Python calculations using the fitter’s feature encoding and the checked-in coefficients reproduced the JVM rating, sensation and combined score for both priors to within 10⁻¹².

#### Remaining acceptance checks

1. **Isolate catalogue and ranking changes.** Fix the prior, weather, history and wardrobe. With full role coverage, compare the personal candidate sets and ordered recommendations against PET-49 using that same prior. With missing roles, verify the table above. Exercise both engine entry points, the first-slot summary, missing weather and logged laundry replacements.
2. **Check weather and diversity.** Use the existing empty, 24-piece and dress-inclusive fixtures at 4, 15 and 28 °C, dry and rainy. Measure first-slot body warmth and inspect the actual layers. Expect lighter winners as conditions warm in these fixtures and distinct body combinations where available. Record a pruning or scoring discrepancy if the cold fixture loses its warm option. Keep the checks specific to wardrobes with meaningful alternatives.
3. **Check adaptation.** Run the same chronological history through ridge fits explicitly given each prior. The existing evaluation harness uses the analytical default for its personalised ridge policy and ignores history in its fixed population policy. Neither measures the production combination by itself. Score each observation before fitting it. Report sparse- and rich-history rating error and thermal accuracy. Use the existing cold- and warm-sensitive fixtures to check the direction of change after 1, 2, 3, 5 and 10 surveys relative to day zero. Repeated feedback can reasonably select the same garments.
4. **Verify the user flow.** Exercise a mixed recommendation in the JVM Compose suite. Check the personal garment’s laundry callback, sample artwork and absence of a sample laundry action. Keep the app-level rendering scope in App.kt. Run the shared JVM and Android suites, desktop and Android builds, WebAssembly release build and repository lint on the implementation revision. Record the revision, failures and target coverage alongside the results.

Keep the population prior as the first-use rating baseline. Use the chronological comparison to establish how well PET-49 adapts from that starting point after personal feedback. Accept the catalogue when weather-appropriate gaps are filled and personal roles take over as they become available. Synthetic walks can establish reproducibility and expose ranking regressions. Real wearer feedback is needed to judge comfort outside those scenarios.
