package com.example.engine

import android.content.Context
import android.net.Uri
import android.opengl.Matrix
import android.provider.OpenableColumns
import java.util.Base64
import com.example.model.Vec3
import com.example.model.JointId
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.Inflater
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class ModelFormat(val extension: String, val badge: String) {
    GLB("glb", "GLB"),
    GLTF("gltf", "glTF"), FBX("fbx", "FBX"), OBJ("obj", "OBJ"), STL("stl", "STL"),
    THREE_MF("3mf", "3MF"), USD("usd", "USD"), USDA("usda", "USDA"), USDC("usdc", "USDC"), USDZ("usdz", "USDZ")
}

data class ImportedMeshAsset(
    val id: String,
    val name: String,
    val format: ModelFormat,
    val meshData: MeshData,
    val halfExtents: Vec3,
    val restingY: Float,
    val vertexCount: Int,
    val triangleCount: Int,
    val sourceSizeBytes: Long,
    val isBundled: Boolean = false,
    val assetPath: String? = null,
    val sourceBones: List<EmbeddedJoint> = emptyList(),
    val sourceIndices: IntArray? = null,
    val sourceWeights: FloatArray? = null,
    val riggedSkeleton: RiggedSkeletonData = RiggedSkeletonData(
        restPositions = emptyMap(),
        source = SkeletonSource.AUTO_ATTACHED
    )
) {
    fun remap(mapping: Map<Int, JointId>): ImportedMeshAsset {
        require(sourceBones.isNotEmpty() && mapping.keys.all { it in sourceBones.indices })
        val (rig, skin) = SkeletonAutoRigger.attachOrMapSkeleton(
            meshData.vertices, halfExtents, sourceBones, sourceIndices, sourceWeights, mapping
        )
        return copy(riggedSkeleton = rig, meshData = MeshData(
            meshData.vertices, meshData.indices, meshData.isLines, meshData.intIndices,
            skin.first, skin.second, meshData.uv, meshData.materials
        ))
    }

    val skeletonSource: SkeletonSource
        get() = riggedSkeleton.source
}

data class PreparedModelsLoadResult(
    val assets: List<ImportedMeshAsset>,
    val errors: List<String>
)

object ModelLoader {

    private val FBX_BINARY_HEADER = byteArrayOf(
        0x4B, 0x61, 0x79, 0x64, 0x61, 0x72, 0x61, 0x20, // "Kaydara "
        0x46, 0x42, 0x58, 0x20, 0x42, 0x69, 0x6E, 0x61, // "FBX Bina"
        0x72, 0x79, 0x20, 0x20, 0x00                    // "ry  \0"
    )

    private const val GLB_MAGIC = 0x46546C67 // "glTF" LE
    private const val GLB_CHUNK_JSON = 0x4E4F534A // "JSON" LE
    private const val GLB_CHUNK_BIN = 0x004E4942 // "BIN\0" LE

    private const val MAX_IMPORT_BYTES = 48L * 1024L * 1024L

    fun readUriBytes(context: Context, uri: Uri): Result<Pair<String, ByteArray>> = runCatching {
        val resolver = context.contentResolver
        val rawName = queryDisplayName(context, uri) ?: "Imported_Model"
        val bytes = resolver.openInputStream(uri)?.use { input ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0L
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > MAX_IMPORT_BYTES) {
                    throw IllegalArgumentException("File exceeds 48 MB limit.")
                }
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } ?: throw IllegalStateException("Unable to open selected file.")

