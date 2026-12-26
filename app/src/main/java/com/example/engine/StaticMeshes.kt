package com.example.engine

import com.example.engine.ModelLoader.RawMeshBuilder
import com.example.model.Vec3
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler

data class SurfaceMaterial(val color: Vec3 = Vec3(1f, 1f, 1f), val image: ByteArray? = null)
data class MaterialRange(val firstIndex: Int, val material: SurfaceMaterial)

internal object StaticMeshes {
    private val spaces = Regex("\\s+")
    private fun List<String>.xyz() = Vec3(this[0].toFloat(), this[1].toFloat(), this[2].toFloat())

    private fun RawMeshBuilder.triangle(a: Vec3, b: Vec3, c: Vec3, uv: List<Vec3>? = null) {
        val n = (b - a).cross(c - a).normalized()
        val start = vertexCount
        fun vertex(p: Vec3, corner: Int) {
            val t = uv?.get(corner)
            addVertex(p.x, p.y, p.z, n.x, n.y, n.z, u = t?.x ?: 0f, v = t?.y ?: 0f)
        }
        vertex(a, 0)
        vertex(b, 1)
        vertex(c, 2)
        addTriangle(start, start + 1, start + 2)
    }

    fun obj(bundle: ImportBundle) = RawMeshBuilder().apply {
        val positions = mutableListOf<Vec3>()
        val tex = mutableListOf<Vec3>()
        val materials = mutableMapOf<String, SurfaceMaterial>()
        fun readLibrary(path: String) {
            var name = ""
            bundle.resource(path).decodeToString().lineSequence().forEach { line ->
                val fields = line.substringBefore('#').trim().split(spaces, 2)
                val value = fields.getOrNull(1) ?: return@forEach
                when (fields[0]) {
                    "newmtl" -> name = value
                    "Kd" -> materials[name] = (materials[name] ?: SurfaceMaterial()).copy(color = value.split(spaces).xyz())
                    "map_Kd" -> materials[name] = (materials[name] ?: SurfaceMaterial()).copy(
                        image = bundle.resource(value, bundle.path(path)))
                }
            }
        }
        fun index(field: String, size: Int): Int {
            val i = field.toInt()
            return (if (i < 0) size + i else i - 1).also { require(it in 0 until size) { "Invalid OBJ index" } }
        }
        for (line in bundle.bytes.decodeToString().lineSequence()) {
            val fields = line.substringBefore('#').trim().split(spaces, 2)
            val value = fields.getOrNull(1) ?: continue
            when (fields[0]) {
                "mtllib" -> readLibrary(value)
                "usemtl" -> material(materials[value] ?: SurfaceMaterial())
                "v" -> positions.add(value.split(spaces).xyz())
                "vt" -> {
                    val t = value.split(spaces)
                    tex.add(Vec3(t[0].toFloat(), 1f - t[1].toFloat(), 0f))
                }
                "f" -> {
                    val corners = value.split(spaces).map { it.split('/') }
                    for (i in 1 until corners.lastIndex) {
                        val face = listOf(corners[0], corners[i], corners[i + 1])
                        val p = face.map { positions[index(it[0], positions.size)] }
                        val uv = face.map { it.getOrNull(1)?.takeIf(String::isNotEmpty)?.let { t ->
                            tex[index(t, tex.size)]
                        } ?: Vec3() }
                        triangle(p[0], p[1], p[2], uv)
                    }
                }
            }
        }
    }

    fun stl(bytes: ByteArray) = RawMeshBuilder().apply {
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val count = if (bytes.size >= 84) buffer.getInt(80) else -1
        if (count > 0 && 84L + count * 50L == bytes.size.toLong()) {
            fun point() = Vec3(buffer.float, buffer.float, buffer.float)
            repeat(count) {
                buffer.position(96 + it * 50)
                triangle(point(), point(), point())
            }
        } else {
            val points = mutableListOf<Vec3>()
            for (line in bytes.decodeToString().lineSequence()) {
                val fields = line.trim().split(spaces)
                if (fields[0].equals("vertex", true)) points.add(fields.drop(1).xyz())
                if (points.size == 3) {
                    triangle(points[0], points[1], points[2])
                    points.clear()
                }
            }
            require(points.isEmpty()) { "Incomplete STL triangle" }
        }
    }

    private data class Instance(val id: String, val transform: List<Float>?)
    private class Object3D {
        val points = mutableListOf<Vec3>()
        val indices = mutableListOf<Int>()
        val children = mutableListOf<Instance>()
    }

