package com.household.alert.crypto

import java.nio.ByteBuffer
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Cryptographic helpers matching `windows-widget/src/protocol.rs` byte-for-byte:
 * - PBKDF2-HMAC-SHA256 with 100,000 iterations, 256-bit key
 * - Password string: "$pin:$houseId"
 * - Salt: 16-byte big-endian UUID bytes of houseId
 */
object PinCrypto {
    const val PBKDF2_ITERATIONS = 100_000
    const val KEY_LENGTH_BITS = 256
    const val SALT_LENGTH = 16

    private val secureRandom = SecureRandom()

    fun uuidToBytes(uuidString: String): ByteArray {
        val uuid = UUID.fromString(uuidString)
        val buffer = ByteBuffer.allocate(16)
        buffer.putLong(uuid.mostSignificantBits)
        buffer.putLong(uuid.leastSignificantBits)
        return buffer.array()
    }

    fun generateSalt(): ByteArray {
        val salt = ByteArray(SALT_LENGTH)
        secureRandom.nextBytes(salt)
        return salt
    }

    fun derivePinKey(pin: String, houseId: String, salt: ByteArray = uuidToBytes(houseId)): ByteArray {
        val password = "$pin:${houseId.lowercase()}".toCharArray()
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            factory.generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun hashPin(pin: String, houseId: String, salt: ByteArray = uuidToBytes(houseId)): String {
        val key = derivePinKey(pin, houseId, salt)
        return key.toHexString()
    }

    fun verifyPin(pin: String, houseId: String, salt: ByteArray, expectedHash: String): Boolean {
        val computed = hashPin(pin, houseId, salt)
        return MessageDigest.isEqual(
            computed.toByteArray(Charsets.UTF_8),
            expectedHash.toByteArray(Charsets.UTF_8)
        )
    }

    fun generateSessionToken(): String {
        val bytes = ByteArray(32)
        secureRandom.nextBytes(bytes)
        return bytes.toHexString()
    }

    fun signMessage(message: ByteArray, key: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(message)
    }

    fun verifySignature(message: ByteArray, key: ByteArray, signature: ByteArray): Boolean {
        val expected = signMessage(message, key)
        return MessageDigest.isEqual(expected, signature)
    }

    private fun ByteArray.toHexString(): String {
        val sb = StringBuilder(size * 2)
        for (b in this) {
            sb.append(String.format("%02x", b.toInt() and 0xFF))
        }
        return sb.toString()
    }
}
