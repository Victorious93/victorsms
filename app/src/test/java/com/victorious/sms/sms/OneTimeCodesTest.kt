package com.victorious.sms.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OneTimeCodesTest {
    @Test fun findsCommonVerificationTexts() {
        assertEquals("482913", OneTimeCodes.find("Your verification code is 482913. Don't share it with anyone."))
        assertEquals("4829", OneTimeCodes.find("4829 is your login code"))
        assertEquals("123456", OneTimeCodes.find("G-123456 is your Google verification code."))
        assertEquals("123456", OneTimeCodes.find("Your code: 123 456"))
        assertEquals("123456", OneTimeCodes.find("Use 123-456 to verify your account"))
        assertEquals("90817263", OneTimeCodes.find("OTP 90817263 valid for 10 minutes"))
        assertEquals("5521", OneTimeCodes.find("Tu código es 5521"))
    }

    @Test fun ordinaryTextsHaveNoCode() {
        assertNull(OneTimeCodes.find("See you at 7, bring the 2 boxes"))
        assertNull(OneTimeCodes.find("Call me back on 5550100 please"))
        assertNull(OneTimeCodes.find(null))
        assertNull(OneTimeCodes.find("   "))
    }

    @Test fun moneyTimesAndLongNumbersAreNotCodes() {
        assertNull(OneTimeCodes.find("Your code to pay $1250 is ready"))
        assertNull(OneTimeCodes.find("Promo code saves 2500% lol"))
        assertNull(OneTimeCodes.find("Verification for card ending 1234567890123"))
        assertNull(OneTimeCodes.find("Your code expires at 12:3045"))
        assertNull(OneTimeCodes.find("Call +15550100000 for your code"))
    }

    @Test fun twoNumbersAreTooAmbiguous() {
        assertNull(OneTimeCodes.find("Code 4821 or 9922, whichever works"))
        assertEquals("4821", OneTimeCodes.find("Code 4821. Again: 4821."))
    }

    @Test fun aDateYearIsNotACode() {
        assertNull(OneTimeCodes.find("Verify your booking for Dec 23, 2026"))
    }
}
