package app.nexo.vpn.data

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class PerAppPolicyTest {

    private val user = AppSettings(perAppMode = PerAppMode.BYPASS, perAppPackages = setOf("com.bank"))
    private fun sub(mode: PerAppMode? = null, set: List<String>? = null, add: List<String> = emptyList()) =
        Subscription(name = "s", url = "https://x", perAppMode = mode, perAppPackages = set, perAppPackagesAdd = add)

    @Test
    fun effectiveKeepsUserSettingsWithoutProviderParams() {
        assertEquals(PerAppMode.BYPASS to setOf("com.bank"), PerAppPolicy.effective(user, sub(), { true }))
        assertEquals(PerAppMode.BYPASS to setOf("com.bank"), PerAppPolicy.effective(user, null, { true }))
    }

    @Test
    fun effectiveProviderSetReplacesAndAddExtends() {
        assertEquals(
            PerAppMode.PROXY_ONLY to setOf("org.telegram.messenger"),
            PerAppPolicy.effective(user, sub(PerAppMode.PROXY_ONLY, listOf("org.telegram.messenger")), { true }),
        )
        assertEquals(
            PerAppMode.BYPASS to setOf("com.bank", "com.shop"),
            PerAppPolicy.effective(user, sub(add = listOf("com.shop")), { true }),
        )
    }

    @Test
    fun effectiveFallsBackWhenProxyOnlyAppsAreNotInstalled() {
        assertEquals(
            PerAppMode.BYPASS to setOf("com.bank"),
            PerAppPolicy.effective(user, sub(PerAppMode.PROXY_ONLY, listOf("org.telegram.messenger")), { false }),
        )
    }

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
