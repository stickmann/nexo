package app.nexo.vpn.data

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SubscriptionFetcherLimitsTest {

    @Test
    fun boundedReadAcceptsBodyAtLimit() {
        val bytes = byteArrayOf(1, 2, 3, 4)
        assertArrayEquals(bytes, SubscriptionFetcher.readBounded(ByteArrayInputStream(bytes), 4))
    }

    @Test
    fun boundedReadRejectsBodyOverLimit() {
        val bytes = byteArrayOf(1, 2, 3, 4, 5)
        try {
            SubscriptionFetcher.readBounded(ByteArrayInputStream(bytes), 4)
            fail("Expected oversized response to be rejected")
        } catch (expected: IllegalStateException) {
            // Expected: the stream exceeded the configured limit.
        }
    }

    @Test
    fun parserAcceptsExactlyTheConfiguredProfileLimit() {
        val links = (1..2).map { "vless://$UUID@server$it.example.com:443#S$it" }
        assertEquals(2, LinkParser.parseManyLimited(links.joinToString("\n"), maxProfiles = 2).size)
    }

    @Test
    fun parserRejectsMoreThanTheConfiguredProfileLimit() {
        val links = (1..3).map { "vless://$UUID@server$it.example.com:443#S$it" }
        try {
            LinkParser.parseManyLimited(links.joinToString("\n"), maxProfiles = 2)
            fail("Expected profile count above the limit to be rejected")
        } catch (expected: IllegalStateException) {
            // Expected: do not silently truncate subscriptions.
        }
    }

    private companion object {
        const val UUID = "b831381d-6324-4d53-ad4f-8cda48b30811"
    }
}
