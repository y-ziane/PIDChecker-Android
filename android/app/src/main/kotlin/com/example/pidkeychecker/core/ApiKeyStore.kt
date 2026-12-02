package com.example.pidkeychecker.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.UUID
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

enum class ApiRole(val wire: String) {
    USER("user"),
    ADMIN("admin");

    companion object {
        fun parse(s: String): ApiRole? = when (s.lowercase(Locale.US)) {
            "user" -> USER
            "admin" -> ADMIN
            else -> null
        }
    }
}

data class ApiKeyRecord(
    val id: String,
    val name: String,
    val role: ApiRole,
    val prefix: String,
    val hash: String,
    val createdAtEpochMs: Long,
    val expiresAtEpochMs: Long?,
    val lastUsedAtEpochMs: Long?,
    val requests: Long,
    val revoked: Boolean,
    val rateLimitPerMinute: Int?,
) {
    fun isActive(nowMs: Long = System.currentTimeMillis()): Boolean =
        !revoked && (expiresAtEpochMs == null || expiresAtEpochMs > nowMs)

    fun publicCopy(): ApiKeyRecord = copy(hash = "")

    fun createdDate(): String = DATE_FMT.format(Instant.ofEpochMilli(createdAtEpochMs))

    fun expiresDate(): String? = expiresAtEpochMs?.let { DATE_FMT.format(Instant.ofEpochMilli(it)) }

    fun lastUsedLabel(): String = lastUsedAtEpochMs?.let { DATE_TIME_FMT.format(Instant.ofEpochMilli(it)) } ?: "never"

    fun toJson(includeHash: Boolean = false): JSONObject = JSONObject().apply {
        put("id", id)
        put("name", name)
        put("role", role.wire)
        put("prefix", prefix)
        if (includeHash && hash.isNotEmpty()) put("hash", hash)
        put("created_at", Instant.ofEpochMilli(createdAtEpochMs).toString())
        put("expires_at", expiresAtEpochMs?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
        put("last_used_at", lastUsedAtEpochMs?.let { Instant.ofEpochMilli(it).toString() } ?: JSONObject.NULL)
        put("requests", requests)
        put("revoked", revoked)
        put("rate_limit_per_minute", rateLimitPerMinute ?: JSONObject.NULL)
    }

    companion object {
        private val DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault())
        private val DATE_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

        fun fromJson(obj: JSONObject): ApiKeyRecord {
            fun parseTs(key: String): Long? {
                if (obj.isNull(key)) return null
                val raw = obj.optString(key, "")
                if (raw.isEmpty()) return null
                return runCatching { Instant.parse(raw).toEpochMilli() }.getOrNull()
            }
            return ApiKeyRecord(
                id = obj.getString("id"),
                name = obj.getString("name"),
                role = ApiRole.parse(obj.optString("role", "user")) ?: ApiRole.USER,
                prefix = obj.getString("prefix"),
                hash = obj.optString("hash", ""),
                createdAtEpochMs = parseTs("created_at") ?: System.currentTimeMillis(),
                expiresAtEpochMs = parseTs("expires_at"),
                lastUsedAtEpochMs = parseTs("last_used_at"),
                requests = obj.optLong("requests", 0L),
                revoked = obj.optBoolean("revoked", false),
                rateLimitPerMinute = if (obj.isNull("rate_limit_per_minute")) null else obj.optInt("rate_limit_per_minute").takeIf { it > 0 },
            )
        }
    }
}

/**
 * Opaque API key store (`pkc_<43 base62 chars>`). Only SHA-256 hashes are persisted
 * (matches `src/apikeys.rs`).
 */
