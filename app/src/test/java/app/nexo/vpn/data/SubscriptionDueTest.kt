package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Test

class SubscriptionDueTest {
    private val hour = 3_600_000L
    private val now = 1_000 * hour

    @Test
    fun usesProviderIntervalOrTwelveHours() {
        val subs = listOf(
            Subscription(id = "fresh", name = "a", url = "https://a", lastUpdated = now - 11 * hour),
            Subscription(id = "stale", name = "b", url = "https://b", lastUpdated = now - 13 * hour),
            Subscription(id = "hourly", name = "c", url = "https://c", lastUpdated = now - 2 * hour, updateIntervalHours = 1),
            Subscription(id = "daily", name = "d", url = "https://d", lastUpdated = now - 13 * hour, updateIntervalHours = 24),
            Subscription(id = "never", name = "e", url = "https://e"),
        )
        assertEquals(listOf("stale", "hourly", "never"), SubscriptionUpdater.due(subs, now).map { it.id })
    }
}
