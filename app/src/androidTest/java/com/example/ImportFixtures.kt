package com.example

import android.graphics.Bitmap
import android.graphics.Color
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.json.JSONObject

/** A box and a skinned banner with a red left half and a green right half. */
internal object ImportFixtures {
    val png = ByteArrayOutputStream().apply {
        val bitmap = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        for (y in 0..31) for (x in 0..31) bitmap.setPixel(x, y, if (x < 16) Color.RED else Color.GREEN)
        check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, this))
        bitmap.recycle()
    }.toByteArray()

    private fun zip(vararg files: Pair<String, ByteArray>) = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { output ->
            for ((path, bytes) in files) {
                output.putNextEntry(ZipEntry(path))
                output.write(bytes)
                output.closeEntry()
            }
        }
    }.toByteArray()

    fun obj() = zip(
        "banner.obj" to """
            mtllib materials/banner.mtl
            v -0.5 0 0
            v 0.5 0 0
            v 0.5 1.4 0
            v -0.5 1.4 0
            v -0.5 0 -0.25
            v 0.5 0 -0.25
            v 0.5 1.4 -0.25
            v -0.5 1.4 -0.25
            vt 0 0
            vt 1 0
            vt 1 1
            vt 0 1
            usemtl stripes
            f 1/1 2/2 3/3 4/4
            f 6/1 5/2 8/3 7/4
            f 2/1 6/2 7/3 3/4
            f 5/1 1/2 4/3 8/4
            f 4/1 3/2 7/3 8/4
            f 5/1 6/2 2/3 1/4
        """.trimIndent().toByteArray(),
        "materials/banner.mtl" to "newmtl stripes\nKd 1 1 1\nmap_Kd ../images/map.png".toByteArray(),
        "images/map.png" to png
    )

    fun fbx() = zip(
        "banner.fbx" to """
            ; FBX 7.4.0 project file
            Objects: {
              Geometry: 1, "Geometry::Banner", "Mesh" {
                Vertices: *12 { a: -0.5,0,0, 0.5,0,0, 0.5,1.4,0, -0.5,1.4,0 }
                PolygonVertexIndex: *4 { a: 0,1,2,-4 }
                LayerElementUV: 0 {
                  MappingInformationType: "ByPolygonVertex"
                  ReferenceInformationType: "IndexToDirect"
                  UV: *8 { a: 0,0, 1,0, 1,1, 0,1 }
                  UVIndex: *4 { a: 0,1,2,3 }
                }
              }
              Texture: 2, "Texture::Banner", "" { RelativeFilename: "map.png" }
            }
        """.trimIndent().toByteArray(),
        "map.png" to png
    )

    private fun buffer(size: Int) = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)

    // All vertices follow the second source joint. Moving an unrelated joint must
    // have no effect until the test reassigns that source in the live scene.
    val geometry = buffer(168).apply {
        for (i in listOf(0, 1, 2, 0, 2, 3)) {
            putFloat(if (i == 0 || i == 3) -.5f else .5f)
            putFloat(if (i < 2) 0f else 1.4f)
            putFloat(0f)
        }
        for (uv in listOf(0, 1, 1, 1, 1, 0, 0, 1, 1, 0, 0, 0)) putFloat(uv.toFloat())
        repeat(6) { putInt(1) }
        repeat(6) { putInt(255) }
    }.array()

    private val json = """
        {"asset":{"version":"2.0"},"scene":0,"scenes":[{"nodes":[0,1]}],
         "nodes":[{"mesh":0,"skin":0},{"name":"Hips","children":[2]},{"name":"Head"}],
         "skins":[{"joints":[1,2]}],
         "buffers":[{"uri":"data.bin","byteLength":168}],
         "bufferViews":[{"buffer":0,"byteLength":72},{"buffer":0,"byteOffset":72,"byteLength":48},
           {"buffer":0,"byteOffset":120,"byteLength":24},{"buffer":0,"byteOffset":144,"byteLength":24}],
         "accessors":[{"bufferView":0,"componentType":5126,"count":6,"type":"VEC3","min":[-0.5,0,0],"max":[0.5,1.4,0]},
           {"bufferView":1,"componentType":5126,"count":6,"type":"VEC2"},
           {"bufferView":2,"componentType":5121,"count":6,"type":"VEC4"},
           {"bufferView":3,"componentType":5121,"count":6,"type":"VEC4","normalized":true}],
         "meshes":[{"primitives":[{"attributes":{"POSITION":0,"TEXCOORD_0":1,"JOINTS_0":2,"WEIGHTS_0":3},"material":0}]}],
         "materials":[{"pbrMetallicRoughness":{"baseColorTexture":{"index":0}}}],
         "textures":[{"source":0}],"images":[{"uri":"map.png"}]}
    """.trimIndent()

    fun gltf() = json.toByteArray()

    fun glb(): ByteArray {
        val root = JSONObject(json)
        val bin = geometry + png
        root.getJSONArray("buffers").put(0, JSONObject().put("byteLength", bin.size))
        root.getJSONArray("bufferViews").put(JSONObject().put("buffer", 0)
            .put("byteOffset", geometry.size).put("byteLength", png.size))
        root.getJSONArray("images").put(0, JSONObject().put("bufferView", 4).put("mimeType", "image/png"))
        val text = root.toString()
        val header = text.padEnd((text.length + 3) / 4 * 4).toByteArray()
        val padded = (bin.size + 3) / 4 * 4
        return buffer(28 + header.size + padded).apply {
            putInt(0x46546C67).putInt(2).putInt(capacity())
            putInt(header.size).putInt(0x4E4F534A).put(header)
            putInt(padded).putInt(0x004E4942).put(bin)
        }.array()
    }
}
