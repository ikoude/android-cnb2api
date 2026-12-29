package com.ikoude.cnb2api.core

import com.ikoude.cnb2api.data.Bucket
import com.ikoude.cnb2api.data.Ledger
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaMathCoreHoursTest {
    private fun bucket(remain: Double) = Bucket(total = 1600.0, used = 1599.8, frozen = 0.0, remain = remain,
        base = 0.0, bonus = null, bonusLabel = null, bonusExpired = false, usedPercent = null)

    @Test fun blocksWhenCoreHoursBelowPreFreezeNeed() {
        val msg = QuotaMath.coreHoursShortage(Ledger(coreHours = bucket(0.2)))
        assertTrue(msg != null && msg.contains("CPU 核时不足") && msg.contains("0.33"))
    }

    @Test fun allowsWhenCoreHoursEnoughOrUnknown() {
        assertNull(QuotaMath.coreHoursShortage(Ledger(coreHours = bucket(100.0))))
        assertNull(QuotaMath.coreHoursShortage(null))
    }
}
