package nl.petrichor.app.data.guide

/**
 * The bundled hand-written location guides, keyed by the GeoJSON feature id in the bundled
 * [BundledGuideAreas] resource. Authored by us and shipped with the app; not user-editable.
 * Every guide defines all five sections — a section present here always replaces the automatic
 * [GuideEngine] advice for that part, even when it is empty. Advice kinds are chosen from the
 * existing [AdviceKind] values; [GuideSection.note] is the free-text piece the UI marks with an
 * information icon.
 */
object BundledLocationGuides {
    val guides: Map<String, HandWrittenGuide> =
        mapOf(
            "netherlands" to
                HandWrittenGuide(
                    areaId = "netherlands",
                    areaName = "The Netherlands",
                    general =
                        GuideSection(
                            adviceKinds = listOf(AdviceKind.LAYERED_CLOTHING),
                            note = "Dutch weather changes quickly; check the forecast before you set out.",
                        ),
                    winter =
                        GuideSection(
                            adviceKinds =
                                listOf(
                                    AdviceKind.THICK_JACKET,
                                    AdviceKind.RAIN_GEAR,
                                ),
                        ),
                    spring =
                        GuideSection(
                            adviceKinds = listOf(AdviceKind.LIGHT_JACKET),
                        ),
                    summer =
                        GuideSection(
                            adviceKinds = listOf(AdviceKind.BREATHABLE_FABRICS),
                        ),
                    autumn =
                        GuideSection(
                            adviceKinds =
                                listOf(
                                    AdviceKind.LIGHT_JACKET,
                                    AdviceKind.RAIN_GEAR,
                                ),
                        ),
                ),
        )
}
