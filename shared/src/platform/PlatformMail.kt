package nl.petrichor.app.platform

/** Hands a `mailto:` link to the user's mail app. */
expect object PlatformMail {
    /**
     * Opens [mailtoUri] in the mail app. Returns false when no mail app could be opened, so the
     * caller can offer to copy the address instead. Web cannot detect this and always returns true.
     */
    suspend fun compose(mailtoUri: String): Boolean
}
