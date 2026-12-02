package com.example.pidkeychecker.core

import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files

class ServicesTest {

    private fun assetFile(name: String): File {
        val candidates = listOf(
            File("src/main/assets/$name"),
            File("app/src/main/assets/$name"),
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Could not locate asset $name from ${File(".").absolutePath}")
    }

    @Test
    fun blocklistInsertLookupPersistAndRemove() {
        val dir = Files.createTempDirectory("pkc-bl-test").toFile()
        try {
            val file = File(dir, "blocked_keys.json")
            val k = ProductKey.parse("VK7JG-NPHTM-C97JM-9MPGT-3V66T")
            val rec = BlockRecord(source = "microsoft", errorCode = "0x67", addedAtEpochMs = System.currentTimeMillis())

            val bl = BlocklistStore.open(file)
            assertTrue(bl.isEmpty())
            assertFalse(bl.contains(k))
            assertTrue(bl.insert(k, rec))
            assertFalse(bl.insert(k, rec))
            assertEquals("0x67", bl.get(k)?.errorCode)

            val reopened = BlocklistStore.open(file)
            assertEquals(1, reopened.size())
            assertTrue(reopened.contains(k))
            assertTrue(reopened.remove(k))
            assertEquals(0, reopened.size())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun apiKeyCreateAuthenticateRevokeAndPersist() {
        val dir = Files.createTempDirectory("pkc-keys-test").toFile()
        try {
            val file = File(dir, "api_keys.json")
            val store = ApiKeyStore.open(file)
            val (rec, token) = store.create("ci", ApiRole.ADMIN, null)
            assertTrue(token.startsWith(ApiKeyStore.PREFIX))
            assertEquals(ApiKeyStore.PREFIX.length + 43, token.length)
            assertEquals(rec.id, store.authenticate(token)?.id)
            assertNull(store.authenticate("pkc_wrong"))
            assertTrue(store.revoke(rec.id))
            assertNull(store.authenticate(token))

            val reopened = ApiKeyStore.open(file)
            assertEquals(1, reopened.list().size)
            assertTrue(reopened.list()[0].revoked)
            assertTrue(reopened.delete(rec.id))
            assertEquals(0, reopened.list().size)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rateLimiterBurstAndRefill() {
        val rl = RateLimiter()
        val q = RateQuota(perMinute = 60, burst = 3)
        val t0 = 1_000_000_000L
        for (i in 0 until 3) {
            val d = rl.check("a", q, t0)
            assertTrue("request $i", d.allowed)
            assertEquals(2 - i, d.remaining)
        }
        val blocked = rl.check("a", q, t0)
        assertFalse(blocked.allowed)
        assertEquals(1L, blocked.retryAfterSecs)
        // Another client is unaffected.
        assertTrue(rl.check("b", q, t0).allowed)
        // One interval (1s) later, one token refills.
        assertTrue(rl.check("a", q, t0 + 1_000_000_000L).allowed)
        assertFalse(rl.check("a", q, t0 + 1_000_000_000L).allowed)
    }

    @Test
    fun errorCodesLoadAndLookup() {
        assetFile("activation-error-codes.json").inputStream().use(ErrorCodes::loadFromJson)
        assertEquals(0x67L, ErrorCodes.parseCode("0x67"))
        assertEquals(0xC004C003L, ErrorCodes.parseCode("C004C003"))
        assertEquals(0xC004C003L, ErrorCodes.parseCode("-1073430525"))
        assertTrue(ErrorCodes.lookup("0x67")!!.blocked)
        assertTrue(ErrorCodes.lookup("0xC004C003")!!.blocked)
        assertFalse(ErrorCodes.lookup("0xC004C020")!!.blocked)
        assertTrue(ErrorCodes.all().size > 40)
    }

    @Test
    fun catalogSyncRejectsUnsafePaths() {
        assertTrue(CatalogSync.isSafePath("office/2024/pkeyconfig.xrm-ms"))
        assertTrue(CatalogSync.isSafePath("catalog.toml"))
        for (bad in listOf("../x.xrm-ms", "/etc/x.xml", "a//b.xml", "C:/x.xml", "a\\b.xml", ".sync/x.xml", "")) {
            assertFalse(bad, CatalogSync.isSafePath(bad))
        }
        assertFalse(CatalogSync.isDataFile("config.toml"))
    }

    @Test
    fun restServerEndToEndAuthCheckBlocklistAndErrors() = runTest {
        val dir = Files.createTempDirectory("pkc-srv-test").toFile()
        assetFile("activation-error-codes.json").inputStream().use(ErrorCodes::loadFromJson)
        val db = assetFile("pkeydb.pkdb").inputStream().use(KeyDatabase::load)
        val bl = BlocklistStore.open(File(dir, "blocked.json"))
        val keys = ApiKeyStore.open(File(dir, "keys.json"))
        val (_, userToken) = keys.create("u", ApiRole.USER, null)
        val (_, adminToken) = keys.create("a", ApiRole.ADMIN, null)

        val freePort = ServerSocket(0).use { it.localPort }
        val cfg = AppConfig(
            server = ServerConfig(host = "127.0.0.1", port = freePort, cors = true),
            rateLimit = RateLimitConfig(enabled = true, requestsPerMinute = 120, burst = 30),
            api = ApiConfig(requireAuth = true),
        )
        val checker = KeyChecker(db, blocklist = bl, initialSettings = RuntimeSettings.fromConfig(cfg.checker))
        val server = RestServer.start(cfg, checker, keys)
        try {
            val base = "http://127.0.0.1:$freePort/api/v1"

            // Health requires no auth
            val (hCode, hBody) = http("GET", "$base/health")
            assertEquals(200, hCode)
            assertEquals("ok", JSONObject(hBody).getString("status"))

            // Missing API key -> 401
            val (uCode, _) = http("GET", "$base/check/W269N-WFGWX-YVC9B-4J6C9-T83GX?online=false")
            assertEquals(401, uCode)

            // Valid user token -> 200
            val (cCode, cBody) = http("GET", "$base/check/W269N-WFGWX-YVC9B-4J6C9-T83GX?online=false", token = userToken)
            assertEquals(200, cCode)
            val reportJson = JSONObject(cBody)
            assertTrue(reportJson.getBoolean("valid"))
            assertEquals("Professional", reportJson.getJSONObject("details").getString("edition_id"))

            // User token on admin endpoint -> 403
            val (fCode, _) = http(
                "POST",
                "$base/blocklist",
                token = userToken,
                body = JSONObject().put("keys", JSONArray().put("W269N-WFGWX-YVC9B-4J6C9-T83GX")).toString(),
            )
            assertEquals(403, fCode)

            // Admin token adds to blocklist -> 200, then check reflects blocked=true
            val (aCode, aBody) = http(
                "POST",
                "$base/blocklist",
                token = adminToken,
                body = JSONObject().put("keys", JSONArray().put("W269N-WFGWX-YVC9B-4J6C9-T83GX")).put("note", "test").toString(),
            )
            assertEquals(200, aCode)
            assertEquals(1, JSONObject(aBody).getInt("added"))

            val (c2Code, c2Body) = http("GET", "$base/check/W269N-WFGWX-YVC9B-4J6C9-T83GX?online=false", token = userToken)
            assertEquals(200, c2Code)
            assertTrue(JSONObject(c2Body).getBoolean("blocked"))

            // Error code lookup
            val (eCode, eBody) = http("GET", "$base/errors/0xC004C003", token = userToken)
            assertEquals(200, eCode)
            assertNotNull(JSONObject(eBody).getString("message"))
        } finally {
            server.stop()
            dir.deleteRecursively()
        }
    }

    private fun http(
        method: String,
        url: String,
        token: String? = null,
        body: String? = null,
    ): Pair<Int, String> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 5000
            readTimeout = 5000
            if (token != null) setRequestProperty("Authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
            }
        }
        try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return code to text
        } finally {
            conn.disconnect()
        }
    }
}
