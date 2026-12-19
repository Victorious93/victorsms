package com.victorious.sms.assist

import java.io.File
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import javax.net.ssl.HttpsURLConnection

internal data class VictorModel(
    val id: String, val title: String, val bytes: Long, val repo: String,
    val filename: String, val sha: String
) {
    val url get() = "https://huggingface.co/$repo/resolve/main/$filename"
    val mb get() = (bytes + 999999) / 1000000
    fun matches(tag: String) = Regex("local:[a-zA-Z0-9][a-zA-Z0-9_-]{0,47}:" + sha.take(16)).matches(tag)
}

internal val victorModels = listOf(
    VictorModel("060-standard", "Qwen3 0.6B · Standard", 396705472L,
        "unsloth/Qwen3-0.6B-GGUF", "Qwen3-0.6B-Q4_K_M.gguf",
        "ac2d97712095a558e31573f62f466a3f9d93990898b0ec79d7c974c1780d524a"),
    VictorModel("060-open", "Qwen3 0.6B · Open", 396704896L,
        "mradermacher/Qwen3-0.6B-abliterated-GGUF", "Qwen3-0.6B-abliterated.Q4_K_M.gguf",
        "405ecd904c83015cabaf2f30a8ecb52b5d71711752a78a363f7abad5fa1b5c97"),
    VictorModel("080-standard", "Qwen3.5 0.8B · Standard", 532517120L,
        "unsloth/Qwen3.5-0.8B-GGUF", "Qwen3.5-0.8B-Q4_K_M.gguf",
        "bd258782e35f7f458f8aced1adc053e6e92e89bc735ba3be89d38a06121dc517"),
    VictorModel("080-open", "Qwen3.5 0.8B · Open", 527503840L,
        "mradermacher/Huihui-Qwen3.5-0.8B-abliterated-GGUF", "Huihui-Qwen3.5-0.8B-abliterated.Q4_K_M.gguf",
        "411e0f945a5d57c63f33bcb5bfa4d5c2711d1ce28cb7635201ac0c311a7dfdf0"),
    VictorModel("200-standard", "Qwen3.5 2B · Standard", 1280835840L,
        "unsloth/Qwen3.5-2B-GGUF", "Qwen3.5-2B-Q4_K_M.gguf",
        "aaf42c8b7c3cab2bf3d69c355048d4a0ee9973d48f16c731c0520ee914699223"),
    VictorModel("200-open", "Qwen3.5 2B · Open", 1270809024L,
        "mradermacher/Huihui-Qwen3.5-2B-abliterated-GGUF", "Huihui-Qwen3.5-2B-abliterated.Q4_K_M.gguf",
        "aa25eea787afe56a097268f7ed3460cb623e1901d2e89cd2b654cabb42f80636"),
)

internal class VictorFiles(private val root: File) {
    fun file(m: VictorModel) = File(root, m.filename)
    fun present(m: VictorModel) = file(m).isFile && file(m).length() == m.bytes

    fun fetch(m: VictorModel, progress: (Long) -> Unit) {
        val connection = URI(m.url).toURL().openConnection() as HttpsURLConnection
        try {
            connection.connectTimeout = 15000
            connection.readTimeout = 30000
            connection.setRequestProperty("Accept-Encoding", "identity")
            connection.useCaches = false
            check(connection.responseCode == 200 && connection.url.protocol == "https")
            connection.inputStream.use { install(m, it, progress) }
        } finally {
            connection.disconnect()
        }
    }

    fun install(m: VictorModel, input: InputStream, progress: (Long) -> Unit) {
        check(root.isDirectory || root.mkdirs())
        check(root.usableSpace >= m.bytes + 64L * 1024 * 1024) { "storage" }
        val tmp = File.createTempFile("incoming-", ".part", root)
        try {
            tmp.outputStream().use { output ->
                val digest = MessageDigest.getInstance("SHA-256")
                val block = ByteArray(128 * 1024)
                var total = 0L
                while (true) {
                    val n = input.read(block)
                    if (n == -1) break
                    require(n > 0 && total + n <= m.bytes)
                    digest.update(block, 0, n)
                    output.write(block, 0, n)
                    total += n
                    progress(total)
                }
                require(total == m.bytes && digest.digest().joinToString("") { "%02x".format(it) } == m.sha)
                output.fd.sync()
            }
            progress(m.bytes)
            Files.move(tmp.toPath(), file(m).toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally {
            tmp.delete()
        }
    }

    fun clearParts() {
        root.listFiles()?.filter { it.name.startsWith("incoming-") && it.name.endsWith(".part") }
            ?.forEach { it.delete() }
    }
}
