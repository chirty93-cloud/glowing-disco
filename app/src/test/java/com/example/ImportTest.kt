package com.example

import com.example.data.PersistedSceneData
import com.example.data.SceneRepository
import com.example.engine.*
import com.example.model.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class ImportTest {
    private fun zip(vararg files: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            files.forEach { (name, data) ->
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val obj = """
        mtllib mats/stone.mtl
        v 0 0 0
        v 1 0 0
        v 1 1 0
        v 0 1 0
        vt 0 0
        vt 1 0
        vt 1 1
        vt 0 1
        usemtl red
        f -4/1 -3/2 -2/3 -1/4
    """.trimIndent().toByteArray()
    private val mtl = "newmtl red\nKd 1 0 0\nmap_Kd ../tex/red.png".toByteArray()
    private val png = byteArrayOf(1, 2, 3)

    @Test fun zippedObjResolvesMtlRelativeToModelAndTexturesRelativeToMtl() {
        val bytes = zip("scene/a.obj" to obj, "scene/mats/stone.mtl" to mtl, "scene/tex/red.png" to png)
        val asset = ModelLoader.parseBytes(bytes, "a.zip")
        assertEquals(2, asset.triangleCount)
        assertEquals(ModelFormat.OBJ, asset.format)
        val material = asset.meshData.materials.single().material
        assertEquals(Vec3(1f, 0f, 0f), material.color)
        assertArrayEquals(png, material.image)
        assertEquals(12, asset.meshData.uv!!.size)
        assertEquals(2, ImportBundle.selection(listOf("a.zip" to bytes, "b.zip" to bytes)).size)
    }

    @Test fun looseSelectionSurvivesCacheRoundTrip() {
        val loose = ImportBundle.selection(listOf("red.png" to png, "a.obj" to obj,
            "stone.mtl" to mtl)).single()
        val (name, data) = loose.cacheFile()
        val asset = ModelLoader.parseBytes(data, name)
        assertArrayEquals(png, asset.meshData.materials.single().material.image)
    }

    @Test fun rejectsAmbiguousAndUnsafePathsAndMissingCompanions() {
        for (files in listOf(
            zip("one.obj" to obj, "two.fbx" to obj),
            zip("../escape.obj" to obj),
            zip("one.obj" to obj, "x/../one.obj" to obj),
            zip("one.obj" to obj)
        )) assertTrue(runCatching { ModelLoader.parseBytes(files, "models.zip") }.isFailure)
        val json = """{"asset":{"version":"2.0"},"meshes":[],"buffers":[{"uri":"missing.bin","byteLength":4}]}"""
        val error = runCatching { ModelLoader.parseBytes(json.toByteArray(), "rig.gltf") }.exceptionOrNull()
        assertTrue(error?.message.orEmpty().contains("missing.bin"))
    }

    @Test fun stlBinaryEvenWithSolidHeaderAndAscii() {
        val binary = ByteBuffer.allocate(134).order(ByteOrder.LITTLE_ENDIAN)
        binary.put("solid".toByteArray())
        binary.putInt(80, 1)
        binary.putFloat(108, 1f)
        binary.putFloat(124, 1f)
        val text = "solid A\nvertex 0 0 0\nvertex 1 0 0\nvertex 0 1 0\nendsolid A"
        for (data in listOf(binary.array(), text.toByteArray())) {
            val result = ModelLoader.parseBytes(data, "shape.stl")
            assertEquals(1, result.triangleCount)
            assertEquals(.675f, result.halfExtents.x, .0001f)
        }
    }

    @Test fun threeMfBuildAppliesComponentInstances() {
        val model = """<model xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02"><resources>
            <object id="1"><mesh><vertices><vertex x="0" y="0" z="0"/><vertex x="1" y="0" z="0"/>
            <vertex x="0" y="1" z="0"/></vertices><triangles><triangle v1="0" v2="1" v3="2"/></triangles>
            </mesh></object><object id="2"><components><component objectid="1"/></components></object>
            </resources><build><item objectid="1"/><item objectid="2" transform="1 0 0 0 1 0 0 0 1 2 0 0"/></build></model>"""
        val result = ModelLoader.parseBytes(zip("3D/3dmodel.model" to model.toByteArray()), "plate.3mf")
        assertEquals(2, result.triangleCount)
        assertEquals(.225f, result.halfExtents.z, .0001f)
    }

    @Test fun usdTextCrateAndArchive() {
        val text = """#usda 1.0
            def Mesh "Face" {
                point3f[] points = [(0,0,0),(1,0,0),(1,1,0),(0,1,0)]
                int[] faceVertexCounts = [4]
                int[] faceVertexIndices = [0,1,2,3]
            }""".toByteArray()
        assertEquals(2, ModelLoader.parseBytes(text, "face.usda").triangleCount)
        assertEquals(2, ModelLoader.parseBytes(text, "face.usd").triangleCount)
        val crate = javaClass.getResourceAsStream("/quad.usdc")!!.use { it.readBytes() }
        assertEquals(20, ModelLoader.parseBytes(crate, "face.usdc").triangleCount)
        assertEquals(20, ModelLoader.parseBytes(zip("model.usdc" to crate), "face.usdz").triangleCount)
    }

    @Test fun sceneAndPoseDocumentsRoundTripAndDoNotConfuseArbitraryJsonForPoses() {
        val ch = CharacterEntity("actor", bodyMorphs = BodyMorphs().withPart(BodyPart.CALVES, 23),
            jointRotations = mapOf(JointId.NECK to Vec3(8f, 3f, 1f)))
        val scene = PersistedSceneData(listOf(ch), emptyList(), LightSettings(), CameraSettings(), emptyList(), emptyList())
        val result = SceneRepository.readDocument(SceneRepository.sceneJson(scene), "test") as SceneRepository.Document.Scene
        assertEquals(ch, result.data.characters.single())
        val pose = SceneRepository.readDocument(SceneRepository.poseJson(ch, "Turn"), "test") as SceneRepository.Document.Pose
        assertEquals(ch.jointRotations, pose.preset.jointRotations)
        assertEquals("Turn", pose.preset.name)
        assertTrue(runCatching { SceneRepository.readDocument("{}", "test") }.isFailure)
    }

    @Test fun wrappedJsonAcceptsNamedJointObjectsAndFigures() {
        val pose = """{"name":"Look","pose":{"bones":{"LeftHand":{"x":1,"y":2,"z":3}}}}"""
        val stance = SceneRepository.readDocument(pose, "file") as SceneRepository.Document.Pose
        assertEquals(Vec3(1f, 2f, 3f), stance.preset.jointRotations[JointId.L_HAND])
        val scene = """{"scene":{"name":"Test","figures":[{"pose":{"pelvisOffsetY":0.12,"jointRotations":{"Head":[5,0,1]}}}]}}"""
        val result = SceneRepository.readDocument(scene, "file") as SceneRepository.Document.Scene
        assertEquals("Test", result.data.slotName)
        assertEquals(.12f, result.data.characters.single().pelvisOffsetY, 0f)
        assertEquals(Vec3(5f, 0f, 1f), result.data.characters.single().jointRotations[JointId.HEAD])
    }

    @Test fun invalidScenesCannotCreateEmptyProjectsOrDuplicateLibraryKeys() {
        for (json in listOf(
            """{"props":"invalid"}""",
            """{"characters":{},"props":[]}""",
            """{"characters":[],"savedStances":[{"id":"a"},{"id":"a"}]}"""
        )) {
            assertThrows(IllegalArgumentException::class.java) { SceneRepository.readDocument(json, "broken") }
        }
    }

    @Test fun manualBoneMappingChangesSkinAndRestJoint() {
        val mesh = ModelLoader.parseBytes("vertex 0 0 0\nvertex 1 0 0\nvertex 0 1 0".toByteArray(), "a.stl")
        val bone = EmbeddedJoint("Unknown", Vec3(1f, 2f, 3f))
        val mapped = mesh.copy(sourceBones = listOf(bone), sourceIndices = IntArray(12),
            sourceWeights = FloatArray(12) { if (it % 4 == 0) 1f else 0f }).remap(mapOf(0 to JointId.L_HAND))
        assertEquals(bone.position, mapped.riggedSkeleton.restPositions[JointId.L_HAND])
        assertEquals(JointId.L_HAND.ordinal.toFloat(), mapped.meshData.boneIndices!![0], 0f)
    }
}
