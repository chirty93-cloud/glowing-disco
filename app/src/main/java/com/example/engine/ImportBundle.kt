package com.example.engine

import java.io.ByteArrayOutputStream
import java.net.URLDecoder
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** All paths are virtual. No archive entry or model URI can open a file or network connection. */
internal class ImportBundle private constructor(
    val primary: String,
    private val files: Map<String, ByteArray>,
    private val loose: Boolean
) {
    val bytes get() = files.getValue(primary)
    val extension get() = primary.substringAfterLast('.').lowercase()
    val size get() = files.values.sumOf { it.size.toLong() }

    fun path(reference: String, from: String = primary): String {
        val decoded = URLDecoder.decode(reference.replace("+", "%2B"), "UTF-8").replace('\\', '/')
        require(!decoded.startsWith('/') && ':' !in decoded) { "External URLs are not supported" }
        // Document providers flatten the user's selection. A parent path in an OBJ or
        // glTF may still refer to one of the files explicitly granted to this import.
        if (loose) {
            val leaf = decoded.substringAfterLast('/')
            files.keys.singleOrNull { it.equals(leaf, true) }?.let { return it }
        }
        val directory = from.substringBeforeLast('/', "")
        val relative = normalize(if (directory.isEmpty()) decoded else "$directory/$decoded")
        if (relative in files) return relative
        val match = files.keys.singleOrNull { it.equals(relative, true) }
        return match ?: error("Missing companion file: $reference")
    }

    fun resource(reference: String, from: String = primary) = files.getValue(path(reference, from))

    fun cacheFile(): Pair<String, ByteArray> {
        if (files.size == 1) return primary to bytes
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        // Keep loose selections distinguishable: Android exposes only their display names.
        return (if (loose) "selection.loose.zip" else "selection.zip") to out.toByteArray()
    }

    companion object {
        const val LIMIT = 48 * 1024 * 1024
        private val formats = ModelFormat.entries.map { it.extension }.toSet()

        private fun normalize(raw: String): String {
            val name = raw.replace('\\', '/')
            require(!name.startsWith('/') && ':' !in name && '\u0000' !in name) { "Invalid resource path" }
            val parts = mutableListOf<String>()
            for (part in name.split('/')) when (part) {
                ".", "" -> Unit
                ".." -> {
                    require(parts.isNotEmpty()) { "Path escapes the archive" }
                    parts.removeAt(parts.lastIndex)
                }
                else -> parts.add(part)
            }
            return parts.joinToString("/").also { require(it.isNotBlank()) }
        }

        fun unpack(data: ByteArray): Map<String, ByteArray> {
            val files = linkedMapOf<String, ByteArray>()
            var left = LIMIT
            var count = 0
            ZipInputStream(data.inputStream()).use { zip ->
                val buffer = ByteArray(16384)
                while (true) {
                    val entry = zip.nextEntry ?: break
                    require(++count <= 512) { "Too many archive entries" }
                    val name = normalize(entry.name)
                    val out = ByteArrayOutputStream()
                    while (true) {
                        val n = zip.read(buffer)
                        if (n < 0) break
                        left -= n
                        require(left >= 0) { "Expanded archive exceeds 48 MB" }
                        out.write(buffer, 0, n)
                    }
                    if (entry.isDirectory || name.startsWith("__MACOSX/") || name.substringAfterLast('/').startsWith("._")) continue
                    require(files.put(name, out.toByteArray()) == null) { "Duplicate archive path: $name" }
                }
            }
            return files
        }

        fun single(name: String, data: ByteArray): ImportBundle =
            if (name.endsWith(".zip", true)) archive(data, name == "selection.loose.zip")
            else ImportBundle(name, mapOf(name to data), true)

        private fun archive(data: ByteArray, loose: Boolean = false): ImportBundle {
            val entries = unpack(data)
            val model = entries.keys.singleOrNull { it.substringAfterLast('.').lowercase() in formats }
                ?: error("Include exactly one model per ZIP.")
            return ImportBundle(model, entries, loose)
        }

        fun selection(all: List<Pair<String, ByteArray>>): List<ImportBundle> {
            require(all.isNotEmpty() && all.size <= 512 && all.sumOf { it.second.size.toLong() } <= LIMIT)
            val (archives, loose) = all.partition { it.first.endsWith(".zip", true) }
            val result = mutableListOf<ImportBundle>()
            var expanded = loose.sumOf { it.second.size.toLong() }
            for ((_, raw) in archives) {
                val bundle = archive(raw)
                expanded += bundle.size
                require(expanded <= LIMIT) { "Expanded archives exceed 48 MB" }
                result.add(bundle)
            }
            if (loose.isNotEmpty()) {
                val files = loose.associate { normalize(it.first) to it.second }
                require(files.size == loose.size) { "Duplicate file names. Use a ZIP to preserve folders." }
                val models = files.keys.filter { it.substringAfterLast('.').lowercase() in formats }
                if (models.isEmpty() && files.size == 1) result.add(ImportBundle(files.keys.first(), files, true))
                else {
                    val model = models.singleOrNull() ?: error("Select one model and its companions, or separate ZIPs.")
                    result.add(ImportBundle(model, files, true))
                }
            }
            return result
        }
    }
}
