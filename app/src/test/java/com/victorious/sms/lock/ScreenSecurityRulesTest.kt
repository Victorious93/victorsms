package com.victorious.sms.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class ScreenSecurityRulesTest {
    private val secure = ScreenSecurityRules.FLAG_SECURE
    private val other = 0x00000080 // FLAG_KEEP_SCREEN_ON, as an unrelated flag

    @Test fun onSetsTheFlagAndKeepsOthers() {
        assertEquals(other or secure, ScreenSecurityRules.flags(other, on = true))
        assertEquals(other or secure, ScreenSecurityRules.flags(other or secure, on = true))
    }

    @Test fun offClearsOnlyTheFlag() {
        assertEquals(other, ScreenSecurityRules.flags(other or secure, on = false))
        assertEquals(0, ScreenSecurityRules.flags(0, on = false))
    }

    @Test fun theFlagIsAndroidsSecureFlag() {
        assertEquals(0x00002000, secure)
    }
}
