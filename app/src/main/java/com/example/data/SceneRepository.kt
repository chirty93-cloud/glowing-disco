package com.example.data

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.edit
import com.example.engine.ImportedMeshAsset
import com.example.engine.ModelLoader
import com.example.engine.SkeletonAutoRigger
import com.example.model.BodyMeshStyle
import com.example.model.BodyMorphs
import com.example.model.BodyPart
import com.example.model.BodyProportions
import com.example.model.CameraPreset
import com.example.model.CameraProjection
import com.example.model.CameraSettings
import com.example.model.CharacterEntity
import com.example.model.CharacterType
import com.example.model.ExtraLightEntity
import com.example.model.HairStyle
import com.example.model.HandFingerState
import com.example.model.JointId
import com.example.model.LightSettings
import com.example.model.PbrMaterial
import com.example.model.PropEntity
import com.example.model.PropType
import com.example.model.RgbColor
import com.example.model.SavedCameraView
import com.example.model.SavedStance
import com.example.model.SceneLightType
import com.example.model.TimeOfDayPreset
import com.example.model.Vec3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class PersistedSceneData(
    val characters: List<CharacterEntity>,
    val props: List<PropEntity>,
    val light: LightSettings,
    val camera: CameraSettings,
    val savedViews: List<SavedCameraView>,
    val savedStances: List<SavedStance>,
    val slotName: String? = null
)

data class SceneSlotMeta(
    val id: String,
    val name: String,
    val updatedAt: Long,
    val characterCount: Int,
    val propCount: Int,
    val hasCustomMeshes: Boolean
)

data class StudioLibraryData(
    val savedViews: List<SavedCameraView>,
    val savedStances: List<SavedStance>
)

object SceneRepository {
    private const val AUTOSAVE_FILE = "autosave_scene.mp.json"
    private const val LIBRARY_FILE = "studio_library.json"
    private const val SCENES_DIR = "scenes"
    private const val IMPORTED_MODELS_DIR = "imported_models"
    private const val IMPORTED_MANIFEST = "manifest.json"
    private const val FORMAT_VERSION = 11 // Adds customMeshId/customName & named slot metadata

