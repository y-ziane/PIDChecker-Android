package com.example.pidkeychecker.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

data class ActivationInfo(
    val remaining: Long?,
    val errorCode: String?,
    val errorMessage: String?,
    val blocked: Boolean,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("remaining", remaining ?: JSONObject.NULL)
        put("error_code", errorCode ?: JSONObject.NULL)
        put("error_message", errorMessage ?: JSONObject.NULL)
        put("blocked", blocked)
    }
}

class MakClient(
    private val timeoutMs: Int = 15_000,
    private val chunkSize: Int = 25,
    private val concurrency: Int = 4,
) {
    /** Query Microsoft's BatchActivation web service for a single Extended PID. */
    fun query(extendedPid: String): Result<ActivationInfo> =
        requestChunk(listOf(extendedPid)).map { it.first() }

    /**
     * Query many Extended PIDs, chunked into SOAP calls executed concurrently
     * (matches `src/core/mak.rs::MakClient::query`).
     */
    suspend fun queryMany(pids: List<String>): Map<String, Result<ActivationInfo>> = coroutineScope {
        val unique = pids.distinct()
        if (unique.isEmpty()) return@coroutineScope emptyMap()
        val semaphore = Semaphore(concurrency.coerceAtLeast(1))
        val chunks = unique.chunked(chunkSize.coerceAtLeast(1))
        val pairs = chunks.map { chunk ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    chunk to requestChunk(chunk)
                }
            }
        }.awaitAll()

        val out = HashMap<String, Result<ActivationInfo>>(unique.size * 2)
        for ((chunk, res) in pairs) {
            res.fold(
                onSuccess = { infos ->
                    for (i in chunk.indices) {
                        out[chunk[i]] = Result.success(infos[i])
                    }
                },
                onFailure = { err ->
                    for (pid in chunk) {
                        out[pid] = Result.failure(err)
                    }
                },
            )
        }
        out
    }

    private fun requestChunk(pids: List<String>): Result<List<ActivationInfo>> = runCatching {
        val connection = (URL(ENDPOINT).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            doOutput = true
            setRequestProperty("Content-Type", "text/xml; charset=\"utf-8\"")
            setRequestProperty("SOAPAction", SOAP_ACTION)
            setRequestProperty("User-Agent", "PIDKeyChecker/5.1.0")
        }
        try {
            val body = buildEnvelope(pids).toByteArray(Charsets.UTF_8)
            connection.outputStream.use { it.write(body) }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (status !in 200..299) {
                throw IOException("activation service returned HTTP $status")
            }
            parseResponse(text, expected = pids.size)
        } finally {
            connection.disconnect()
        }
    }

    companion object {
        const val MPC = "55041"
        private const val ENDPOINT = "https://activation.sls.microsoft.com/BatchActivation/BatchActivation.asmx"
        private const val SOAP_ACTION = "http://www.microsoft.com/BatchActivationService/BatchActivate"
        private const val REQUEST_NS = "http://www.microsoft.com/DRM/SL/BatchActivationRequest/1.0"

        private val HMAC_KEY = byteArrayOf(
            254.toByte(), 49, 152.toByte(), 117, 251.toByte(), 72, 132.toByte(), 134.toByte(),
            156.toByte(), 243.toByte(), 241.toByte(), 206.toByte(), 153.toByte(), 168.toByte(), 144.toByte(), 100,
            171.toByte(), 87, 31, 202.toByte(), 71, 4, 80, 88,
            48, 36, 226.toByte(), 20, 98, 135.toByte(), 121, 160.toByte(),
        )

        internal fun buildEnvelope(pids: List<String>): String {
            val requestXml = buildString {
                append("<ActivationRequest xmlns=\"")
                append(REQUEST_NS)
                append("\"><VersionNumber>2.0</VersionNumber><RequestType>2</RequestType><Requests>")
                for (pid in pids) {
                    append("<Request><PID>")
                    append(xmlEscape(pid))
                    append("</PID></Request>")
                }
                append("</Requests></ActivationRequest>")
            }

            // Microsoft's service expects UTF-16LE bytes (.NET Encoding.Unicode).
            val bytes = requestXml.toByteArray(Charsets.UTF_16LE)
            val encoder = Base64.getEncoder()
            val digest = encoder.encodeToString(hmacSha256(HMAC_KEY, bytes))
            val payload = encoder.encodeToString(bytes)
            return "<?xml version=\"1.0\" encoding=\"utf-8\"?>" +
                "<soap:Envelope xmlns:soap=\"http://schemas.xmlsoap.org/soap/envelope/\" " +
                "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" " +
                "xmlns:xsd=\"http://www.w3.org/2001/XMLSchema\">" +
                "<soap:Body><BatchActivate xmlns=\"http://www.microsoft.com/BatchActivationService\">" +
                "<request><Digest>$digest</Digest><RequestXml>$payload</RequestXml></request>" +
                "</BatchActivate></soap:Body></soap:Envelope>"
        }

        internal fun parseResponse(soapXml: String, expected: Int): List<ActivationInfo> {
            val inner = xmlText(soapXml, "ResponseXml")
                ?: throw IOException("ResponseXml missing in activation response")
            val responses = xmlElements(inner, "Response").map(::parseSingle)
            if (responses.size != expected) {
                throw IOException("activation service returned ${responses.size} results for $expected PIDs")
            }
            return responses
        }

        private fun parseSingle(block: String): ActivationInfo {
            val remaining = xmlText(block, "ActivationRemaining")?.toLongOrNull()
            val errorCode = xmlText(block, "ErrorCode")?.takeIf { it.isNotEmpty() }
            val known = errorCode?.let(ErrorCodes::parseCode)?.let(ErrorCodes::activationCode)
            return ActivationInfo(
                remaining = remaining?.takeIf { it >= 0 },
                errorCode = errorCode,
                errorMessage = known?.message,
                blocked = known?.blocked == true,
            )
        }

        internal fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data)
        }

        internal fun xmlEscape(s: String): String = buildString(s.length) {
            for (c in s) {
                when (c) {
                    '&' -> append("&amp;")
                    '<' -> append("&lt;")
                    '>' -> append("&gt;")
                    '"' -> append("&quot;")
                    '\'' -> append("&apos;")
                    else -> append(c)
                }
            }
        }

        internal fun xmlUnescape(s: String): String = s
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&amp;", "&")

        private fun xmlElements(doc: String, tag: String): List<String> {
            val open = "<$tag>"
            val close = "</$tag>"
            val out = mutableListOf<String>()
            var pos = 0
            while (true) {
                val start = doc.indexOf(open, pos)
                if (start < 0) break
                val contentStart = start + open.length
                val end = doc.indexOf(close, contentStart)
                if (end < 0) break
                out.add(doc.substring(contentStart, end))
                pos = end + close.length
            }
            return out
        }

        private fun xmlText(doc: String, tag: String): String? {
            val open = "<$tag>"
            val close = "</$tag>"
            val start = doc.indexOf(open)
            if (start < 0) return null
            val contentStart = start + open.length
            val end = doc.indexOf(close, contentStart)
            if (end < 0) return null
            return xmlUnescape(doc.substring(contentStart, end).trim())
        }
    }
}
