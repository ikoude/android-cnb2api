package com.ikoude.cnb2api

import com.ikoude.cnb2api.core.AccountPicker
import com.ikoude.cnb2api.core.Monitor
import com.ikoude.cnb2api.data.AccountConfig
import com.ikoude.cnb2api.data.AppSettings
import com.ikoude.cnb2api.data.Bucket
import com.ikoude.cnb2api.data.Ledger
import com.ikoude.cnb2api.data.isOrgName
import com.ikoude.cnb2api.data.monthPeriod
import com.ikoude.cnb2api.data.normalizeRepo
import com.ikoude.cnb2api.net.CnbClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressAndRoutingTest {

    @Test
    fun parseRepoKeepsDottedOrgAndStripsRealHost() {
        assertEquals("acme.com/gateway", normalizeRepo("acme.com/gateway"))
        assertEquals("acme/gw", normalizeRepo("cnb.cool/acme/gw"))
        assertEquals("acme/gw", normalizeRepo("git@cnb.cool:acme/gw.git"))
        assertEquals("acme/gw", normalizeRepo("https://cnb.cool/acme/gw/-/tree/main"))
        assertEquals("acme", normalizeRepo("acme/"))
        assertEquals("bare", normalizeRepo("bare"))
    }

    @Test
    fun monthPeriodCountsNaturalMonthEnd() {
        val dec10 = java.time.Instant.parse("2026-12-10T04:00:00Z").toEpochMilli()
        val p1 = monthPeriod(dec10)
        assertEquals("2027-01-01", p1.resetDate)
        assertEquals(21, p1.daysLeft)
        val dec31 = java.time.Instant.parse("2026-12-31T04:00:00Z").toEpochMilli()
        assertEquals(0, monthPeriod(dec31).daysLeft)
    }

    @Test
    fun orgNameValidation() {
        assertTrue(isOrgName("acme.com"))
        assertTrue(isOrgName("a_b-c.d"))
        assertFalse(isOrgName("-acme"))
        assertFalse(isOrgName("acme."))
        assertFalse(isOrgName("a/b"))
    }

    private fun monitor(repo: String, token: String, remain: Double): Monitor {
        val m = Monitor(AccountConfig(token = token, repo = repo), CnbClient(), { AppSettings() }, {})
        m.url = "https://example-9001.cnb.run"
        m.reachable = true
        m.broken = false
        m.ledger = Ledger(credit = Bucket(
            total = 100.0, used = 100.0 - remain, frozen = 0.0, remain = remain,
            base = 100.0, bonus = null, bonusLabel = null, bonusExpired = false, usedPercent = 100.0 - remain,
        ))
        return m
    }

    @Test
    fun canServeExcludesExhaustedWhenFloorIsZero() {
        val a = monitor("a/one", "t1", 0.0)
        assertFalse("额度为 0 的账号在保底线 0 时也不能派活", AccountPicker.canServe(a, 0))
        val b = monitor("a/two", "t2", 5.0)
        assertTrue(AccountPicker.canServe(b, 0))
        // 保底线 10%：5% 余额应被拦
        assertFalse(AccountPicker.canServe(b, 10))
    }

    @Test
    fun routingStrategiesPickExpectedAccount() {
        val low = monitor("a/low", "t1", 10.0)
        val high = monitor("a/high", "t2", 90.0)
        val list = listOf(low, high)
        // 额度优先：剩余多的先
        assertEquals(high, AccountPicker.pickByRouting(list, 0, "credit", "").first)
        // 按顺序：列表第一个
        assertEquals(low, AccountPicker.pickByRouting(list, 0, "order", "").first)
        // 轮流：按上次身份的下一个
        val (first, last) = AccountPicker.pickByRouting(list, 0, "roundRobin", "")
        assertEquals(low, first)
        assertEquals(low.identity, last)
        assertEquals(high, AccountPicker.pickByRouting(list, 0, "roundRobin", last).first)
    }
}
