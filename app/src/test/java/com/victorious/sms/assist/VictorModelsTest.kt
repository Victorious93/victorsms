package com.victorious.sms.assist

import java.io.File
import java.nio.file.Files
import org.junit.Assert.*
import org.junit.Test

class VictorModelsTest {
    private val model = victorModels.first().copy(bytes = 3,
        sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad")

    @Test fun catalog() {
        assertEquals(6, victorModels.distinctBy { it.sha }.size)
        assertEquals(6, victorModels.distinctBy { it.filename }.size)
        victorModels.forEach {
            assertTrue(it.sha.matches(Regex("[a-f0-9]{64}")))
            assertTrue(it.url.startsWith("https://huggingface.co/"))
            assertTrue(it.matches("local:bot-1:" + it.sha.take(16)))
            assertFalse(it.matches("untrusted:bot-1:" + it.sha.take(16)))
            assertFalse(it.matches("local:bot-1:" + it.sha))
        }
    }

    @Test fun verifyBeforePublishing() {
        val root = Files.createTempDirectory("models").toFile()
        try {
            val store = VictorFiles(root)
            store.install(model, "abc".byteInputStream()) {}
            assertTrue(store.present(model))
            for (data in listOf("ab", "abd", "abcd")) {
                assertThrows(IllegalArgumentException::class.java) {
                    store.install(model, data.byteInputStream()) {}
                }
            }
            assertThrows(IllegalStateException::class.java) {
                store.install(model, "abc".byteInputStream()) { error("cancel") }
            }
            File(root, "incoming-dead.part").writeText("partial")
            store.clearParts()
            assertEquals("abc", store.file(model).readText())
            assertEquals(1, root.listFiles()!!.size)
        } finally { root.deleteRecursively() }
    }
}
