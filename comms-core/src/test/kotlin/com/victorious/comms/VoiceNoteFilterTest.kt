package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VoiceNoteFilterTest {
    @Test fun aSecretIsNotSentForAVoiceNote() {
        assertEquals(PcPromptFilter.VOICE_BLOCKED, PcPromptFilter.voiceBlock("Your verification code is 482913"))
        assertEquals(PcPromptFilter.VOICE_BLOCKED, PcPromptFilter.voiceBlock("wifi is Bluebird42"))
        assertEquals(PcPromptFilter.VOICE_BLOCKED, PcPromptFilter.voiceBlock("hello" + "\n" + "password is sunflower42"))
    }

    @Test fun ordinaryTextAndPhoneNumbersMayBeSpoken() {
        assertNull(PcPromptFilter.voiceBlock("See you at 7 by the station"))
        assertNull(PcPromptFilter.voiceBlock("Call me on +15552018899"))
    }
}
