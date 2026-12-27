package com.bananaclock.app.data.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WebDavProtocolTest {
    @Test fun buildsSnapshotUnderConfiguredHttpsDirectory() {
        val base = WebDavProtocol.parseHttpsUrl("https://dav.example.test/remote.php/dav/files/alice")
        val target = WebDavProtocol.buildTarget(base, "/BananaClock/study/")
        assertEquals("https://dav.example.test/remote.php/dav/files/alice/BananaClock/study", target.root.toString())
        assertEquals("https://dav.example.test/remote.php/dav/files/alice/BananaClock/study/sync_snapshot.json", target.snapshot.toString())
    }

    @Test fun rejectsHttpCredentialsQueryAndFragment() {
        listOf(
            "http://dav.example.test/files",
            "https://alice:pw@dav.example.test/files",
            "https://dav.example.test/files?token=secret",
            "https://dav.example.test/files#fragment",
            "not a url",
        ).forEach { assertThrows(WebDavConfigurationException::class.java) { WebDavProtocol.parseHttpsUrl(it) } }
    }

    @Test fun rejectsUnsafePathSegments() {
        val base = WebDavProtocol.parseHttpsUrl("https://dav.example.test/dav")
        assertThrows(WebDavConfigurationException::class.java) { WebDavProtocol.buildTarget(base, "../other") }
        assertThrows(WebDavConfigurationException::class.java) { WebDavProtocol.buildTarget(base, "safe\\other") }
    }

    @Test fun usesStrongConditionalHeadersAndNeverFallsBack() {
        assertEquals("If-None-Match" to "*", WebDavProtocol.conditionalWrite(resourceExists = false, strongEtag = null))
        assertEquals("If-Match" to "\"v7\"", WebDavProtocol.conditionalWrite(resourceExists = true, strongEtag = "\"v7\""))
        assertThrows(WebDavConfigurationException::class.java) {
            WebDavProtocol.conditionalWrite(resourceExists = true, strongEtag = null)
        }
        assertThrows(WebDavConfigurationException::class.java) {
            WebDavProtocol.conditionalWrite(resourceExists = true, strongEtag = "W/\"v7\"")
        }
        assertThrows(WebDavConfigurationException::class.java) {
            WebDavProtocol.conditionalWrite(resourceExists = true, strongEtag = "unquoted")
        }
    }
}
