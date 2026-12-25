package com.forgebuild.everbrowse.core.backup

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.crypto.params.Argon2Parameters

class WrongPasswordOrDamaged(message: String = "Wrong password, or the backup is damaged") : IOException(message)

data class KdfParams(val memoryKiB: Int = 47_104, val iterations: Int = 3, val parallelism: Int = 1)

/** A password-derived key. The password itself is never kept. */
class BackupKey(val key: ByteArray, val salt: ByteArray, val params: KdfParams) {
    companion object {
        fun derive(password: CharArray, salt: ByteArray = random(16), params: KdfParams = KdfParams()): BackupKey {
            val generator = Argon2BytesGenerator()
            generator.init(
                Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                    .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                    .withSalt(salt)
                    .withMemoryAsKB(params.memoryKiB)
                    .withIterations(params.iterations)
                    .withParallelism(params.parallelism)
                    .build(),
            )
            val key = ByteArray(32)
            generator.generateBytes(password, key)
            return BackupKey(key, salt, params)
        }

        fun random(n: Int) = ByteArray(n).also { SecureRandom().nextBytes(it) }
    }
}

/**
 * Container: header (magic, KDF parameters, salts) then AES-256-GCM chunks. Each file gets its own
 * subkey HMAC-SHA256(passwordKey, fileSalt), so chunk counters are unique nonces. The header, chunk
 * index and last-chunk flag are authenticated, so edits, reordering and truncation are all rejected.
 */
object Container {
    private val MAGIC = "EVBK1\n".toByteArray()
    const val CHUNK = 256 * 1024

    class Header(val params: KdfParams, val salt: ByteArray, val fileSalt: ByteArray, val bytes: ByteArray)

    private fun header(key: BackupKey, fileSalt: ByteArray): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        DataOutputStream(out).apply {
            write(MAGIC)
            writeInt(key.params.memoryKiB); writeInt(key.params.iterations); writeInt(key.params.parallelism)
            write(key.salt); write(fileSalt)
        }
        return out.toByteArray()
    }

    fun readHeader(input: InputStream): Header {
        try {
            val d = DataInputStream(input)
            val magic = ByteArray(MAGIC.size).also { d.readFully(it) }
            if (!magic.contentEquals(MAGIC)) throw WrongPasswordOrDamaged("This is not an EverBrowse backup")
            val params = KdfParams(d.readInt(), d.readInt(), d.readInt())
            // A forged header must not be able to exhaust memory or hang the phone.
            if (params.memoryKiB !in 8..262_144 || params.iterations !in 1..10 || params.parallelism !in 1..4) {
                throw WrongPasswordOrDamaged()
            }
            val salt = ByteArray(16).also { d.readFully(it) }
            val fileSalt = ByteArray(32).also { d.readFully(it) }
            val bytes = header(BackupKey(ByteArray(0), salt, params), fileSalt)
            return Header(params, salt, fileSalt, bytes)
        } catch (e: EOFException) {
            throw WrongPasswordOrDamaged()
        }
    }

    private fun subKey(key: BackupKey, fileSalt: ByteArray): SecretKeySpec {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key.key, "HmacSHA256"))
        return SecretKeySpec(mac.doFinal(fileSalt), "AES")
    }

    private fun cipher(mode: Int, key: SecretKeySpec, header: ByteArray, index: Long, last: Boolean): Cipher {
        val nonce = java.nio.ByteBuffer.allocate(12).putInt(0).putLong(index).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, nonce))
            updateAAD(header)
            updateAAD(java.nio.ByteBuffer.allocate(9).putLong(index).put(if (last) 1 else 0).array())
        }
    }

    fun encryptor(out: OutputStream, key: BackupKey): OutputStream {
        val fileSalt = BackupKey.random(32)
        val head = header(key, fileSalt)
        val secret = subKey(key, fileSalt)
        out.write(head)
        val data = DataOutputStream(out)
        return object : OutputStream() {
            private val buffer = ByteArray(CHUNK)
            private var used = 0
            private var index = 0L
            private var closed = false

            override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)

            override fun write(b: ByteArray, off: Int, len: Int) {
                var at = off
                var left = len
                while (left > 0) {
                    if (used == CHUNK) emit(false)
                    val n = minOf(left, CHUNK - used)
                    System.arraycopy(b, at, buffer, used, n)
                    used += n; at += n; left -= n
                }
            }

            private fun emit(last: Boolean) {
                val sealed = cipher(Cipher.ENCRYPT_MODE, secret, head, index++, last).doFinal(buffer, 0, used)
                data.writeBoolean(last)
                data.writeInt(sealed.size)
                data.write(sealed)
                used = 0
            }

            override fun close() {
                if (closed) return
                closed = true
                emit(true)
                data.flush()
                data.close()
            }
        }
    }

    /** [input] must be positioned just after [header]. Bytes are released only after their chunk verifies. */
    fun decryptor(input: InputStream, header: Header, key: BackupKey): InputStream {
        val secret = subKey(key, header.fileSalt)
        val data = DataInputStream(input)
        return object : InputStream() {
            private var buffer = ByteArray(0)
            private var at = 0
            private var index = 0L
            private var done = false

            private fun fill(): Boolean {
                while (at >= buffer.size) {
                    if (done) return false
                    try {
                        val last = data.readBoolean()
                        val size = data.readInt()
                        if (size < 16 || size > CHUNK + 16) throw WrongPasswordOrDamaged()
                        val sealed = ByteArray(size).also { data.readFully(it) }
                        buffer = try {
                            cipher(Cipher.DECRYPT_MODE, secret, header.bytes, index++, last).doFinal(sealed)
                        } catch (e: java.security.GeneralSecurityException) {
                            throw WrongPasswordOrDamaged()
                        }
                        at = 0
                        if (last) {
                            done = true
                            if (data.read() != -1) throw WrongPasswordOrDamaged()
                        }
                    } catch (e: EOFException) {
                        throw WrongPasswordOrDamaged()
                    }
                }
                return true
            }

            override fun read(): Int = if (fill()) buffer[at++].toInt() and 0xff else -1

            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                if (!fill()) return -1
                val n = minOf(len, buffer.size - at)
                System.arraycopy(buffer, at, b, off, n)
                at += n
                return n
            }

            override fun close() = data.close()
        }
    }
}
