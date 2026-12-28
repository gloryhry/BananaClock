package com.bananaclock.app.data.preferences

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebDavConsentTest {
    private val legacy = UserSettings(
        webDavUrl = "https://dav.example.test/files", webDavUsername = "alice", webDavPath = "/clock/", autoSync = true,
    )
    private val approved = legacy.withMediaConsent(legacy.webDavDestination, enabled = true)

    @Test fun upgradeKeepsExistingAutomaticSyncDataOnlyUntilConfirmed() {
        assertFalse(legacy.backgroundWebDavRequest!!.includeMedia)
        assertEquals(legacy.webDavRequest, legacy.backgroundWebDavRequest)
        assertTrue(approved.backgroundWebDavRequest!!.includeMedia)
        assertEquals(approved.webDavRequest, approved.backgroundWebDavRequest)
        assertEquals(approved.webDavRequest, approved.validateWebDavChange(approved.copy(nickname = "new")).webDavRequest)
    }

    @Test fun changingAnyPartOfDestinationRevokesConsentAndRejectsStaleConfirmation() {
        listOf(
            approved.copy(webDavUrl = "https://other.example.test"),
            approved.copy(webDavUsername = "bob"),
            approved.copy(webDavPath = "/new/"),
        ).forEach { edited ->
            // Even an inconsistent stored target/consent pair cannot authorize a transfer.
            assertNull(edited.webDavRequest)
            val saved = approved.validateWebDavChange(edited)
            assertFalse(saved.webDavRequest!!.includeMedia)
            assertNull(saved.backgroundWebDavRequest)
            assertThrows(IllegalStateException::class.java) { saved.withMediaConsent(approved.webDavDestination, true) }
            val restored = saved.validateWebDavChange(approved)
            assertFalse(restored.webDavRequest!!.includeMedia)
        }
    }

    @Test fun unknownConsentFailsClosedInsteadOfSelectingEitherVersion() {
        val unknown = legacy.copy(webDavMediaConsent = "invalid")
        assertNull(unknown.webDavRequest)
        assertNull(unknown.backgroundWebDavRequest)
    }

    @Test fun disablingMediaPausesBothPathsWithoutDowngrading() {
        val paused = approved.withMediaConsent(approved.webDavDestination, enabled = false)
        assertNull(paused.webDavRequest)
        assertNull(paused.copy(autoSync = true).backgroundWebDavRequest)
        assertTrue(paused.withMediaConsent(paused.webDavDestination, true).webDavRequest!!.includeMedia)
    }

    @Test fun permanentFailureBlocksBackgroundOnlyAndDoesNotRevokeConsent() {
        val failed = approved.copy(webDavSyncError = "校验失败")
        assertNull(failed.backgroundWebDavRequest)
        assertTrue(failed.webDavRequest!!.includeMedia)
        assertEquals(approved.backgroundWebDavRequest, failed.copy(webDavSyncError = "").backgroundWebDavRequest)
    }
}
