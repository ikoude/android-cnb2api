package com.ikoude.cnb2api.data

import org.junit.Assert.assertEquals
import org.junit.Test

class GatewayNameTest {
    @Test
    fun gatewayNameSafeFallsBackAndTrims() {
        assertEquals("routing group", AppSettings().gatewayNameSafe)
        assertEquals("routing group", AppSettings(gatewayName = "   ").gatewayNameSafe)
        assertEquals("my-gateway", AppSettings(gatewayName = " my-gateway ").gatewayNameSafe)
    }
}
