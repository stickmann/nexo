package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class PerAppPolicyTest {

    @Test
    fun proxyOnlyRejectsEmptySelection() {
        expectIllegalArgument {
            PerAppPolicy.requireProxyOnlyPackages(emptySet(), "app.nexo.vpn")
        }
    }

    @Test
    fun proxyOnlyRejectsSelectionContainingOnlyOwnPackage() {
        expectIllegalArgument {
            PerAppPolicy.requireProxyOnlyPackages(setOf("app.nexo.vpn"), "app.nexo.vpn")
        }
    }

    @Test
    fun proxyOnlyExcludesOwnPackageAndBlankEntries() {
        val result = PerAppPolicy.requireProxyOnlyPackages(
            setOf("app.example.one", "app.nexo.vpn", "", "app.example.two"),
            "app.nexo.vpn"
        )
        assertEquals(listOf("app.example.one", "app.example.two"), result)
    }

    private fun expectIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected an empty effective allowlist to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: an empty allowlist must never widen VPN routing to all apps.
        }
    }
}
