package app.nexo.vpn.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class UpdaterTest {
    private val names = listOf(
        "nexo-1.2.0-arm64-v8a.apk", "nexo-1.2.0-armeabi-v7a.apk",
        "nexo-1.2.0-x86_64.apk", "nexo-1.2.0-universal.apk",
    )

    @Test
    fun versionComparison() {
        assertTrue(Updater.isNewer("1.0.1", "1.0.0"))
        assertTrue(Updater.isNewer("1.10.0", "1.9.9"))
        assertTrue(Updater.isNewer("2.0", "1.9.9"))
        assertFalse(Updater.isNewer("1.0.0", "1.0.0"))
        assertFalse(Updater.isNewer("1.0.0", "1.0.1"))
        assertFalse(Updater.isNewer("1.0.0-beta", "1.0.0"))
    }

    @Test
    fun picksApkForDeviceAbi() {
        assertEquals("nexo-1.2.0-arm64-v8a.apk", Updater.pickAsset(names, listOf("arm64-v8a", "armeabi-v7a")))
        assertEquals("nexo-1.2.0-armeabi-v7a.apk", Updater.pickAsset(names, listOf("armeabi-v7a")))
        assertEquals("nexo-1.2.0-universal.apk", Updater.pickAsset(names, listOf("x86")))
        assertNull(Updater.pickAsset(emptyList(), listOf("arm64-v8a")))
    }

    @Test
    fun parsesGithubRelease() {
        val json = """
            {"tag_name":"v1.2.0","body":"Исправления","html_url":"https://github.com/stickmann/nexo/releases/tag/v1.2.0",
             "draft":false,"prerelease":false,"assets":[
               {"name":"nexo-1.2.0-arm64-v8a.apk","size":1000,"digest":"sha256:abc",
                "browser_download_url":"https://github.com/stickmann/nexo/releases/download/v1.2.0/nexo-1.2.0-arm64-v8a.apk"},
               {"name":"nexo-1.2.0-universal.apk","size":3000,
                "browser_download_url":"https://github.com/stickmann/nexo/releases/download/v1.2.0/nexo-1.2.0-universal.apk"},
               {"name":"mapping.txt","size":10,"browser_download_url":"https://github.com/x"}]}
        """.trimIndent()
        val r = Updater.parseRelease(json, listOf("arm64-v8a"))!!
        assertEquals("1.2.0", r.version)
        assertEquals("nexo-1.2.0-arm64-v8a.apk", r.apkName)
        assertEquals(1000L, r.size)
        assertEquals("abc", r.sha256)
        assertEquals("Исправления", r.notes)
        val u = Updater.parseRelease(json, listOf("x86"))!!
        assertEquals("nexo-1.2.0-universal.apk", u.apkName)
        assertNull(u.sha256)
    }

    @Test
    fun ignoresPrereleases() {
        assertNull(Updater.parseRelease("""{"tag_name":"v9.0.0","prerelease":true,"assets":[]}""", listOf("arm64-v8a")))
    }
}
