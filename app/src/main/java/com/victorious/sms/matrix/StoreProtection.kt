package com.victorious.sms.matrix

import java.security.SecureRandom
import java.util.Base64

/** How one Matrix account's SDK store (rooms, timeline cache, end-to-end keys) is kept on this phone. */
enum class MatrixStoreMode {
    /** Created with a random passphrase that is kept in the account's encrypted session file (Android Keystore). */
    ENCRYPTED,

    /**
     * Created before VictorSMS gave the store a passphrase. The SDK takes its passphrase only when a store is
     * created and cannot re-key one in place, so this store stays as it is until the owner removes the account
     * and logs in again. VictorSMS never deletes it by itself.
     */
    PLAIN_OLDER_LOGIN,
}

/** Pure helpers for the Matrix store passphrase. No Android types, so they run in plain JVM tests. */
object StoreProtection {
    const val PASSPHRASE_BYTES = 32

    /** A new random store passphrase: 32 bytes from [random], Base64 without padding (43 characters). */
    fun newPassphrase(random: SecureRandom = SecureRandom()): String {
        val bytes = ByteArray(PASSPHRASE_BYTES)
        random.nextBytes(bytes)
        return Base64.getEncoder().withoutPadding().encodeToString(bytes)
    }

    /** A saved passphrase is usable only when it has the shape [newPassphrase] makes. */
    fun isUsable(passphrase: String?): Boolean =
        passphrase != null && runCatching { Base64.getDecoder().decode(passphrase).size == PASSPHRASE_BYTES }.getOrDefault(false)

    fun modeFor(savedPassphrase: String?): MatrixStoreMode =
        if (isUsable(savedPassphrase)) MatrixStoreMode.ENCRYPTED else MatrixStoreMode.PLAIN_OLDER_LOGIN
}

/** The Settings lines about the Matrix store. [modes] is null while being read, empty when no account is signed in. */
internal fun matrixStoreProtectionLines(modes: Map<String, MatrixStoreMode>?): List<String> {
    if (modes == null) return listOf("Matrix chats: checking…")
    if (modes.isEmpty()) return listOf("Matrix chats: no account signed in. A new login is encrypted on this phone.")
    val plain = modes.filterValues { it == MatrixStoreMode.PLAIN_OLDER_LOGIN }.keys.sorted()
    if (plain.isEmpty()) return listOf("Matrix chats (rooms, saved history, encryption keys): encrypted on this phone")
    return listOf(
        "Matrix chats: not encrypted yet for " + plain.joinToString(", "),
        "These accounts logged in before VictorSMS encrypted Matrix data, and their saved data can only be encrypted by " +
            "starting it fresh. To do that, remove the account and log in again. Removing it deletes its saved history and " +
            "this phone's Matrix keys; history comes back from the server, but messages in encrypted rooms can stay " +
            "unreadable unless you have key backup or another verified session. VictorSMS never removes an account by itself.",
    )
}
