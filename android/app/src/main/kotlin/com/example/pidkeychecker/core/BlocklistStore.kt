package com.example.pidkeychecker.core

import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.concurrent.locks.ReentrantReadWriteLock
import kotlin.concurrent.read
import kotlin.concurrent.write

data class BlockRecord(
    val source: String,
    val errorCode: String?,
    val addedAtEpochMs: Long,
) {
    fun formattedDate(): String =
        DATE_FMT.format(Instant.ofEpochMilli(addedAtEpochMs))

    fun isoTimestamp(): String =
        Instant.ofEpochMilli(addedAtEpochMs).toString()

    fun toJson(): JSONObject = JSONObject().apply {
        put("source", source)
        put("error_code", errorCode ?: JSONObject.NULL)
        put("added_at", isoTimestamp())
    }

    companion object {
        private val DATE_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneOffset.UTC)

        fun fromJson(obj: JSONObject): BlockRecord {
            val source = obj.optString("source", "manual")
            val errorCode = if (obj.isNull("error_code")) null else obj.optString("error_code", "").takeIf { it.isNotEmpty() }
            val addedAt = obj.optString("added_at", "").let { raw ->
                runCatching { Instant.parse(raw).toEpochMilli() }.getOrElse { obj.optLong("added_at_ms", System.currentTimeMillis()) }
            }
            return BlockRecord(source = source, errorCode = errorCode, addedAtEpochMs = addedAt)
        }
    }
}

/**
 * Persistent blocked-key store backed by an atomic JSON file with an in-memory
 * map mirror for O(1) lookups (Android equivalent of `src/core/blocklist.rs`).
 */
class BlocklistStore private constructor(
    private val file: File,
    private val records: LinkedHashMap<String, BlockRecord>,
) {
    private val lock = ReentrantReadWriteLock()

    fun contains(key: ProductKey): Boolean = lock.read {
        records.containsKey(key.asString())
    }

    fun get(key: ProductKey): BlockRecord? = lock.read {
        records[key.asString()]
    }

    fun size(): Int = lock.read { records.size }

    fun isEmpty(): Boolean = size() == 0

    fun insert(key: ProductKey, record: BlockRecord): Boolean =
        insertMany(listOf(key), record) == 1

    fun insertMany(keys: Collection<ProductKey>, record: BlockRecord): Int = lock.write {
        var added = 0
        for (k in keys) {
            val id = k.asString()
            if (!records.containsKey(id)) {
                records[id] = record
                added++
            }
        }
        if (added > 0) {
            persistLocked()
        }
        added
    }

    fun remove(key: ProductKey): Boolean =
        removeMany(listOf(key)) == 1

    fun removeMany(keys: Collection<ProductKey>): Int = lock.write {
        var removed = 0
        for (k in keys) {
            if (records.remove(k.asString()) != null) {
                removed++
            }
        }
        if (removed > 0) {
            persistLocked()
        }
        removed
    }

    private fun persistLocked() {
        file.parentFile?.mkdirs()
        val root = JSONObject()
        for ((k, rec) in records) {
            root.put(k, rec.toJson())
        }
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(root.toString(), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(root.toString(), Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        fun open(file: File): BlocklistStore {
            val map = LinkedHashMap<String, BlockRecord>()
            if (file.exists()) {
                runCatching {
                    val root = JSONObject(file.readText(Charsets.UTF_8))
                    val iter = root.keys()
                    while (iter.hasNext()) {
                        val k = iter.next()
                        map[k] = BlockRecord.fromJson(root.getJSONObject(k))
                    }
                }
            }
            return BlocklistStore(file, map)
        }
    }
}
