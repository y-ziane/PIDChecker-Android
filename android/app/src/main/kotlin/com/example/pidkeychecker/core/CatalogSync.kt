package com.example.pidkeychecker.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

data class ManifestFile(
    val path: String,
    val sha256: String,
    val size: Long,
)

data class CatalogManifest(
    val version: Int,
    val files: List<ManifestFile>,
)

data class SyncReport(
    val from: Int,
    val to: Int,
    val updated: List<String>,
    val removed: List<String>,
) {
    fun summary(): String =
        "Catalog updated v$from → v$to: ${updated.size} file(s) updated, ${removed.size} removed"
}

/**
 * Checks the published `manifest.toml` at `catalog.url` and, when a newer catalog
 * version is available, downloads changed files with SHA-256 verification, builds
 * a fresh `pkeydb.pkdb` in app storage, and hot-reloads the running checker.
 */
object CatalogSync {
    private val syncMutex = Mutex()

    suspend fun syncAndReload(
        checker: KeyChecker,
        catalogDir: File,
        compiledDbFile: File,
        baseUrl: String,
    ): Result<SyncReport?> = syncMutex.withLock {
        withContext(Dispatchers.IO) {
            runCatching {
                val url = baseUrl.trimEnd('/')
                val manifestText = String(httpGet("$url/manifest.toml"), Charsets.UTF_8)
                val remote = parseManifest(manifestText)
                val localVersion = checker.stats().catalogVersion
                if (remote.version <= localVersion) {
                    return@runCatching null
                }
                for (f in remote.files) {
                    if (!isSafePath(f.path) || !isDataFile(f.path)) {
                        throw IOException("Remote manifest lists an unexpected path: ${f.path}")
                    }
                }

                catalogDir.mkdirs()
                val staging = File(catalogDir, ".sync")
                staging.deleteRecursively()
                staging.mkdirs()
                try {
                    val changed = remote.files.filter { f ->
                        val localFile = File(catalogDir, f.path)
                        !localFile.exists() || sha256Hex(localFile.readBytes()) != f.sha256.lowercase(Locale.US)
                    }
                    val staged = mutableListOf<Pair<File, ManifestFile>>()
                    for ((idx, f) in changed.withIndex()) {
                        val bytes = httpGet("$url/${f.path}")
                        if (bytes.size.toLong() != f.size || sha256Hex(bytes) != f.sha256.lowercase(Locale.US)) {
                            throw IOException("${f.path} does not match manifest checksum")
                        }
                        val tmp = File(staging, idx.toString())
                        tmp.writeBytes(bytes)
                        staged.add(tmp to f)
                    }
                    for ((tmp, f) in staged) {
                        val dest = File(catalogDir, f.path)
                        dest.parentFile?.mkdirs()
                        if (!tmp.renameTo(dest)) {
                            tmp.copyTo(dest, overwrite = true)
                            tmp.delete()
                        }
                    }

                    val remotePaths = remote.files.map { it.path }.toHashSet()
                    val removed = mutableListOf<String>()
                    val oldManifestFile = File(catalogDir, "manifest.toml")
                    if (oldManifestFile.exists()) {
                        val old = runCatching { parseManifest(oldManifestFile.readText(Charsets.UTF_8)) }.getOrNull()
                        if (old != null) {
                            for (f in old.files) {
                                if (isSafePath(f.path) && f.path !in remotePaths) {
                                    val target = File(catalogDir, f.path)
                                    if (target.delete()) removed.add(f.path)
                                }
                            }
                        }
                    }
                    oldManifestFile.writeText(manifestText, Charsets.UTF_8)

                    val rebuilt = KeyDatabase.buildFromDirectory(catalogDir, remote.version)
                    rebuilt.save(compiledDbFile)
                    checker.reloadDatabase(rebuilt)
                    SyncReport(
                        from = localVersion,
                        to = remote.version,
                        updated = changed.map { it.path },
                        removed = removed,
                    )
                } finally {
                    staging.deleteRecursively()
                }
            }
        }
    }

    internal fun parseManifest(text: String): CatalogManifest {
        var version = 0
        val files = mutableListOf<ManifestFile>()
        var inFile = false
        var path = ""
        var sha = ""
        var size = 0L
        fun flush() {
            if (inFile && path.isNotEmpty()) {
                files.add(ManifestFile(path, sha, size))
            }
            path = ""
            sha = ""
            size = 0L
        }
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            if (line == "[[file]]") {
                flush()
                inFile = true
                continue
            }
            val eq = line.indexOf('=')
            if (eq < 0) continue
            val key = line.substring(0, eq).trim()
            val value = line.substring(eq + 1).trim().removeSurrounding("\"")
            if (!inFile) {
                if (key == "version") version = value.toIntOrNull() ?: 0
            } else {
                when (key) {
                    "path" -> path = value
                    "sha256" -> sha = value
                    "size" -> size = value.toLongOrNull() ?: 0L
                }
            }
        }
        flush()
        return CatalogManifest(version, files)
    }

    internal fun isDataFile(rel: String): Boolean {
        val lower = rel.lowercase(Locale.US)
        return lower == "catalog.toml" || lower.endsWith(".xrm-ms") || lower.endsWith(".xml")
    }

    internal fun isSafePath(rel: String): Boolean {
        if (rel.isEmpty() || rel.contains('\\') || rel.contains(':')) return false
        return rel.split('/').all { c -> c.isNotEmpty() && c != "." && c != ".." && !c.startsWith(".") }
    }

    private fun sha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    private fun httpGet(url: String): ByteArray {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "PIDKeyChecker/5.1.0")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IOException("HTTP $code fetching $url")
            }
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }
}
