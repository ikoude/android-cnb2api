package com.ikoude.cnb2api.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GatewayNameTest {
    @Test
    fun gatewayNameSafeFallsBackAndTrims() {
        assertEquals("cnb2api", AppSettings().gatewayNameSafe)
        assertEquals("cnb2api", AppSettings(gatewayName = "   ").gatewayNameSafe)
        assertEquals("my-gateway", AppSettings(gatewayName = " my-gateway ").gatewayNameSafe)
    }
}
