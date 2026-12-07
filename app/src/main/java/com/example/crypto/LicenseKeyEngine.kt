package com.example.crypto

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

sealed class KeyValidationResult {
    data object AdminSuccess : KeyValidationResult()
    data class UserSuccess(val keyId: String, val durationSeconds: Long) : KeyValidationResult()
    data class Error(val message: String) : KeyValidationResult()
}

data class GeneratedKey(
    val formattedKey: String,
    val keyId: String,
    val durationSeconds: Long
)

object LicenseKeyEngine {
    const val ADMIN_KEY = "Idriss.2008"
    private const val PREFIX = "MCH"
    private const val VERSION_BYTE: Byte = 0x01
    private const val BASE32_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private const val PAYLOAD_BYTE_LENGTH = 15
    private const val ENCODED_CHAR_LENGTH = 24
    private const val MAX_DURATION_SECONDS = 0xFFFFFFFFL

    // Internal app HMAC secret for offline single-use key verification
    private val HMAC_SECRET: ByteArray = byteArrayOf(
        0x4D, 0x63, 0x48, 0x5F, 0x4F, 0x62, 0x73, 0x69,
        0x64, 0x69, 0x61, 0x6E, 0x5F, 0x53, 0x69, 0x67,
        0x6E, 0x61, 0x6C, 0x5F, 0x43, 0x6F, 0x64, 0x65,
        0x73, 0x56, 0x32, 0x5F, 0x32, 0x30, 0x32, 0x36
    )

    private val secureRandom = SecureRandom()

    fun generateUserKey(durationSeconds: Long): GeneratedKey {
        require(durationSeconds in 0L..MAX_DURATION_SECONDS) {
            "Duration seconds out of unsigned 32-bit range"
        }

        val payload = ByteArray(PAYLOAD_BYTE_LENGTH)
        payload[0] = VERSION_BYTE
        payload[1] = ((durationSeconds ushr 24) and 0xFFL).toByte()
        payload[2] = ((durationSeconds ushr 16) and 0xFFL).toByte()
        payload[3] = ((durationSeconds ushr 8) and 0xFFL).toByte()
        payload[4] = (durationSeconds and 0xFFL).toByte()

        val nonce = ByteArray(5)
        secureRandom.nextBytes(nonce)
        System.arraycopy(nonce, 0, payload, 5, 5)

        val hmac = computeHmac5(payload, 0, 10)
        System.arraycopy(hmac, 0, payload, 10, 5)

        val encoded = encodeBase32(payload)
        val formatted = buildString {
            append(PREFIX)
            for (i in encoded.indices step 4) {
                append('-')
                append(encoded, i, i + 4)
            }
        }
        val keyId = toHex(payload, 1, 9)
        return GeneratedKey(
            formattedKey = formatted,
            keyId = keyId,
            durationSeconds = durationSeconds
        )
    }

    fun validateKey(rawInput: String, usedKeyIds: Set<String>): KeyValidationResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return KeyValidationResult.Error("Enter an access key")
        }
        if (trimmed == ADMIN_KEY) {
            return KeyValidationResult.AdminSuccess
        }

        val normalized = trimmed
            .uppercase(Locale.US)
            .replace(" ", "")
            .replace("-", "")

        if (!normalized.startsWith(PREFIX)) {
            return KeyValidationResult.Error("Invalid key prefix (expected MCH-...)")
        }

        val body = normalized.removePrefix(PREFIX)
        if (body.length != ENCODED_CHAR_LENGTH) {
            return KeyValidationResult.Error("Invalid key length")
        }

        val decoded = decodeBase32(body)
            ?: return KeyValidationResult.Error("Invalid Base32 characters in key")

        if (decoded.size != PAYLOAD_BYTE_LENGTH || decoded[0] != VERSION_BYTE) {
            return KeyValidationResult.Error("Unsupported key version")
        }

        val expectedHmac = computeHmac5(decoded, 0, 10)
        val actualHmac = decoded.copyOfRange(10, 15)
        if (!MessageDigest.isEqual(expectedHmac, actualHmac)) {
            return KeyValidationResult.Error("Invalid key signature")
        }

        val keyId = toHex(decoded, 1, 9)
        if (keyId in usedKeyIds) {
            return KeyValidationResult.Error("This key was already used")
        }

        val durationSeconds =
            ((decoded[1].toLong() and 0xFFL) shl 24) or
                ((decoded[2].toLong() and 0xFFL) shl 16) or
                ((decoded[3].toLong() and 0xFFL) shl 8) or
                (decoded[4].toLong() and 0xFFL)

        return KeyValidationResult.UserSuccess(
            keyId = keyId,
            durationSeconds = durationSeconds
        )
    }

    private fun computeHmac5(data: ByteArray, offset: Int, length: Int): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(HMAC_SECRET, "HmacSHA256"))
        mac.update(data, offset, length)
        return mac.doFinal().copyOfRange(0, 5)
    }

    private fun encodeBase32(bytes: ByteArray): String {
        val out = StringBuilder((bytes.size * 8 + 4) / 5)
        var buffer = 0
        var bitsLeft = 0
        for (b in bytes) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bitsLeft += 8
            while (bitsLeft >= 5) {
                val index = (buffer shr (bitsLeft - 5)) and 0x1F
                bitsLeft -= 5
                out.append(BASE32_ALPHABET[index])
            }
        }
        if (bitsLeft > 0) {
            val index = (buffer shl (5 - bitsLeft)) and 0x1F
            out.append(BASE32_ALPHABET[index])
        }
        return out.toString()
    }

    private fun decodeBase32(input: String): ByteArray? {
        val out = ByteArray(PAYLOAD_BYTE_LENGTH)
        var buffer = 0
        var bitsLeft = 0
        var outIndex = 0
        for (ch in input) {
            val value = BASE32_ALPHABET.indexOf(ch)
            if (value < 0) return null
            buffer = (buffer shl 5) or value
            bitsLeft += 5
            if (bitsLeft >= 8) {
                if (outIndex >= out.size) return null
                out[outIndex++] = ((buffer shr (bitsLeft - 8)) and 0xFF).toByte()
                bitsLeft -= 8
            }
        }
        return if (outIndex == PAYLOAD_BYTE_LENGTH) out else null
    }

    private fun toHex(bytes: ByteArray, offset: Int, length: Int): String {
        val sb = StringBuilder(length * 2)
        for (i in offset until (offset + length)) {
            val v = bytes[i].toInt() and 0xFF
            sb.append("0123456789abcdef"[v ushr 4])
            sb.append("0123456789abcdef"[v and 0x0F])
        }
        return sb.toString()
    }

    fun formatDurationLabel(durationSeconds: Long): String {
        if (durationSeconds == 0L) return "Unlimited"
        val days = durationSeconds / 86400L
        val hours = (durationSeconds % 86400L) / 3600L
        val mins = (durationSeconds % 3600L) / 60L
        val secs = durationSeconds % 60L
        return buildList {
            if (days > 0) add("${days}d")
            if (hours > 0) add("${hours}h")
            if (mins > 0) add("${mins}m")
            if (secs > 0 && days == 0L && hours == 0L) add("${secs}s")
        }.joinToString(" ").ifEmpty { "0s" }
    }
}
