package nl.petrichor.app.data.affiliate


/** Currency code → symbol for price display; falls back to the code itself. */
internal fun currencySymbol(currencyCode: String?): String =
    when (currencyCode?.uppercase()) {
        "INR" -> "₹"
        "USD" -> "$"
        "EUR" -> "€"
        "GBP" -> "£"
        else -> currencyCode?.uppercase() ?: ""
    }

/** Formats an API price amount without a trailing ".0" for whole numbers. */
internal fun Double.formatPlain(): String = if (this == kotlin.math.floor(this)) toLong().toString() else toString()
