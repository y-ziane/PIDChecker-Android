package com.example.pidkeychecker.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

enum class KeyStatus(val label: String, val jsonName: String) {
    VALID("Valid", "valid"),
    INVALID_FORMAT("Invalid format", "invalid_format"),
    INVALID_CHECKSUM("Invalid checksum", "invalid_checksum"),
    UNKNOWN_PRODUCT("Unknown product", "unknown_product"),
    REVOKED_RANGE("Revoked range", "revoked_range"),
    UNSUPPORTED("Unsupported", "unsupported"),
    INVALID("Invalid", "invalid"),
}

data class KeyDetails(
    val productId: String = "",
    val extendedPid: String = "",
    val skuId: String = "",
    val description: String = "",
    val editionId: String = "",
    val keyType: String = "",
    val channel: String = "",
    val partNumber: String = "",
    val licenseNote: String = "",
    val cryptoId: Long = 0,
    val cryptoIdHex: String = "",
    val serial: Long? = null,
    val securityValue: String? = null,
    val upgrade: Boolean = false,
    val isRandomized: Boolean = false,
    val pkeyconfig: String = "",
    val product: String = "",
    val category: String = "",
    val algorithm: String = "",
    val partialKey: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("product_id", productId)
        put("extended_pid", extendedPid)
        put("sku_id", skuId)
        put("description", description)
        put("edition_id", editionId)
        put("key_type", keyType)
        put("channel", channel)
        put("part_number", partNumber)
        put("license_note", licenseNote)
        put("crypto_id", cryptoId)
        put("crypto_id_hex", cryptoIdHex)
        put("serial", serial ?: JSONObject.NULL)
        put("security_value", securityValue ?: JSONObject.NULL)
        put("upgrade", upgrade)
        put("is_randomized", isRandomized)
        put("pkeyconfig", pkeyconfig)
        put("product", product)
        put("category", category)
        put("algorithm", algorithm)
        put("partial_key", partialKey)
    }
}

data class KeyReport(
    val input: String,
    val key: String?,
    val status: KeyStatus,
    val valid: Boolean,
    val message: String,
    val format: KeyFormat?,
    val details: KeyDetails?,
    val activation: ActivationInfo?,
    val activationError: String?,
    val blocked: Boolean,
    val blockedReason: String?,
    val cached: Boolean = false,
    val checkedAtEpochMs: Long = System.currentTimeMillis(),
    val onlineRequested: Boolean = false,
    val elapsedUs: Long = 0,
) {
    fun wantsOnline(types: List<String> = listOf("MAK")): Boolean {
        val kt = details?.keyType?.lowercase(Locale.US) ?: return false
        return valid && types.any { t -> t == "*" || kt.contains(t.lowercase(Locale.US)) }
    }

    fun formattedCheckedAtLocal(): String =
        LOCAL_TIME_FMT.format(Instant.ofEpochMilli(checkedAtEpochMs))

    fun toJson(): JSONObject = JSONObject().apply {
        put("input", input)
        put("key", key ?: JSONObject.NULL)
        put("status", status.jsonName)
        put("valid", valid)
        put("message", message)
        put("format", when (format) {
            KeyFormat.PKEY_2009 -> "pkey2009"
            KeyFormat.PKEY_2005 -> "pkey2005"
            null -> JSONObject.NULL
        })
        put("details", details?.toJson() ?: JSONObject.NULL)
        put("activation", activation?.toJson() ?: JSONObject.NULL)
        put("activation_error", activationError ?: JSONObject.NULL)
        put("blocked", blocked)
        put("blocked_reason", blockedReason ?: JSONObject.NULL)
        put("cached", cached)
        put("checked_at", Instant.ofEpochMilli(checkedAtEpochMs).toString())
        put("elapsed_us", elapsedUs)
    }

    companion object {
        private val LOCAL_TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
            .withZone(ZoneId.systemDefault())
    }
}

