package eu.kanade.presentation.more

internal object ChapterBreak {
    const val INTERVAL_MS = 90_000L
    const val REWARD_MS = 60_000L
    const val OFFER_MS = 10_000L

    fun offerAllowed(now: Long, last: Long?, until: Long): Boolean =
        now >= until && (last == null || now - last >= OFFER_MS)
    fun eligible(now: Long, last: Long?, blockedUntil: Long, available: Boolean): Boolean =
        available && now >= blockedUntil && (last == null || now - last >= INTERVAL_MS)
}