    fun threeMf(bytes: ByteArray): RawMeshBuilder {
        val files = ImportBundle.unpack(bytes)
        val xml = (files.entries.firstOrNull { it.key.equals("3D/3dmodel.model", true) }
            ?: files.entries.firstOrNull { it.key.endsWith(".model", true) }
            ?: error("No 3MF model part")).value.decodeToString()
        require(!xml.contains("<!DOCTYPE", true) && !xml.contains("<!ENTITY", true)) { "Unsafe XML" }
        val objects = mutableMapOf<String, Object3D>()
        val build = mutableListOf<Instance>()
        var current = Object3D()
        SAXParserFactory.newInstance().apply { isNamespaceAware = true }.newSAXParser()
            .parse(InputSource(xml.reader()), object : DefaultHandler() {
                override fun startElement(uri: String, local: String, qualified: String, attrs: Attributes) {
                    fun value(key: String) = requireNotNull(attrs.getValue(key))
                    fun instance() = Instance(value("objectid"), attrs.getValue("transform")?.trim()
                        ?.split(spaces)?.map(String::toFloat)?.also { require(it.size == 12) })
                    when (local) {
                        "object" -> {
                            current = Object3D()
                            objects[value("id")] = current
                        }
                        "vertex" -> current.points.add(Vec3(value("x").toFloat(), value("y").toFloat(), value("z").toFloat()))
                        "triangle" -> for (i in 1..3) current.indices.add(value("v$i").toInt())
                        "component" -> current.children.add(instance())
                        "item" -> build.add(instance())
                    }
                }
            })
        val out = RawMeshBuilder()
        var instances = 0
        fun emit(instance: Instance, chain: List<List<Float>>, depth: Int) {
            require(depth < 32 && ++instances <= 10000) { "Excessive 3MF component nesting" }
            val obj = objects.getValue(instance.id)
            val transforms = instance.transform?.let { listOf(it) + chain } ?: chain
            fun point(i: Int): Vec3 {
                val p = transforms.fold(obj.points[obj.indices[i]]) { p, m ->
                    fun axis(j: Int) = m[j] * p.x + m[j+3] * p.y + m[j+6] * p.z + m[j+9]
                    Vec3(axis(0), axis(1), axis(2))
                }
                return Vec3(p.x, p.z, -p.y)
            }
            for (i in obj.indices.indices step 3) out.triangle(point(i), point(i+1), point(i+2))
            obj.children.forEach { emit(it, transforms, depth + 1) }
        }
        build.forEach { emit(it, emptyList(), 0) }
        return out
    }

    fun usd(bytes: ByteArray, zipped: Boolean): RawMeshBuilder {
        val layer = if (!zipped) bytes else ImportBundle.unpack(bytes).entries
            .firstOrNull { it.key.substringAfterLast('.').lowercase() in setOf("usd", "usda", "usdc") }
            ?.value ?: error("No USD layer in USDZ")
        val meshes = if (layer.take(8).toByteArray().decodeToString() == "PXR-USDC") {
            UsdCrate(layer).read()
        } else {
            val text = layer.decodeToString()
            require(text.trimStart().startsWith("#usda")) { "Invalid USD layer" }
            val attr = Regex("""\b(points|faceVertexCounts|faceVertexIndices)\s*=\s*\[([^]]*)]""")
            val numbers = Regex("""[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?""")
            Regex("""\bdef\s+Mesh\s+"[^"]*"""").split(text).drop(1).map { block ->
                val data = attr.findAll(block).associate { it.groupValues[1] to it.groupValues[2] }
                fun values(key: String) = numbers.findAll(data.getValue(key)).map { it.value }.toList()
                UsdMesh(values("points").map(String::toFloat).toFloatArray(),
                    values("faceVertexCounts").map(String::toInt).toIntArray(),
                    values("faceVertexIndices").map(String::toInt).toIntArray())
            }
        }
        val out = RawMeshBuilder()
        for ((points, counts, indices) in meshes) {
            fun point(i: Int): Vec3 {
                val n = indices[i]
                require(n in 0 until points.size / 3)
                return Vec3(points[n*3], points[n*3+1], points[n*3+2])
            }
            var start = 0
            for (count in counts) {
                require(count in 3..(indices.size - start))
                for (i in 1 until count - 1) out.triangle(point(start), point(start+i), point(start+i+1))
                start += count
            }
            require(start == indices.size)
        }
        return out
    }
}
