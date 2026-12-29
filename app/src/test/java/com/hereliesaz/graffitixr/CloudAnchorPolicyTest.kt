package com.hereliesaz.graffitixr

import com.hereliesaz.graffitixr.feature.ar.anchor.EdgeCloudAnchor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudAnchorPolicyTest {
    private val now = 1_000_000_000L
    private val stored = EdgeCloudAnchor.Record("ua-real", now - 10, 365)

    @Test
    fun `without consent the stored anchor id is withheld and nothing wants hosting`() {
        for (record in listOf(stored, null)) {
            val seen = CloudAnchorPolicy.record(false, record, now)
            assertFalse(seen?.id == stored.id)
            assertFalse(EdgeCloudAnchor.shouldHost(seen, now))
        }
    }

    @Test
    fun `with consent the renderer sees what is stored`() {
        assertEquals(stored, CloudAnchorPolicy.record(true, stored, now))
        assertNull(CloudAnchorPolicy.record(true, null, now))
    }

    @Test
    fun `the prompt waits for marked edges and is asked only once`() {
        assertFalse(CloudAnchorPolicy.shouldPrompt(CloudAnchorConsent.State.UNASKED, false))
        assertTrue(CloudAnchorPolicy.shouldPrompt(CloudAnchorConsent.State.UNASKED, true))
        assertFalse(CloudAnchorPolicy.shouldPrompt(CloudAnchorConsent.State.ALLOWED, true))
        assertFalse(CloudAnchorPolicy.shouldPrompt(CloudAnchorConsent.State.DENIED, true))
    }
}
