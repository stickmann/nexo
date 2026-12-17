package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubscriptionUpdatePolicyTest {

    private val requested = Subscription(
        id = "sub-1",
        name = "Primary",
        url = "https://example.com/sub"
    )

    @Test
    fun acceptsResultWhenSubscriptionStillExistsWithSameUrl() {
        assertTrue(SubscriptionUpdatePolicy.canApply(requested, requested))
    }

    @Test
    fun rejectsResultWhenSubscriptionWasDeleted() {
        assertFalse(SubscriptionUpdatePolicy.canApply(null, requested))
    }

    @Test
    fun rejectsResultWhenSubscriptionUrlChangedDuringFetch() {
        val edited = requested.copy(url = "https://example.com/updated")
        assertFalse(SubscriptionUpdatePolicy.canApply(edited, requested))
    }

    @Test
    fun rejectsResultForDifferentSubscriptionId() {
        val other = requested.copy(id = "sub-2")
        assertFalse(SubscriptionUpdatePolicy.canApply(other, requested))
    }

    @Test
    fun resolveUrlChangeUsesNewUrl() {
        assertEquals(
            "https://new.example.com/sub",
            SubscriptionUpdatePolicy.resolveUrlChange("https://old.example.com/sub", "https://new.example.com/sub", ""),
        )
    }

    @Test
    fun resolveUrlChangeReplacesDomainOnly() {
        assertEquals(
            "https://new.example.com/sub?token=abc",
            SubscriptionUpdatePolicy.resolveUrlChange("https://old.example.com/sub?token=abc", "", "new.example.com"),
        )
    }

    @Test
    fun resolveUrlChangeReturnsNullWhenNoChange() {
        assertNull(SubscriptionUpdatePolicy.resolveUrlChange("https://example.com/sub", "", ""))
        assertNull(SubscriptionUpdatePolicy.resolveUrlChange("https://example.com/sub", "https://example.com/sub", ""))
    }

    @Test
    fun resolveUrlChangeRejectsInvalidUrl() {
        assertNull(SubscriptionUpdatePolicy.resolveUrlChange("https://example.com/sub", "not-a-url", ""))
        assertNull(SubscriptionUpdatePolicy.resolveUrlChange("https://example.com/sub", "", "evil.com/x?"))
        assertNull(SubscriptionUpdatePolicy.resolveUrlChange("https://example.com/sub", "", "user@evil.com"))
    }

    @Test
    fun updateIntervalKeptWhenProviderOmitsIt() {
        assertEquals(6, SubscriptionUpdatePolicy.updateInterval(previous = 6, received = 0))
        assertEquals(2, SubscriptionUpdatePolicy.updateInterval(previous = 6, received = 2))
        assertEquals(0, SubscriptionUpdatePolicy.updateInterval(previous = 0, received = 0))
    }
}
