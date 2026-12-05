package com.foxnet.app.ui.home

/** Session state is deliberately in memory, not persisted or sent anywhere. */
internal class PrivacyWarningPolicy {
    private var acceptedInProcess = false

    enum class Mode { DETAILED, COMPACT }

    fun mode(acceptedCount: Int, hasMatches: Boolean): Mode? =
        when {
            acceptedInProcess || !hasMatches -> null
            acceptedCount < 3 -> Mode.DETAILED
            else -> Mode.COMPACT
        }

    fun accept(acceptedCount: Int): Int {
        acceptedInProcess = true
        return (acceptedCount.coerceIn(0, 3) + 1).coerceAtMost(3)
    }

    companion object {
        const val COMPACT_DELAY_MS = 3000L
    }
}
