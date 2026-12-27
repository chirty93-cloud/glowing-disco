package com.example

import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.provider.MediaStore
import android.util.Log
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModelProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.filters.SdkSuppress
import com.example.data.SceneRepository
import com.example.engine.ModelFormat
import com.example.model.JointId
import com.example.model.SideMenu
import com.example.model.Vec3
import com.example.viewmodel.PoserViewModel
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Test

/** Run on a clean emulator with API 29+ so we can exercise real content URIs. */
@SdkSuppress(minSdkVersion = 29)
class ModelImportTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val resolver = context.contentResolver
    private val files = mutableListOf<Uri>()
    private val evidence = File(context.filesDir, "import-evidence").apply { mkdirs() }
    private lateinit var model: PoserViewModel
    private val state get() = model.uiState.value

    private fun main(action: () -> Unit) = instrumentation.runOnMainSync { action() }

    private fun waitFor(label: String, ready: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 30000
        while (!ready()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Timed out: $label, ${state.importError}" }
            SystemClock.sleep(100)
        }
    }

    private fun document(name: String, type: String, bytes: ByteArray? = null): Uri {
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
        }))
        files.add(uri)
        if (bytes != null) checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
        return uri
    }

    private fun load(vararg uris: Uri) {
        main { model.importFiles(context, uris.toList()) }
        waitFor("file import") { !state.isImportingModel }
        check(state.importError == null) { "Import failed: ${state.importError}" }
    }

    private fun export(pose: Boolean): Uri {
        val name = if (pose) "pose.json" else "scene.json"
        val uri = document(name, "application/json")
        main {
            model.clearStatusMessage()
            model.exportJson(context, uri, pose)
        }
        waitFor(name) { state.statusMessage != null }
        check(state.statusMessage == "JSON exported") { "Export failed: ${state.statusMessage}" }
        val bytes = checkNotNull(resolver.openInputStream(uri)).use { it.readBytes() }
        File(evidence, name).writeBytes(bytes)
        Log.i("ModelTest", "Exported $name (${bytes.size} bytes)")
        return uri
    }

    // Software GLES can take several seconds to present the first textured frame.
    // Wait for the texture to disappear between models so a stale frame cannot pass.
    private fun screenshot(name: String? = null, previous: ByteArray? = null): ByteArray {
        var result = ByteArray(0)
        waitFor(name ?: "empty viewport") {
            SystemClock.sleep(350)
            val shot = checkNotNull(instrumentation.uiAutomation.takeScreenshot())
            val mask = textureMask(shot)
            val ready = when {
                name == null -> mask.isEmpty()
                previous != null -> mask.isNotEmpty() && previous.indices.count { previous[it] != mask[it] } > 500
                else -> mask.isNotEmpty()
            }
            if (ready && name != null) {
                Log.i("ModelTest", "$name: ${mask.count { it.toInt() == 1 }} red, ${mask.count { it.toInt() == 2 }} green pixels")
                saveScreenshot(name, shot)
                result = mask
            }
            shot.recycle()
            ready
        }
        return result
    }

    private fun saveScreenshot(name: String, shot: Bitmap) {
        File(evidence, "$name.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun textureMask(shot: Bitmap): ByteArray {
        val w = shot.width
        val h = shot.height
        val pixels = IntArray(w * h)
        shot.getPixels(pixels, 0, w, 0, 0, w, h)
        val mask = ByteArray(pixels.size)
        var red = 0
        var green = 0
        var redX = 0L
        var greenX = 0L
        for (y in h / 8 until h * 7 / 8) for (x in w / 8 until w * 7 / 8) {
            val p = pixels[y * w + x]
            val r = Color.red(p)
            val g = Color.green(p)
            val b = Color.blue(p)
            if (r > g + 45 && r > b + 45) {
                red++
                redX += x
                mask[y * w + x] = 1
            } else if (g > r + 45 && g > b + 45) {
                green++
                greenX += x
                mask[y * w + x] = 2
            }
        }
        if (red <= 500 || green <= 500 || redX * green >= greenX * red) return ByteArray(0)
        return mask
    }

    private fun exportButton(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.text?.toString() == "Export PNG") return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            exportButton(child)?.let { return it }
        }
        return null
    }

    private fun exportPng() {
        main {
            model.clearStatusMessage()
            model.disablePreviewMode()
            model.toggleMenu(SideMenu.SCENES_MENU)
        }
        waitFor("Export PNG button") {
            val root = instrumentation.uiAutomation.rootInActiveWindow ?: return@waitFor false
            var node = exportButton(root)
            while (node != null && !node.isClickable) node = node.parent
            node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        waitFor("gallery export") { state.statusMessage != null }
        val message = state.statusMessage.orEmpty()
        check(message.startsWith("Exported ")) { message }
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val id = checkNotNull(resolver.query(collection, arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.MediaColumns.DISPLAY_NAME} = ?", arrayOf(message.removePrefix("Exported ")), null)).use {
            check(it.moveToFirst()) { "Exported image missing from gallery" }
            it.getLong(0)
        }
        val uri = ContentUris.withAppendedId(collection, id)
        files.add(uri)
        val image = resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it) }
        saveScreenshot("gallery-export", checkNotNull(image))
        check(textureMask(image).isNotEmpty()) { "Missing or reversed texture on gallery export" }
        image.recycle()
        main {
            model.closeSideMenu()
            model.enablePreviewMode()
        }
    }

    @Test fun importTextureMapAndExport() {
        val activity = instrumentation.startActivitySync(
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ) as MainActivity
        try {
            main { model = ViewModelProvider(activity)[PoserViewModel::class.java] }
            waitFor("renderer startup") { !state.isLoadingOverlayVisible }
            main {
                model.removeSelected()
                model.enablePreviewMode()
            }
            val fixtures = listOf(
                Triple("banner.zip", ModelFormat.OBJ, ImportFixtures.obj()),
                Triple("fbx.zip", ModelFormat.FBX, ImportFixtures.fbx()),
                Triple("rig.gltf", ModelFormat.GLTF, ImportFixtures.gltf()),
                Triple("figure.glb", ModelFormat.GLB, ImportFixtures.glb())
            )
            for ((name, format, bytes) in fixtures) {
                when (format) {
                    ModelFormat.GLTF -> load(
                        document(name, "model/gltf+json", bytes),
                        document("data.bin", "application/octet-stream", ImportFixtures.geometry),
                        document("map.png", "image/png", ImportFixtures.png)
                    )
                    ModelFormat.GLB -> load(document(name, "model/gltf-binary", bytes))
                    else -> load(document(name, "application/zip", bytes))
                }
                val asset = state.importedMeshes.getValue(checkNotNull(state.selectedProp?.customMeshId))
                val triangles = if (format == ModelFormat.OBJ) 12 else 2
                check(asset.format == format && asset.triangleCount == triangles)
                if (format == ModelFormat.OBJ) check(asset.halfExtents.z > .1f)
                check(asset.meshData.materials.single().material.image.contentEquals(ImportFixtures.png))
                screenshot(format.name)
                main { model.removeSelected() }
                screenshot()
            }
            val asset = state.importedMeshes.values.single { it.format == ModelFormat.GLB }
            val initial = mapOf(0 to JointId.PELVIS, 1 to JointId.HEAD)
            check(asset.riggedSkeleton.mapping == initial) { "Unexpected mapping: ${asset.riggedSkeleton.mapping}" }
            main { model.setAsMainModel(asset.id) }
            val rest = screenshot("rig-rest")
            val mapping = initial + (1 to JointId.L_HAND)
            main { model.mapBones(asset.id, mapping) }
            waitFor("manual bone map") { state.importedMeshes.getValue(asset.id).riggedSkeleton.mapping == mapping }
            val rotation = Vec3(0f, 0f, 25f)
            main { model.setJointRotation(JointId.L_HAND, rotation) }
            val posed = screenshot("rig-posed", rest)
            val changed = rest.indices.count { rest[it] != posed[it] }
            Log.i("ModelTest", "Head remapped to left hand: $changed texture pixels moved")
            check(changed > 500) { "Stale GPU skin after remapping" }

            exportPng()
            val scene = export(false)
            val pose = export(true)
            main { model.removeSelected() }
            screenshot()
            load(scene)
            check(state.selectedCharacter?.customMeshId == asset.id)
            check(state.selectedCharacter?.jointRotations?.get(JointId.L_HAND) == rotation)
            main { model.enablePreviewMode() }
            val restored = screenshot("scene-restored")
            check(posed.indices.count { posed[it] != restored[it] } < 500) { "Scene geometry changed on reload" }
            load(pose)
            check(state.savedStances.first().jointRotations[JointId.L_HAND] == rotation)
            val cached = runBlocking { SceneRepository.loadCachedImportedModels(context) }
            val saved = SceneRepository.restoreBoneMap(context, cached.single { it.id == asset.id })
            check(saved.riggedSkeleton.mapping == mapping)
            check(saved.meshData.boneIndices!![0] == JointId.L_HAND.ordinal.toFloat())
            for (file in state.importedMeshes.values) {
                val reloaded = cached.single { it.id == file.id }
                check(reloaded.triangleCount == file.triangleCount)
                check(reloaded.meshData.materials.single().material.image.contentEquals(ImportFixtures.png))
            }
            Log.i("ModelTest", "Scene, pose, imported meshes, texture and cached bone mapping verified")
        } catch (error: Throwable) {
            instrumentation.uiAutomation.takeScreenshot()?.let {
                saveScreenshot("failure", it)
                it.recycle()
            }
            throw error
        } finally {
            files.forEach { resolver.delete(it, null, null) }
            main { activity.finish() }
        }
    }
}
