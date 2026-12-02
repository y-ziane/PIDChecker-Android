package com.example.pidkeychecker.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.URLDecoder
import java.util.Locale

/**
 * Lightweight embedded HTTP/1.1 REST API server matching all `/api/v1` endpoints
 * of `src/server.rs` (health, single/batch check, error codes, blocklist, API keys),
 * complete with API key auth, GCRA rate limiting, and optional CORS.
 */
class RestServer private constructor(
    val boundAddress: String,
    private val serverSocket: ServerSocket,
    private val scope: CoroutineScope,
    private val acceptJob: Job,
    private val flushJob: Job,
) {
    fun stop() {
        runCatching { serverSocket.close() }
        acceptJob.cancel()
        flushJob.cancel()
        scope.cancel()
    }

    private data class HttpReq(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val body: ByteArray,
        val remoteIp: String,
    )

    private data class HttpResp(
        val status: Int,
        val reason: String,
        val body: String? = null,
        val extraHeaders: MutableMap<String, String> = LinkedHashMap(),
    )

    companion object {
        fun start(
            config: AppConfig,
            checker: KeyChecker,
            keys: ApiKeyStore,
            onKeysChanged: () -> Unit = {},
            onBlocklistChanged: () -> Unit = {},
        ): RestServer {
            val host = config.server.host.ifBlank { "127.0.0.1" }
            val port = config.server.port.coerceIn(1, 65535)
            val bindAddr = InetAddress.getByName(host)
            val serverSocket = ServerSocket(port, 64, bindAddr)
            val actualAddr = "${bindAddr.hostAddress}:$port"
            val limiter = RateLimiter()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

            val flushJob = scope.launch {
                while (isActive) {
                    delay(30_000L)
                    runCatching { keys.flush() }
                }
            }

            val acceptJob = scope.launch {
                while (isActive && !serverSocket.isClosed) {
                    val client = try {
                        serverSocket.accept()
                    } catch (_: SocketException) {
                        break
                    } catch (_: Exception) {
                        continue
                    }
                    launch {
                        handleClient(client, config, checker, keys, limiter, onKeysChanged, onBlocklistChanged)
                    }
                }
            }

            return RestServer(actualAddr, serverSocket, scope, acceptJob, flushJob)
        }

        /** Detect a non-loopback IPv4 address (e.g., Wi-Fi LAN IP) for display when bound to 0.0.0.0. */
        fun detectLanIp(): String? = runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces() ?: return null
            for (ni in ifaces) {
                if (!ni.isUp || ni.isLoopback) continue
                for (addr in ni.inetAddresses) {
                    if (addr is Inet4Address && !addr.isLoopbackAddress) {
                        return addr.hostAddress
                    }
                }
            }
            null
        }.getOrNull()

        private suspend fun handleClient(
            socket: Socket,
            config: AppConfig,
            checker: KeyChecker,
            keys: ApiKeyStore,
            limiter: RateLimiter,
            onKeysChanged: () -> Unit,
            onBlocklistChanged: () -> Unit,
        ) {
            socket.use { sock ->
                sock.soTimeout = 15_000
                val input = BufferedInputStream(sock.getInputStream())
                val maxBodyBytes = config.server.maxBodyKb.coerceAtLeast(16) * 1024
                val req = readRequest(input, sock.inetAddress?.hostAddress ?: "unknown", maxBodyBytes)
                    ?: return
                val resp = route(req, config, checker, keys, limiter, onKeysChanged, onBlocklistChanged)
                if (config.server.cors) {
                    resp.extraHeaders["Access-Control-Allow-Origin"] = "*"
                    resp.extraHeaders["Access-Control-Allow-Methods"] = "GET, POST, PUT, DELETE, OPTIONS"
                    resp.extraHeaders["Access-Control-Allow-Headers"] = "Authorization, Content-Type, X-API-Key"
                }
                writeResponse(sock, resp)
            }
        }

        private suspend fun route(
            req: HttpReq,
            config: AppConfig,
            checker: KeyChecker,
            keys: ApiKeyStore,
            limiter: RateLimiter,
            onKeysChanged: () -> Unit,
            onBlocklistChanged: () -> Unit,
        ): HttpResp {
            if (req.method == "OPTIONS" && config.server.cors) {
                return HttpResp(204, "No Content")
            }

            val path = req.path.trimEnd('/').ifEmpty { "/" }
            val rateHeaders = LinkedHashMap<String, String>()

            // GCRA rate limiting (skipped on /health)
            if (config.rateLimit.enabled && !path.endsWith("/health")) {
                val presented = extractToken(req)
                val apiKey = presented?.let { keys.find(it) }
                val (clientId, perMinute) = if (apiKey != null) {
                    "key:${apiKey.id}" to (apiKey.rateLimitPerMinute ?: config.rateLimit.requestsPerMinute)
                } else {
                    val ip = if (config.rateLimit.trustProxyHeaders) {
                        req.headers["x-forwarded-for"]?.substringBefore(',')?.trim()?.takeIf { it.isNotEmpty() }
                            ?: req.remoteIp
                    } else {
                        req.remoteIp
                    }
                    "ip:$ip" to config.rateLimit.requestsPerMinute
                }
                val quota = RateQuota(perMinute = perMinute, burst = config.rateLimit.burst.coerceAtLeast(1))
                val decision = limiter.check(clientId, quota)
                rateHeaders["RateLimit-Limit"] = decision.limit.toString()
                rateHeaders["RateLimit-Remaining"] = decision.remaining.toString()
                rateHeaders["RateLimit-Reset"] = decision.resetSecs.toString()
                rateHeaders["RateLimit-Policy"] = "$perMinute;w=60;burst=${quota.burst}"
                if (!decision.allowed) {
                    val r = jsonError(429, "Too Many Requests", JSONObject().apply {
                        put("error", "rate limit exceeded")
                        put("retry_after_secs", decision.retryAfterSecs)
                    })
                    r.extraHeaders["Retry-After"] = decision.retryAfterSecs.toString()
                    r.extraHeaders.putAll(rateHeaders)
                    return r
                }
            }

            fun finish(resp: HttpResp): HttpResp {
                resp.extraHeaders.putAll(rateHeaders)
                return resp
            }

            // Public health check
            if (req.method == "GET" && path == "/api/v1/health") {
                return finish(
                    jsonOk(
                        JSONObject().apply {
                            put("status", "ok")
                            put("version", "5.1.0")
                            put("database", checker.stats().toJson())
                            put("blocklist", checker.blocklist?.size() ?: 0)
                            put("legacy_keys_supported", false)
                            put("max_batch_size", config.checker.maxBatchSize)
                            put("auth_required", config.api.requireAuth)
                        }
                    )
                )
            }

            if (!path.startsWith("/api/v1/")) {
                return finish(jsonError(404, "Not Found", "not found"))
            }
            val sub = path.removePrefix("/api/v1")

            fun requireAuth(adminOnly: Boolean): Pair<ApiKeyRecord?, HttpResp?> {
                val presented = extractToken(req)
                val key = when {
                    presented != null -> keys.authenticate(presented)
                        ?: return null to jsonError(401, "Unauthorized", "invalid, revoked or expired API key")
                    config.api.requireAuth -> return null to jsonError(401, "Unauthorized", "missing API key")
                    else -> null
                }
                if (adminOnly && key != null && key.role != ApiRole.ADMIN) {
                    return null to jsonError(403, "Forbidden", "admin API key required")
                }
                if (key != null) onKeysChanged()
                return key to null
            }

            return finish(
                try {
                    when {
                        // POST /check/batch (must precede /check/{key})
                        req.method == "POST" && sub == "/check/batch" -> {
                            requireAuth(adminOnly = false).second?.let { return finish(it) }
                            val body = parseJsonBody(req) ?: return finish(jsonError(400, "Bad Request", "invalid JSON body"))
                            val arr = body.optJSONArray("keys") ?: return finish(jsonError(400, "Bad Request", "keys must be an array"))
                            if (arr.length() == 0) return finish(jsonError(400, "Bad Request", "keys must not be empty"))
                            if (arr.length() > config.checker.maxBatchSize) {
                                return finish(
                                    jsonError(
                                        413,
                                        "Payload Too Large",
                                        "batch of ${arr.length()} keys exceeds the limit of ${config.checker.maxBatchSize}",
                                    )
                                )
                            }
                            val inputKeys = List(arr.length()) { arr.getString(it) }
                            val online = if (body.has("online") && !body.isNull("online")) body.getBoolean("online") else checker.onlineDefault()
                            val startedNs = System.nanoTime()
                            val reports = checker.checkMany(inputKeys, online)
                            val elapsedMs = (System.nanoTime() - startedNs) / 1_000_000.0
                            onBlocklistChanged()
                            jsonOk(
                                JSONObject().apply {
                                    put("count", reports.size)
                                    put("valid", reports.count { it.valid })
                                    put("blocked", reports.count { it.blocked })
                                    put("elapsed_ms", elapsedMs)
                                    put("results", JSONArray().apply { reports.forEach { put(it.toJson()) } })
                                }
                            )
                        }

                        // POST /check
                        req.method == "POST" && sub == "/check" -> {
                            requireAuth(adminOnly = false).second?.let { return finish(it) }
                            val body = parseJsonBody(req) ?: return finish(jsonError(400, "Bad Request", "invalid JSON body"))
                            val keyStr = body.optString("key", "")
                            val online = if (body.has("online") && !body.isNull("online")) body.getBoolean("online") else checker.onlineDefault()
                            val report = checker.checkOne(keyStr, online)
                            onBlocklistChanged()
                            jsonOk(report.toJson())
                        }

                        // GET /check/{key}
                        req.method == "GET" && sub.startsWith("/check/") -> {
                            requireAuth(adminOnly = false).second?.let { return finish(it) }
                            val keyStr = urlDecode(sub.removePrefix("/check/"))
                            val online = req.query["online"]?.toBooleanStrictOrNull() ?: checker.onlineDefault()
                            val report = checker.checkOne(keyStr, online)
                            onBlocklistChanged()
                            jsonOk(report.toJson())
                        }

                        // GET /errors
                        req.method == "GET" && sub == "/errors" -> {
                            requireAuth(adminOnly = false).second?.let { return finish(it) }
                            val arr = JSONArray().apply { ErrorCodes.all().forEach { put(it.toJson()) } }
                            HttpResp(200, "OK", arr.toString())
                        }

                        // GET /errors/{code}
                        req.method == "GET" && sub.startsWith("/errors/") -> {
                            requireAuth(adminOnly = false).second?.let { return finish(it) }
                            val code = urlDecode(sub.removePrefix("/errors/"))
                            val found = ErrorCodes.lookup(code)
                                ?: return finish(jsonError(404, "Not Found", "unknown error code $code"))
                            jsonOk(found.toJson())
                        }

                        // GET /blocklist
                        req.method == "GET" && sub == "/blocklist" -> {
                            requireAuth(adminOnly = false).second?.let { return finish(it) }
                            jsonOk(JSONObject().put("count", checker.blocklist?.size() ?: 0))
                        }

                        // POST /blocklist/remove
                        req.method == "POST" && sub == "/blocklist/remove" -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val bl = checker.blocklist ?: return finish(jsonError(500, "Internal Server Error", "blocklist unavailable"))
                            val body = parseJsonBody(req) ?: return finish(jsonError(400, "Bad Request", "invalid JSON body"))
                            val (parsed, invalid, errResp) = parseKeyList(body, config.checker.maxBlocklistBatch)
                            if (errResp != null) return finish(errResp)
                            val removed = bl.removeMany(parsed)
                            onBlocklistChanged()
                            jsonOk(
                                JSONObject().apply {
                                    put("removed", removed)
                                    put("not_found", parsed.size - removed)
                                    put("invalid", JSONArray(invalid))
                                    put("total", bl.size())
                                }
                            )
                        }

                        // POST /blocklist
                        req.method == "POST" && sub == "/blocklist" -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val bl = checker.blocklist ?: return finish(jsonError(500, "Internal Server Error", "blocklist unavailable"))
                            val body = parseJsonBody(req) ?: return finish(jsonError(400, "Bad Request", "invalid JSON body"))
                            val (parsed, invalid, errResp) = parseKeyList(body, config.checker.maxBlocklistBatch)
                            if (errResp != null) return finish(errResp)
                            val note = body.optString("note", "").trim().ifEmpty { "manual" }
                            val rec = BlockRecord(source = note, errorCode = null, addedAtEpochMs = System.currentTimeMillis())
                            val added = bl.insertMany(parsed, rec)
                            onBlocklistChanged()
                            jsonOk(
                                JSONObject().apply {
                                    put("added", added)
                                    put("already_present", parsed.size - added)
                                    put("invalid", JSONArray(invalid))
                                    put("total", bl.size())
                                }
                            )
                        }

                        // GET /blocklist/{key}
                        req.method == "GET" && sub.startsWith("/blocklist/") -> {
                            requireAuth(adminOnly = false).second?.let { return finish(it) }
                            val bl = checker.blocklist ?: return finish(jsonError(500, "Internal Server Error", "blocklist unavailable"))
                            val rawKey = urlDecode(sub.removePrefix("/blocklist/"))
                            val key = try {
                                ProductKey.parse(rawKey)
                            } catch (e: KeyParseException) {
                                return finish(jsonError(400, "Bad Request", e.message ?: "invalid key"))
                            }
                            val rec = bl.get(key)
                            jsonOk(
                                JSONObject().apply {
                                    put("key", key.asString())
                                    put("blocked", rec != null)
                                    put("record", rec?.toJson() ?: JSONObject.NULL)
                                }
                            )
                        }

                        // DELETE /blocklist/{key}
                        req.method == "DELETE" && sub.startsWith("/blocklist/") -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val bl = checker.blocklist ?: return finish(jsonError(500, "Internal Server Error", "blocklist unavailable"))
                            val rawKey = urlDecode(sub.removePrefix("/blocklist/"))
                            val key = try {
                                ProductKey.parse(rawKey)
                            } catch (e: KeyParseException) {
                                return finish(jsonError(400, "Bad Request", e.message ?: "invalid key"))
                            }
                            if (bl.remove(key)) {
                                onBlocklistChanged()
                                HttpResp(204, "No Content")
                            } else {
                                jsonError(404, "Not Found", "key is not in the blocklist")
                            }
                        }

                        // GET /apikeys
                        req.method == "GET" && sub == "/apikeys" -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val arr = JSONArray().apply { keys.list().forEach { put(it.toJson()) } }
                            HttpResp(200, "OK", arr.toString())
                        }

                        // POST /apikeys
                        req.method == "POST" && sub == "/apikeys" -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val body = parseJsonBody(req) ?: return finish(jsonError(400, "Bad Request", "invalid JSON body"))
                            val name = body.optString("name", "")
                            val role = ApiRole.parse(body.optString("role", "user"))
                                ?: return finish(jsonError(400, "Bad Request", "role must be 'user' or 'admin'"))
                            val days = if (body.has("expires_in_days") && !body.isNull("expires_in_days")) body.optInt("expires_in_days") else null
                            val (key, token) = try {
                                keys.create(name, role, days)
                            } catch (e: IllegalArgumentException) {
                                return finish(jsonError(400, "Bad Request", e.message ?: "invalid input"))
                            }
                            onKeysChanged()
                            HttpResp(
                                201,
                                "Created",
                                JSONObject().put("token", token).put("key", key.toJson()).toString(),
                            )
                        }

                        // POST /apikeys/{id}/revoke
                        req.method == "POST" && sub.startsWith("/apikeys/") && sub.endsWith("/revoke") -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val id = urlDecode(sub.removePrefix("/apikeys/").removeSuffix("/revoke"))
                            if (keys.revoke(id)) {
                                onKeysChanged()
                                HttpResp(204, "No Content")
                            } else {
                                jsonError(404, "Not Found", "no such key")
                            }
                        }

                        // PUT /apikeys/{id}/ratelimit
                        req.method == "PUT" && sub.startsWith("/apikeys/") && sub.endsWith("/ratelimit") -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val id = urlDecode(sub.removePrefix("/apikeys/").removeSuffix("/ratelimit"))
                            val body = parseJsonBody(req) ?: return finish(jsonError(400, "Bad Request", "invalid JSON body"))
                            val rpm = if (body.has("requests_per_minute") && !body.isNull("requests_per_minute")) {
                                body.optInt("requests_per_minute")
                            } else {
                                null
                            }
                            if (keys.setRateLimit(id, rpm)) {
                                onKeysChanged()
                                HttpResp(204, "No Content")
                            } else {
                                jsonError(404, "Not Found", "no such key")
                            }
                        }

                        // DELETE /apikeys/{id}
                        req.method == "DELETE" && sub.startsWith("/apikeys/") -> {
                            requireAuth(adminOnly = true).second?.let { return finish(it) }
                            val id = urlDecode(sub.removePrefix("/apikeys/"))
                            if (keys.delete(id)) {
                                onKeysChanged()
                                HttpResp(204, "No Content")
                            } else {
                                jsonError(404, "Not Found", "no such key")
                            }
                        }

                        else -> jsonError(404, "Not Found", "not found")
                    }
                } catch (e: Exception) {
                    jsonError(500, "Internal Server Error", e.message ?: "internal error")
                }
            )
        }

        private fun parseKeyList(
            body: JSONObject,
            maxBatch: Int,
        ): Triple<List<ProductKey>, List<String>, HttpResp?> {
            val arr = body.optJSONArray("keys")
                ?: return Triple(emptyList(), emptyList(), jsonError(400, "Bad Request", "keys must be an array"))
            if (arr.length() == 0) {
                return Triple(emptyList(), emptyList(), jsonError(400, "Bad Request", "keys must not be empty"))
            }
            if (arr.length() > maxBatch) {
                return Triple(emptyList(), emptyList(), jsonError(413, "Payload Too Large", "at most $maxBatch keys per request"))
            }
            val ok = ArrayList<ProductKey>(arr.length())
            val invalid = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val raw = arr.getString(i)
                try {
                    ok.add(ProductKey.parse(raw))
                } catch (_: KeyParseException) {
                    invalid.add(raw)
                }
            }
            return Triple(ok, invalid, null)
        }

        private fun extractToken(req: HttpReq): String? {
            req.headers["x-api-key"]?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
            val auth = req.headers["authorization"] ?: return null
            return when {
                auth.startsWith("Bearer ", ignoreCase = true) -> auth.substring(7).trim()
                else -> null
            }
        }

        private fun parseJsonBody(req: HttpReq): JSONObject? = runCatching {
            JSONObject(String(req.body, Charsets.UTF_8))
        }.getOrNull()

        private fun jsonOk(obj: JSONObject): HttpResp = HttpResp(200, "OK", obj.toString())

        private fun jsonError(status: Int, reason: String, message: String): HttpResp =
            HttpResp(status, reason, JSONObject().put("error", message).toString())

        private fun jsonError(status: Int, reason: String, obj: JSONObject): HttpResp =
            HttpResp(status, reason, obj.toString())

        private fun readRequest(input: InputStream, remoteIp: String, maxBodyBytes: Int): HttpReq? {
            val headerBytes = ByteArrayOutputStream()
            var state = 0
            while (headerBytes.size() < 32 * 1024) {
                val b = input.read()
                if (b == -1) return null
                headerBytes.write(b)
                state = when {
                    state == 0 && b == '\r'.code -> 1
                    state == 1 && b == '\n'.code -> 2
                    state == 2 && b == '\r'.code -> 3
                    state == 3 && b == '\n'.code -> 4
                    b == '\r'.code -> 1
                    else -> 0
                }
                if (state == 4) break
            }
            if (state != 4) return null

            val headerText = headerBytes.toString("ISO-8859-1")
            val lines = headerText.split("\r\n")
            if (lines.isEmpty()) return null
            val parts = lines[0].split(' ')
            if (parts.size < 2) return null
            val method = parts[0].uppercase(Locale.US)
            val fullTarget = parts[1]
            val qIdx = fullTarget.indexOf('?')
            val path = if (qIdx >= 0) fullTarget.substring(0, qIdx) else fullTarget
            val query = LinkedHashMap<String, String>()
            if (qIdx >= 0) {
                for (pair in fullTarget.substring(qIdx + 1).split('&')) {
                    if (pair.isEmpty()) continue
                    val eq = pair.indexOf('=')
                    if (eq >= 0) {
                        query[urlDecode(pair.substring(0, eq))] = urlDecode(pair.substring(eq + 1))
                    } else {
                        query[urlDecode(pair)] = ""
                    }
                }
            }

            val headers = LinkedHashMap<String, String>()
            for (i in 1 until lines.size) {
                val line = lines[i]
                if (line.isEmpty()) break
                val colon = line.indexOf(':')
                if (colon > 0) {
                    headers[line.substring(0, colon).trim().lowercase(Locale.US)] =
                        line.substring(colon + 1).trim()
                }
            }

            val contentLen = headers["content-length"]?.toIntOrNull()?.coerceIn(0, maxBodyBytes) ?: 0
            val body = ByteArray(contentLen)
            var read = 0
            while (read < contentLen) {
                val n = input.read(body, read, contentLen - read)
                if (n <= 0) break
                read += n
            }

            return HttpReq(method, path, query, headers, body, remoteIp)
        }

        private fun writeResponse(socket: Socket, resp: HttpResp) {
            val bodyBytes = resp.body?.toByteArray(Charsets.UTF_8) ?: ByteArray(0)
            val sb = StringBuilder()
            sb.append("HTTP/1.1 ${resp.status} ${resp.reason}\r\n")
            if (resp.body != null) {
                sb.append("Content-Type: application/json; charset=utf-8\r\n")
            }
            sb.append("Content-Length: ${bodyBytes.size}\r\n")
            sb.append("Connection: close\r\n")
            for ((k, v) in resp.extraHeaders) {
                sb.append("$k: $v\r\n")
            }
            sb.append("\r\n")
            val out = socket.getOutputStream()
            out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
            if (bodyBytes.isNotEmpty()) {
                out.write(bodyBytes)
            }
            out.flush()
        }

        private fun urlDecode(s: String): String =
            runCatching { URLDecoder.decode(s, "UTF-8") }.getOrDefault(s)
    }
}
