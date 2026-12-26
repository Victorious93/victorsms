package com.victorious.sms.assist

import java.security.*
import java.security.cert.Certificate
import java.util.*
import javax.crypto.*

/** Test-only in-memory "AndroidKeyStore" so Robolectric can open the encrypted PC token store. Never shipped. */
class MemKs : KeyStoreSpi() {
    class E(val key: Key?, val chain: Array<Certificate>?, val date: Date = Date())
    companion object { val store = HashMap<String, E>() }
    override fun engineGetKey(a: String, p: CharArray?) = store[a]?.key
    override fun engineGetCertificateChain(a: String) = store[a]?.chain
    override fun engineGetCertificate(a: String) = store[a]?.chain?.firstOrNull()
    override fun engineGetCreationDate(a: String) = store[a]?.date
    override fun engineSetKeyEntry(a: String, k: Key, p: CharArray?, c: Array<Certificate>?) { store[a] = E(k, c) }
    override fun engineSetKeyEntry(a: String, k: ByteArray, c: Array<Certificate>?) {}
    override fun engineSetCertificateEntry(a: String, c: Certificate) { store[a] = E(null, arrayOf(c)) }
    override fun engineDeleteEntry(a: String) { store.remove(a) }
    override fun engineAliases(): Enumeration<String> = Collections.enumeration(store.keys)
    override fun engineContainsAlias(a: String) = store.containsKey(a)
    override fun engineSize() = store.size
    override fun engineIsKeyEntry(a: String) = store[a]?.key != null
    override fun engineIsCertificateEntry(a: String) = store[a]?.let { it.key == null } ?: false
    override fun engineGetCertificateAlias(c: Certificate) = null
    override fun engineStore(s: java.io.OutputStream?, p: CharArray?) {}
    override fun engineLoad(s: java.io.InputStream?, p: CharArray?) {}
}
class MemKg : KeyGeneratorSpi() {
    private var alg = "AES"
    override fun engineInit(k: java.security.spec.AlgorithmParameterSpec?, r: SecureRandom?) {}
    override fun engineInit(r: SecureRandom?) {}
    override fun engineInit(n: Int, r: SecureRandom?) {}
    override fun engineGenerateKey(): SecretKey = javax.crypto.KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
}

internal fun installTestAndroidKeyStore() {
    if (Security.getProvider("AndroidKeyStore") == null) Security.addProvider(object : Provider("AndroidKeyStore", 1.0, "test") { init { put("KeyStore.AndroidKeyStore", MemKs::class.java.name); put("KeyGenerator.AES", MemKg::class.java.name) } })
}
