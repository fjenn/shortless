package tech.opena.sanscroll

import com.google.crypto.tink.subtle.Ed25519Sign
import com.google.crypto.tink.subtle.Ed25519Verify
import java.lang.reflect.Proxy
import java.util.Base64
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.Test

class RuleUpdaterTest {
    private val store = MemoryStore()
    private val files = mutableMapOf<String, ByteArray>()

    private val keys = Ed25519Sign.KeyPair.newKeyPair()
    private val key = Base64.getEncoder().encodeToString(keys.publicKey)
    private val shippedText = coreFile("Rules.json")
    private val shipped = RuleBook.parse(shippedText)
    private val newer = withVersion(shipped.version + 1)

    private fun withVersion(version: Int) =
        shippedText.replaceFirst(Regex("\"version\"\\s*:\\s*\\d+"), "\"version\": $version").toByteArray()

    private fun sign(data: ByteArray) = Ed25519Sign(keys.privateKey).sign(data)

    /** Only the parts of the system an update touches. */
    private fun updater(data: ByteArray? = null, signature: ByteArray? = null, key: String? = this.key): RuleUpdater {
        val rest = Proxy.newProxyInstance(Os::class.java.classLoader, arrayOf(Os::class.java)) { _, _, _ -> null } as Os
        val os = object : Os by rest {
            override val prefs = store
            override fun readFile(name: String) = files[name]
            override fun writeFile(name: String, bytes: ByteArray) { files[name] = bytes }
            override suspend fun fetch(url: String, maxBytes: Int) = if (url.endsWith(".sig")) signature else data
            override fun isSigned(data: ByteArray, signature: ByteArray, publicKey: ByteArray) =
                runCatching { Ed25519Verify(publicKey).verify(signature, data) }.isSuccess
        }
        return if (key == null) RuleUpdater(os) else RuleUpdater(os, key)
    }

    private fun saved(shipped: RuleBook = this.shipped) =
        updater().run { newest(shipped).also { startedWell() } }.takeIf { it !== shipped }

    @Test
    fun `a signed newer file is accepted`() {
        assertEquals(shipped.version + 1, updater().verified(newer, sign(newer), shipped)?.version)
    }

    @Test
    fun `anything unsigned changed signed by someone else old or incomplete is refused`() {
        val updater = updater()
        assertNull(updater.verified(newer, ByteArray(64), shipped))
        assertNull(updater.verified(newer, ByteArray(0), shipped))
        assertNull(updater.verified(newer + ' '.code.toByte(), sign(newer), shipped))
        // The shipped public key does not match this test key.
        assertNull(updater(key = null).verified(newer, sign(newer), shipped))
        val same = withVersion(shipped.version)
        assertNull(updater.verified(same, sign(same), shipped))
        val missing = newer.decodeToString().replace("\"id\": \"reddit\"", "\"id\": \"other\"").toByteArray()
        assertTrue(RuleBook.parse(missing.decodeToString()).platform("reddit") == null)
        assertNull(updater.verified(missing, sign(missing), shipped))
        val broken = newer.decodeToString().replace("/watch?v=\$1", "/watch?v=\$2").toByteArray()
        assertTrue(!broken.contentEquals(newer))
        assertNull(updater.verified(broken, sign(broken), shipped))
        val huge = newer + ByteArray(1_000_001) { ' '.code.toByte() }
        assertNull(updater.verified(huge, sign(huge), shipped))
    }

    @Test
    fun `a good download is used at the next start a bad one never`() = runBlocking<Unit> {
        updater(newer, ByteArray(64)).check(shipped)
        updater(newer, null).check(shipped)
        assertNull(saved())
        updater(newer, sign(newer)).check(shipped)
        assertNotNull(saved())
        // Tampering on disk, or an app update that ships the same rules, drops it.
        assertNull(saved(RuleBook.parse(newer.decodeToString())))
        files["Rules.json"] = files.getValue("Rules.json") + ' '.code.toByte()
        assertNull(saved())
    }

    @Test
    fun `rules the app never started with are dropped`() = runBlocking<Unit> {
        updater(newer, sign(newer)).check(shipped)
        assertEquals(shipped.version + 1, updater().newest(shipped).version) // and then it crashes
        assertNull(saved())
        updater(newer, sign(newer)).check(shipped)
        assertNotNull(saved())
    }
}