class ApiKeyStore private constructor(
    private val file: File,
    private val keys: MutableList<ApiKeyRecord>,
) {
    private val lock = ReentrantReadWriteLock()
    private val byHash = HashMap<String, Int>()
    private var dirty = false

    init {
        reindexLocked()
    }

    private fun reindexLocked() {
        byHash.clear()
        for ((i, k) in keys.withIndex()) {
            byHash[k.hash] = i
        }
    }

    fun create(name: String, role: ApiRole, expiresInDays: Int?): Pair<ApiKeyRecord, String> {
        val trimmed = name.trim()
        require(trimmed.isNotEmpty()) { "name must not be empty" }
        val token = generateToken()
        val now = System.currentTimeMillis()
        val expiresAt = expiresInDays?.takeIf { it > 0 }?.let { now + it.toLong() * 86_400_000L }
        val record = ApiKeyRecord(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            role = role,
            prefix = token.substring(0, PREFIX.length + 6),
            hash = sha256Hex(token),
            createdAtEpochMs = now,
            expiresAtEpochMs = expiresAt,
            lastUsedAtEpochMs = null,
            requests = 0L,
            revoked = false,
            rateLimitPerMinute = null,
        )
        lock.write {
            keys.add(record)
            reindexLocked()
            persistLocked()
        }
        return record.publicCopy() to token
    }

    fun authenticate(token: String): ApiKeyRecord? {
        if (!token.startsWith(PREFIX)) return null
        val hash = sha256Hex(token)
        return lock.write {
            val idx = byHash[hash] ?: return null
            val current = keys[idx]
            if (!current.isActive()) return null
            val updated = current.copy(
                lastUsedAtEpochMs = System.currentTimeMillis(),
                requests = current.requests + 1,
            )
            keys[idx] = updated
            dirty = true
            updated.publicCopy()
        }
    }

    fun find(token: String): ApiKeyRecord? {
        if (!token.startsWith(PREFIX)) return null
        val hash = sha256Hex(token)
        return lock.read {
            val idx = byHash[hash] ?: return null
            keys[idx].takeIf { it.isActive() }?.publicCopy()
        }
    }

    fun list(): List<ApiKeyRecord> = lock.read {
        keys.map { it.publicCopy() }
    }

    fun setRateLimit(id: String, perMinute: Int?): Boolean = lock.write {
        val idx = keys.indexOfFirst { it.id == id }
        if (idx < 0) return false
        keys[idx] = keys[idx].copy(rateLimitPerMinute = perMinute?.takeIf { it > 0 })
        persistLocked()
        true
    }

    fun revoke(id: String): Boolean = lock.write {
        val idx = keys.indexOfFirst { it.id == id }
        if (idx < 0) return false
        keys[idx] = keys[idx].copy(revoked = true)
        persistLocked()
        true
    }

    fun delete(id: String): Boolean = lock.write {
        val removed = keys.removeIf { it.id == id }
        if (!removed) return false
        reindexLocked()
        persistLocked()
        true
    }

    fun flush() = lock.write {
        if (dirty) persistLocked()
    }

    private fun persistLocked() {
        file.parentFile?.mkdirs()
        val arr = JSONArray()
        for (k in keys) arr.put(k.toJson(includeHash = true))
        val root = JSONObject().put("keys", arr)
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val text = root.toString(2)
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
        dirty = false
    }

    companion object {
        const val PREFIX = "pkc_"
        private const val ALPHABET = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz"
        private val RNG = SecureRandom()

        fun open(file: File): ApiKeyStore {
            val loaded = mutableListOf<ApiKeyRecord>()
            if (file.exists()) {
                runCatching {
                    val root = JSONObject(file.readText(Charsets.UTF_8))
                    val arr = root.optJSONArray("keys") ?: JSONArray()
                    for (i in 0 until arr.length()) {
                        loaded.add(ApiKeyRecord.fromJson(arr.getJSONObject(i)))
                    }
                }
            }
            return ApiKeyStore(file, loaded)
        }

        private fun generateToken(): String {
            val out = StringBuilder(PREFIX.length + 43).append(PREFIX)
            val buf = ByteArray(64)
            val limit = ALPHABET.length * 4
            while (out.length < PREFIX.length + 43) {
                RNG.nextBytes(buf)
                for (b in buf) {
                    val u = b.toInt() and 0xFF
                    if (u < limit && out.length < PREFIX.length + 43) {
                        out.append(ALPHABET[u % ALPHABET.length])
                    }
                }
            }
            return out.toString()
        }

        private fun sha256Hex(token: String): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(token.toByteArray(Charsets.UTF_8))
            return digest.joinToString("") { "%02x".format(it) }
        }
    }
}