        if (bytes.isEmpty()) {
            throw IllegalArgumentException("Selected file is empty.")
        }
        rawName to bytes
    }

    fun loadFromUri(context: Context, uri: Uri): Result<ImportedMeshAsset> =
        readUriBytes(context, uri).mapCatching { (rawName, bytes) ->
            parseBytes(bytes, rawName)
        }

    fun loadFromAssetsFolder(
        context: Context,
        rootFolder: String = "models"
    ): PreparedModelsLoadResult {
        val loaded = ArrayList<ImportedMeshAsset>()
        val errors = ArrayList<String>()
        val assetManager = context.assets

        fun scan(dirPath: String) {
            val entries = try {
                assetManager.list(dirPath)?.sorted() ?: emptyList()
            } catch (_: Exception) {
                emptyList()
            }
            for (entry in entries) {
                val childPath = if (dirPath.isEmpty()) entry else "$dirPath/$entry"
                val ext = entry.substringAfterLast('.', "").lowercase()
                val subEntries = try {
                    assetManager.list(childPath)
                } catch (_: Exception) {
                    null
                }
                if (subEntries != null && subEntries.isNotEmpty()) {
                    scan(childPath)
                } else if (ext == "glb" || ext == "fbx") {
                    runCatching {
                        assetManager.open(childPath).use { input ->
                            val out = ByteArrayOutputStream()
                            val buf = ByteArray(16 * 1024)
                            var total = 0L
                            while (true) {
                                val read = input.read(buf)
                                if (read <= 0) break
                                total += read
                                if (total > MAX_IMPORT_BYTES) {
                                    throw IllegalArgumentException("\"$entry\" exceeds 48 MB limit.")
                                }
                                out.write(buf, 0, read)
                            }
                            out.toByteArray()
                        }
                    }.mapCatching { bytes ->
                        if (bytes.isEmpty()) {
                            throw IllegalArgumentException("Prepared file \"$entry\" is empty.")
                        }
                        parseBytes(
                            bytes = bytes,
                            fileName = entry,
                            isBundled = true,
                            assetPath = childPath,
                            stableId = "prepared_$childPath"
                        )
                    }.fold(
                        onSuccess = { loaded.add(it) },
                        onFailure = { err ->
                            errors.add("$entry: ${err.message ?: "Failed to load model"}")
                        }
                    )
                }
            }
        }

        scan(rootFolder)
        return PreparedModelsLoadResult(assets = loaded, errors = errors)
    }

    fun parseBytes(
        bytes: ByteArray,
        fileName: String,
        isBundled: Boolean = false,
        assetPath: String? = null,
        stableId: String? = null
    ): ImportedMeshAsset {
        return parseBundle(ImportBundle.single(fileName, bytes), isBundled, assetPath, stableId)
    }

    internal fun parseBundle(
        bundle: ImportBundle,
        isBundled: Boolean = false,
        assetPath: String? = null,
        stableId: String? = null
    ): ImportedMeshAsset {
        val bytes = bundle.bytes
        val fileName = bundle.primary.substringAfterLast('/')
        val cleanName = fileName.substringBeforeLast('.').ifBlank { fileName }
        val ext = fileName.substringAfterLast('.', "").lowercase()

        val format: ModelFormat
        val built: RawMeshBuilder = when {
            isGlb(bytes) -> {
                format = ModelFormat.GLB
                parseGlb(bytes, bundle)
            }
            isBinaryFbx(bytes) -> {
                format = ModelFormat.FBX
                parseBinaryFbx(bytes, bundle)
            }
            ext == "gltf" || looksLikeAsciiJsonGltf(bytes) -> {
                format = ModelFormat.GLTF
                parseGltf(JSONObject(bytes.decodeToString()), null, bundle)
            }
            ext == "obj" -> {
                format = ModelFormat.OBJ
                StaticMeshes.obj(bundle)
            }
            ext == "stl" -> {
                format = ModelFormat.STL
                StaticMeshes.stl(bytes)
            }
            ext == "3mf" -> {
                format = ModelFormat.THREE_MF
                StaticMeshes.threeMf(bytes)
            }
            ext in setOf("usd", "usda", "usdc", "usdz") -> {
                format = ModelFormat.valueOf(ext.uppercase())
                StaticMeshes.usd(bytes, ext == "usdz")
            }
            ext == "fbx" || looksLikeAsciiFbx(bytes) -> {
                format = ModelFormat.FBX
                parseAsciiFbx(bytes, bundle)
            }
            ext == "glb" -> {
                throw IllegalArgumentException("Invalid GLB header. Ensure the file is a valid glTF 2.0 binary (.glb).")
            }
            else -> {
                throw IllegalArgumentException("Unsupported model format: $fileName")
            }
        }

        if (built.vertexCount == 0 || built.indexCount < 3) {
            throw IllegalArgumentException("No triangle mesh geometry found in \"$fileName\".")
        }

        return finalizeAsset(
            name = cleanName,
            format = format,
            builder = built,
            sourceSizeBytes = bundle.size,
            isBundled = isBundled,
            assetPath = assetPath,
            stableId = stableId
        )
    }

    private fun queryDisplayName(context: Context, uri: Uri): String? {
        return try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        } catch (_: Exception) {
            uri.lastPathSegment
        }
    }

    private fun isGlb(bytes: ByteArray): Boolean {
        if (bytes.size < 12) return false
        val bb = ByteBuffer.wrap(bytes, 0, 12).order(ByteOrder.LITTLE_ENDIAN)
        return bb.int == GLB_MAGIC
    }

    private fun isBinaryFbx(bytes: ByteArray): Boolean {
        if (bytes.size < 27) return false
        for (i in FBX_BINARY_HEADER.indices) {
            if (bytes[i] != FBX_BINARY_HEADER[i]) return false
        }
        return true
    }

    private fun looksLikeAsciiJsonGltf(bytes: ByteArray): Boolean {
        val sampleLen = min(bytes.size, 512)
        val head = String(bytes, 0, sampleLen, Charsets.UTF_8).trimStart()
        return head.startsWith("{") && head.contains("\"asset\"")
    }

    private fun looksLikeAsciiFbx(bytes: ByteArray): Boolean {
        val sampleLen = min(bytes.size, 2048)
        val head = String(bytes, 0, sampleLen, Charsets.UTF_8)
        return head.contains("FBXHeaderExtension") || head.contains("Geometry:") || head.contains("Vertices:")
    }

    // -------------------------------------------------------------------------
    // GLB (glTF 2.0 Binary) Parser
    // -------------------------------------------------------------------------

    private fun parseGlb(bytes: ByteArray, bundle: ImportBundle): RawMeshBuilder {
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val magic = header.int
        val version = header.int
        val totalLen = header.int
        if (magic != GLB_MAGIC || version != 2) {
            throw IllegalArgumentException("Only glTF 2.0 binary (.glb) is supported (found version $version).")
        }

        var jsonBytes: ByteArray? = null
        var binChunk: ByteArray? = null
        var pos = 12
        val limit = min(bytes.size, totalLen.coerceAtLeast(bytes.size))
        while (pos + 8 <= limit) {
            val chunkLen = header.getInt(pos)
            val chunkType = header.getInt(pos + 4)
            pos += 8
            if (chunkLen < 0 || pos + chunkLen > bytes.size) break
            when (chunkType) {
                GLB_CHUNK_JSON -> if (jsonBytes == null) {
                    jsonBytes = bytes.copyOfRange(pos, pos + chunkLen)
                }
                GLB_CHUNK_BIN -> if (binChunk == null) {
                    binChunk = bytes.copyOfRange(pos, pos + chunkLen)
                }
            }
            pos += chunkLen
        }

        val jsonStr = jsonBytes?.toString(Charsets.UTF_8)
            ?: throw IllegalArgumentException("GLB missing JSON chunk.")
        return parseGltf(JSONObject(jsonStr), binChunk, bundle)
    }

    private fun parseGltf(root: JSONObject, binChunk: ByteArray?, bundle: ImportBundle): RawMeshBuilder {
        require(root.getJSONObject("asset").getString("version").startsWith("2.")) { "Expected glTF 2.x" }
        val meshesArr = root.optJSONArray("meshes")
            ?: throw IllegalArgumentException("GLB contains no meshes.")

        // Resolve buffer 0 (either BIN chunk or embedded base64 data URI)
        val buffers = resolveGltfBuffers(root.optJSONArray("buffers"), binChunk, bundle)
        val bufferViews = root.optJSONArray("bufferViews")
        val accessors = root.optJSONArray("accessors")
            ?: throw IllegalArgumentException("GLB contains no geometry accessors.")

        val builder = RawMeshBuilder()
        val nodes = root.optJSONArray("nodes")
        val images = mutableMapOf<Int, ByteArray>()
        fun material(index: Int): SurfaceMaterial {
            val pbr = root.optJSONArray("materials")?.optJSONObject(index)?.optJSONObject("pbrMetallicRoughness")
            val color = pbr?.optJSONArray("baseColorFactor")?.let {
                Vec3(it.getDouble(0).toFloat(), it.getDouble(1).toFloat(), it.getDouble(2).toFloat())
            } ?: Vec3(1f, 1f, 1f)
            val texture = pbr?.optJSONObject("baseColorTexture") ?: return SurfaceMaterial(color)
            val source = root.getJSONArray("textures").getJSONObject(texture.getInt("index")).getInt("source")
            val data = images.getOrPut(source) {
                val image = root.getJSONArray("images").getJSONObject(source)
                val uri = image.optString("uri")
                when {
                    uri.startsWith("data:") -> Base64.getMimeDecoder().decode(uri.substringAfter(";base64,"))
                    uri.isNotEmpty() -> bundle.resource(uri)
                    else -> {
                        val view = requireNotNull(bufferViews).getJSONObject(image.getInt("bufferView"))
                        val start = view.optInt("byteOffset")
                        buffers[view.getInt("buffer")].copyOfRange(start, start + view.getInt("byteLength"))
                    }
                }
            }
            return SurfaceMaterial(color, data)
        }
        val skinsArr = root.optJSONArray("skins")

        if (nodes != null && nodes.length() > 0) {
            val nodeCount = nodes.length()
            val nodeWorldMats = Array(nodeCount) { Math3D.identity() }
            val sceneIdx = root.optInt("scene", 0)
            val scenes = root.optJSONArray("scenes")
            val rootNodes = scenes?.optJSONObject(sceneIdx)?.optJSONArray("nodes")
            val visitedMats = BooleanArray(nodeCount)

            fun computeWorldMats(nodeIdx: Int, parentMat: FloatArray) {
                if (nodeIdx !in 0 until nodeCount || visitedMats[nodeIdx]) return
                visitedMats[nodeIdx] = true
                val node = nodes.getJSONObject(nodeIdx)
                val localMat = gltfNodeMatrix(node)
                val worldMat = FloatArray(16)
                Matrix.multiplyMM(worldMat, 0, parentMat, 0, localMat, 0)
                nodeWorldMats[nodeIdx] = worldMat
                val children = node.optJSONArray("children") ?: return
                for (c in 0 until children.length()) {
                    computeWorldMats(children.getInt(c), worldMat)
                }
            }

            val identity = Math3D.identity()
            if (rootNodes != null && rootNodes.length() > 0) {
                for (i in 0 until rootNodes.length()) {
                    computeWorldMats(rootNodes.getInt(i), identity)
                }
            } else {
                val isChild = BooleanArray(nodeCount)
                for (i in 0 until nodeCount) {
                    val children = nodes.getJSONObject(i).optJSONArray("children") ?: continue
                    for (c in 0 until children.length()) {
                        val cid = children.getInt(c)
                        if (cid in isChild.indices) isChild[cid] = true
                    }
                }
                for (i in 0 until nodeCount) {
                    if (!isChild[i]) computeWorldMats(i, identity)
                }
            }
            for (i in 0 until nodeCount) {
                if (!visitedMats[i]) computeWorldMats(i, identity)
            }

            // Extract embedded GLTF skins / joint hierarchy if present
            val skinJointMaps = HashMap<Int, IntArray>()
            if (skinsArr != null && skinsArr.length() > 0) {
                for (sIdx in 0 until skinsArr.length()) {
                    val skinObj = skinsArr.optJSONObject(sIdx) ?: continue
                    val jointsArr = skinObj.optJSONArray("joints") ?: continue
                    val map = IntArray(jointsArr.length()) { -1 }
                    for (jLocal in 0 until jointsArr.length()) {
                        val nIdx = jointsArr.getInt(jLocal)
                        if (nIdx in 0 until nodeCount) {
                            val jNode = nodes.getJSONObject(nIdx)
                            val jName = jNode.optString("name", "Joint_$nIdx").ifBlank { "Joint_$nIdx" }
                            val wm = nodeWorldMats[nIdx]
                            val globalIdx = builder.embeddedJoints.size
                            builder.embeddedJoints.add(
                                EmbeddedJoint(
                                    name = jName,
                                    position = Vec3(wm[12], wm[13], wm[14])
                                )
                            )
                            map[jLocal] = globalIdx
                        }
                    }
                    skinJointMaps[sIdx] = map
                }
            }

            val visitedDraw = BooleanArray(nodeCount)
            fun traverseDraw(nodeIdx: Int) {
                if (nodeIdx !in 0 until nodeCount || visitedDraw[nodeIdx]) return
                visitedDraw[nodeIdx] = true
                val node = nodes.getJSONObject(nodeIdx)
                if (node.has("mesh")) {
                    val meshIdx = node.getInt("mesh")
                    val skinIdx = node.optInt("skin", -1)
                    if (meshIdx in 0 until meshesArr.length()) {
                        appendGltfMesh(
                            mesh = meshesArr.getJSONObject(meshIdx),
                            worldMat = nodeWorldMats[nodeIdx],
                            accessors = accessors,
                            bufferViews = bufferViews,
                            buffers = buffers,
                            skinJointMap = skinJointMaps[skinIdx],
                            material = ::material,
                            out = builder
                        )
                    }
                }
                val children = node.optJSONArray("children") ?: return
                for (c in 0 until children.length()) {
                    traverseDraw(children.getInt(c))
                }
            }

            if (rootNodes != null && rootNodes.length() > 0) {
                for (i in 0 until rootNodes.length()) {
                    traverseDraw(rootNodes.getInt(i))
                }
            } else {
                for (i in 0 until nodeCount) {
                    traverseDraw(i)
                }
            }
        }

        // Fallback if nodes yielded nothing
        if (builder.vertexCount == 0) {
            val identity = Math3D.identity()
            for (m in 0 until meshesArr.length()) {
                appendGltfMesh(
                    mesh = meshesArr.getJSONObject(m),
                    worldMat = identity,
                    accessors = accessors,
                    bufferViews = bufferViews,
                    buffers = buffers,
                    skinJointMap = null,
                    material = ::material,
                    out = builder
                )
            }
        }

        return builder
    }

    private fun resolveGltfBuffers(buffersArr: JSONArray?, binChunk: ByteArray?, bundle: ImportBundle): List<ByteArray> {
        val result = ArrayList<ByteArray>()
        if (buffersArr == null || buffersArr.length() == 0) {
            if (binChunk != null) result.add(binChunk)
            return result
        }
        for (i in 0 until buffersArr.length()) {
            val obj = buffersArr.getJSONObject(i)
            val uri = obj.optString("uri", "")
            val bytes = when {
                uri.isEmpty() && i == 0 && binChunk != null -> binChunk
                uri.startsWith("data:") && uri.contains(";base64,") -> {
                    val b64 = uri.substringAfter(";base64,")
                    Base64.getMimeDecoder().decode(b64)
                }
                else -> bundle.resource(uri)
            }
            require(bytes.size >= obj.getInt("byteLength")) { "Truncated glTF buffer $i" }
            result.add(bytes)
        }
        return result
    }

    private fun gltfNodeMatrix(node: JSONObject): FloatArray {
        val matArr = node.optJSONArray("matrix")
        if (matArr != null && matArr.length() == 16) {
            return FloatArray(16) { idx -> matArr.getDouble(idx).toFloat() }
        }
        val t = node.optJSONArray("translation")
        val r = node.optJSONArray("rotation")
        val s = node.optJSONArray("scale")

        val tx = t?.optDouble(0, 0.0)?.toFloat() ?: 0f
        val ty = t?.optDouble(1, 0.0)?.toFloat() ?: 0f
        val tz = t?.optDouble(2, 0.0)?.toFloat() ?: 0f

        val qx = r?.optDouble(0, 0.0)?.toFloat() ?: 0f
        val qy = r?.optDouble(1, 0.0)?.toFloat() ?: 0f
        val qz = r?.optDouble(2, 0.0)?.toFloat() ?: 0f
        val qw = r?.optDouble(3, 1.0)?.toFloat() ?: 1f

        val sx = s?.optDouble(0, 1.0)?.toFloat() ?: 1f
        val sy = s?.optDouble(1, 1.0)?.toFloat() ?: 1f
        val sz = s?.optDouble(2, 1.0)?.toFloat() ?: 1f

        // Column-major TRS matrix: T * R(quat) * S
        val qLen = sqrt(qx * qx + qy * qy + qz * qz + qw * qw).coerceAtLeast(1e-6f)
        val x = qx / qLen
        val y = qy / qLen
        val z = qz / qLen
        val w = qw / qLen

        val xx = x * x; val yy = y * y; val zz = z * z
        val xy = x * y; val xz = x * z; val yz = y * z
        val wx = w * x; val wy = w * y; val wz = w * z

        val m = FloatArray(16)
        m[0] = (1f - 2f * (yy + zz)) * sx
        m[1] = (2f * (xy + wz)) * sx
        m[2] = (2f * (xz - wy)) * sx
        m[3] = 0f

        m[4] = (2f * (xy - wz)) * sy
        m[5] = (1f - 2f * (xx + zz)) * sy
        m[6] = (2f * (yz + wx)) * sy
        m[7] = 0f

        m[8] = (2f * (xz + wy)) * sz
        m[9] = (2f * (yz - wx)) * sz
        m[10] = (1f - 2f * (xx + yy)) * sz
        m[11] = 0f

        m[12] = tx
        m[13] = ty
        m[14] = tz
        m[15] = 1f
        return m
    }

    private fun appendGltfMesh(
        mesh: JSONObject,
        worldMat: FloatArray,
        accessors: JSONArray,
        bufferViews: JSONArray?,
        buffers: List<ByteArray>,
        skinJointMap: IntArray?,
        material: (Int) -> SurfaceMaterial,
        out: RawMeshBuilder
    ) {
        val primitives = mesh.optJSONArray("primitives") ?: return
        val normalMat = FloatArray(16)
        val invMat = FloatArray(16)
        val hasNormalMat = Matrix.invertM(invMat, 0, worldMat, 0)
        if (hasNormalMat) {
            Matrix.transposeM(normalMat, 0, invMat, 0)
        } else {
            System.arraycopy(Math3D.identity(), 0, normalMat, 0, 16)
        }

        for (p in 0 until primitives.length()) {
            val prim = primitives.getJSONObject(p)
            val extensions = prim.optJSONObject("extensions")
            if (extensions != null && extensions.has("KHR_draco_mesh_compression")) {
                throw IllegalArgumentException("Draco-compressed GLB meshes are not supported. Export without Draco compression.")
            }

            val mode = prim.optInt("mode", 4) // 4 = TRIANGLES
            if (mode !in 4..6) continue // skip points/lines primitives

            val attrs = prim.optJSONObject("attributes") ?: continue
            if (!attrs.has("POSITION")) continue

            val posAccessorIdx = attrs.getInt("POSITION")
            val positions = readGltfVector(posAccessorIdx, accessors, bufferViews, buffers) ?: continue
            val vertCount = positions.size / 3
            if (vertCount == 0) continue

            val normals = if (attrs.has("NORMAL")) {
                readGltfVector(attrs.getInt("NORMAL"), accessors, bufferViews, buffers)
            } else null

            val jointIds = if (skinJointMap != null && attrs.has("JOINTS_0")) {
                readGltfVec4IntAccessor(attrs.getInt("JOINTS_0"), accessors, bufferViews, buffers)
            } else null

            val jointWeights = if (skinJointMap != null && attrs.has("WEIGHTS_0")) {
                readGltfVec4FloatAccessor(attrs.getInt("WEIGHTS_0"), accessors, bufferViews, buffers)
            } else null

            val hasPrimSkin = skinJointMap != null &&
                jointIds != null && jointWeights != null &&
                jointIds.size >= vertCount * 4 && jointWeights.size >= vertCount * 4
            if (hasPrimSkin) {
                out.hasRawSkinData = true
            }

            val rawIndices: IntArray = if (prim.has("indices")) {
                readGltfIndicesAccessor(prim.getInt("indices"), accessors, bufferViews, buffers) ?: continue
            } else {
                IntArray(vertCount) { it }
            }

            val triIndices = convertGltfPrimitiveToTriangles(rawIndices, mode)
            if (triIndices.size < 3) continue

            // Transform vertices into world space
            val worldPos = FloatArray(positions.size)
            for (v in 0 until vertCount) {
                val i3 = v * 3
                val px = positions[i3]
                val py = positions[i3 + 1]
                val pz = positions[i3 + 2]
                worldPos[i3] = worldMat[0] * px + worldMat[4] * py + worldMat[8] * pz + worldMat[12]
                worldPos[i3 + 1] = worldMat[1] * px + worldMat[5] * py + worldMat[9] * pz + worldMat[13]
                worldPos[i3 + 2] = worldMat[2] * px + worldMat[6] * py + worldMat[10] * pz + worldMat[14]
            }

            val worldNorm = if (normals != null && normals.size >= positions.size) {
                FloatArray(positions.size).also { outN ->
                    for (v in 0 until vertCount) {
                        val i3 = v * 3
                        val nx = normals[i3]
                        val ny = normals[i3 + 1]
                        val nz = normals[i3 + 2]
                        val tx = normalMat[0] * nx + normalMat[4] * ny + normalMat[8] * nz
                        val ty = normalMat[1] * nx + normalMat[5] * ny + normalMat[9] * nz
                        val tz = normalMat[2] * nx + normalMat[6] * ny + normalMat[10] * nz
                        val l = sqrt(tx * tx + ty * ty + tz * tz).coerceAtLeast(1e-6f)
                        outN[i3] = tx / l
                        outN[i3 + 1] = ty / l
                        outN[i3 + 2] = tz / l
                    }
                }
            } else {
                computeSmoothNormals(worldPos, triIndices)
            }

            val uv = attrs.optInt("TEXCOORD_0", -1).takeIf { it >= 0 }?.let {
                readGltfVector(it, accessors, bufferViews, buffers, 2)
            }
            out.material(material(prim.optInt("material", -1)))
            val baseVertex = out.vertexCount
            for (v in 0 until vertCount) {
                val i3 = v * 3
                out.nextU = uv?.getOrNull(2 * v) ?: 0f
                out.nextV = uv?.getOrNull(2 * v + 1) ?: 0f
                if (hasPrimSkin) {
                    val i4 = v * 4
                    val map = skinJointMap!!
                    val j0 = map.getOrNull(jointIds!![i4]) ?: 0
                    val j1 = map.getOrNull(jointIds[i4 + 1]) ?: 0
                    val j2 = map.getOrNull(jointIds[i4 + 2]) ?: 0
                    val j3 = map.getOrNull(jointIds[i4 + 3]) ?: 0
                    out.addVertex(
                        worldPos[i3], worldPos[i3 + 1], worldPos[i3 + 2],
                        worldNorm[i3], worldNorm[i3 + 1], worldNorm[i3 + 2],
                        j0.coerceAtLeast(0), j1.coerceAtLeast(0), j2.coerceAtLeast(0), j3.coerceAtLeast(0),
                        jointWeights!![i4], jointWeights[i4 + 1], jointWeights[i4 + 2], jointWeights[i4 + 3]
                    )
                } else {
                    out.addVertex(
                        worldPos[i3], worldPos[i3 + 1], worldPos[i3 + 2],
                        worldNorm[i3], worldNorm[i3 + 1], worldNorm[i3 + 2]
                    )
                }
            }
            var t = 0
            while (t + 2 < triIndices.size) {
                val a = triIndices[t]
                val b = triIndices[t + 1]
                val c = triIndices[t + 2]
                if (a in 0 until vertCount && b in 0 until vertCount && c in 0 until vertCount) {
                    out.addTriangle(baseVertex + a, baseVertex + b, baseVertex + c)
                }
                t += 3
            }
        }
    }

    private fun readGltfVec4IntAccessor(
        accessorIdx: Int,
        accessors: JSONArray,
        bufferViews: JSONArray?,
        buffers: List<ByteArray>
    ): IntArray? {
        if (accessorIdx !in 0 until accessors.length() || bufferViews == null) return null
        val acc = accessors.getJSONObject(accessorIdx)
        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx !in 0 until bufferViews.length()) return null
        val bv = bufferViews.getJSONObject(bvIdx)
        val bufIdx = bv.optInt("buffer", 0)
        val buf = buffers.getOrNull(bufIdx) ?: return null

        val count = acc.optInt("count", 0).also { require(it in 0..1_500_000) }
        val compType = acc.optInt("componentType", 5121)
        val accOffset = acc.optInt("byteOffset", 0)
        val bvOffset = bv.optInt("byteOffset", 0)
        val compSize = gltfComponentSize(compType)
        val stride = bv.optInt("byteStride", 0).let { if (it > 0) it else compSize * 4 }

        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val out = IntArray(count * 4)
        val base = bvOffset + accOffset
        for (i in 0 until count) {
            val off = base + i * stride
            if (off + compSize * 4 > buf.size) break
            for (k in 0..3) {
                val kOff = off + k * compSize
                out[i * 4 + k] = when (compType) {
                    5121 -> bb.get(kOff).toInt() and 0xFF
                    5123 -> bb.getShort(kOff).toInt() and 0xFFFF
                    5125 -> bb.getInt(kOff)
                    5122 -> bb.getShort(kOff).toInt()
                    5120 -> bb.get(kOff).toInt()
                    else -> 0
                }
            }
        }
        return out
    }

    private fun readGltfVec4FloatAccessor(
        accessorIdx: Int,
        accessors: JSONArray,
        bufferViews: JSONArray?,
        buffers: List<ByteArray>
    ): FloatArray? {
        if (accessorIdx !in 0 until accessors.length() || bufferViews == null) return null
        val acc = accessors.getJSONObject(accessorIdx)
        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx !in 0 until bufferViews.length()) return null
        val bv = bufferViews.getJSONObject(bvIdx)
        val bufIdx = bv.optInt("buffer", 0)
        val buf = buffers.getOrNull(bufIdx) ?: return null

        val count = acc.optInt("count", 0).also { require(it in 0..1_500_000) }
        val compType = acc.optInt("componentType", 5126)
        val accOffset = acc.optInt("byteOffset", 0)
        val bvOffset = bv.optInt("byteOffset", 0)
        val compSize = gltfComponentSize(compType)
        val stride = bv.optInt("byteStride", 0).let { if (it > 0) it else compSize * 4 }
        val normalized = acc.optBoolean("normalized", compType != 5126)

        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(count * 4)
        val base = bvOffset + accOffset
        for (i in 0 until count) {
            val off = base + i * stride
            if (off + compSize * 4 > buf.size) break
            for (k in 0..3) {
                out[i * 4 + k] = readGltfScalar(bb, off + k * compSize, compType, normalized)
            }
        }
        return out
    }

    private fun readGltfVector(
        accessorIdx: Int,
        accessors: JSONArray,
        bufferViews: JSONArray?,
        buffers: List<ByteArray>,
        components: Int = 3
    ): FloatArray? {
        if (accessorIdx !in 0 until accessors.length() || bufferViews == null) return null
        val acc = accessors.getJSONObject(accessorIdx)
        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx !in 0 until bufferViews.length()) return null
        val bv = bufferViews.getJSONObject(bvIdx)
        val bufIdx = bv.optInt("buffer", 0)
        val buf = buffers.getOrNull(bufIdx) ?: return null

        val count = acc.optInt("count", 0).also { require(it in 0..1_500_000) }
        val compType = acc.optInt("componentType", 5126)
        val accOffset = acc.optInt("byteOffset", 0)
        val bvOffset = bv.optInt("byteOffset", 0)
        val compSize = gltfComponentSize(compType)
        val stride = bv.optInt("byteStride", 0).let { if (it > 0) it else compSize * components }
        val normalized = acc.optBoolean("normalized", false)

        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val out = FloatArray(count * components)
        val base = bvOffset + accOffset
        for (i in 0 until count) {
            val off = base + i * stride
            if (off + compSize * components > buf.size) break
            out[i * components] = readGltfScalar(bb, off, compType, normalized)
            out[i * components + 1] = readGltfScalar(bb, off + compSize, compType, normalized)
            if (components == 3) out[i * components + 2] = readGltfScalar(bb, off + compSize * 2, compType, normalized)
        }
        return out
    }

    private fun readGltfIndicesAccessor(
        accessorIdx: Int,
        accessors: JSONArray,
        bufferViews: JSONArray?,
        buffers: List<ByteArray>
    ): IntArray? {
        if (accessorIdx !in 0 until accessors.length() || bufferViews == null) return null
        val acc = accessors.getJSONObject(accessorIdx)
        val bvIdx = acc.optInt("bufferView", -1)
        if (bvIdx !in 0 until bufferViews.length()) return null
        val bv = bufferViews.getJSONObject(bvIdx)
        val bufIdx = bv.optInt("buffer", 0)
        val buf = buffers.getOrNull(bufIdx) ?: return null

        val count = acc.optInt("count", 0).also { require(it in 0..1_500_000) }
        val compType = acc.optInt("componentType", 5123)
        val accOffset = acc.optInt("byteOffset", 0)
        val bvOffset = bv.optInt("byteOffset", 0)
        val compSize = gltfComponentSize(compType)
        val stride = bv.optInt("byteStride", 0).let { if (it > 0) it else compSize }

        val bb = ByteBuffer.wrap(buf).order(ByteOrder.LITTLE_ENDIAN)
        val out = IntArray(count)
        val base = bvOffset + accOffset
        for (i in 0 until count) {
            val off = base + i * stride
            if (off + compSize > buf.size) break
            out[i] = when (compType) {
                5121 -> bb.get(off).toInt() and 0xFF
                5123 -> bb.getShort(off).toInt() and 0xFFFF
                5125 -> bb.getInt(off)
                5122 -> bb.getShort(off).toInt()
                5120 -> bb.get(off).toInt()
                else -> 0
            }
        }
        return out
    }

    private fun gltfComponentSize(compType: Int): Int = when (compType) {
        5120, 5121 -> 1
        5122, 5123 -> 2
        5125, 5126 -> 4
        else -> 4
    }

    private fun readGltfScalar(bb: ByteBuffer, offset: Int, compType: Int, normalized: Boolean): Float = when (compType) {
        5126 -> bb.getFloat(offset)
        5122 -> {
            val v = bb.getShort(offset).toFloat()
            if (normalized) max(v / 32767f, -1f) else v
        }
        5123 -> {
            val v = (bb.getShort(offset).toInt() and 0xFFFF).toFloat()
            if (normalized) v / 65535f else v
        }
        5120 -> {
            val v = bb.get(offset).toFloat()
            if (normalized) max(v / 127f, -1f) else v
        }
        5121 -> {
            val v = (bb.get(offset).toInt() and 0xFF).toFloat()
            if (normalized) v / 255f else v
        }
        else -> 0f
    }

    private fun convertGltfPrimitiveToTriangles(indices: IntArray, mode: Int): IntArray = when (mode) {
        4 -> indices
        5 -> { // TRIANGLE_STRIP
            val tris = IntList()
            for (i in 0 until indices.size - 2) {
                val a = indices[i]
                val b = indices[i + 1]
                val c = indices[i + 2]
                if (a == b || b == c || a == c) continue
                if (i % 2 == 0) {
                    tris.add(a); tris.add(b); tris.add(c)
                } else {
                    tris.add(a); tris.add(c); tris.add(b)
                }
            }
            tris.toIntArray()
        }
        6 -> { // TRIANGLE_FAN
            val tris = IntList()
            if (indices.isNotEmpty()) {
                val root = indices[0]
                for (i in 1 until indices.size - 1) {
                    tris.add(root); tris.add(indices[i]); tris.add(indices[i + 1])
                }
            }
            tris.toIntArray()
        }
        else -> IntArray(0)
    }

    // -------------------------------------------------------------------------
    // Binary FBX (7.x) Parser
    // -------------------------------------------------------------------------

    private data class FbxNode(
        val name: String,
        val properties: List<Any>,
        val children: List<FbxNode>
    ) {
        fun child(name: String): FbxNode? = children.firstOrNull { it.name == name }
    }

    private class FbxBinaryReader(bytes: ByteArray) {
        private val bb = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        private val size = bytes.size
        private val version: Int
        private val is64Bit: Boolean

        init {
            bb.position(23) // skip 21-byte magic + 2 unknown bytes
            version = bb.int
            is64Bit = version >= 7500
        }

        fun readRootNodes(): List<FbxNode> {
            val roots = ArrayList<FbxNode>()
            while (bb.position() < size) {
                val node = readNode() ?: break
                roots.add(node)
            }
            return roots
        }

        private fun readOffset(): Long = if (is64Bit) bb.long else (bb.int.toLong() and 0xFFFFFFFFL)

        private fun readNode(): FbxNode? {
            val headerSize = if (is64Bit) 25 else 13
            if (bb.position() + headerSize > size) return null

            val endOffset = readOffset()
            val numProperties = readOffset().toInt()
            val propListLen = readOffset()
            val nameLen = bb.get().toInt() and 0xFF

            if (endOffset == 0L && numProperties == 0 && propListLen == 0L && nameLen == 0) {
                return null
            }

            val nameBytes = ByteArray(nameLen)
            bb.get(nameBytes)
            val name = String(nameBytes, Charsets.UTF_8)

            val props = ArrayList<Any>(numProperties.coerceAtLeast(0))
            val propEnd = (bb.position() + propListLen).toInt().coerceAtMost(size)
            for (i in 0 until numProperties) {
                if (bb.position() >= propEnd) break
                props.add(readProperty())
            }
            bb.position(propEnd)

            val children = ArrayList<FbxNode>()
            val endPos = endOffset.toInt().coerceAtMost(size)
            val sentinelSize = if (is64Bit) 25 else 13
            while (bb.position() + sentinelSize <= endPos) {
                val child = readNode() ?: break
                children.add(child)
            }
            if (endPos > bb.position()) {
                bb.position(endPos)
            }
            return FbxNode(name, props, children)
        }

        private fun readProperty(): Any {
            val type = bb.get().toInt().toChar()
            return when (type) {
                'Y' -> bb.short.toInt()
                'C' -> bb.get() != 0.toByte()
                'I' -> bb.int
                'F' -> bb.float
                'D' -> bb.double
                'L' -> bb.long
                'S', 'R' -> {
                    val len = bb.int.coerceAtLeast(0).coerceAtMost(size - bb.position())
                    val arr = ByteArray(len)
                    bb.get(arr)
                    if (type == 'S') String(arr, Charsets.UTF_8) else arr
                }
                'f', 'd', 'i', 'l', 'b' -> readArrayProperty(type)
                else -> Unit
            }
        }

        private fun readArrayProperty(elemType: Char): Any {
            val arrayLen = bb.int.coerceAtLeast(0)
            val encoding = bb.int
            val compressedLen = bb.int.coerceAtLeast(0).coerceAtMost(size - bb.position())
            val elemSize = when (elemType) {
                'd', 'l' -> 8
                'f', 'i' -> 4
                'b' -> 1
                else -> 4
            }
            val rawBytes: ByteArray = if (encoding == 1) {
                val comp = ByteArray(compressedLen)
                bb.get(comp)
                inflateZlib(comp, arrayLen * elemSize)
            } else {
                val expected = (arrayLen * elemSize).coerceAtMost(size - bb.position())
                ByteArray(expected).also { bb.get(it) }
            }
            val dataBb = ByteBuffer.wrap(rawBytes).order(ByteOrder.LITTLE_ENDIAN)
            return when (elemType) {
                'd' -> DoubleArray(min(arrayLen, rawBytes.size / 8)) { dataBb.double }
                'f' -> FloatArray(min(arrayLen, rawBytes.size / 4)) { dataBb.float }
                'i' -> IntArray(min(arrayLen, rawBytes.size / 4)) { dataBb.int }
                'l' -> LongArray(min(arrayLen, rawBytes.size / 8)) { dataBb.long }
                'b' -> rawBytes
                else -> Unit
            }
        }

        private fun inflateZlib(compressed: ByteArray, expectedBytes: Int): ByteArray {
            val inflater = Inflater()
            return try {
                inflater.setInput(compressed)
                val out = ByteArrayOutputStream(expectedBytes.coerceIn(64, 8 * 1024 * 1024))
                val buf = ByteArray(16 * 1024)
                while (!inflater.finished()) {
                    val n = inflater.inflate(buf)
                    if (n == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                    } else {
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray()
            } finally {
                inflater.end()
            }
        }
    }

    private data class FbxGeometryData(
        val id: Long,
        val vertices: FloatArray,
        val polyIndices: IntArray,
        val normals: FloatArray?,
        val normalIndices: IntArray?,
        val normalMapping: String,
        val normalRef: String,
        val uv: FloatArray?, val uvIndices: IntArray?
    )

    private data class FbxClusterData(
        val id: Long,
        val indexes: IntArray,
        val weights: FloatArray
    )

    private fun parseBinaryFbx(bytes: ByteArray, bundle: ImportBundle): RawMeshBuilder {
        val reader = FbxBinaryReader(bytes)
        val roots = reader.readRootNodes()
        val objectsNode = roots.firstOrNull { it.name == "Objects" }
            ?: throw IllegalArgumentException("FBX file contains no Objects block.")

        val geometries = HashMap<Long, FbxGeometryData>()
        val modelTransforms = HashMap<Long, FloatArray>()
        val modelNames = HashMap<Long, String>()
        val limbModelIds = ArrayList<Long>()
        val clusters = HashMap<Long, FbxClusterData>()
        val skinIds = HashSet<Long>()
        val geomToModel = HashMap<Long, Long>()
        val modelToParent = HashMap<Long, Long>()
        val skinToGeom = HashMap<Long, Long>()
        val clusterToSkin = HashMap<Long, Long>()
        val clusterToBoneModel = HashMap<Long, Long>()

        for (child in objectsNode.children) {
            when (child.name) {
                "Geometry" -> {
                    val subType = child.properties.getOrNull(2) as? String ?: ""
                    if (subType != "Mesh") continue
                    val id = (child.properties.getOrNull(0) as? Number)?.toLong() ?: continue
                    val verts = extractFbxFloatArray(child.child("Vertices")) ?: continue
                    val polyIdx = extractFbxIntArray(child.child("PolygonVertexIndex")) ?: continue

                    val layerNormal = child.child("LayerElementNormal")
                    val mapping = (layerNormal?.child("MappingInformationType")?.properties?.firstOrNull() as? String)
                        ?: "ByPolygonVertex"
                    val refType = (layerNormal?.child("ReferenceInformationType")?.properties?.firstOrNull() as? String)
                        ?: "Direct"
                    val normals = extractFbxFloatArray(layerNormal?.child("Normals"))
                    val normalIndices = extractFbxIntArray(layerNormal?.child("NormalsIndex"))

                    geometries[id] = FbxGeometryData(
                        id = id,
                        vertices = verts,
                        polyIndices = polyIdx,
                        normals = normals,
                        normalIndices = normalIndices,
                        normalMapping = mapping,
                        normalRef = refType,
                        uv = extractFbxFloatArray(child.child("LayerElementUV")?.child("UV")),
                        uvIndices = extractFbxIntArray(child.child("LayerElementUV")?.child("UVIndex"))
                    )
                }
                "Model" -> {
                    val id = (child.properties.getOrNull(0) as? Number)?.toLong() ?: continue
                    val rawName = (child.properties.getOrNull(1) as? String ?: "").substringBefore('\u0000')
                    val cleanModelName = rawName.removePrefix("Model::").ifBlank { "Joint_$id" }
                    val subType = child.properties.getOrNull(2) as? String ?: ""
                    modelTransforms[id] = parseFbxModelTransform(child)
                    modelNames[id] = cleanModelName
                    if (subType.equals("LimbNode", ignoreCase = true) ||
                        subType.equals("Limb", ignoreCase = true) ||
                        subType.equals("Root", ignoreCase = true)
                    ) {
                        limbModelIds.add(id)
                    }
                }
                "Deformer" -> {
                    val id = (child.properties.getOrNull(0) as? Number)?.toLong() ?: continue
                    val subType = child.properties.getOrNull(2) as? String ?: ""
                    if (subType.equals("Skin", ignoreCase = true)) {
                        skinIds.add(id)
                    } else if (subType.equals("Cluster", ignoreCase = true)) {
                        val idxArr = extractFbxIntArray(child.child("Indexes")) ?: IntArray(0)
                        val wtArr = extractFbxFloatArray(child.child("Weights")) ?: FloatArray(0)
                        clusters[id] = FbxClusterData(id = id, indexes = idxArr, weights = wtArr)
                    }
                }
            }
        }

        val connectionsNode = roots.firstOrNull { it.name == "Connections" }
        if (connectionsNode != null) {
            for (c in connectionsNode.children) {
                if (c.name != "C") continue
                val kind = c.properties.getOrNull(0) as? String ?: continue
                if (kind != "OO") continue
                val childId = (c.properties.getOrNull(1) as? Number)?.toLong() ?: continue
                val parentId = (c.properties.getOrNull(2) as? Number)?.toLong() ?: continue
                when {
                    geometries.containsKey(childId) && modelTransforms.containsKey(parentId) -> {
                        geomToModel[childId] = parentId
                    }
                    modelTransforms.containsKey(childId) && modelTransforms.containsKey(parentId) -> {
                        modelToParent[childId] = parentId
                    }
                    skinIds.contains(childId) && geometries.containsKey(parentId) -> {
                        skinToGeom[childId] = parentId
                    }
                    clusters.containsKey(childId) && skinIds.contains(parentId) -> {
                        clusterToSkin[childId] = parentId
                    }
                    modelTransforms.containsKey(childId) && clusters.containsKey(parentId) -> {
                        clusterToBoneModel[parentId] = childId
                    }
                }
            }
        }

        // Convert FBX coordinate system if GlobalSettings UpAxis != Y
        val upAxis = extractFbxIntSetting(roots, "UpAxis", 1)
        val rootAxisFix = if (upAxis == 2) {
            Math3D.rotateEulerDeg(Math3D.identity(), -90f, 0f, 0f)
        } else {
            Math3D.identity()
        }

        fun resolveModelWorldMatrix(modelId: Long?, depth: Int = 0): FloatArray {
            if (modelId == null || depth > 32) return rootAxisFix
            val local = modelTransforms[modelId] ?: Math3D.identity()
            val parentWorld = resolveModelWorldMatrix(modelToParent[modelId], depth + 1)
            val out = FloatArray(16)
            Matrix.multiplyMM(out, 0, parentWorld, 0, local, 0)
            return out
        }

        val builder = RawMeshBuilder()

        // Register embedded FBX joints in order (limb nodes + any model driving a cluster)
        val boneIdToJointIdx = HashMap<Long, Int>()
        val allBoneIds = LinkedHashSet<Long>().apply {
            addAll(limbModelIds)
            addAll(clusterToBoneModel.values)
        }
        for (boneId in allBoneIds) {
            val wm = resolveModelWorldMatrix(boneId)
            val jIdx = builder.embeddedJoints.size
            builder.embeddedJoints.add(
                EmbeddedJoint(
                    name = modelNames[boneId] ?: "Joint_$boneId",
                    position = Vec3(wm[12], wm[13], wm[14])
                )
            )
            boneIdToJointIdx[boneId] = jIdx
        }

        // Map geometryId -> control-vertex influences
        val geomInfluences = HashMap<Long, HashMap<Int, MutableList<Pair<Int, Float>>>>()
        for ((clusterId, cluster) in clusters) {
            val skinId = clusterToSkin[clusterId] ?: continue
            val geomId = skinToGeom[skinId] ?: continue
            val boneModelId = clusterToBoneModel[clusterId] ?: continue
            val jointIdx = boneIdToJointIdx[boneModelId] ?: continue
            if (cluster.indexes.isEmpty() || cluster.weights.isEmpty()) continue
            builder.hasRawSkinData = true
            val vMap = geomInfluences.getOrPut(geomId) { HashMap() }
            val pairCount = min(cluster.indexes.size, cluster.weights.size)
            for (k in 0 until pairCount) {
                val ctrlV = cluster.indexes[k]
                val w = cluster.weights[k]
                if (w > 1e-4f) {
                    vMap.getOrPut(ctrlV) { ArrayList(4) }.add(jointIdx to w)
                }
            }
        }

        val texture = objectsNode.children.firstOrNull { it.name == "Texture" }
        val relative = texture?.child("RelativeFilename")?.properties?.firstOrNull() as? String
        applyFbxTexture(builder, bundle, relative)
        for ((geomId, geom) in geometries) {
            val worldMat = resolveModelWorldMatrix(geomToModel[geomId])
            appendFbxMesh(
                positions = geom.vertices,
                polyIndices = geom.polyIndices,
                normals = geom.normals,
                normalIndices = geom.normalIndices,
                normalMapping = geom.normalMapping,
                normalRef = geom.normalRef,
                uv = geom.uv, uvIndices = geom.uvIndices,
                worldMat = worldMat,
                ctrlVertInfluences = geomInfluences[geomId],
                out = builder
            )
        }
        return builder
    }

    private fun extractFbxIntSetting(roots: List<FbxNode>, propName: String, defaultVal: Int): Int {
        val gs = roots.firstOrNull { it.name == "GlobalSettings" } ?: return defaultVal
        val props = gs.child("Properties70") ?: return defaultVal
        for (p in props.children) {
            if (p.name == "P" && p.properties.getOrNull(0) == propName) {
                return (p.properties.getOrNull(4) as? Number)?.toInt() ?: defaultVal
            }
        }
        return defaultVal
    }

    private fun parseFbxModelTransform(modelNode: FbxNode): FloatArray {
        val props = modelNode.child("Properties70") ?: return Math3D.identity()
        var tx = 0f; var ty = 0f; var tz = 0f
        var rx = 0f; var ry = 0f; var rz = 0f
        var sx = 1f; var sy = 1f; var sz = 1f
        for (p in props.children) {
            if (p.name != "P") continue
            val key = p.properties.getOrNull(0) as? String ?: continue
            val x = (p.properties.getOrNull(4) as? Number)?.toFloat() ?: continue
            val y = (p.properties.getOrNull(5) as? Number)?.toFloat() ?: continue
            val z = (p.properties.getOrNull(6) as? Number)?.toFloat() ?: continue
            when (key) {
                "Lcl Translation" -> { tx = x; ty = y; tz = z }
                "Lcl Rotation" -> { rx = x; ry = y; rz = z }
                "Lcl Scaling" -> { sx = x; sy = y; sz = z }
            }
        }
        var m = Math3D.identity()
        m = Math3D.translate(m, tx, ty, tz)
        m = Math3D.rotateEulerDeg(m, rx, ry, rz)
        m = Math3D.scale(m, sx, sy, sz)
        return m
    }

    private fun extractFbxFloatArray(node: FbxNode?): FloatArray? {
        val prop = node?.properties?.firstOrNull() ?: return null
        return when (prop) {
            is FloatArray -> prop
            is DoubleArray -> FloatArray(prop.size) { prop[it].toFloat() }
            else -> null
        }
    }

    private fun extractFbxIntArray(node: FbxNode?): IntArray? {
        val prop = node?.properties?.firstOrNull() ?: return null
        return prop as? IntArray
    }

    // -------------------------------------------------------------------------
    // ASCII FBX Parser
    // -------------------------------------------------------------------------

    private fun applyFbxTexture(out: RawMeshBuilder, bundle: ImportBundle, path: String?) {
        if (path.isNullOrBlank()) return
        val image = runCatching { bundle.resource(path) }.getOrNull() ?: return
        out.material(SurfaceMaterial(image = image))
    }

    private fun parseAsciiFbx(bytes: ByteArray, bundle: ImportBundle): RawMeshBuilder {
        val text = String(bytes, Charsets.UTF_8)
        val builder = RawMeshBuilder()

        // Extract optional ASCII FBX LimbNode joints & parent connections
        val limbRegex = Regex("""Model:\s*(\d+)\s*,\s*"([^"]*)"\s*,\s*"(LimbNode|Limb|Root)"\s*\{""")
        val limbLocalPos = HashMap<Long, Vec3>()
        val limbNames = HashMap<Long, String>()
        for (lm in limbRegex.findAll(text)) {
            val id = lm.groupValues[1].toLongOrNull() ?: continue
            val rawName = lm.groupValues[2].removePrefix("Model::").ifBlank { "Joint_$id" }
            val bStart = lm.range.last + 1
            val bEnd = findMatchingBrace(text, lm.range.last) ?: continue
            val block = text.substring(bStart, bEnd)
            val lclMatch = Regex(""""Lcl Translation"\s*,\s*"[^"]*"\s*,\s*"[^"]*"\s*,\s*"[^"]*"\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)\s*,\s*([-+0-9.eE]+)""").find(block)
            val tx = lclMatch?.groupValues?.getOrNull(1)?.toFloatOrNull() ?: 0f
            val ty = lclMatch?.groupValues?.getOrNull(2)?.toFloatOrNull() ?: 0f
            val tz = lclMatch?.groupValues?.getOrNull(3)?.toFloatOrNull() ?: 0f
            limbLocalPos[id] = Vec3(tx, ty, tz)
            limbNames[id] = rawName
        }

        val asciiParent = HashMap<Long, Long>()
        val clusterToSkin = HashMap<Long, Long>()
        val skinToGeom = HashMap<Long, Long>()
        val clusterToBone = HashMap<Long, Long>()

        val connRegex = Regex("""C:\s*"OO"\s*,\s*(\d+)\s*,\s*(\d+)""")
        for (cm in connRegex.findAll(text)) {
            val childId = cm.groupValues[1].toLongOrNull() ?: continue
            val parentId = cm.groupValues[2].toLongOrNull() ?: continue
            if (limbNames.containsKey(childId) && limbNames.containsKey(parentId)) {
                asciiParent[childId] = parentId
            }
        }

        val skinIds = HashSet<Long>()
        val skinRegex = Regex("""Deformer:\s*(\d+)\s*,\s*"[^"]*"\s*,\s*"Skin"\s*\{""")
        for (sm in skinRegex.findAll(text)) {
            sm.groupValues[1].toLongOrNull()?.let { skinIds.add(it) }
        }
        val asciiClusters = HashMap<Long, FbxClusterData>()
        val clusterRegex = Regex("""Deformer:\s*(\d+)\s*,\s*"[^"]*"\s*,\s*"Cluster"\s*\{""")
        for (clm in clusterRegex.findAll(text)) {
            val cid = clm.groupValues[1].toLongOrNull() ?: continue
            val bStart = clm.range.last + 1
            val bEnd = findMatchingBrace(text, clm.range.last) ?: continue
            val block = text.substring(bStart, bEnd)
            val idxArr = extractAsciiIntList(block, "Indexes:") ?: IntArray(0)
            val wtArr = extractAsciiNumberList(block, "Weights:")?.toFloatArray() ?: FloatArray(0)
            asciiClusters[cid] = FbxClusterData(cid, idxArr, wtArr)
        }

        for (cm in connRegex.findAll(text)) {
            val childId = cm.groupValues[1].toLongOrNull() ?: continue
            val parentId = cm.groupValues[2].toLongOrNull() ?: continue
            if (skinIds.contains(childId)) {
                skinToGeom[childId] = parentId
            } else if (asciiClusters.containsKey(childId) && skinIds.contains(parentId)) {
                clusterToSkin[childId] = parentId
            } else if (asciiClusters.containsKey(parentId)) {
                clusterToBone[parentId] = childId
            }
        }

        fun resolveAsciiJointPos(id: Long, depth: Int = 0): Vec3 {
            val local = limbLocalPos[id] ?: return Vec3()
            if (depth > 32) return local
            val p = asciiParent[id] ?: return local
            return if (limbLocalPos.containsKey(p)) local + resolveAsciiJointPos(p, depth + 1) else local
        }

        val boneToJointIdx = HashMap<Long, Int>()
        for ((id, name) in limbNames) {
            val jIdx = builder.embeddedJoints.size
            builder.embeddedJoints.add(EmbeddedJoint(name, resolveAsciiJointPos(id)))
            boneToJointIdx[id] = jIdx
        }

        val geomInfluences = HashMap<Long, HashMap<Int, MutableList<Pair<Int, Float>>>>()
        for ((cid, cluster) in asciiClusters) {
            val sId = clusterToSkin[cid] ?: continue
            val gId = skinToGeom[sId] ?: continue
            val boneId = clusterToBone[cid] ?: continue
            val jIdx = boneToJointIdx[boneId] ?: continue
            if (cluster.indexes.isEmpty() || cluster.weights.isEmpty()) continue
            builder.hasRawSkinData = true
            val vMap = geomInfluences.getOrPut(gId) { HashMap() }
            val n = min(cluster.indexes.size, cluster.weights.size)
            for (k in 0 until n) {
                val w = cluster.weights[k]
                if (w > 1e-4f) vMap.getOrPut(cluster.indexes[k]) { ArrayList(4) }.add(jIdx to w)
            }
        }

        val geomHeaderRegex = Regex("""Geometry:\s*(\d+)\s*,\s*"[^"]*"\s*,\s*"Mesh"\s*\{""")
        applyFbxTexture(builder, bundle, Regex("RelativeFilename:\\s*\"([^\"]+)\"", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.get(1))
        val matches = geomHeaderRegex.findAll(text).toList()

        if (matches.isEmpty()) {
            val verts = extractAsciiNumberList(text, "Vertices:")?.toFloatArray()
            val polyIdx = extractAsciiIntList(text, "PolygonVertexIndex:")
            val norms = extractAsciiNumberList(text, "Normals:")?.toFloatArray()
            if (verts != null && polyIdx != null) {
                appendFbxMesh(
                    positions = verts,
                    polyIndices = polyIdx,
                    normals = norms,
                    normalIndices = extractAsciiIntList(text, "NormalsIndex:"),
                    uv = extractAsciiNumberList(text, "UV:")?.toFloatArray(),
                    uvIndices = extractAsciiIntList(text, "UVIndex:"),
                    normalMapping = "ByPolygonVertex",
                    normalRef = "Direct",
                    worldMat = Math3D.identity(),
                    ctrlVertInfluences = null,
                    out = builder
                )
            }
            return builder
        }

        for (m in matches) {
            val geomId = m.groupValues[1].toLongOrNull() ?: -1L
            val blockStart = m.range.last + 1
            val blockEnd = findMatchingBrace(text, m.range.last) ?: continue
            val block = text.substring(blockStart, blockEnd)
            val verts = extractAsciiNumberList(block, "Vertices:")?.toFloatArray() ?: continue
            val polyIdx = extractAsciiIntList(block, "PolygonVertexIndex:") ?: continue
            val norms = extractAsciiNumberList(block, "Normals:")?.toFloatArray()
            val normIdx = extractAsciiIntList(block, "NormalsIndex:")
            val mapping = if (block.contains("ByVertice")) "ByVertice" else "ByPolygonVertex"
            val refType = if (normIdx != null) "IndexToDirect" else "Direct"

            appendFbxMesh(
                positions = verts,
                polyIndices = polyIdx,
                normals = norms,
                normalIndices = normIdx,
                uv = extractAsciiNumberList(block, "UV:")?.toFloatArray(),
                uvIndices = extractAsciiIntList(block, "UVIndex:"),
                normalMapping = mapping,
                normalRef = refType,
                worldMat = Math3D.identity(),
                ctrlVertInfluences = geomInfluences[geomId],
                out = builder
            )
        }
        return builder
    }

    private fun findMatchingBrace(text: String, openBraceIdx: Int): Int? {
        var depth = 0
        for (i in openBraceIdx until text.length) {
            when (text[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun extractAsciiNumberList(block: String, key: String): FloatList? {
        val keyIdx = block.indexOf(key)
        if (keyIdx < 0) return null
        val aIdx = block.indexOf("a:", keyIdx)
        val braceEnd = block.indexOf('}', keyIdx)
        if (aIdx < 0 || braceEnd < 0 || aIdx > braceEnd) return null

        val out = FloatList()
        var i = aIdx + 2
        while (i < braceEnd) {
            while (i < braceEnd && (block[i].isWhitespace() || block[i] == ',')) i++
            if (i >= braceEnd) break
            val start = i
            while (i < braceEnd && !block[i].isWhitespace() && block[i] != ',') i++
            val token = block.substring(start, i)
            val f = token.toFloatOrNull()
            if (f != null) out.add(f)
        }
        return out
    }

    private fun extractAsciiIntList(block: String, key: String): IntArray? {
        val keyIdx = block.indexOf(key)
        if (keyIdx < 0) return null
        val aIdx = block.indexOf("a:", keyIdx)
        val braceEnd = block.indexOf('}', keyIdx)
        if (aIdx < 0 || braceEnd < 0 || aIdx > braceEnd) return null

        val out = IntList()
        var i = aIdx + 2
        while (i < braceEnd) {
            while (i < braceEnd && (block[i].isWhitespace() || block[i] == ',')) i++
            if (i >= braceEnd) break
            val start = i
            while (i < braceEnd && !block[i].isWhitespace() && block[i] != ',') i++
            val token = block.substring(start, i)
            val v = token.toIntOrNull()
            if (v != null) out.add(v)
        }
        return out.toIntArray()
    }

    // -------------------------------------------------------------------------
    // FBX Polygon Triangulation & Normal Resolution
    // -------------------------------------------------------------------------

    private fun appendFbxMesh(
        positions: FloatArray,
        polyIndices: IntArray,
        normals: FloatArray?,
        normalIndices: IntArray?,
        normalMapping: String,
        normalRef: String,
        uv: FloatArray?, uvIndices: IntArray?,
        worldMat: FloatArray,
        ctrlVertInfluences: Map<Int, List<Pair<Int, Float>>>? = null,
        out: RawMeshBuilder
    ) {
        val vertCount = positions.size / 3
        if (vertCount == 0 || polyIndices.isEmpty()) return

        val normalMat = FloatArray(16)
        val invMat = FloatArray(16)
        if (Matrix.invertM(invMat, 0, worldMat, 0)) {
            Matrix.transposeM(normalMat, 0, invMat, 0)
        } else {
            System.arraycopy(Math3D.identity(), 0, normalMat, 0, 16)
        }

        fun transformPoint(idx: Int): Vec3 {
            val i3 = idx * 3
            val x = positions[i3]
            val y = positions[i3 + 1]
            val z = positions[i3 + 2]
            return Vec3(
                worldMat[0] * x + worldMat[4] * y + worldMat[8] * z + worldMat[12],
                worldMat[1] * x + worldMat[5] * y + worldMat[9] * z + worldMat[13],
                worldMat[2] * x + worldMat[6] * y + worldMat[10] * z + worldMat[14]
            )
        }

        fun resolveFbxNormal(polyVertSlot: Int, vertIdx: Int): Vec3? {
            if (normals == null) return null
            val lookupSlot = when {
                normalMapping.contains("ByVertice", ignoreCase = true) -> vertIdx
                normalMapping.contains("ByPolygonVertex", ignoreCase = true) -> polyVertSlot
                else -> polyVertSlot
            }
            val nIdx = if (normalRef.contains("Index", ignoreCase = true) && normalIndices != null) {
                normalIndices.getOrNull(lookupSlot) ?: return null
            } else {
                lookupSlot
            }
            val i3 = nIdx * 3
            if (i3 < 0 || i3 + 2 >= normals.size) return null
            val nx = normals[i3]
            val ny = normals[i3 + 1]
            val nz = normals[i3 + 2]
            val tx = normalMat[0] * nx + normalMat[4] * ny + normalMat[8] * nz
            val ty = normalMat[1] * nx + normalMat[5] * ny + normalMat[9] * nz
            val tz = normalMat[2] * nx + normalMat[6] * ny + normalMat[10] * nz
            val len = sqrt(tx * tx + ty * ty + tz * tz)
            return if (len > 1e-6f) Vec3(tx / len, ty / len, tz / len) else null
        }

        fun addFbxCornerVertex(ctrlV: Int, p: Vec3, n: Vec3, slot: Int): Int {
            val i = uvIndices?.getOrNull(slot) ?: if (uv?.size == 2 * vertCount) ctrlV else slot
            out.nextU = uv?.getOrNull(i * 2) ?: 0f
            out.nextV = 1f - (uv?.getOrNull(i * 2 + 1) ?: 1f)
            val rawInf = ctrlVertInfluences?.get(ctrlV)
            if (rawInf.isNullOrEmpty()) {
                return out.addVertex(p.x, p.y, p.z, n.x, n.y, n.z)
            }
            val sorted = rawInf.sortedByDescending { it.second }.take(4)
            var sum = 0f
            for (item in sorted) sum += item.second
            val j0 = sorted.getOrNull(0)?.first ?: 0
            val j1 = sorted.getOrNull(1)?.first ?: 0
            val j2 = sorted.getOrNull(2)?.first ?: 0
            val j3 = sorted.getOrNull(3)?.first ?: 0
            val denom = if (sum > 1e-5f) sum else 1f
            val w0 = (sorted.getOrNull(0)?.second ?: 0f) / denom
            val w1 = (sorted.getOrNull(1)?.second ?: 0f) / denom
            val w2 = (sorted.getOrNull(2)?.second ?: 0f) / denom
            val w3 = (sorted.getOrNull(3)?.second ?: 0f) / denom
            return out.addVertex(
                p.x, p.y, p.z, n.x, n.y, n.z,
                j0, j1, j2, j3, w0, w1, w2, w3
            )
        }

        val ringVerts = IntList()
        val ringSlots = IntList()

        for (slot in polyIndices.indices) {
            val rawIdx = polyIndices[slot]
            val isEnd = rawIdx < 0
            val vIdx = if (isEnd) rawIdx.inv() else rawIdx
            ringVerts.add(vIdx)
            ringSlots.add(slot)

            if (isEnd) {
                val count = ringVerts.size
                if (count >= 3) {
                    val v0 = ringVerts[0]
                    val s0 = ringSlots[0]
                    for (i in 1 until count - 1) {
                        val v1 = ringVerts[i]
                        val s1 = ringSlots[i]
                        val v2 = ringVerts[i + 1]
                        val s2 = ringSlots[i + 1]
                        if (v0 !in 0 until vertCount || v1 !in 0 until vertCount || v2 !in 0 until vertCount) continue

                        val p0 = transformPoint(v0)
                        val p1 = transformPoint(v1)
                        val p2 = transformPoint(v2)

                        val e1 = p1 - p0
                        val e2 = p2 - p0
                        val faceN = e1.cross(e2).normalized()

                        val n0 = resolveFbxNormal(s0, v0) ?: faceN
                        val n1 = resolveFbxNormal(s1, v1) ?: faceN
                        val n2 = resolveFbxNormal(s2, v2) ?: faceN

                        val a = addFbxCornerVertex(v0, p0, n0, s0)
                        val b = addFbxCornerVertex(v1, p1, n1, s1)
                        val c = addFbxCornerVertex(v2, p2, n2, s2)
                        out.addTriangle(a, b, c)
                    }
                }
                ringVerts.clear()
                ringSlots.clear()
            }
        }
    }

    // -------------------------------------------------------------------------
    // Geometry Normalization & Primitive Helpers
    // -------------------------------------------------------------------------

    private fun computeSmoothNormals(positions: FloatArray, triIndices: IntArray): FloatArray {
        val vertCount = positions.size / 3
        val normals = FloatArray(positions.size)
        var t = 0
        while (t + 2 < triIndices.size) {
            val ia = triIndices[t]
            val ib = triIndices[t + 1]
            val ic = triIndices[t + 2]
            t += 3
            if (ia !in 0 until vertCount || ib !in 0 until vertCount || ic !in 0 until vertCount) continue
            val ax = positions[ia * 3]; val ay = positions[ia * 3 + 1]; val az = positions[ia * 3 + 2]
            val bx = positions[ib * 3]; val by = positions[ib * 3 + 1]; val bz = positions[ib * 3 + 2]
            val cx = positions[ic * 3]; val cy = positions[ic * 3 + 1]; val cz = positions[ic * 3 + 2]
            val ux = bx - ax; val uy = by - ay; val uz = bz - az
            val vx = cx - ax; val vy = cy - ay; val vz = cz - az
            val nx = uy * vz - uz * vy
            val ny = uz * vx - ux * vz
            val nz = ux * vy - uy * vx
            normals[ia * 3] += nx; normals[ia * 3 + 1] += ny; normals[ia * 3 + 2] += nz
            normals[ib * 3] += nx; normals[ib * 3 + 1] += ny; normals[ib * 3 + 2] += nz
            normals[ic * 3] += nx; normals[ic * 3 + 1] += ny; normals[ic * 3 + 2] += nz
        }
        for (v in 0 until vertCount) {
            val i3 = v * 3
            val l = sqrt(
                normals[i3] * normals[i3] +
                    normals[i3 + 1] * normals[i3 + 1] +
                    normals[i3 + 2] * normals[i3 + 2]
            )
            if (l > 1e-6f) {
                normals[i3] /= l; normals[i3 + 1] /= l; normals[i3 + 2] /= l
            } else {
                normals[i3] = 0f; normals[i3 + 1] = 1f; normals[i3 + 2] = 0f
            }
        }
        return normals
    }

    private fun finalizeAsset(
        name: String,
        format: ModelFormat,
        builder: RawMeshBuilder,
        sourceSizeBytes: Long,
        isBundled: Boolean = false,
        assetPath: String? = null,
        stableId: String? = null
    ): ImportedMeshAsset {
        val verts = builder.toVertexFloatArray()
        val idx = builder.toIndexIntArray()
        val vertCount = verts.size / 6

        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var minZ = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var maxZ = Float.NEGATIVE_INFINITY

        for (v in 0 until vertCount) {
            val o = v * 6
            val x = if (verts[o].isFinite()) verts[o] else 0f
            val y = if (verts[o + 1].isFinite()) verts[o + 1] else 0f
            val z = if (verts[o + 2].isFinite()) verts[o + 2] else 0f
            verts[o] = x; verts[o + 1] = y; verts[o + 2] = z
            if (x < minX) minX = x
            if (y < minY) minY = y
            if (z < minZ) minZ = z
            if (x > maxX) maxX = x
            if (y > maxY) maxY = y
            if (z > maxZ) maxZ = z
        }

        val cx = (minX + maxX) * 0.5f
        val cy = (minY + maxY) * 0.5f
        val cz = (minZ + maxZ) * 0.5f
        val spanX = (maxX - minX).coerceAtLeast(1e-4f)
        val spanY = (maxY - minY).coerceAtLeast(1e-4f)
        val spanZ = (maxZ - minZ).coerceAtLeast(1e-4f)
        val maxSpan = max(spanX, max(spanY, spanZ))
        val targetMaxSize = 1.35f
        val normScale = targetMaxSize / maxSpan

        for (v in 0 until vertCount) {
            val o = v * 6
            verts[o] = (verts[o] - cx) * normScale
            verts[o + 1] = (verts[o + 1] - cy) * normScale
            verts[o + 2] = (verts[o + 2] - cz) * normScale

            val nx = if (verts[o + 3].isFinite()) verts[o + 3] else 0f
            val ny = if (verts[o + 4].isFinite()) verts[o + 4] else 1f
            val nz = if (verts[o + 5].isFinite()) verts[o + 5] else 0f
            val nLen = sqrt(nx * nx + ny * ny + nz * nz).coerceAtLeast(1e-5f)
            verts[o + 3] = nx / nLen
            verts[o + 4] = ny / nLen
            verts[o + 5] = nz / nLen
        }

        val hx = (spanX * 0.5f * normScale).coerceAtLeast(0.08f)
        val hy = (spanY * 0.5f * normScale).coerceAtLeast(0.08f)
        val hz = (spanZ * 0.5f * normScale).coerceAtLeast(0.08f)
        val halfExtents = Vec3(hx, hy, hz)

        val normalizedEmbeddedJoints = builder.embeddedJoints.map { ej ->
            val p = ej.position
            val px = if (p.x.isFinite()) (p.x - cx) * normScale else 0f
            val py = if (p.y.isFinite()) (p.y - cy) * normScale else 0f
            val pz = if (p.z.isFinite()) (p.z - cz) * normScale else 0f
            EmbeddedJoint(name = ej.name, position = Vec3(px, py, pz))
        }

        val sourceIndices = if (builder.hasRawSkinData) builder.toRawSkinIndices() else null
        val sourceWeights = if (builder.hasRawSkinData) builder.toRawSkinWeights() else null
        val (riggedSkeleton, skinBuffers) = SkeletonAutoRigger.attachOrMapSkeleton(
            verts = verts,
            halfExtents = halfExtents,
            embeddedJoints = normalizedEmbeddedJoints,
            rawSkinJointIndices = sourceIndices,
            rawSkinWeights = sourceWeights
        )

        val meshData = MeshData(
            vertices = verts,
            indices = ShortArray(0),
            isLines = false,
            intIndices = idx,
            boneIndices = skinBuffers.first,
            boneWeights = skinBuffers.second,
            uv = builder.textureCoordinates(),
            materials = builder.ranges
        )

        return ImportedMeshAsset(
            id = stableId ?: "mesh_${UUID.randomUUID().toString().take(8)}",
            name = name,
            format = format,
            meshData = meshData,
            halfExtents = halfExtents,
            restingY = hy,
            vertexCount = vertCount,
            triangleCount = idx.size / 3,
            sourceSizeBytes = sourceSizeBytes,
            isBundled = isBundled,
            assetPath = assetPath,
            sourceBones = normalizedEmbeddedJoints,
            sourceIndices = sourceIndices,
            sourceWeights = sourceWeights,
            riggedSkeleton = riggedSkeleton
        )
    }

    internal class RawMeshBuilder {
        private val uv = FloatList(1024)
        var nextU = 0f
        var nextV = 0f
        val ranges = mutableListOf<MaterialRange>()
        fun material(value: SurfaceMaterial) {
            if (ranges.lastOrNull()?.firstIndex == indexCount) ranges.removeAt(ranges.lastIndex)
            if (ranges.lastOrNull()?.material == value) return
            if (ranges.isEmpty() && indexCount > 0) ranges.add(MaterialRange(0, SurfaceMaterial()))
            require(ranges.size < 4096) { "Too many material groups" }
            ranges.add(MaterialRange(indexCount, value))
        }
        fun textureCoordinates() = if (ranges.any { it.material.image != null }) uv.toFloatArray() else null

        private val verts = FloatList(2048)
        private val indices = IntList(2048)
        private val rawSkinJoints = IntList(1024)
        private val rawSkinWeights = FloatList(1024)
        val embeddedJoints = ArrayList<EmbeddedJoint>()
        var hasRawSkinData: Boolean = false
            set(value) {
                if (value && !field) {
                    // A glTF can contain static primitives before its first skinned one.
                    repeat(vertexCount * 4) {
                        rawSkinJoints.add(0)
                        rawSkinWeights.add(0f)
                    }
                }
                field = value
            }

        val vertexCount: Int
            get() = verts.size / 6

        val indexCount: Int
            get() = indices.size

        fun addVertex(
            x: Float, y: Float, z: Float,
            nx: Float, ny: Float, nz: Float,
            j0: Int = 0, j1: Int = 0, j2: Int = 0, j3: Int = 0,
            w0: Float = 0f, w1: Float = 0f, w2: Float = 0f, w3: Float = 0f,
            u: Float = nextU, v: Float = nextV
        ): Int {
            require(vertexCount < 500_000) { "Mesh exceeds 500,000 vertices" }
            uv.add(u); uv.add(v)
            val idx = verts.size / 6
            verts.add(x); verts.add(y); verts.add(z)
            verts.add(nx); verts.add(ny); verts.add(nz)
            if (hasRawSkinData) {
                rawSkinJoints.add(j0); rawSkinJoints.add(j1); rawSkinJoints.add(j2); rawSkinJoints.add(j3)
                rawSkinWeights.add(w0); rawSkinWeights.add(w1); rawSkinWeights.add(w2); rawSkinWeights.add(w3)
            }
            return idx
        }

        fun addTriangle(a: Int, b: Int, c: Int) {
            indices.add(a); indices.add(b); indices.add(c)
        }

        fun toVertexFloatArray(): FloatArray = verts.toFloatArray()
        fun toIndexIntArray(): IntArray = indices.toIntArray()
        fun toRawSkinIndices(): IntArray = rawSkinJoints.toIntArray()
        fun toRawSkinWeights(): FloatArray = rawSkinWeights.toFloatArray()
    }

    private class FloatList(initialCapacity: Int = 256) {
        private var data = FloatArray(initialCapacity)
        var size: Int = 0
            private set

        fun add(value: Float) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        fun toFloatArray(): FloatArray = data.copyOf(size)
    }

    private class IntList(initialCapacity: Int = 256) {
        private var data = IntArray(initialCapacity)
        var size: Int = 0
            private set

        fun add(value: Int) {
            if (size == data.size) {
                data = data.copyOf(data.size * 2)
            }
            data[size++] = value
        }

        operator fun get(index: Int): Int = data[index]

        fun clear() {
            size = 0
        }

        fun toIntArray(): IntArray = data.copyOf(size)
    }
}
