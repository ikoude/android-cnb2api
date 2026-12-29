package com.ikoude.cnb2api.net

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelinePrepareErrorTest {
    @Test fun parsesCoreHoursPreFreezeError() {
        val raw = "done\nPipeline prepare error: Root Group's workspaces CPU core-hours are insufficient for pre-freezing(Freezing time:10.00 min,equivalent to 0.33 core-hours). Contact the root group administrator to extend."
        val msg = pipelinePrepareError(raw)!!
        assertTrue(msg.contains("CPU 核时不足"))
        assertTrue(msg.contains("10.00 分钟"))
        assertTrue(msg.contains("0.33 核时"))
    }

    @Test fun normalDoneIsNotError() {
        assertEquals(null, pipelinePrepareError("done"))
    }
}
