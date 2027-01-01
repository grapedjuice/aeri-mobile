package io.github.grapedjuice.ytmrs.player.link

import io.github.grapedjuice.ytmrs.link.LinkAddress
import io.github.grapedjuice.ytmrs.link.LinkCrypto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread

/**
 * A computer on loopback for `:player` tests, which cannot see `:link`'s test classes. Knows the
 * phones in [phones] (their pairing key); any other phone is told `unpaired`. Like the real one,
 * greets before it knows who is calling.
 */
class TestDesktop(val id: String = "8899aabbccddeeff", private val name: String = "STUDIO-PC") : AutoCloseable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    /** A private address, so tests exercise the real private-only save/read path (redirected to loopback by the test's SocketMaker). */
    val address = LinkAddress("10.8.0.1", server.localPort)

    /** How long it takes to greet. */
    @Volatile var slowMs = 0L

    /** The id it gives in its open answer (to claim to be another computer). */
    @Volatile var answerId = id

    /** Uses the wrong key in its open answer, so its hello cannot be opened. */
    @Volatile var wrongKey = false

    val phones = HashMap<String, ByteArray>()
    val sessions = LinkedBlockingQueue<Session>()

    private val accepting: Thread

    init {
        accepting = thread(isDaemon = true) {
            while (!server.isClosed) {
                val s = try {
                    server.accept()
                } catch (_: IOException) {
                    break
                }
                thread(isDaemon = true) {
                    try {
                        serve(s)
                    } catch (_: Exception) {
                        runCatching { s.close() }
                    }
                }
            }
        }
    }

    override fun close() {
        server.close()
        accepting.join(2000)
        sessions.forEach { runCatching { it.socket.close() } }
    }

    fun session(): Session = checkNotNull(sessions.poll(10, TimeUnit.SECONDS)) { "no session from $address" }

    private fun serve(s: Socket) {
        val input = DataInputStream(s.getInputStream())
        val out = DataOutputStream(s.getOutputStream())
        val theirs = ByteArray(5).also(input::readFully)
        Thread.sleep(slowMs)
        out.write(MAGIC)
        out.flush()
        if (!theirs.contentEquals(MAGIC)) return s.close()
        val size = input.readInt()
        if (size !in 2..8192) return s.close()
        val m = Json.parseToJsonElement(String(ByteArray(size).also(input::readFully))) as JsonObject
        if (m.str("t") != "open") return s.close()
        val pairKey = phones[m.str("id")]
        if (pairKey == null) {
            write(out, """{"t":"no","code":"unpaired"}""")
            return s.close()
        }
        val mine = LinkCrypto.random(32)
        val secret = BigInteger(1, LinkCrypto.random(32))
        val e = pad(BigInteger.valueOf(5).modPow(secret, N))
        write(out, """{"t":"open","v":1,"id":"$answerId","n":"${LinkCrypto.b64(mine)}","e":"${LinkCrypto.b64(e)}"}""")
        val theirsPub = LinkCrypto.unb64(m.str("e")) ?: return s.close()
        val phoneNonce = LinkCrypto.unb64(m.str("n")) ?: return s.close()
        val dh = pad(BigInteger(1, theirsPub).modPow(secret, N))
        val keys = LinkCrypto.sessionKeys(if (wrongKey) ByteArray(32) else pairKey, dh, phoneNonce, mine, theirsPub, e)
        val session = Session(s, input, out, writeKey = keys.toPhone, readKey = keys.toDesktop)
        session.send("""{"t":"hello","app":"desktop","ver":"2.2.0","name":"$name","now":1766500000000,"caps":["remote","play","sound","hidden","teleport"],"new":true}""")
        session.listen()
        sessions += session
    }

    private fun write(out: DataOutputStream, text: String) {
        val b = text.toByteArray()
        out.writeInt(b.size)
        out.write(b)
        out.flush()
    }

    class Session(val socket: Socket, val input: DataInputStream, private val out: DataOutputStream, writeKey: ByteArray, readKey: ByteArray) {
        private val writeKey = SecretKeySpec(writeKey, "ChaCha20")
        private val readKey = SecretKeySpec(readKey, "ChaCha20")
        private var written = 0L
        private var opened = 0L

        @Volatile var gone = false

        private fun nonce(n: Long) = IvParameterSpec(ByteArray(12).also { for (i in 0 until 8) it[4 + i] = (n shr (8 * i)).toByte() })

        fun send(text: String) {
            val b = text.toByteArray()
            val framed = byteArrayOf((b.size shr 24).toByte(), (b.size shr 16).toByte(), (b.size shr 8).toByte(), b.size.toByte()) + b
            var from = 0
            while (from < framed.size) {
                val part = framed.copyOfRange(from, minOf(from + 1024, framed.size))
                val header = byteArrayOf((part.size and 255).toByte(), (part.size shr 8).toByte())
                val c = Cipher.getInstance("ChaCha20-Poly1305")
                c.init(Cipher.ENCRYPT_MODE, writeKey, nonce(written++))
                c.updateAAD(header)
                val sealed = c.doFinal(part)
                synchronized(out) {
                    out.write(header)
                    out.write(sealed)
                    out.flush()
                }
                from += part.size
            }
        }

        fun listen() {
            thread(isDaemon = true) {
                try {
                    var plain = ByteArray(0)
                    while (true) {
                        val header = ByteArray(2).also(input::readFully)
                        val size = (header[0].toInt() and 255) or ((header[1].toInt() and 255) shl 8)
                        val sealed = ByteArray(size + 16).also(input::readFully)
                        val c = Cipher.getInstance("ChaCha20-Poly1305")
                        c.init(Cipher.DECRYPT_MODE, readKey, nonce(opened++))
                        c.updateAAD(header)
                        plain += c.doFinal(sealed)
                        while (plain.size >= 4) {
                            val n = BigInteger(1, plain.copyOf(4)).toInt()
                            if (plain.size < 4 + n) break
                            plain = plain.copyOfRange(4 + n, plain.size)
                        }
                    }
                } catch (_: Exception) {
                    gone = true
                }
            }
        }
    }

    companion object {
        private val MAGIC = "AERI".toByteArray() + 1
        private val N = LinkCrypto::class.java.getDeclaredField("N").apply { isAccessible = true }.get(null) as BigInteger

        private fun pad(n: BigInteger): ByteArray {
            val b = n.toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }
            return ByteArray(LinkCrypto.PUBLIC_BYTES).also { b.copyInto(it, LinkCrypto.PUBLIC_BYTES - b.size) }
        }

        private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    }
}
