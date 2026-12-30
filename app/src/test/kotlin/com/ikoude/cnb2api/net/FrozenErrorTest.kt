package com.ikoude.cnb2api.net

import org.junit.Assert.assertTrue
import org.junit.Test

class FrozenErrorTest {
    @Test fun userFrozen() {
        val m = frozenErrorMessage("""{"errcode":10002,"errmsg":"This user has been frozen."}""")!!
        assertTrue(m.contains("用户已被冻结") && m.contains("This user has been frozen"))
    }

    @Test fun rootGroupFrozen() {
        val m = frozenErrorMessage("""{"errcode":10005,"errmsg":"The root group of ikoude has been frozen."}""")!!
        assertTrue(m.contains("根组织已被冻结") && m.contains("root group of ikoude"))
    }

    @Test fun permissionErrorNotFrozen() {
        assertTrue(frozenErrorMessage("""{"errcode":10001,"errmsg":"Missing required scopes: account-engage:r"}""") == null)
    }
}
