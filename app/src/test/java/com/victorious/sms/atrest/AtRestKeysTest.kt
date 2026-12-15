package com.victorious.sms.atrest

import com.victorious.sms.archive.EncryptedOriginalStore
import com.victorious.sms.archive.SqlCipherEngine
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.FileAlreadyExistsException

/** Key wrapping and file encryption with a Keystore double. Synthetic data only. Real Keystore: AtRestInstrumentedTest. */
class AtRestKeysTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun aCreatedKeyLoadsBackAndIsNeverStoredInTheClear() {
        val w = FakeKeyWrapper()
        val f = File(tmp.root, "k/archive_db.key")
        val vault = KeyVault(f, w)
        assertNull("no key yet", vault.load())
        val key = vault.create()
        assertEquals(32, key.size)
        assertArrayEquals(key, vault.load())
        assertArrayEquals(key, KeyVault(f, w).load())
        val onDisk = f.readBytes()
        assertFalse("raw key bytes are not in the file", String(onDisk, Charsets.ISO_8859_1).contains(String(key, Charsets.ISO_8859_1)))
        assertFalse(File(f.path + ".tmp").exists())
        assertFalse("two keys differ", key.contentEquals(KeyVault(File(tmp.root, "other.key"), w).create()))
    }

    @Test fun aChangedOrForeignWrappedKeyIsLostNotEmpty() {
        val w = FakeKeyWrapper()
        val f = File(tmp.root, "a.key")
        KeyVault(f, w).create()
        val b = f.readBytes(); b[b.size - 1] = (b[b.size - 1].toInt() xor 1).toByte(); f.writeBytes(b)
        assertThrows(KeyLostException::class.java) { KeyVault(f, w).load() }
        f.writeBytes(byteArrayOf(9, 9, 9))
        assertThrows(KeyLostException::class.java) { KeyVault(f, w).load() }
        val g = File(tmp.root, "b.key")
        KeyVault(g, w).create()
        w.reset() // Keystore reset: a new wrapping key cannot open the old blob
        assertThrows(KeyLostException::class.java) { KeyVault(g, w).load() }
    }

    @Test fun lostAndUnavailableAreDistinguished() {
        val w = FakeKeyWrapper()
        val f = File(tmp.root, "c.key")
        KeyVault(f, w).create()
        w.mode = FakeKeyWrapper.Mode.LOST
        assertThrows(KeyLostException::class.java) { KeyVault(f, w).load() }
        w.mode = FakeKeyWrapper.Mode.DOWN
        assertThrows(KeyUnavailableException::class.java) { KeyVault(f, w).load() }
        assertThrows(KeyUnavailableException::class.java) { KeyVault(File(tmp.root, "d.key"), w).create() }
        assertFalse("a failed create leaves no file", File(tmp.root, "d.key").exists())
        w.mode = FakeKeyWrapper.Mode.OK
        assertEquals(32, KeyVault(f, w).load()!!.size)
    }

    @Test fun theSqlCipherKeyIsPassedInRawKeyForm() {
        val key = ByteArray(32) { it.toByte() }
        val raw = String(SqlCipherEngine.rawKey(key), Charsets.US_ASCII)
        assertEquals("x'000102030405060708090a0b0c0d0e0f101112131415161718191a1b1c1d1e1f'", raw)
        assertThrows(IllegalArgumentException::class.java) { SqlCipherEngine.rawKey(ByteArray(16)) }
    }

    @Test fun inventoryQuotesEveryTableName() {
        val asked = ArrayList<String>()
        val inv = SqlCipherEngine.countAll(
            { listOf("messages", "message_fts", "odd\"name") },
            { sql -> asked.add(sql); if (sql.startsWith("PRAGMA")) 6 else 3 },
        )
        assertEquals(6, inv.userVersion)
        assertEquals(3L, inv.counts["message_fts"])
        assertTrue(asked.contains("SELECT count(*) FROM \"odd\"\"name\""))
    }

    // ---- files ----

    private fun cipher() = FileCipher(ByteArray(32) { 7 })

    @Test fun filesRoundTripAndAreBoundToTheirPurpose() {
        val c = cipher()
        val text = "Synthetic persona sample: says howdy a lot".toByteArray()
        val enc = c.encrypt(text, "persona")
        assertTrue(FileCipher.isEncrypted(enc))
        assertFalse(String(enc, Charsets.ISO_8859_1).contains("howdy"))
        assertArrayEquals(text, c.decrypt(enc, "persona"))
        assertThrows(Exception::class.java) { c.decrypt(enc, "originals") }
        val bad = enc.clone().also { it[it.size - 3] = (it[it.size - 3].toInt() xor 1).toByte() }
        assertThrows(Exception::class.java) { c.decrypt(bad, "persona") }
        assertThrows(Exception::class.java) { FileCipher(ByteArray(32) { 8 }).decrypt(enc, "persona") }
        assertFalse("two encryptions differ (fresh IV)", enc.contentEquals(c.encrypt(text, "persona")))
    }

    @Test fun protectedFilesReadOldPlaintextConvertItAndNeverWritePlaintext() {
        val c = cipher()
        val pf = ProtectedFiles { c }
        val f = File(tmp.root, "persona.txt").apply { writeText("old plaintext persona") }
        assertEquals("old plaintext persona", pf.readText(f, "persona"))
        assertTrue(pf.protectInPlace(f, "persona"))
        assertFalse("already encrypted", pf.protectInPlace(f, "persona"))
        assertTrue(FileCipher.isEncrypted(f.readBytes()))
        assertFalse(f.readText(Charsets.ISO_8859_1).contains("plaintext persona"))
        assertEquals("old plaintext persona", pf.readText(f, "persona"))
        pf.writeText(f, "persona", "new text")
        assertEquals("new text", pf.readText(f, "persona"))
        assertTrue(tmp.root.listFiles()!!.none { it.name.endsWith(".tmp") })
        val n = File(tmp.root, "lib/one.txt")
        pf.writeNew(n, "lib", "x".toByteArray())
        assertThrows(FileAlreadyExistsException::class.java) { pf.writeNew(n, "lib", "y".toByteArray()) }
        assertEquals("x", pf.readText(n, "lib"))
        assertNull(pf.readText(File(tmp.root, "missing"), "persona"))
    }

    @Test fun withoutAKeyEncryptedFilesAreUnreadableAndNothingIsWrittenInTheClear() {
        val c = cipher()
        val f = File(tmp.root, "voices.json")
        ProtectedFiles { c }.writeText(f, "voices", "[]")
        val before = f.readBytes()
        val locked = ProtectedFiles { null }
        assertThrows(ProtectedFileUnreadableException::class.java) { locked.readText(f, "voices") }
        assertThrows(ProtectedFileUnreadableException::class.java) { locked.writeText(f, "voices", "[1]") }
        assertArrayEquals("left untouched", before, f.readBytes())
        val plain = File(tmp.root, "plain.txt").apply { writeText("legacy") }
        assertEquals("legacy", locked.readText(plain, "voices"))
        assertFalse(locked.protectInPlace(plain, "voices"))
        assertEquals("legacy", plain.readText())
    }

    @Test fun originalImportFilesAreEncryptedContentAddressedAndOldOnesStillRead() {
        val c = cipher()
        val dir = File(tmp.root, "originals")
        val store = EncryptedOriginalStore(dir, ProtectedFiles { c })
        val sha = "a".repeat(64)
        val export = "Date,Direction,Body\n2026-01-01,received,synthetic hello".toByteArray()
        store.put(sha, export)
        assertTrue(FileCipher.isEncrypted(File(dir, sha).readBytes()))
        assertFalse(File(dir, sha).readText(Charsets.ISO_8859_1).contains("synthetic hello"))
        assertArrayEquals(export, store.get(sha))
        val legacy = "b".repeat(64)
        File(dir, legacy).writeBytes(export)
        assertArrayEquals(export, store.get(legacy))
        assertNull("an unreadable original reads as missing", EncryptedOriginalStore(dir, ProtectedFiles { FileCipher(ByteArray(32)) }).get(sha))
        store.delete(sha)
        assertNull(store.get(sha))
        assertNull("a bad name reads as missing", store.get("../etc"))
        assertThrows(IllegalArgumentException::class.java) { store.put("../etc", export) }
    }
}
