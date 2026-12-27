package com.ikoude.cnb2api.net

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OnlinePresenceClientTest {
    @Test fun configCandidatesIncludeDomesticMirrors() {
        val c = OnlinePresenceClient.configCandidates()
        assertTrue(c.any { it.startsWith("https://gh-proxy.com/") })
        assertTrue(c.any { it.contains("jsdelivr.net") })
        assertTrue(c.any { it.contains("github.com/ikoude/android-cnb2api/raw") })
        assertTrue(c.all { it.contains("t=") })
    }

    @Test fun validatesServiceUrl() {
        assertTrue(OnlinePresenceClient.isValidServiceUrl("https://online.example.workers.dev"))
        assertFalse(OnlinePresenceClient.isValidServiceUrl(""))
        assertFalse(OnlinePresenceClient.isValidServiceUrl("not-a-url"))
        assertFalse(OnlinePresenceClient.isValidServiceUrl("ftp://example.com"))
    }
}