    private fun safeFileToken(raw: String): String =
        raw.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64).ifBlank { "slot" }

    private fun scenesDir(context: Context): File =
        File(context.filesDir, SCENES_DIR).apply { if (!exists()) mkdirs() }

    private fun importedModelsDir(context: Context): File =
        File(context.filesDir, IMPORTED_MODELS_DIR).apply { if (!exists()) mkdirs() }

    private fun encodeSceneRoot(data: PersistedSceneData, slotName: String? = null): JSONObject =
        JSONObject().apply {
            put("header", "#version$FORMAT_VERSION")
            put("format", "magic_poser_scene")
            if (!slotName.isNullOrBlank()) put("slotName", slotName)
            put("savedAt", System.currentTimeMillis())
            put("characters", JSONArray().apply { data.characters.forEach { put(encodeCharacter(it)) } })
            put("props", JSONArray().apply { data.props.forEach { put(encodeProp(it)) } })
            put("light", encodeLight(data.light))
            put("camera", encodeCamera(data.camera))
            put("savedViews", JSONArray().apply {
                data.savedViews.forEach { v ->
                    put(JSONObject().apply {
                        put("id", v.id)
                        put("name", v.name)
                        put("camera", encodeCamera(v.camera))
                    })
                }
            })
            put("savedStances", JSONArray().apply {
                data.savedStances.forEach { s ->
                    put(JSONObject().apply {
                        put("id", s.id)
                        put("name", s.name)
                        put("pelvisOffsetY", s.pelvisOffsetY.toDouble())
                        put("joints", encodeJointMap(s.jointRotations))
                    })
                }
            })
        }

    private fun decodeSceneRoot(root: JSONObject): PersistedSceneData {
        val chars = mutableListOf<CharacterEntity>()
        root.optJSONArray("characters")?.let { arr ->
            for (i in 0 until arr.length()) {
                chars.add(decodeCharacter(arr.getJSONObject(i)))
            }
        }
        val props = mutableListOf<PropEntity>()
        root.optJSONArray("props")?.let { arr ->
            for (i in 0 until arr.length()) {
                props.add(decodeProp(arr.getJSONObject(i)))
            }
        }
        val light = root.optJSONObject("light")?.let { decodeLight(it) } ?: LightSettings()
        val camera = root.optJSONObject("camera")?.let { decodeCamera(it) } ?: CameraSettings()
        val savedViews = mutableListOf<SavedCameraView>()
        root.optJSONArray("savedViews")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                savedViews.add(
                    SavedCameraView(
                        id = o.optString("id", "view_$i"),
                        name = o.optString("name", "View ${i + 1}"),
                        camera = decodeCamera(o.getJSONObject("camera"))
                    )
                )
            }
        }
        val savedStances = mutableListOf<SavedStance>()
        root.optJSONArray("savedStances")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                savedStances.add(
                    SavedStance(
                        id = o.optString("id", "stance_$i"),
                        name = o.optString("name", "Pose ${i + 1}"),
                        pelvisOffsetY = o.optDouble("pelvisOffsetY", 0.0).toFloat(),
                        jointRotations = decodeJointMap(o.optJSONObject("joints"))
                    )
                )
            }
        }
        return PersistedSceneData(
            characters = chars,
            props = props,
            light = light,
            camera = camera,
            savedViews = savedViews,
            savedStances = savedStances,
            slotName = root.optString("slotName").takeIf { it.isNotBlank() }
        )
    }

    fun sceneJson(data: PersistedSceneData): String = encodeSceneRoot(data, data.slotName).toString(2)

    fun poseJson(character: CharacterEntity, name: String): String = JSONObject().apply {
        put("format", "magic_poser_pose")
        put("name", name)
        put("pelvisOffsetY", character.pelvisOffsetY.toDouble())
        put("joints", encodeJointMap(character.jointRotations))
    }.toString(2)

    sealed interface Document {
        data class Scene(val data: PersistedSceneData) : Document
        data class Pose(val preset: SavedStance) : Document
    }

    private fun importJoints(value: JSONObject): Map<JointId, Vec3> {
        val joints = value.optJSONObject("joints") ?: value.optJSONObject("jointRotations")
            ?: value.optJSONObject("bones") ?: error("No pose joints found")
        val result = mutableMapOf<JointId, Vec3>()
        for (key in joints.keys()) {
            val id = JointId.entries.find { it.name.equals(key, true) }
                ?: SkeletonAutoRigger.matchJointIdByName(key) ?: continue
            val obj = joints.optJSONObject(key)
            val array = joints.optJSONArray(key) ?: obj?.optJSONArray("rotation")
            val rotation = when {
                array != null && array.length() == 3 -> decodeVec3(array)
                obj != null && obj.has("x") -> Vec3(obj.getDouble("x").toFloat(),
                    obj.getDouble("y").toFloat(), obj.getDouble("z").toFloat())
                else -> error("Expected three Euler angles for $key")
            }
            require(rotation.x.isFinite() && rotation.y.isFinite() && rotation.z.isFinite())
            result[id] = rotation
        }
        require(joints.length() == 0 || result.isNotEmpty()) { "No recognized humanoid joints" }
        return result
    }

    private fun poseOffset(pose: JSONObject): Float {
        if (!pose.has("pelvisOffsetY")) return 0f
        return pose.getDouble("pelvisOffsetY").toFloat().also {
            require(it.isFinite()) { "Invalid pelvis offset" }
        }
    }

    fun readDocument(json: String, fileName: String): Document {
        val root = JSONObject(json)
        val scene = root.optJSONObject("scene") ?: root
        for (key in listOf("characters", "figures", "props", "savedViews", "savedStances")) {
            require(!scene.has(key) || scene.optJSONArray(key) != null) { "Expected a list for $key" }
        }
        val characters = scene.optJSONArray("characters") ?: scene.optJSONArray("figures")
        if (characters != null || scene.has("props")) {
            require((characters?.length() ?: 0) + (scene.optJSONArray("props")?.length() ?: 0) <= 500)
            if (characters != null) {
                scene.put("characters", characters)
                for (i in 0 until characters.length()) {
                    val ch = characters.getJSONObject(i)
                    val pose = ch.optJSONObject("pose") ?: ch
                    if (pose.has("pelvisOffsetY")) ch.put("pelvisOffsetY", poseOffset(pose).toDouble())
                    if (pose.has("joints") || pose.has("jointRotations") || pose.has("bones")) {
                        ch.put("joints", encodeJointMap(importJoints(pose)))
                    }
                }
            }
            val decoded = decodeSceneRoot(scene)
            val ids = decoded.characters.map { it.id } + decoded.props.map { it.id }
            require(ids.none { it.isBlank() } && ids.distinct().size == ids.size) { "Invalid scene IDs" }
            require(decoded.savedStances.distinctBy { it.id }.size == decoded.savedStances.size &&
                decoded.savedViews.distinctBy { it.id }.size == decoded.savedViews.size) {
                "Duplicate pose or camera view IDs"
            }
            return Document.Scene(decoded.copy(slotName = decoded.slotName ?: scene.optString("name", fileName)))
        }
        val pose = root.optJSONObject("pose") ?: root
        return Document.Pose(SavedStance(
            id = "saved_${UUID.randomUUID()}",
            name = root.optString("name", pose.optString("name", fileName)).take(80),
            pelvisOffsetY = poseOffset(pose),
            jointRotations = importJoints(pose)
        ))
    }

    fun saveBoneMap(context: Context, asset: ImportedMeshAsset) {
        val json = JSONObject()
        asset.riggedSkeleton.mapping.forEach { (index, joint) -> json.put(index.toString(), joint.name) }
        context.getSharedPreferences("bone_maps", Context.MODE_PRIVATE).edit {
            putString(asset.id, json.toString())
        }
    }

    fun restoreBoneMap(context: Context, asset: ImportedMeshAsset): ImportedMeshAsset {
        val saved = context.getSharedPreferences("bone_maps", Context.MODE_PRIVATE)
            .getString(asset.id, null) ?: return asset
        return runCatching {
            val obj = JSONObject(saved)
            asset.remap(obj.keys().asSequence().associate { it.toInt() to JointId.valueOf(obj.getString(it)) })
        }.getOrDefault(asset)
    }

    suspend fun saveScene(context: Context, data: PersistedSceneData): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val root = encodeSceneRoot(data, data.slotName)
            File(context.filesDir, AUTOSAVE_FILE).writeText(root.toString(2))
            true
        }.getOrDefault(false)
    }

    suspend fun loadScene(context: Context): PersistedSceneData? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(context.filesDir, AUTOSAVE_FILE)
            if (!file.exists()) return@runCatching null
            decodeSceneRoot(JSONObject(file.readText()))
        }.getOrNull()
    }

    suspend fun saveSceneSlot(
        context: Context,
        name: String,
        data: PersistedSceneData,
        existingId: String? = null
    ): SceneSlotMeta? = withContext(Dispatchers.IO) {
        runCatching {
            val cleanName = name.trim().take(48).ifBlank { "Untitled Scene" }
            val slotId = safeFileToken(existingId ?: "scene_${UUID.randomUUID().toString().take(8)}")
            val now = System.currentTimeMillis()
            val root = encodeSceneRoot(data, cleanName).apply { put("savedAt", now) }
            File(scenesDir(context), "$slotId.mp.json").writeText(root.toString(2))
            val hasCustom = data.characters.any { it.customMeshId != null } ||
                data.props.any { it.customMeshId != null }
            SceneSlotMeta(
                id = slotId,
                name = cleanName,
                updatedAt = now,
                characterCount = data.characters.size,
                propCount = data.props.size,
                hasCustomMeshes = hasCustom
            )
        }.getOrNull()
    }

    suspend fun listSceneSlots(context: Context): List<SceneSlotMeta> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = scenesDir(context)
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(".mp.json") } ?: return@runCatching emptyList()
            files.mapNotNull { file ->
                runCatching {
                    val root = JSONObject(file.readText())
                    val id = file.name.removeSuffix(".mp.json")
                    val chars = root.optJSONArray("characters")
                    val props = root.optJSONArray("props")
                    var hasCustom = false
                    if (chars != null) {
                        for (i in 0 until chars.length()) {
                            if (chars.optJSONObject(i)?.optString("customMeshId").orEmpty().isNotBlank()) {
                                hasCustom = true; break
                            }
                        }
                    }
                    if (!hasCustom && props != null) {
                        for (i in 0 until props.length()) {
                            if (props.optJSONObject(i)?.optString("customMeshId").orEmpty().isNotBlank()) {
                                hasCustom = true; break
                            }
                        }
                    }
                    SceneSlotMeta(
                        id = id,
                        name = root.optString("slotName").ifBlank { id },
                        updatedAt = root.optLong("savedAt", file.lastModified()),
                        characterCount = chars?.length() ?: 0,
                        propCount = props?.length() ?: 0,
                        hasCustomMeshes = hasCustom
                    )
                }.getOrNull()
            }.sortedByDescending { it.updatedAt }
        }.getOrDefault(emptyList())
    }

    suspend fun loadSceneSlot(context: Context, slotId: String): PersistedSceneData? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(scenesDir(context), "${safeFileToken(slotId)}.mp.json")
            if (!file.exists()) return@runCatching null
            decodeSceneRoot(JSONObject(file.readText()))
        }.getOrNull()
    }

    suspend fun renameSceneSlot(context: Context, slotId: String, newName: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val clean = newName.trim().take(48).ifBlank { return@runCatching false }
            val file = File(scenesDir(context), "${safeFileToken(slotId)}.mp.json")
            if (!file.exists()) return@runCatching false
            val root = JSONObject(file.readText())
            root.put("slotName", clean)
            root.put("savedAt", System.currentTimeMillis())
            file.writeText(root.toString(2))
            true
        }.getOrDefault(false)
    }

    suspend fun deleteSceneSlot(context: Context, slotId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(scenesDir(context), "${safeFileToken(slotId)}.mp.json")
            if (file.exists()) file.delete() else false
        }.getOrDefault(false)
    }

    suspend fun saveStudioLibrary(context: Context, data: StudioLibraryData): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val root = JSONObject().apply {
                put("savedViews", JSONArray().apply {
                    data.savedViews.forEach { v ->
                        put(JSONObject().apply {
                            put("id", v.id)
                            put("name", v.name)
                            put("camera", encodeCamera(v.camera))
                        })
                    }
                })
                put("savedStances", JSONArray().apply {
                    data.savedStances.forEach { s ->
                        put(JSONObject().apply {
                            put("id", s.id)
                            put("name", s.name)
                            put("pelvisOffsetY", s.pelvisOffsetY.toDouble())
                            put("joints", encodeJointMap(s.jointRotations))
                        })
                    }
                })
            }
            File(context.filesDir, LIBRARY_FILE).writeText(root.toString(2))
            true
        }.getOrDefault(false)
    }

    suspend fun loadStudioLibrary(context: Context): StudioLibraryData? = withContext(Dispatchers.IO) {
        runCatching {
            val file = File(context.filesDir, LIBRARY_FILE)
            if (!file.exists()) return@runCatching null
            val root = JSONObject(file.readText())
            val views = mutableListOf<SavedCameraView>()
            root.optJSONArray("savedViews")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    views.add(
                        SavedCameraView(
                            id = o.optString("id", "view_$i"),
                            name = o.optString("name", "View ${i + 1}"),
                            camera = decodeCamera(o.getJSONObject("camera"))
                        )
                    )
                }
            }
            val stances = mutableListOf<SavedStance>()
            root.optJSONArray("savedStances")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    stances.add(
                        SavedStance(
                            id = o.optString("id", "stance_$i"),
                            name = o.optString("name", "Pose ${i + 1}"),
                            pelvisOffsetY = o.optDouble("pelvisOffsetY", 0.0).toFloat(),
                            jointRotations = decodeJointMap(o.optJSONObject("joints"))
                        )
                    )
                }
            }
            StudioLibraryData(views, stances)
        }.getOrNull()
    }

    suspend fun cacheImportedModel(
        context: Context,
        asset: ImportedMeshAsset,
        bytes: ByteArray,
        originalFileName: String
    ): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dir = importedModelsDir(context)
            val token = safeFileToken(asset.id)
            val ext = asset.format.extension
            val meshFile = File(dir, "$token.$ext")
            meshFile.writeBytes(bytes)

            val manifestFile = File(dir, IMPORTED_MANIFEST)
            val manifest = if (manifestFile.exists()) {
                runCatching { JSONArray(manifestFile.readText()) }.getOrDefault(JSONArray())
            } else JSONArray()

            val next = JSONArray()
            for (i in 0 until manifest.length()) {
                val entry = manifest.optJSONObject(i) ?: continue
                if (entry.optString("id") != asset.id) {
                    next.put(entry)
                }
            }
            next.put(JSONObject().apply {
                put("id", asset.id)
                put("name", asset.name)
                put("fileName", originalFileName)
                put("storedFile", meshFile.name)
                put("format", asset.format.name)
            })
            manifestFile.writeText(next.toString(2))
            true
        }.getOrDefault(false)
    }

    suspend fun loadCachedImportedModels(context: Context): List<ImportedMeshAsset> = withContext(Dispatchers.IO) {
        val dir = importedModelsDir(context)
        val manifestFile = File(dir, IMPORTED_MANIFEST)
        if (!manifestFile.exists()) return@withContext emptyList()
        val manifest = runCatching { JSONArray(manifestFile.readText()) }.getOrNull() ?: return@withContext emptyList()
        val loaded = mutableListOf<ImportedMeshAsset>()
        for (i in 0 until manifest.length()) {
            val entry = manifest.optJSONObject(i) ?: continue
            val id = entry.optString("id")
            val storedFile = entry.optString("storedFile")
            val origName = entry.optString("fileName").ifBlank { entry.optString("name", "Model") }
            if (id.isBlank() || storedFile.isBlank()) continue
            val file = File(dir, storedFile)
            if (!file.exists()) continue
            runCatching {
                ModelLoader.parseBytes(
                    bytes = file.readBytes(),
                    fileName = origName,
                    isBundled = false,
                    assetPath = null,
                    stableId = id
                )
            }.getOrNull()?.let { loaded.add(it) }
        }
        loaded
    }

    suspend fun deleteCachedImportedModel(context: Context, meshId: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val dir = importedModelsDir(context)
            val manifestFile = File(dir, IMPORTED_MANIFEST)
            if (!manifestFile.exists()) return@runCatching false
            val manifest = JSONArray(manifestFile.readText())
            val next = JSONArray()
            for (i in 0 until manifest.length()) {
                val entry = manifest.optJSONObject(i) ?: continue
                if (entry.optString("id") == meshId) {
                    val stored = entry.optString("storedFile")
                    if (stored.isNotBlank()) {
                        File(dir, stored).takeIf { it.exists() }?.delete()
                    }
                } else {
                    next.put(entry)
                }
            }
            manifestFile.writeText(next.toString(2))
            true
        }.getOrDefault(false)
    }

    suspend fun exportPngToGallery(context: Context, bitmap: Bitmap): String? = withContext(Dispatchers.IO) {
        runCatching {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fileName = "MagicPoser_$timestamp.png"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/MagicPoser")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return@runCatching null
                try {
                    val wrote = resolver.openOutputStream(uri)?.use { out ->
                        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                    } ?: false
                    if (!wrote) {
                        resolver.delete(uri, null, null)
                        return@runCatching null
                    }
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    fileName
                } catch (t: Throwable) {
                    resolver.delete(uri, null, null)
                    throw t
                }
            } else {
                val outFile = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, fileName)
                outFile.outputStream().use { out ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                fileName
            }
        }.getOrNull()
    }

    private fun encodeVec3(v: Vec3) = JSONArray().apply { put(v.x.toDouble()); put(v.y.toDouble()); put(v.z.toDouble()) }
    private fun decodeVec3(a: JSONArray?): Vec3 =
        if (a != null && a.length() >= 3) Vec3(a.optDouble(0).toFloat(), a.optDouble(1).toFloat(), a.optDouble(2).toFloat())
        else Vec3()

    private fun encodeRgb(c: RgbColor) = JSONArray().apply { put(c.r.toDouble()); put(c.g.toDouble()); put(c.b.toDouble()) }
    private fun decodeRgb(a: JSONArray?, fallback: RgbColor = RgbColor()): RgbColor =
        if (a != null && a.length() >= 3) RgbColor(a.optDouble(0).toFloat(), a.optDouble(1).toFloat(), a.optDouble(2).toFloat())
        else fallback

    private fun encodeMat(m: PbrMaterial) = JSONObject().apply {
        put("Roughness", m.roughness.toDouble())
        put("Metallic", m.metallic.toDouble())
    }
    private fun decodeMat(o: JSONObject?, fallback: PbrMaterial = PbrMaterial()): PbrMaterial =
        if (o != null) PbrMaterial(
            roughness = o.optDouble("Roughness", fallback.roughness.toDouble()).toFloat().coerceIn(0.08f, 1f),
            metallic = o.optDouble("Metallic", fallback.metallic.toDouble()).toFloat().coerceIn(0f, 1f)
        ) else fallback

    private fun encodeHand(h: HandFingerState) = JSONObject().apply {
        put("thumb", h.thumbCurl.toDouble()); put("index", h.indexCurl.toDouble())
        put("middle", h.middleCurl.toDouble()); put("ring", h.ringCurl.toDouble())
        put("pinky", h.pinkyCurl.toDouble()); put("spread", h.spread.toDouble())
    }
    private fun decodeHand(o: JSONObject?): HandFingerState =
        if (o != null) HandFingerState(
            thumbCurl = o.optDouble("thumb", 0.15).toFloat(),
            indexCurl = o.optDouble("index", 0.12).toFloat(),
            middleCurl = o.optDouble("middle", 0.14).toFloat(),
            ringCurl = o.optDouble("ring", 0.18).toFloat(),
            pinkyCurl = o.optDouble("pinky", 0.22).toFloat(),
            spread = o.optDouble("spread", 0.15).toFloat()
        ) else HandFingerState()

    private fun encodeJointMap(map: Map<JointId, Vec3>) = JSONObject().apply {
        map.forEach { (id, v) -> put(id.name, encodeVec3(v)) }
    }
    private fun decodeJointMap(o: JSONObject?): Map<JointId, Vec3> {
        if (o == null) return emptyMap()
        val result = HashMap<JointId, Vec3>()
        o.keys().forEach { key ->
            val id = runCatching { JointId.valueOf(key) }.getOrNull() ?: return@forEach
            result[id] = decodeVec3(o.optJSONArray(key))
        }
        return result
    }

    internal fun encodeCharacter(ch: CharacterEntity) = JSONObject().apply {
        put("id", ch.id)
        put("type", ch.type.name)
        put("position", encodeVec3(ch.position))
        put("rotation", encodeVec3(ch.rotationEuler))
        put("scale", ch.scale.toDouble())
        put("Albedo", encodeRgb(ch.bodyColor))
        put("HAIR", ch.hairStyle.name)
        put("hairColor", encodeRgb(ch.hairColor))
        put("locked", ch.locked)
        put("pelvisOffsetY", ch.pelvisOffsetY.toDouble())
        put("joints", encodeJointMap(ch.jointRotations))
        put("leftHand", encodeHand(ch.leftHand))
        put("rightHand", encodeHand(ch.rightHand))
        ch.bodyShapePresetId?.let { put("shapePreset", it) }
        ch.bodyMeshStyleOverride?.let { put("meshStyle", it.name) }
        ch.bodyProportionsOverride?.let { p ->
            put("proportions", JSONObject().apply {
                put("h", p.heightScale.toDouble()); put("s", p.shoulderWidth.toDouble())
                put("hip", p.hipWidth.toDouble()); put("head", p.headScale.toDouble())
                put("limb", p.limbThickness.toDouble()); put("chest", p.chestDepth.toDouble())
            })
        }
        put("morphs", JSONObject().apply {
            put("muscle", ch.bodyMorphs.muscle.toDouble())
            put("weight", ch.bodyMorphs.weight.toDouble())
            put("skinny", ch.bodyMorphs.skinny.toDouble())
            ch.bodyMorphs.parts.forEach { (part, percent) -> put(part.key, percent) }
        })
        put("material", encodeMat(ch.material))
        ch.customMeshId?.let { put("customMeshId", it) }
        ch.customName?.let { put("customName", it) }
    }

    internal fun decodeCharacter(o: JSONObject): CharacterEntity {
        val type = runCatching { CharacterType.valueOf(o.optString("type")) }.getOrDefault(CharacterType.FEMALE_NEW)
        val hair = runCatching { HairStyle.valueOf(o.optString("HAIR")) }.getOrDefault(type.defaultHair)
        val styleOverride = o.optString("meshStyle").takeIf { it.isNotBlank() }?.let {
            runCatching { BodyMeshStyle.valueOf(it) }.getOrNull()
        }
        val propOverride = o.optJSONObject("proportions")?.let { p ->
            BodyProportions(
                p.optDouble("h", 1.0).toFloat(), p.optDouble("s", 1.0).toFloat(),
                p.optDouble("hip", 1.0).toFloat(), p.optDouble("head", 1.0).toFloat(),
                p.optDouble("limb", 1.0).toFloat(), p.optDouble("chest", 1.0).toFloat()
            )
        }
        val morphs = o.optJSONObject("morphs")?.let { m ->
            BodyMorphs(
                muscle = m.optDouble("muscle", 0.0).toFloat().coerceIn(0f, 1f),
                weight = m.optDouble("weight", 0.0).toFloat().coerceIn(0f, 1f),
                skinny = m.optDouble("skinny", 0.0).toFloat().coerceIn(0f, 1f),
                parts = buildMap {
                    for (part in BodyPart.entries) {
                        val percent = m.optInt(part.key, 0).coerceIn(-100, 100)
                        if (percent != 0) put(part, percent)
                    }
                }
            )
        } ?: BodyMorphs()
        return CharacterEntity(
            id = o.optString("id", "char_${System.nanoTime()}"),
            type = type,
            position = decodeVec3(o.optJSONArray("position")),
            rotationEuler = decodeVec3(o.optJSONArray("rotation")),
            scale = o.optDouble("scale", 1.0).toFloat().coerceIn(0.3f, 3.0f),
            bodyColor = decodeRgb(o.optJSONArray("Albedo"), type.defaultSkinColor),
            hairStyle = hair,
            hairColor = decodeRgb(o.optJSONArray("hairColor"), type.defaultHairColor),
            locked = o.optBoolean("locked", false),
            pelvisOffsetY = o.optDouble("pelvisOffsetY", 0.0).toFloat(),
            jointRotations = decodeJointMap(o.optJSONObject("joints")),
            leftHand = decodeHand(o.optJSONObject("leftHand")),
            rightHand = decodeHand(o.optJSONObject("rightHand")),
            bodyShapePresetId = o.optString("shapePreset").takeIf { it.isNotBlank() },
            bodyMeshStyleOverride = styleOverride,
            bodyProportionsOverride = propOverride,
            bodyMorphs = morphs,
            material = decodeMat(o.optJSONObject("material")),
            customMeshId = o.optString("customMeshId").takeIf { it.isNotBlank() },
            customName = o.optString("customName").takeIf { it.isNotBlank() }
        )
    }

    private fun encodeProp(p: PropEntity) = JSONObject().apply {
        put("id", p.id)
        put("type", p.type.name)
        put("position", encodeVec3(p.position))
        put("rotation", encodeVec3(p.rotationEuler))
        put("scale", encodeVec3(p.scale))
        put("Albedo", encodeRgb(p.color))
        put("material", encodeMat(p.material))
        put("locked", p.locked)
        p.customMeshId?.let { put("customMeshId", it) }
        p.customName?.let { put("customName", it) }
    }

    private fun decodeProp(o: JSONObject): PropEntity {
        val type = runCatching { PropType.valueOf(o.optString("type")) }.getOrDefault(PropType.CUBE)
        return PropEntity(
            id = o.optString("id", "prop_${System.nanoTime()}"),
            type = type,
            position = decodeVec3(o.optJSONArray("position")),
            rotationEuler = decodeVec3(o.optJSONArray("rotation")),
            scale = decodeVec3(o.optJSONArray("scale")).let { if (it.length() < 0.01f) Vec3(1f, 1f, 1f) else it },
            color = decodeRgb(o.optJSONArray("Albedo"), type.defaultColor),
            material = decodeMat(o.optJSONObject("material"), PbrMaterial(0.50f, 0.08f)),
            locked = o.optBoolean("locked", false),
            customMeshId = o.optString("customMeshId").takeIf { it.isNotBlank() },
            customName = o.optString("customName").takeIf { it.isNotBlank() }
        )
    }

    private fun encodeLight(l: LightSettings) = JSONObject().apply {
        put("azimuthDeg", l.azimuthDeg.toDouble())
        put("elevationDeg", l.elevationDeg.toDouble())
        put("brightness", l.brightness.toDouble())
        put("giStrength", l.giStrength.toDouble())
        put("colorTempK", l.colorTemperatureK.toDouble())
        put("timeOfDay", l.timeOfDay.name)
        put("showShadows", l.showShadows)
        put("extraLights", JSONArray().apply {
            l.extraLights.forEach { el ->
                put(JSONObject().apply {
                    put("id", el.id)
                    put("Name", el.name)
                    put("type", el.type.name)
                    put("pos", encodeVec3(el.position))
                    put("color", encodeRgb(el.color))
                    put("intensity", el.intensity.toDouble())
                    put("radius", el.radius.toDouble())
                    put("enabled", el.enabled)
                })
            }
        })
    }

    private fun decodeLight(o: JSONObject): LightSettings {
        val tod = runCatching { TimeOfDayPreset.valueOf(o.optString("timeOfDay")) }.getOrDefault(TimeOfDayPreset.STUDIO)
        val extras = mutableListOf<ExtraLightEntity>()
        o.optJSONArray("extraLights")?.let { arr ->
            for (i in 0 until arr.length()) {
                val e = arr.getJSONObject(i)
                extras.add(
                    ExtraLightEntity(
                        id = e.optString("id", "light_$i"),
                        name = e.optString("Name", "Light ${i + 1}"),
                        type = runCatching { SceneLightType.valueOf(e.optString("type")) }.getOrDefault(SceneLightType.POINT),
                        position = decodeVec3(e.optJSONArray("pos")),
                        color = decodeRgb(e.optJSONArray("color"), RgbColor(0.6f, 0.8f, 1.0f)),
                        intensity = e.optDouble("intensity", 0.9).toFloat(),
                        radius = e.optDouble("radius", 4.5).toFloat(),
                        enabled = e.optBoolean("enabled", true)
                    )
                )
            }
        }
        return LightSettings(
            azimuthDeg = o.optDouble("azimuthDeg", 42.0).toFloat(),
            elevationDeg = o.optDouble("elevationDeg", 52.0).toFloat(),
            brightness = o.optDouble("brightness", 0.90).toFloat(),
            giStrength = o.optDouble("giStrength", 0.50).toFloat(),
            colorTemperatureK = o.optDouble("colorTempK", 6500.0).toFloat(),
            timeOfDay = tod,
            showShadows = o.optBoolean("showShadows", true),
            extraLights = extras
        )
    }

    private fun encodeCamera(c: CameraSettings) = JSONObject().apply {
        put("target", encodeVec3(c.target))
        put("distance", c.distance.toDouble())
        put("azimuthDeg", c.azimuthDeg.toDouble())
        put("elevationDeg", c.elevationDeg.toDouble())
        put("fovDeg", c.fovDeg.toDouble())
        put("projection", c.projection.name)
        c.activePreset?.let { put("preset", it.name) }
    }

    private fun decodeCamera(o: JSONObject): CameraSettings = CameraSettings(
        target = decodeVec3(o.optJSONArray("target")).let { if (it == Vec3()) Vec3(0f, 0.95f, 0f) else it },
        distance = o.optDouble("distance", 3.8).toFloat().coerceIn(0.8f, 18f),
        azimuthDeg = o.optDouble("azimuthDeg", 22.0).toFloat(),
        elevationDeg = o.optDouble("elevationDeg", 14.0).toFloat(),
        fovDeg = o.optDouble("fovDeg", 42.0).toFloat().coerceIn(18f, 80f),
        projection = runCatching { CameraProjection.valueOf(o.optString("projection")) }.getOrDefault(CameraProjection.PERSPECTIVE),
        activePreset = o.optString("preset").takeIf { it.isNotBlank() }?.let {
            runCatching { CameraPreset.valueOf(it) }.getOrNull()
        }
    )
}
