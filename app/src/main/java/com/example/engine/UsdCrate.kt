package com.example.engine

import net.jpountz.lz4.LZ4Factory
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

internal data class UsdMesh(val points: FloatArray, val counts: IntArray, val indices: IntArray)

/** Read static Mesh attributes from compressed OpenUSD crate layers (0.4+). */
internal class UsdCrate(private val bytes: ByteArray) {
    private val input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    private val minor = bytes[9].toInt()
    private var budget = 64 * 1024 * 1024

    private fun size(max: Int = 1_000_000): Int =
        input.long.also { require(it in 0..max.toLong()) { "Invalid USD size" } }.toInt()

    private fun block(limit: Int): ByteBuffer {
        val n = size(input.remaining())
        require(n > 1 && n <= input.remaining() && input.get().toInt() == 0) { "Invalid USD compressed block" }
        budget -= limit
        require(budget >= 0) { "Expanded USD too large" }
        val output = ByteArray(limit)
        val written = LZ4Factory.safeInstance().safeDecompressor()
            .decompress(bytes, input.position(), n - 1, output, 0, output.size)
        input.position(input.position() + n - 1)
        return ByteBuffer.wrap(output, 0, written).order(ByteOrder.LITTLE_ENDIAN)
    }

    // Crate integer streams use two-bit delta widths and a shared most frequent delta.
    private fun ints(count: Int): IntArray {
        val codes = (count + 3) / 4
        val data = block(4 + codes + count * 4)
        val common = data.int
        data.position(4 + codes)
        var value = 0
        return IntArray(count) { i ->
            val code = (data.get(4 + i / 4).toInt() ushr (2 * (i % 4))) and 3
            value += when (code) {
                0 -> common
                1 -> data.get().toInt()
                2 -> data.short.toInt()
                else -> data.int
            }
            value
        }
    }

    fun read(): List<UsdMesh> {
        require(bytes[8].toInt() == 0 && minor >= 4) { "Unsupported USD crate version" }
        input.position(16)
        input.position(size(bytes.size))
        val sections = buildMap {
            repeat(size(128)) {
                val name = ByteArray(16).also { input.get(it) }.decodeToString().substringBefore('\u0000')
                put(name, size(bytes.size))
                size(bytes.size)
            }
        }
        fun section(name: String): Int {
            input.position(sections.getValue(name))
            return size()
        }
        val numTokens = section("TOKENS")
        val tokenBlock = block(size(8 * 1024 * 1024))
        val tokens = tokenBlock.array().decodeToString(0, tokenBlock.limit()).split('\u0000', limit = numTokens + 1)
        val fields = section("FIELDS")
        val names = ints(fields)
        val values = block(fields * 8)
        val sets = ints(section("FIELDSETS"))
        val paths = section("PATHS")
        val encoded = size()
        val pathIds = ints(encoded)
        val elements = ints(encoded)
        val jumps = ints(encoded)
        val parent = IntArray(paths)
        val properties = arrayOfNulls<String>(paths)
        // Each positive jump points at a sibling. A negative token references a property.
        val parents = IntArray(encoded) { -1 }
        for (i in 0 until encoded) {
            val id = pathIds[i]
            parent[id] = parents[i]
            if (elements[i] < 0) properties[id] = tokens[abs(elements[i])]
            if (jumps[i] > 0) parents[i + jumps[i]] = parents[i]
            if (jumps[i] == -1 || jumps[i] > 0) parents[i + 1] = id
            if (jumps[i] == 0 && i < encoded - 1) parents[i + 1] = parents[i]
        }

        val specs = section("SPECS")
        val ids = ints(specs)
        val starts = ints(specs)
        val meshes = mutableMapOf<Int, MutableMap<String, Long>>()
        val keys = setOf("points", "faceVertexCounts", "faceVertexIndices")
        for (i in ids.indices) {
            val property = properties[ids[i]] ?: continue
            if (property !in keys) continue
            var k = starts[i]
            while (sets[k] != -1) {
                val field = sets[k++]
                if (tokens[names[field]] == "default") {
                    meshes.getOrPut(parent[ids[i]]) { mutableMapOf() }[property] = values.getLong(field * 8)
                    break
                }
            }
        }
        fun begin(rep: Long, type: Int): Int {
            require(rep < 0 && ((rep ushr 48) and 255L).toInt() == type) { "Unsupported USD attribute" }
            val offset = rep and 0xffffffffffffL
            require(offset in 1 until bytes.size.toLong())
            input.position(offset.toInt())
            val count = if (minor >= 7) size() else input.int.also { require(it in 0..1_000_000) }
            budget -= count * if (type == 24) 12 else 4
            require(budget >= 0) { "Expanded USD too large" }
            return count
        }
        fun indices(rep: Long): IntArray {
            val n = begin(rep, 3)
            return if ((rep and (1L shl 61)) != 0L) ints(n) else IntArray(n) { input.int }
        }
        return meshes.values.filter { it.keys.containsAll(keys) }.map {
            val n = begin(it.getValue("points"), 24)
            UsdMesh(FloatArray(n * 3) { input.float }, indices(it.getValue("faceVertexCounts")),
                indices(it.getValue("faceVertexIndices")))
        }
    }
}
