package com.bananaclock.app.data.update

import org.junit.Assert.*
import org.junit.Test

class ReleaseMetadataTest {
    @Test fun parsesStableReleaseAndSelectsDeviceAbiThenUniversal() {
        val release = ReleaseMetadata.parse(body())
        assertEquals(10203L, release.versionCode)
        assertEquals("BananaClock-v1.2.3-arm64-v8a.apk", release.selectApk("arm64-v8a")?.name)
        assertEquals("BananaClock-v1.2.3-universal.apk", release.selectApk("riscv64")?.name)
    }

    @Test fun rejectsDraftPrereleaseInvalidVersionAndUntrustedUrls() {
        listOf(body(draft = true), body(prerelease = true), body(tag = "nightly"), body(url = "http://evil.example/a.apk"))
            .forEach { input ->
                try { ReleaseMetadata.parse(input); fail("Invalid release should be rejected") }
                catch (_: RuntimeException) { /* expected */ }
            }
    }

    private fun body(tag: String = "v1.2.3", draft: Boolean = false, prerelease: Boolean = false, url: String = "https://github.com/gloryhry/BananaClock/releases/download/v1.2.3/BananaClock-v1.2.3-arm64-v8a.apk") =
        """{"tag_name":"$tag","draft":$draft,"prerelease":$prerelease,"assets":[{"name":"BananaClock-v1.2.3-arm64-v8a.apk","browser_download_url":"$url"},{"name":"BananaClock-v1.2.3-universal.apk","browser_download_url":"https://github.com/gloryhry/BananaClock/releases/download/v1.2.3/BananaClock-v1.2.3-universal.apk"},{"name":"SHA256SUMS.txt","browser_download_url":"https://github.com/gloryhry/BananaClock/releases/download/v1.2.3/SHA256SUMS.txt"}]}"""
}
