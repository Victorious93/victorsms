package com.victorious.sms.matrix

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.security.SecureRandom
import java.util.Base64

class StoreProtectionTest {
    @Test fun newPassphraseIs32RandomBytesInBase64() {
        val a = StoreProtection.newPassphrase()
        val b = StoreProtection.newPassphrase()
        assertEquals(43, a.length)
        assertEquals(32, Base64.getDecoder().decode(a).size)
        assertNotEquals(a, b)
        assertTrue(StoreProtection.isUsable(a))
    }

    @Test fun passphraseComesFromTheGivenRandomSource() {
        val fixed = object : SecureRandom() {
            override fun nextBytes(bytes: ByteArray) = bytes.fill(7)
        }
        assertEquals(Base64.getEncoder().withoutPadding().encodeToString(ByteArray(32) { 7 }), StoreProtection.newPassphrase(fixed))
    }

    @Test fun onlyAWellFormedSavedPassphraseCountsAsEncrypted() {
        assertEquals(MatrixStoreMode.ENCRYPTED, StoreProtection.modeFor(StoreProtection.newPassphrase()))
        assertEquals(MatrixStoreMode.PLAIN_OLDER_LOGIN, StoreProtection.modeFor(null))
        assertFalse(StoreProtection.isUsable(""))
        assertFalse(StoreProtection.isUsable("not base64 !!"))
        assertFalse(StoreProtection.isUsable(Base64.getEncoder().encodeToString(ByteArray(16))))
    }

    @Test fun settingsLinesSayWhichAccountsAreNotEncryptedAndWhatFixingCosts() {
        assertEquals(listOf("Matrix chats: checking…"), matrixStoreProtectionLines(null))
        assertTrue(matrixStoreProtectionLines(emptyMap())[0].contains("no account signed in"))
        assertEquals(
            listOf("Matrix chats (rooms, saved history, encryption keys): encrypted on this phone"),
            matrixStoreProtectionLines(mapOf("@a:x.org" to MatrixStoreMode.ENCRYPTED)),
        )
        val mixed = matrixStoreProtectionLines(
            mapOf("@b:x.org" to MatrixStoreMode.PLAIN_OLDER_LOGIN, "@a:x.org" to MatrixStoreMode.ENCRYPTED, "@c:y.org" to MatrixStoreMode.PLAIN_OLDER_LOGIN),
        )
        assertEquals("Matrix chats: not encrypted yet for @b:x.org, @c:y.org", mixed[0])
        assertTrue(mixed[1].contains("remove the account and log in again"))
        assertTrue(mixed[1].contains("never removes an account by itself"))
    }
}
