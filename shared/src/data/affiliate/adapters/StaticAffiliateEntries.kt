package nl.petrichor.app.data.affiliate.adapters

import nl.petrichor.app.data.affiliate.AffiliateStore

/**
 * The hand-picked recommendations, in display order. Add entries here to pin more products;
 * restrict their visibility per country via the entry's [AffiliateStore.supportedCountries].
 *
 * The EarnKaro entries below are bitli.in short links that already carry the EarnKaro
 * affiliate redirect, so they are used exactly as listed and must never be crawled — each
 * resolves to a product page on uniqlo.com/nl. The stores gate the entries by country:
 * [AffiliateStore.UNIQLO] serves the Netherlands only. Every entry is gated to its
 * best-fitting clothing-type row ([StaticAffiliateEntry.typeName]) rather than always shown,
 * so the feed offers it when the weather suits that type; photos are bundled in the
 * EarnKaro*Images files where the store's image could be fetched, otherwise the card falls
 * back to the placeholder.
 */
internal val STATIC_ENTRIES: List<StaticAffiliateEntry> =
    listOf(
        StaticAffiliateEntry(
            store = AffiliateStore.HM,
            name = "H&M Jeans",
            url = "https://sovrn.co/6d09ikj",
            imageUrl = null,
            imageBase64 = HM_JEANS_IMAGE_BASE64,
            price = "€22.50",
            description = null,
            typeName = "Jeans",
            alwaysShow = true,
        ),
        // Sweatshirts — no direct type row, best fit is Sweaters; bitli.in links resolve to uniqlo.com/nl
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Unisex Oversized Sweatshirt",
            url = "https://bitli.in/aoilCa7",
            imageUrl = null,
            imageBase64 = UNIQLO_E481040_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Sweaters",
        ),
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Mens Milano Ribbed Crew Neck Jumper",
            url = "https://bitli.in/plNgrgk",
            imageUrl = null,
            imageBase64 = UNIQLO_E453754_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Sweaters",
        ),
        // Rain jackets — Jackets is the wet-weather type (suitableWhenWet)
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Mens BLOCKTECH Parka",
            url = "https://bitli.in/n43eke2",
            imageUrl = null,
            imageBase64 = UNIQLO_E488824_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Jackets",
        ),
        // Trousers — best fit is Pants (whose search term is "trousers")
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Womens Linen Blend Easy Trousers",
            url = "https://bitli.in/Kmg6Ep6",
            imageUrl = null,
            imageBase64 = UNIQLO_E473791_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Pants",
        ),
        // Fleece jackets — no direct type row, best fit is Jackets
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Womens Fluffy Yarn Fleece Full-Zip Jacket",
            url = "https://bitli.in/S0cyzx4",
            imageUrl = null,
            imageBase64 = UNIQLO_E449753_COL36_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Jackets",
        ),
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Womens Fluffy Yarn Fleece Full-Zip Jacket",
            url = "https://bitli.in/5gki8az",
            imageUrl = null,
            imageBase64 = UNIQLO_E449753_COL67_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Jackets",
        ),
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Unisex Fleece Lined Stand Blouson",
            url = "https://bitli.in/oKKIQBy",
            imageUrl = null,
            imageBase64 = UNIQLO_E487517_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Jackets",
        ),
        // Cardigans — knitwear, best fit is Sweaters
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Womens Lambswool V Neck Short Cardigan",
            url = "https://bitli.in/ezb52eR",
            imageUrl = null,
            imageBase64 = UNIQLO_E487515_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Sweaters",
        ),
        StaticAffiliateEntry(
            store = AffiliateStore.UNIQLO,
            name = "UNIQLO Mens 100% Merino V Neck Cardigan",
            url = "https://bitli.in/LL170O7",
            imageUrl = null,
            imageBase64 = UNIQLO_E450540_IMAGE_BASE64,
            price = null,
            description = null,
            typeName = "Sweaters",
        ),
    )
