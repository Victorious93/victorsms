package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The small identity helpers every importer and the dedupe step rely on: hashing, fingerprints, phone and participant keys. */
class ModelTest {
    @Test fun sha256MatchesKnownVectors() {
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", Hashing.sha256Hex(""))
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", Hashing.sha256Hex("abc"))
    }

    @Test fun importInputStripsOneLeadingBomAndKeepsTheRest() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        assertEquals("a,b", ImportInput("x.csv", bom + "a,b".toByteArray()).text)
        assertEquals("a,b", ImportInput("x.csv", "a,b".toByteArray()).text)
        assertEquals("", ImportInput("x.csv", ByteArray(0)).text)
    }

    @Test fun importInputHashIsOverTheRawBytesIncludingTheBom() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val withBom = ImportInput("x", bom + "a".toByteArray())
        assertEquals(Hashing.sha256Hex(bom + "a".toByteArray()), withBom.sha256)
        assertNotEquals(ImportInput("x", "a".toByteArray()).sha256, withBom.sha256)
    }

    @Test fun invalidUtf8NeverThrows() {
        assertTrue(ImportInput("x", byteArrayOf(0x61, 0xFF.toByte(), 0x62)).text.contains('�'))
    }

    @Test fun fingerprintFormUnifiesLineEndingsTrimsAndComposesUnicode() {
        assertEquals("a\nb", Text.fingerprintForm("a\r\nb"))
        assertEquals("a\nb", Text.fingerprintForm("a\rb"))
        assertEquals("a", Text.fingerprintForm("  a \n"))
        assertEquals(Text.fingerprintForm("é"), Text.fingerprintForm("é"))
    }

    @Test fun fingerprintFormKeepsCaseAndEmoji() {
        assertEquals("Hi 😀", Text.fingerprintForm("Hi 😀"))
    }

    @Test fun contentFingerprintDependsOnDirectionAndIgnoresLineEndingStyle() {
        assertNotEquals(Text.contentFingerprint(Direction.IN, "hi"), Text.contentFingerprint(Direction.OUT, "hi"))
        assertEquals(Text.contentFingerprint(Direction.IN, "a\r\nb"), Text.contentFingerprint(Direction.IN, " a\nb "))
        assertNotEquals(Text.contentFingerprint(Direction.IN, "Hi"), Text.contentFingerprint(Direction.IN, "hi"))
    }

    @Test fun directionFromDbIsOutOnlyForOut() {
        assertEquals(Direction.OUT, Direction.fromDb("out"))
        assertEquals(Direction.IN, Direction.fromDb("in"))
        assertEquals(Direction.IN, Direction.fromDb("OUT"))
        assertEquals(Direction.IN, Direction.fromDb(""))
    }

    @Test fun suffixKeyTakesTheLastTenDigitsAndNeedsSeven() {
        assertEquals("5551234567", Phones.suffixKey("+1 (555) 123-4567"))
        assertEquals("5551234567", Phones.suffixKey("5551234567"))
        assertEquals("1234567", Phones.suffixKey("123-4567"))
        assertNull(Phones.suffixKey("123456"))
        assertNull(Phones.suffixKey("abc"))
    }

    @Test fun looksLikePhoneRejectsLettersAndShortNumbers() {
        assertTrue(Phones.looksLikePhone("+1 (555) 123-4567"))
        assertTrue(Phones.looksLikePhone("555.123.4567"))
        assertFalse(Phones.looksLikePhone("555-CALL-NOW"))
        assertFalse(Phones.looksLikePhone("12345"))
        assertFalse(Phones.looksLikePhone("Room 1234567"))
    }

    @Test fun participantKeyUnifiesNumberFormatsAndFoldsNames() {
        assertEquals("p:5551234567", Keys.participant(" +1 555-123-4567 "))
        assertEquals(Keys.participant("(555) 123-4567"), Keys.participant("+15551234567"))
        assertEquals("n:alice smith", Keys.participant("  Alice Smith "))
        assertEquals(Keys.participant("ALICE"), Keys.participant("alice"))
    }

    @Test fun shortNumbersAreTreatedAsNamesNotPhones() {
        assertEquals("n:12345", Keys.participant("12345"))
    }
}
