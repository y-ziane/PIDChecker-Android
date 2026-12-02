package com.example.pidkeychecker.core

import org.json.JSONObject
import java.io.File

data class ServerConfig(
    val host: String = "127.0.0.1",
    val port: Int = 8080,
    val autostart: Boolean = false,
    val cors: Boolean = false,
    val maxBodyKb: Int = 1024,
)

data class RateLimitConfig(
    val enabled: Boolean = true,
    val requestsPerMinute: Int = 120,
    val burst: Int = 30,
    val trustProxyHeaders: Boolean = false,
)

data class CheckerConfig(
    val maxBatchSize: Int = 500,
    val maxBlocklistBatch: Int = 10_000,
    val onlineCheck: Boolean = true,
    val onlineKeyTypes: List<String> = listOf("MAK"),
    val onlineTimeoutSecs: Int = 15,
    val onlineChunkSize: Int = 25,
    val onlineConcurrency: Int = 4,
    val recordBlocked: Boolean = true,
    val recordRevoked: Boolean = true,
    val cacheEnabled: Boolean = true,
    val cacheTtlSecs: Long = 3600,
    val cacheMaxEntries: Int = 100_000,
)

data class ApiConfig(
    val requireAuth: Boolean = true,
)

data class CatalogConfig(
    val autoSync: Boolean = true,
    val url: String = "https://raw.githubusercontent.com/ja7ad/PIDChecker/main/data",
    val intervalHours: Int = 24,
)

data class AppConfig(
    val server: ServerConfig = ServerConfig(),
    val rateLimit: RateLimitConfig = RateLimitConfig(),
    val checker: CheckerConfig = CheckerConfig(),
    val api: ApiConfig = ApiConfig(),
    val catalog: CatalogConfig = CatalogConfig(),
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("server", JSONObject().apply {
            put("host", server.host)
            put("port", server.port)
            put("autostart", server.autostart)
            put("cors", server.cors)
            put("max_body_kb", server.maxBodyKb)
        })
        put("rate_limit", JSONObject().apply {
            put("enabled", rateLimit.enabled)
            put("requests_per_minute", rateLimit.requestsPerMinute)
            put("burst", rateLimit.burst)
            put("trust_proxy_headers", rateLimit.trustProxyHeaders)
        })
        put("checker", JSONObject().apply {
            put("max_batch_size", checker.maxBatchSize)
            put("max_blocklist_batch", checker.maxBlocklistBatch)
            put("online_check", checker.onlineCheck)
            put("online_timeout_secs", checker.onlineTimeoutSecs)
            put("online_chunk_size", checker.onlineChunkSize)
            put("online_concurrency", checker.onlineConcurrency)
            put("record_blocked", checker.recordBlocked)
            put("record_revoked", checker.recordRevoked)
            put("cache_enabled", checker.cacheEnabled)
            put("cache_ttl_secs", checker.cacheTtlSecs)
            put("cache_max_entries", checker.cacheMaxEntries)
        })
        put("api", JSONObject().apply {
            put("require_auth", api.requireAuth)
        })
        put("catalog", JSONObject().apply {
            put("auto_sync", catalog.autoSync)
            put("url", catalog.url)
            put("interval_hours", catalog.intervalHours)
        })
    }

    fun save(file: File) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        val text = toJson().toString(2)
        tmp.writeText(text, Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(text, Charsets.UTF_8)
            tmp.delete()
        }
    }

    companion object {
        fun loadOrCreate(file: File): AppConfig {
            if (!file.exists()) {
                val cfg = AppConfig()
                runCatching { cfg.save(file) }
                return cfg
            }
            return runCatching {
                val root = JSONObject(file.readText(Charsets.UTF_8))
                val s = root.optJSONObject("server")
                val r = root.optJSONObject("rate_limit")
                val c = root.optJSONObject("checker")
                val a = root.optJSONObject("api")
                val cat = root.optJSONObject("catalog")
                AppConfig(
                    server = ServerConfig(
                        host = s?.optString("host", "127.0.0.1") ?: "127.0.0.1",
                        port = s?.optInt("port", 8080)?.coerceIn(1, 65535) ?: 8080,
                        autostart = s?.optBoolean("autostart", false) ?: false,
                        cors = s?.optBoolean("cors", false) ?: false,
                        maxBodyKb = s?.optInt("max_body_kb", 1024)?.coerceAtLeast(16) ?: 1024,
                    ),
                    rateLimit = RateLimitConfig(
                        enabled = r?.optBoolean("enabled", true) ?: true,
                        requestsPerMinute = r?.optInt("requests_per_minute", 120)?.coerceAtLeast(1) ?: 120,
                        burst = r?.optInt("burst", 30)?.coerceAtLeast(1) ?: 30,
                        trustProxyHeaders = r?.optBoolean("trust_proxy_headers", false) ?: false,
                    ),
                    checker = CheckerConfig(
                        maxBatchSize = c?.optInt("max_batch_size", 500)?.coerceAtLeast(1) ?: 500,
                        maxBlocklistBatch = c?.optInt("max_blocklist_batch", 10_000)?.coerceAtLeast(1) ?: 10_000,
                        onlineCheck = c?.optBoolean("online_check", true) ?: true,
                        onlineTimeoutSecs = c?.optInt("online_timeout_secs", 15)?.coerceAtLeast(1) ?: 15,
                        onlineChunkSize = c?.optInt("online_chunk_size", 25)?.coerceAtLeast(1) ?: 25,
                        onlineConcurrency = c?.optInt("online_concurrency", 4)?.coerceAtLeast(1) ?: 4,
                        recordBlocked = c?.optBoolean("record_blocked", true) ?: true,
                        recordRevoked = c?.optBoolean("record_revoked", true) ?: true,
                        cacheEnabled = c?.optBoolean("cache_enabled", true) ?: true,
                        cacheTtlSecs = c?.optLong("cache_ttl_secs", 3600L)?.coerceAtLeast(1L) ?: 3600L,
                        cacheMaxEntries = c?.optInt("cache_max_entries", 100_000)?.coerceAtLeast(1) ?: 100_000,
                    ),
                    api = ApiConfig(
                        requireAuth = a?.optBoolean("require_auth", true) ?: true,
                    ),
                    catalog = CatalogConfig(
                        autoSync = cat?.optBoolean("auto_sync", true) ?: true,
                        url = cat?.optString("url", "https://raw.githubusercontent.com/ja7ad/PIDChecker/main/data")
                            ?: "https://raw.githubusercontent.com/ja7ad/PIDChecker/main/data",
                        intervalHours = cat?.optInt("interval_hours", 24)?.coerceAtLeast(1) ?: 24,
                    ),
                )
            }.getOrElse { AppConfig() }
        }
    }
}
