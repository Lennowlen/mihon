package eu.kanade.presentation.more

internal object ChapterBreak {
    const val INTERVAL_MS = 90_000L
    fun eligible(now: Long, last: Long?, blockedUntil: Long, available: Boolean): Boolean =
        available && now >= blockedUntil && (last == null || now - last >= INTERVAL_MS)
}
