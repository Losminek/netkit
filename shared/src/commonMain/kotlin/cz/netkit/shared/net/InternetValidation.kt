package cz.netkit.shared.net

/*
 * Vlna 6 B6: whether the system confirmed internet access on the default network. Android reports it
 * as NET_CAPABILITY_VALIDATED (its own connectivity check passed) and NET_CAPABILITY_CAPTIVE_PORTAL (a
 * login page intercepts traffic). NetKit only reads these flags; it sends no probe of its own.
 */
enum class InternetValidation { VALIDATED, CAPTIVE_PORTAL, NOT_VALIDATED }

/** A captive portal wins over "validated" (the system clears VALIDATED there anyway, but be explicit). */
fun internetValidation(validated: Boolean, captivePortal: Boolean): InternetValidation = when {
    captivePortal -> InternetValidation.CAPTIVE_PORTAL
    validated -> InternetValidation.VALIDATED
    else -> InternetValidation.NOT_VALIDATED
}

/** Stable machine name for the diagnostic report JSON. */
fun internetValidationName(value: InternetValidation): String = when (value) {
    InternetValidation.VALIDATED -> "validated"
    InternetValidation.CAPTIVE_PORTAL -> "captive_portal"
    InternetValidation.NOT_VALIDATED -> "not_validated"
}
