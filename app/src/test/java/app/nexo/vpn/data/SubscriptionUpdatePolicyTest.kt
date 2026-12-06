package app.nexo.vpn.data

import org.junit.Assert.assertFalse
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
}
