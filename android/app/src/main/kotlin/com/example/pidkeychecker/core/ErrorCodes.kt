package com.example.pidkeychecker.core

import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.util.Locale

data class ActivationErrorCode(
    val code: Long,
    val name: String?,
    val message: String,
    val cause: String? = null,
    val resolution: String? = null,
    val category: String,
    val blocked: Boolean,
    val source: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("code", ErrorCodes.formatCode(code))
        put("name", name ?: JSONObject.NULL)
        put("message", message)
        if (cause != null) put("cause", cause)
        if (resolution != null) put("resolution", resolution)
        put("category", category)
        put("blocked", blocked)
        if (source != null) put("source", source)
    }
}

object ErrorCodes {
    val SERVICE_CODES: List<ActivationErrorCode> = listOf(
        ActivationErrorCode(
            code = 0x67,
            name = "KEY_BLOCKED",
            message = "The product key has been blocked by Microsoft",
            category = "key_blocked",
            blocked = true,
            source = "BatchActivation service",
        ),
        ActivationErrorCode(
            code = 0x68,
            name = "INVALID_KEY",
            message = "The product key is not valid for this service",
            category = "key_invalid",
            blocked = false,
            source = "BatchActivation service",
        ),
        ActivationErrorCode(
            code = 0x86,
            name = "INVALID_KEY_TYPE",
            message = "The key type is not supported by this service (not a MAK)",
            category = "key_invalid",
            blocked = false,
            source = "BatchActivation service",
        ),
        ActivationErrorCode(
            code = 0x90,
            name = "CHECK_PID",
            message = "The request could not be validated; check the PID",
            category = "other",
            blocked = false,
            source = "BatchActivation service",
        ),
    )

    @Volatile
    private var docCodes: List<ActivationErrorCode> = emptyList()

    fun loadFromJson(stream: InputStream) {
        val text = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        loadFromJsonString(text)
    }

    fun loadFromJsonString(json: String) {
        val arr = JSONArray(json)
        val parsed = ArrayList<ActivationErrorCode>(arr.length() + 1)
        for (i in 0 until arr.length()) {
            val obj = arr.getJSONObject(i)
            val code = parseCode(obj.getString("code")) ?: continue
            parsed.add(
                ActivationErrorCode(
                    code = code,
                    name = obj.optString("name", "").takeIf { !obj.isNull("name") && it.isNotEmpty() },
                    message = obj.getString("message"),
                    cause = obj.optString("cause", "").takeIf { !obj.isNull("cause") && it.isNotEmpty() },
                    resolution = obj.optString("resolution", "").takeIf { !obj.isNull("resolution") && it.isNotEmpty() },
                    category = obj.getString("category"),
                    blocked = obj.getBoolean("blocked"),
                    source = obj.optString("source", "").takeIf { !obj.isNull("source") && it.isNotEmpty() },
                )
            )
        }
        parsed.add(
            ActivationErrorCode(
                code = 0x8A010101L,
                name = "PGX_MALFORMEDKEY",
                message = "PidGenX rejected the product key",
                cause = "The key does not belong to the pkeyconfig it was checked against.",
                category = "key_invalid",
                blocked = false,
                source = "pidgenx.dll",
            )
        )
        docCodes = parsed
    }

    fun parseCode(raw: String): Long? {
        val s = raw.trim()
        val hex = when {
            s.startsWith("0x", ignoreCase = true) -> s.substring(2)
            s.endsWith("h", ignoreCase = true) -> s.dropLast(1)
            else -> null
        }
        if (hex != null) {
            return hex.toLongOrNull(16)
        }
        s.toLongOrNull()?.let { return it and 0xFFFFFFFFL }
        return s.toLongOrNull(16)
    }

    fun formatCode(code: Long): String =
        if (code <= 0xFFFFL) String.format(Locale.US, "0x%X", code)
        else String.format(Locale.US, "0x%08X", code and 0xFFFFFFFFL)

    fun activationCode(code: Long): ActivationErrorCode? =
        SERVICE_CODES.firstOrNull { it.code == code }

    fun lookup(raw: String): ActivationErrorCode? {
        val code = parseCode(raw) ?: return null
        return activationCode(code) ?: docCodes.firstOrNull { it.code == code }
    }

    fun all(): List<ActivationErrorCode> = SERVICE_CODES + docCodes
}