data class RuntimeSettings(
    val onlineDefault: Boolean = true,
    val onlineTypes: List<String> = listOf("MAK"),
    val recordBlocked: Boolean = true,
    val recordRevoked: Boolean = true,
    val cacheEnabled: Boolean = true,
    val cacheTtlMs: Long = 3_600_000L,
    val cacheMaxEntries: Int = 100_000,
) {
    companion object {
        fun fromConfig(cfg: CheckerConfig) = RuntimeSettings(
            onlineDefault = cfg.onlineCheck,
            onlineTypes = cfg.onlineKeyTypes,
            recordBlocked = cfg.recordBlocked,
            recordRevoked = cfg.recordRevoked,
            cacheEnabled = cfg.cacheEnabled,
            cacheTtlMs = cfg.cacheTtlSecs * 1_000L,
            cacheMaxEntries = cfg.cacheMaxEntries.coerceAtLeast(1),
        )
    }
}

private class ResultCache {
    private val entries = HashMap<Pair<String, Boolean>, Pair<Long, KeyReport>>()

    @Synchronized
    fun get(key: Pair<String, Boolean>, ttlMs: Long): KeyReport? {
        val (at, report) = entries[key] ?: return null
        return if (System.currentTimeMillis() - at < ttlMs) report else null
    }

    @Synchronized
    fun insert(key: Pair<String, Boolean>, report: KeyReport, ttlMs: Long, maxEntries: Int) {
        val now = System.currentTimeMillis()
        if (entries.size >= maxEntries) {
            entries.entries.removeIf { (_, v) -> now - v.first >= ttlMs }
        }
        if (entries.size >= maxEntries) {
            val evictCount = maxEntries / 10 + 1
            entries.entries
                .sortedBy { it.value.first }
                .take(evictCount)
                .forEach { entries.remove(it.key) }
        }
        entries[key] = now to report
    }

    @Synchronized
    fun size(): Int = entries.size

    @Synchronized
    fun clear() {
        entries.clear()
    }
}

