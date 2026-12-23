package eu.kanade.presentation.more

internal class AdBackoff {
    private var delay = 45_000L
    private var deadline = 0L
    fun remaining(now: Long) = (deadline - now).coerceAtLeast(0L)
    fun failed(now: Long): Long {
        val wait = delay
        deadline = now + wait
        delay = (wait * 2).coerceAtMost(600_000L)
        return wait
    }
    fun reset() {
        delay = 45_000L
        deadline = 0L
    }
}
