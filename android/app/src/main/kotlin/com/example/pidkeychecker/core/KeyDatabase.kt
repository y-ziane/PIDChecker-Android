package com.example.pidkeychecker.core

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.util.Base64
import java.util.Locale

data class DbSource(
    val name: String,
    val product: String,
    val category: String,
)

data class Configuration(
    val actConfigId: String,
    val refGroupId: Long,
    val editionId: String,
    val description: String,
    val keyType: String,
    val isRandomized: Boolean,
)

data class KeyRange(
    val partNumber: String,
    val eulaType: String,
    val isValid: Boolean,
    val start: Long,
    val end: Long,
)

data class GroupEntry(
    val config: Configuration,
    val primarySourceIdx: Int,
    val ranges: List<KeyRange>,
)

data class DbMatch(
    val entry: GroupEntry,
    val range: KeyRange?,
)

data class DbStats(
    val catalogVersion: Int,
    val files: Int,
    val groups: Int,
    val configurations: Int,
    val loadMs: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("catalog_version", catalogVersion)
        put("files", files)
        put("legacy_files", 0)
        put("groups", groups)
        put("configurations", configurations)
        put("errors", 0)
        put("load_ms", loadMs)
    }
}

class KeyDatabase private constructor(
    val sources: List<DbSource>,
    private val groups: Map<Long, List<GroupEntry>>,
    private val algorithms: Map<Long, String>,
    val stats: DbStats,
) {
    /**
     * Find the configuration and key range for a decoded pkey2009 key.
     * Prefers a valid range, then an invalid (revoked) one, then a group-only match.
     */
    fun lookup(group: Long, serial: Long): DbMatch? {
        val entries = groups[group] ?: return null
        var invalid: DbMatch? = null
        for (entry in entries) {
            for (range in entry.ranges) {
                if (serial in range.start..range.end) {
                    if (range.isValid) {
                        return DbMatch(entry, range)
                    }
                    if (invalid == null) {
                        invalid = DbMatch(entry, range)
                    }
                }
            }
        }
        return invalid ?: entries.firstOrNull()?.let { DbMatch(it, null) }
    }

    fun algorithm(group: Long): String? = algorithms[group]

    fun source(idx: Int): DbSource? = sources.getOrNull(idx)

    fun save(dest: File) {
        dest.parentFile?.mkdirs()
        val tmp = File(dest.parentFile, "${dest.name}.tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream())).use { dos ->
            dos.writeInt(MAGIC)
            dos.writeInt(SUPPORTED_VERSION)
            dos.writeInt(stats.catalogVersion)
            dos.writeInt(sources.size)
            for (src in sources) {
                writeUtf8(dos, src.name)
                writeUtf8(dos, src.product)
                writeUtf8(dos, src.category)
            }
            dos.writeInt(algorithms.size)
            for ((grpId, alg) in algorithms.entries.sortedBy { it.key }) {
                dos.writeInt(grpId.toInt())
                writeUtf8(dos, alg)
            }
            dos.writeInt(groups.size)
            for ((grpId, entries) in groups.entries.sortedBy { it.key }) {
                dos.writeInt(grpId.toInt())
                dos.writeInt(entries.size)
                for (entry in entries) {
                    val c = entry.config
                    writeUtf8(dos, c.actConfigId)
                    dos.writeInt(c.refGroupId.toInt())
                    writeUtf8(dos, c.editionId)
                    writeUtf8(dos, c.description)
                    writeUtf8(dos, c.keyType)
                    dos.writeByte(if (c.isRandomized) 1 else 0)
                    dos.writeInt(entry.primarySourceIdx)
                    dos.writeInt(entry.ranges.size)
                    for (r in entry.ranges) {
                        writeUtf8(dos, r.partNumber)
                        writeUtf8(dos, r.eulaType)
                        dos.writeByte(if (r.isValid) 1 else 0)
                        dos.writeInt(r.start.toInt())
                        dos.writeInt(r.end.toInt())
                    }
                }
            }
        }
        if (!tmp.renameTo(dest)) {
            tmp.copyTo(dest, overwrite = true)
            tmp.delete()
        }
    }

    companion object {
        private const val MAGIC = 0x504B4442 // "PKDB"
        private const val SUPPORTED_VERSION = 1
        private val PREFIX_REGEX = Regex("<(/?)[A-Za-z0-9_.\\-]+:")

        fun load(stream: InputStream): KeyDatabase {
            val startedNs = System.nanoTime()
            DataInputStream(BufferedInputStream(stream)).use { dis ->
                val magic = dis.readInt()
                require(magic == MAGIC) { "Invalid pkeydb magic header" }
                val formatVersion = dis.readInt()
                require(formatVersion == SUPPORTED_VERSION) { "Unsupported pkeydb format version: $formatVersion" }

                val catalogVersion = dis.readInt()
                val sourceCount = dis.readInt()
                val sources = ArrayList<DbSource>(sourceCount)
                repeat(sourceCount) {
                    val name = readUtf8(dis)
                    val product = readUtf8(dis)
                    val category = readUtf8(dis)
                    sources.add(DbSource(name, product, category))
                }

                val algCount = dis.readInt()
                val algorithms = HashMap<Long, String>(algCount * 2)
                repeat(algCount) {
                    val groupId = dis.readInt().toLong() and 0xFFFFFFFFL
                    val alg = readUtf8(dis)
                    algorithms[groupId] = alg
                }

                val groupCount = dis.readInt()
                val groups = HashMap<Long, List<GroupEntry>>(groupCount * 2)
                var configCount = 0
                repeat(groupCount) {
                    val groupId = dis.readInt().toLong() and 0xFFFFFFFFL
                    val entryCount = dis.readInt()
                    val entries = ArrayList<GroupEntry>(entryCount)
                    repeat(entryCount) {
                        val actConfigId = readUtf8(dis)
                        val refGroupId = dis.readInt().toLong() and 0xFFFFFFFFL
                        val editionId = readUtf8(dis)
                        val description = readUtf8(dis)
                        val keyType = readUtf8(dis)
                        val isRandomized = dis.readUnsignedByte() != 0
                        val primarySourceIdx = dis.readInt()
                        val rangeCount = dis.readInt()
                        val ranges = ArrayList<KeyRange>(rangeCount)
                        repeat(rangeCount) {
                            val partNumber = readUtf8(dis)
                            val eulaType = readUtf8(dis)
                            val isValid = dis.readUnsignedByte() != 0
                            val start = dis.readInt().toLong() and 0xFFFFFFFFL
                            val end = dis.readInt().toLong() and 0xFFFFFFFFL
                            ranges.add(KeyRange(partNumber, eulaType, isValid, start, end))
                        }
                        entries.add(
                            GroupEntry(
                                config = Configuration(
                                    actConfigId = actConfigId,
                                    refGroupId = refGroupId,
                                    editionId = editionId,
                                    description = description,
                                    keyType = keyType,
                                    isRandomized = isRandomized,
                                ),
                                primarySourceIdx = primarySourceIdx,
                                ranges = ranges,
                            )
                        )
                        configCount++
                    }
                    groups[groupId] = entries
                }

                val loadMs = (System.nanoTime() - startedNs) / 1_000_000L
                return KeyDatabase(
                    sources = sources,
                    groups = groups,
                    algorithms = algorithms,
                    stats = DbStats(
                        catalogVersion = catalogVersion,
                        files = sources.size,
                        groups = groups.size,
                        configurations = configCount,
                        loadMs = loadMs,
                    ),
                )
            }
        }

        /**
         * Build a fresh KeyDatabase directly from a synced `data/` directory containing
         * `catalog.toml` and `*.xrm-ms` / `*.xml` files (used by Catalog Sync).
         */
        fun buildFromDirectory(dataDir: File, catalogVersion: Int): KeyDatabase {
            val startedNs = System.nanoTime()
            val files = mutableListOf<File>()
            collectDataFiles(dataDir, files)

            val catalogProducts = File(dataDir, "catalog.toml")
                .takeIf { it.exists() }
                ?.let { parseCatalogToml(it.readText(Charsets.UTF_8)) }
                .orEmpty()
            val catalogIndex = catalogProducts.withIndex().associate { (i, p) -> p.dir to Triple(i, p.name, p.category) }

            data class RankedSource(
                val rank: Int,
                val rel: String,
                val file: File,
                val product: String,
                val category: String,
            )

            val ranked = files.map { f ->
                val rel = f.relativeTo(dataDir).path.replace('\\', '/')
                val parent = rel.substringBeforeLast('/', "")
                val entry = catalogIndex[parent]
                if (entry != null) {
                    RankedSource(entry.first, rel, f, entry.second, entry.third)
                } else {
                    RankedSource(Int.MAX_VALUE, rel, f, parent, "Other")
                }
            }.sortedWith(compareBy<RankedSource>({ it.rank }, { it.rel.length }, { it.rel }))

            val sources = ranked.map { DbSource(it.rel, it.product, it.category) }
            val groups = HashMap<Long, MutableList<MutableGroupEntry>>()
            val byActConfig = HashMap<String, Pair<Long, Int>>()
            val algorithms = HashMap<Long, String>()

            for ((srcIdx, item) in ranked.withIndex()) {
                val parsed = runCatching { parsePKeyConfig(item.file.readBytes()) }.getOrNull() ?: continue
                val rangesByAct = HashMap<String, MutableList<KeyRange>>()
                for (r in parsed.keyRanges) {
                    rangesByAct.getOrPut(r.first) { mutableListOf() }.add(r.second)
                }
                for ((grpId, alg) in parsed.publicKeys) {
                    algorithms.putIfAbsent(grpId, alg)
                }
                for (cfg in parsed.configurations) {
                    val own = rangesByAct.remove(cfg.actConfigId).orEmpty()
                    val existing = byActConfig[cfg.actConfigId]
                    if (existing != null) {
                        val entry = groups[existing.first]!![existing.second]
                        for (r in own) {
                            val pair = r.start to r.end
                            if (entry.rangePairs.add(pair)) {
                                entry.ranges.add(r)
                            }
                        }
                        continue
                    }
                    val list = groups.getOrPut(cfg.refGroupId) { mutableListOf() }
                    byActConfig[cfg.actConfigId] = cfg.refGroupId to list.size
                    val pairs = HashSet<Pair<Long, Long>>(own.size * 2)
                    val ownRanges = ArrayList<KeyRange>(own.size)
                    for (r in own) {
                        if (pairs.add(r.start to r.end)) {
                            ownRanges.add(r)
                        }
                    }
                    list.add(MutableGroupEntry(cfg, srcIdx, ownRanges, pairs))
                }
            }

            val finalGroups = groups.mapValues { (_, list) ->
                list.map { GroupEntry(it.config, it.primarySourceIdx, it.ranges) }
            }
            val loadMs = (System.nanoTime() - startedNs) / 1_000_000L
            return KeyDatabase(
                sources = sources,
                groups = finalGroups,
                algorithms = algorithms,
                stats = DbStats(
                    catalogVersion = catalogVersion,
                    files = sources.size,
                    groups = finalGroups.size,
                    configurations = byActConfig.size,
                    loadMs = loadMs,
                ),
            )
        }

        private class MutableGroupEntry(
            val config: Configuration,
            val primarySourceIdx: Int,
            val ranges: MutableList<KeyRange>,
            val rangePairs: MutableSet<Pair<Long, Long>>,
        )

        private data class CatalogProduct(val name: String, val category: String, val dir: String)

        private data class ParsedPKeyConfig(
            val configurations: List<Configuration>,
            val keyRanges: List<Pair<String, KeyRange>>,
            val publicKeys: List<Pair<Long, String>>,
        )

        private fun collectDataFiles(dir: File, out: MutableList<File>) {
            val entries = dir.listFiles() ?: return
            for (f in entries) {
                if (f.isDirectory) {
                    if (!f.name.startsWith(".")) collectDataFiles(f, out)
                } else {
                    val lower = f.name.lowercase(Locale.US)
                    if (lower.endsWith(".xrm-ms") || lower.endsWith(".xml")) {
                        out.add(f)
                    }
                }
            }
        }

        private fun parseCatalogToml(text: String): List<CatalogProduct> {
            val out = mutableListOf<CatalogProduct>()
            var name = ""
            var category = ""
            var dir = ""
            var inProduct = false
            fun flush() {
                if (inProduct && dir.isNotEmpty()) {
                    out.add(CatalogProduct(name, category, dir))
                }
                name = ""
                category = ""
                dir = ""
            }
            for (rawLine in text.lineSequence()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                if (line == "[[product]]") {
                    flush()
                    inProduct = true
                    continue
                }
                if (!inProduct) continue
                val eq = line.indexOf('=')
                if (eq < 0) continue
                val key = line.substring(0, eq).trim()
                val value = line.substring(eq + 1).trim().removeSurrounding("\"")
                when (key) {
                    "name" -> name = value
                    "category" -> category = value
                    "dir" -> dir = value
                }
            }
            flush()
            return out
        }

        private fun parsePKeyConfig(rawBytes: ByteArray): ParsedPKeyConfig {
            val doc = decodeText(rawBytes)
            val marker = "name=\"pkeyConfigData\">"
            val mIdx = doc.indexOf(marker)
            require(mIdx >= 0) { "pkeyConfigData not found" }
            val start = mIdx + marker.length
            val end = doc.indexOf('<', start)
            require(end >= 0) { "unterminated pkeyConfigData" }
            val b64 = doc.substring(start, end).filter { !it.isWhitespace() }
            val innerRaw = Base64.getDecoder().decode(b64)
            val inner = PREFIX_REGEX.replace(decodeText(innerRaw), "<$1")

            val configsSec = xmlElement(inner, "Configurations")
            val rangesSec = xmlElement(inner, "KeyRanges")
            val pubKeysSec = xmlElement(inner, "PublicKeys")

            val configurations = xmlElements(configsSec, "Configuration").map { b ->
                Configuration(
                    actConfigId = normalizeGuid(xmlText(b, "ActConfigId")),
                    refGroupId = xmlText(b, "RefGroupId").toLongOrNull() ?: 0L,
                    editionId = xmlText(b, "EditionId"),
                    description = xmlText(b, "ProductDescription"),
                    keyType = xmlText(b, "ProductKeyType"),
                    isRandomized = xmlText(b, "IsRandomized").equals("true", ignoreCase = true),
                )
            }
            val keyRanges = xmlElements(rangesSec, "KeyRange").map { b ->
                val refAct = normalizeGuid(xmlText(b, "RefActConfigId"))
                refAct to KeyRange(
                    partNumber = xmlText(b, "PartNumber"),
                    eulaType = xmlText(b, "EulaType"),
                    isValid = xmlText(b, "IsValid").equals("true", ignoreCase = true),
                    start = xmlText(b, "Start").toLongOrNull() ?: 0L,
                    end = xmlText(b, "End").toLongOrNull() ?: 0L,
                )
            }
            val publicKeys = xmlElements(pubKeysSec, "PublicKey").map { b ->
                (xmlText(b, "GroupId").toLongOrNull() ?: 0L) to xmlText(b, "AlgorithmId")
            }
            return ParsedPKeyConfig(configurations, keyRanges, publicKeys)
        }

        private fun normalizeGuid(id: String): String {
            val clean = id.trim().trimStart('{').trimEnd('}').lowercase(Locale.US)
            return "{$clean}"
        }

        private fun decodeText(bytes: ByteArray): String = when {
            bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16LE)
            bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() ->
                String(bytes, 2, bytes.size - 2, StandardCharsets.UTF_16BE)
            bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() ->
                String(bytes, 3, bytes.size - 3, StandardCharsets.UTF_8)
            else -> String(bytes, StandardCharsets.UTF_8)
        }

        private fun xmlElement(doc: String, tag: String): String {
            val open = "<$tag>"
            val close = "</$tag>"
            val s = doc.indexOf(open)
            if (s < 0) return ""
            val cs = s + open.length
            val e = doc.indexOf(close, cs)
            if (e < 0) return ""
            return doc.substring(cs, e)
        }

        private fun xmlElements(doc: String, tag: String): List<String> {
            val open = "<$tag>"
            val close = "</$tag>"
            val out = mutableListOf<String>()
            var pos = 0
            while (true) {
                val s = doc.indexOf(open, pos)
                if (s < 0) break
                val cs = s + open.length
                val e = doc.indexOf(close, cs)
                if (e < 0) break
                out.add(doc.substring(cs, e))
                pos = e + close.length
            }
            return out
        }

        private fun xmlText(doc: String, tag: String): String =
            MakClient.xmlUnescape(xmlElement(doc, tag).trim())

        private fun readUtf8(dis: DataInputStream): String {
            val len = dis.readInt()
            if (len == 0) return ""
            val bytes = ByteArray(len)
            dis.readFully(bytes)
            return String(bytes, Charsets.UTF_8)
        }

        private fun writeUtf8(dos: DataOutputStream, s: String) {
            val bytes = s.toByteArray(Charsets.UTF_8)
            dos.writeInt(bytes.size)
            dos.write(bytes)
        }
    }
}