class KeyChecker(
    initialDatabase: KeyDatabase,
    val blocklist: BlocklistStore? = null,
    initialSettings: RuntimeSettings = RuntimeSettings(),
    private val makClient: MakClient = MakClient(),
) {
    private val dbRef = AtomicReference(initialDatabase)
    private val settingsRef = AtomicReference(initialSettings)
    private val cache = ResultCache()

    val database: KeyDatabase
        get() = dbRef.get()

    fun stats(): DbStats = database.stats

    fun settings(): RuntimeSettings = settingsRef.get()

    fun onlineDefault(): Boolean = settingsRef.get().onlineDefault

    fun applySettings(cfg: CheckerConfig) {
        val next = RuntimeSettings.fromConfig(cfg)
        if (!next.cacheEnabled) {
            cache.clear()
        }
        settingsRef.set(next)
    }

    fun reloadDatabase(newDb: KeyDatabase) {
        dbRef.set(newDb)
        cache.clear()
    }

    fun cacheLen(): Int = cache.size()

    fun clearCache() = cache.clear()

    fun checkOffline(input: String): KeyReport {
        val startedNs = System.nanoTime()
        var report = validate(input)
        report = applyBlocklist(report)
        if (report.status == KeyStatus.REVOKED_RANGE && !report.blocked && settingsRef.get().recordRevoked) {
            recordBlocked(report, "revoked-range", null)
            report = applyBlocklist(report)
        }
        val elapsedUs = (System.nanoTime() - startedNs) / 1_000L
        return report.copy(elapsedUs = elapsedUs)
    }

    /** Synchronous single-key check (for unit tests and blocking callers). */
    fun check(input: String, online: Boolean): KeyReport {
        val settings = settingsRef.get()
        val cacheKey = cacheKeyFor(input, online)
        if (settings.cacheEnabled && cacheKey != null) {
            cache.get(cacheKey, settings.cacheTtlMs)?.let { hit ->
                return refreshBlocklistOnCached(hit.copy(cached = true, input = input.trim(), onlineRequested = online))
            }
        }
        val startedNs = System.nanoTime()
        var report = checkOffline(input).copy(onlineRequested = online)
        if (online && report.wantsOnline(settings.onlineTypes)) {
            val epid = report.details?.extendedPid?.replace("XXXXX", MakClient.MPC)
            if (epid != null) {
                report = applyActivationResult(report, makClient.query(epid), settings)
            }
        }
        val elapsedUs = (System.nanoTime() - startedNs) / 1_000L
        report = report.copy(elapsedUs = elapsedUs)
        if (settings.cacheEnabled && cacheKey != null && report.activationError == null) {
            cache.insert(cacheKey, report, settings.cacheTtlMs, settings.cacheMaxEntries)
        }
        return report
    }

    suspend fun checkOne(input: String, online: Boolean): KeyReport =
        checkMany(listOf(input), online).first()

    /**
     * Check many keys: serves cache hits, validates misses offline, and batches all
     * eligible online MAK lookups into chunked concurrent SOAP calls.
     */
    suspend fun checkMany(inputs: List<String>, online: Boolean): List<KeyReport> = withContext(Dispatchers.Default) {
        val settings = settingsRef.get()
        val out = arrayOfNulls<KeyReport>(inputs.size)
        val misses = mutableListOf<Int>()

        for ((i, input) in inputs.withIndex()) {
            val ck = if (settings.cacheEnabled) cacheKeyFor(input, online) else null
            val hit = ck?.let { cache.get(it, settings.cacheTtlMs) }
            if (hit != null) {
                out[i] = refreshBlocklistOnCached(hit.copy(cached = true, input = input.trim(), onlineRequested = online))
            } else {
                misses.add(i)
            }
        }

        val fresh = misses.map { idx -> checkOffline(inputs[idx]).copy(onlineRequested = online) }.toMutableList()
        if (online) {
            applyOnlineBatch(fresh, settings)
        }

        if (settings.cacheEnabled) {
            for (r in fresh) {
                if (r.activationError != null) continue
                val ck = cacheKeyFor(r.input, online) ?: continue
                cache.insert(ck, r, settings.cacheTtlMs, settings.cacheMaxEntries)
            }
        }
        for (i in misses.indices) {
            out[misses[i]] = fresh[i]
        }
        out.filterNotNull()
    }

    private suspend fun applyOnlineBatch(reports: MutableList<KeyReport>, settings: RuntimeSettings) {
        val startedNs = System.nanoTime()
        val targets = mutableListOf<Pair<Int, String>>()
        for ((i, r) in reports.withIndex()) {
            if (!r.wantsOnline(settings.onlineTypes)) continue
            val epid = r.details?.extendedPid?.replace("XXXXX", MakClient.MPC) ?: continue
            targets.add(i to epid)
        }
        if (targets.isEmpty()) return

        val results = makClient.queryMany(targets.map { it.second })
        val elapsedUs = (System.nanoTime() - startedNs) / 1_000L
        for ((idx, pid) in targets) {
            val res = results[pid] ?: Result.failure(IllegalStateException("no response"))
            val updated = applyActivationResult(reports[idx], res, settings)
            reports[idx] = updated.copy(elapsedUs = updated.elapsedUs + elapsedUs)
        }
    }

    private fun applyActivationResult(
        report: KeyReport,
        res: Result<ActivationInfo>,
        settings: RuntimeSettings,
    ): KeyReport = res.fold(
        onSuccess = { info ->
            if (info.blocked) {
                if (settings.recordBlocked) {
                    recordBlocked(report, "microsoft", info.errorCode)
                }
                report.copy(
                    activation = info,
                    blocked = true,
                    blockedReason = "Blocked by Microsoft (${info.errorCode ?: "?"})",
                )
            } else {
                report.copy(activation = info)
            }
        },
        onFailure = { err ->
            report.copy(activationError = err.message ?: err.javaClass.simpleName)
        },
    )

    private fun refreshBlocklistOnCached(report: KeyReport): KeyReport {
        var r = report.copy(blocked = false, blockedReason = null)
        if (r.activation?.blocked == true) {
            r = r.copy(
                blocked = true,
                blockedReason = "Blocked by Microsoft (${r.activation?.errorCode ?: "?"})",
            )
        }
        if (!r.blocked) {
            r = applyBlocklist(r)
        }
        return r
    }

    private fun applyBlocklist(report: KeyReport): KeyReport {
        val bl = blocklist ?: return report
        val key = report.key?.let { runCatching { ProductKey.parse(it) }.getOrNull() } ?: return report
        val rec = bl.get(key) ?: return report
        val reason = if (rec.errorCode != null) {
            "Blocked by Microsoft (${rec.errorCode}), recorded ${rec.formattedDate()}"
        } else {
            "In blocklist database (${rec.source})"
        }
        return report.copy(blocked = true, blockedReason = reason)
    }

    private fun recordBlocked(report: KeyReport, source: String, errorCode: String?) {
        val bl = blocklist ?: return
        val key = report.key?.let { runCatching { ProductKey.parse(it) }.getOrNull() } ?: return
        runCatching {
            bl.insert(key, BlockRecord(source = source, errorCode = errorCode, addedAtEpochMs = System.currentTimeMillis()))
        }
    }

    private fun cacheKeyFor(input: String, online: Boolean): Pair<String, Boolean>? =
        runCatching { ProductKey.parse(input).asString() to online }.getOrNull()

    private fun validate(input: String): KeyReport {
        val trimmed = input.trim()
        val key = try {
            ProductKey.parse(trimmed)
        } catch (e: KeyParseException) {
            return emptyReport(trimmed, KeyStatus.INVALID_FORMAT, e.message ?: "Invalid key format")
        }

        val format = key.format()
        val base = when (format) {
            KeyFormat.PKEY_2009 -> validate2009(trimmed, key)
            KeyFormat.PKEY_2005 -> emptyReport(
                trimmed,
                KeyStatus.UNSUPPORTED,
                "Legacy (pkey2005) key: Vista / 7 / Office 2010 validation requires pidgenx.dll on Windows",
            )
        }
        return base.copy(
            key = key.asString(),
            format = format,
            details = base.details?.copy(partialKey = key.partial()),
        )
    }

    private fun validate2009(input: String, key: ProductKey): KeyReport {
        val decoded = key.decode()
            ?: return emptyReport(input, KeyStatus.INVALID, "Unable to decode key")
        if (!decoded.checksumValid) {
            return emptyReport(input, KeyStatus.INVALID_CHECKSUM, "Key checksum does not match")
        }

        val db = dbRef.get()
        val match = db.lookup(decoded.group, decoded.serial)
        if (match == null) {
            return emptyReport(
                input,
                KeyStatus.UNKNOWN_PRODUCT,
                "No pkeyconfig contains this key's group",
            ).copy(
                details = KeyDetails(
                    cryptoId = decoded.group,
                    cryptoIdHex = decoded.group.toString(16),
                    serial = decoded.serial,
                )
            )
        }

        val cfg = match.entry.config
        val range = match.range
        val (status, message) = when {
            range != null && range.isValid -> KeyStatus.VALID to "Valid key"
            range != null -> KeyStatus.REVOKED_RANGE to "Key belongs to a range marked invalid by Microsoft"
            else -> KeyStatus.INVALID to "Serial is outside every known key range"
        }
        val src = db.source(match.entry.primarySourceIdx)
        val details = KeyDetails(
            productId = decoded.productId(),
            extendedPid = decoded.extendedPid("XXXXX"),
            skuId = cfg.actConfigId,
            description = cfg.description,
            editionId = cfg.editionId,
            keyType = cfg.keyType,
            channel = range?.eulaType.orEmpty(),
            partNumber = range?.partNumber.orEmpty(),
            licenseNote = licenseNote(cfg.keyType),
            cryptoId = decoded.group,
            cryptoIdHex = decoded.group.toString(16),
            serial = decoded.serial,
            securityValue = decoded.security.toString(16),
            upgrade = decoded.upgrade,
            isRandomized = cfg.isRandomized,
            pkeyconfig = src?.name.orEmpty(),
            product = src?.product.orEmpty(),
            category = src?.category.orEmpty(),
            algorithm = db.algorithm(decoded.group) ?: "msft:rm/algorithm/pkey/2009",
            partialKey = "",
        )
        return emptyReport(input, status, message).copy(details = details)
    }

    private fun emptyReport(input: String, status: KeyStatus, message: String) = KeyReport(
        input = input,
        key = null,
        status = status,
        valid = status == KeyStatus.VALID,
        message = message,
        format = null,
        details = null,
        activation = null,
        activationError = null,
        blocked = false,
        blockedReason = null,
    )

    companion object {
        fun licenseNote(keyType: String): String {
            val t = keyType.lowercase(Locale.US)
            return when {
                t.contains("gvlk") || t.contains("kms_client") || t.contains("kmsclient") ->
                    "Public KMS client setup key: activates only against a KMS host or Active Directory, never with Microsoft"
                t.contains("csvlk") || t.contains("kms_host") || t.contains("kmshost") ->
                    "KMS host key (CSVLK): activates a KMS host, limited to 10 activations on up to 6 hosts"
                t.contains("mak") ->
                    "Multiple Activation Key: activates online or by phone with Microsoft, for a limited number of activations"
                t.contains("oem") ->
                    "OEM key: tied to the manufacturer's hardware (BIOS/firmware licensing)"
                t.contains("retail") ->
                    "Retail key: activates with Microsoft; cannot be activated through KMS"
                t.contains("volume") ->
                    "Volume license key"
                else -> ""
            }
        }

        /** Render a report in the classic text layout matching the Rust tool. */
        fun renderText(r: KeyReport): String = buildString {
            fun line(label: String, value: String) {
                append(String.format(Locale.US, "%-15s: %s\n", label, value))
            }
            line("Key", r.key ?: r.input)
            line("Key Status", if (r.valid) "Valid" else r.status.label)
            if (!r.valid) {
                line("Reason", r.message)
            }
            r.details?.let { d ->
                if (d.product.isNotEmpty()) {
                    line("Product", "${d.product} [${d.category}]")
                    line("PKeyConfig", d.pkeyconfig)
                }
                if (d.productId.isNotEmpty()) {
                    line("Product ID", d.productId)
                    line("Extended PID", d.extendedPid)
                    line("SKU ID", d.skuId)
                    line("Description", d.description)
                    line("Edition ID", d.editionId)
                    line("License Type", d.keyType)
                    if (d.licenseNote.isNotEmpty()) {
                        line("License Note", d.licenseNote)
                    }
                    line("Channel", d.channel)
                    line("Part Number", d.partNumber)
                }
                line("Crypto ID", "${d.cryptoId} (0x${d.cryptoIdHex})")
                d.serial?.let { line("Serial", it.toString()) }
                d.securityValue?.let { line("Security Value", "0x$it") }
                if (d.upgrade) {
                    line("Upgrade", "Yes")
                }
            }
            when {
                r.activation != null -> {
                    val a = r.activation
                    val count = when {
                        a.remaining != null -> a.remaining.toString()
                        a.errorCode != null -> "Not available (${a.errorCode})"
                        else -> "Not available"
                    }
                    line("Activ. Count", "$count${if (r.cached) " (cached)" else ""}")
                    a.errorMessage?.let { line("Service Note", it) }
                }
                r.activationError != null -> line("Activ. Count", "Error: ${r.activationError}")
            }
            line("Key Note", if (r.blocked) (r.blockedReason ?: "Blocked") else "-")
        }

        private fun csvField(s: String): String =
            if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
                "\"${s.replace("\"", "\"\"")}\""
            } else {
                s
            }

        /** Render batch results as CSV matching `src/gui/mod.rs::to_csv`. */
        fun toCsv(rows: List<KeyReport>): String = buildString {
            append("key,status,product,description,edition,license_type,channel,crypto_id,mak_remaining,blocked,blocked_reason,message\n")
            for (r in rows) {
                val d = r.details ?: KeyDetails()
                val mak = r.activation?.remaining?.toString().orEmpty()
                val fields = listOf(
                    r.key ?: r.input,
                    r.status.label,
                    d.product,
                    d.description,
                    d.editionId,
                    d.keyType,
                    d.channel,
                    if (d.cryptoId > 0) d.cryptoId.toString() else "",
                    mak,
                    r.blocked.toString(),
                    r.blockedReason.orEmpty(),
                    r.message,
                )
                append(fields.joinToString(",") { csvField(it) })
                append('\n')
            }
        }
    }
}
