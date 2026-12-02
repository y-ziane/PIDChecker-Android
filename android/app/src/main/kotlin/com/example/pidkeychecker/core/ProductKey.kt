package com.example.pidkeychecker.core

import java.math.BigInteger
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

enum class KeyFormat {
    /** Windows 8+ / Office 2013+ keys (contain one 'N'). */
    PKEY_2009,

    /** Vista / 7 / Office 2010 era keys (no 'N'). */
    PKEY_2005,
}

class KeyParseException(message: String) : Exception(message)

data class DecodedKey(
    val group: Long,
    val serial: Long,
    val security: Long,
    val checksum: Int,
    val upgrade: Boolean,
    val checksumValid: Boolean,
) {
    /** Short product ID, e.g. `00330-80000-00000-AAxxx`. */
    fun productId(): String {
        val digits = String.format(Locale.US, "%06d%09d", group, serial)
        return "${digits.substring(0, 5)}-${digits.substring(5, 10)}-${digits.substring(10, 15)}-AAxxx"
    }

    /** Extended PID in the same layout PidGenX produces. */
    fun extendedPid(mpc: String = "XXXXX", nowUtc: ZonedDateTime = ZonedDateTime.now(ZoneOffset.UTC)): String {
        return String.format(
            Locale.US,
            "%s-%05d-%03d-%06d-03-1033-9200.0000-%03d%d",
            mpc,
            group,
            serial / 1_000_000L,
            serial % 1_000_000L,
            nowUtc.dayOfYear,
            nowUtc.year,
        )
    }

    /** Re-encode into a canonical ProductKey (used for verification and tests). */
    fun encode(): ProductKey {
        val base = BigInteger.valueOf(group)
            .or(BigInteger.valueOf(serial).shiftLeft(20))
            .or(BigInteger.valueOf(security).shiftLeft(50))
            .or(if (upgrade) BigInteger.ONE.shiftLeft(113) else BigInteger.ZERO)
        val csum = computeChecksum(base)
        var value = base.or(BigInteger.valueOf(csum.toLong()).shiftLeft(CHECKSUM_SHIFT))
        val digits = IntArray(25)
        val base24 = BigInteger.valueOf(24)
        for (i in 24 downTo 0) {
            val qr = value.divideAndRemainder(base24)
            value = qr[0]
            digits[i] = qr[1].toInt()
        }
        val nPos = digits[0]
        val out = StringBuilder(25)
        for (i in 1 until 25) {
            out.append(ProductKey.ALPHABET[digits[i]])
        }
        out.insert(nPos, 'N')
        return ProductKey.parse(out.toString())
    }

    companion object {
        private const val CHECKSUM_SHIFT = 103
        private val CHECKSUM_MASK = BigInteger.valueOf(0x3FFL)
        private val GROUP_MASK = BigInteger.valueOf(0xFFFFFL)
        private val SERIAL_MASK = BigInteger.valueOf(0x3FFFFFFFL)
        private val SECURITY_MASK = BigInteger.ONE.shiftLeft(53).subtract(BigInteger.ONE)

        private val CRC_TABLE = IntArray(256) { i ->
            var c = i shl 24
            repeat(8) {
                c = if ((c and Int.MIN_VALUE) != 0) (c shl 1) xor 0x04C11DB7 else (c shl 1)
            }
            c
        }

        internal fun fromRaw(value: BigInteger): DecodedKey {
            val checksum = value.shiftRight(CHECKSUM_SHIFT).and(CHECKSUM_MASK).toInt()
            return DecodedKey(
                group = value.and(GROUP_MASK).toLong(),
                serial = value.shiftRight(20).and(SERIAL_MASK).toLong(),
                security = value.shiftRight(50).and(SECURITY_MASK).toLong(),
                checksum = checksum,
                upgrade = value.testBit(113),
                checksumValid = computeChecksum(value) == checksum,
            )
        }

        internal fun computeChecksum(value: BigInteger): Int {
            val cleared = value
                .andNot(CHECKSUM_MASK.shiftLeft(CHECKSUM_SHIFT))
                .andNot(BigInteger.ONE.shiftLeft(114))
            val leBytes = ByteArray(16)
            val beBytes = cleared.toByteArray()
            for (i in beBytes.indices) {
                val leIdx = beBytes.size - 1 - i
                if (leIdx in 0 until 16) {
                    leBytes[leIdx] = beBytes[i]
                }
            }
            return crc32Mpeg2(leBytes).inv() and 0x3FF
        }

        private fun crc32Mpeg2(data: ByteArray): Int {
            var crc = -1
            for (b in data) {
                val idx = ((crc ushr 24) xor (b.toInt() and 0xFF)) and 0xFF
                crc = (crc shl 8) xor CRC_TABLE[idx]
            }
            return crc
        }
    }
}

