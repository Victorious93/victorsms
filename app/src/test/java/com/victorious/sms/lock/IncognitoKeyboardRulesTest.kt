package com.victorious.sms.lock

import org.junit.Assert.assertEquals
import org.junit.Test

class IncognitoKeyboardRulesTest {
    private val actionSend = 0x00000004 // EditorInfo.IME_ACTION_SEND, as an existing option

    @Test fun onAddsTheFlagAndKeepsTheFieldsOwnOptions() {
        assertEquals(actionSend or 0x01000000, IncognitoKeyboardRules.imeOptions(actionSend, on = true))
        assertEquals(0x01000000, IncognitoKeyboardRules.FLAG)
    }

    @Test fun offLeavesOptionsAlone() {
        assertEquals(actionSend, IncognitoKeyboardRules.imeOptions(actionSend, on = false))
    }
}
