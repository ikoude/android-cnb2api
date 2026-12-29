package com.ikoude.cnb2api.server

import org.junit.Assert.assertEquals
import org.junit.Test

class GatewayRetryAfterTest {
    @Test fun parsesRetryAfterFrom429Detail() {
        assertEquals(30, retryAfterSeconds("""{"retry_policy":{"retry":true,"retry_after":30}}"""))
        assertEquals(null, retryAfterSeconds("too many requests"))
    }
}