class ProductKey private constructor(private val chars: CharArray) {

    fun format(): KeyFormat = if (chars.contains('N')) KeyFormat.PKEY_2009 else KeyFormat.PKEY_2005

    /** Canonical `XXXXX-XXXXX-XXXXX-XXXXX-XXXXX` form. */
    fun asString(): String = buildString(29) {
        for (i in chars.indices) {
            if (i > 0 && i % 5 == 0) append('-')
            append(chars[i])
        }
    }

    /** Last five characters ("Partial Product Key"). */
    fun partial(): String = String(chars, 20, 5)

    /** Decode a pkey2009 key; returns null for legacy pkey2005 keys. */
    fun decode(): DecodedKey? {
        val nPos = chars.indexOf('N')
        if (nPos < 0) return null
        val base24 = BigInteger.valueOf(24)
        var value = BigInteger.valueOf(nPos.toLong())
        for (i in chars.indices) {
            if (i == nPos) continue
            val idx = ALPHABET.indexOf(chars[i])
            if (idx < 0) return null
            value = value.multiply(base24).add(BigInteger.valueOf(idx.toLong()))
        }
        return DecodedKey.fromRaw(value)
    }

    override fun toString(): String = asString()

    override fun equals(other: Any?): Boolean =
        other is ProductKey && chars.contentEquals(other.chars)

    override fun hashCode(): Int = chars.contentHashCode()

    companion object {
        const val ALPHABET = "BCDFGHJKMPQRTVWXY2346789"

        fun parse(input: String): ProductKey {
            val chars = CharArray(25)
            var len = 0
            var nCount = 0
            for (c in input) {
                if (c == '-' || c.isWhitespace()) continue
                val u = c.uppercaseChar()
                if (u == 'N') {
                    nCount++
                    if (nCount > 1) {
                        throw KeyParseException("key contains more than one 'N'")
                    }
                } else if (u.code > 127 || ALPHABET.indexOf(u) < 0) {
                    throw KeyParseException("invalid character '$c' in key")
                }
                if (len < 25) {
                    chars[len] = u
                }
                len++
            }
            if (len != 25) {
                throw KeyParseException("key must contain 25 characters (got $len)")
            }
            return ProductKey(chars)
        }

        /** Extract the first valid 25-character key from arbitrary pasted text, if any. */
        fun findFirstKey(text: String): String? = findKeys(text).firstOrNull()?.asString()

        /**
         * Find every well-formed product key embedded in arbitrary text, in order of
         * appearance and without duplicates (matches `src/core/key.rs::find_keys`).
         */
        fun findKeys(text: String): List<ProductKey> {
            val upper = text.uppercase(Locale.US)
            val out = mutableListOf<ProductKey>()
            val seen = HashSet<ProductKey>()
            var i = 0
            while (i + 29 <= upper.length) {
                val boundaryBefore = i == 0 || !upper[i - 1].isLetterOrDigit()
                val boundaryAfter = i + 29 == upper.length || !upper[i + 29].isLetterOrDigit()
                if (boundaryBefore && boundaryAfter) {
                    val window = upper.substring(i, i + 29)
                    var shapeOk = true
                    for (j in 0 until 29) {
                        val ch = window[j]
                        val ok = if (j % 6 == 5) ch == '-' else (ch == 'N' || ALPHABET.indexOf(ch) >= 0)
                        if (!ok) {
                            shapeOk = false
                            break
                        }
                    }
                    if (shapeOk) {
                        try {
                            val key = parse(window)
                            if (seen.add(key)) {
                                out.add(key)
                            }
                            i += 29
                            continue
                        } catch (_: KeyParseException) {
                            // Continue scanning
                        }
                    }
                }
                i++
            }
            return out
        }
    }
}
