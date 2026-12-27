package com.example.engine

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.opengl.GLUtils
import android.opengl.GLES30
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.example.model.CameraProjection
import com.example.model.CameraSettings
import com.example.model.CharacterEntity
import com.example.model.HairStyle
import com.example.model.JointId
import com.example.model.LightSettings
import com.example.model.ManipulatorMode
import com.example.model.PropEntity
import com.example.model.PropType
import com.example.model.RgbColor
import com.example.model.SceneLightType
import com.example.model.SelectedPart
import com.example.model.Vec3
import com.example.model.kelvinToRgb
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

data class StudioRenderSnapshot(
    val characters: List<CharacterEntity> = emptyList(),
    val props: List<PropEntity> = emptyList(),
    val light: LightSettings = LightSettings(),
    val camera: CameraSettings = CameraSettings(),
    val showGrid: Boolean = true,
    val showSky: Boolean = true,
    val showSportswear: Boolean = true,
    val previewMode: Boolean = false,
    val selectedEntityId: String? = null,
    val selectedJoint: JointId? = null,
    val selectedPart: SelectedPart = SelectedPart.NOTHING,
    val manipulatorMode: ManipulatorMode = ManipulatorMode.ROTATE,
    val activeGizmoAxis: Int = -1,
    val importedMeshes: Map<String, ImportedMeshAsset> = emptyMap(),
    val skeletonDragMode: Boolean = false,
    val activeSkeletonJoint: JointId? = null
)

sealed interface PickHit {
    data class GizmoAxis(val axis: Int) : PickHit
    data class SkeletonHandle(val entityId: String, val jointId: JointId, val worldPos: Vec3) : PickHit
    data object Light : PickHit
    data class CharacterPart(val entityId: String, val part: SelectedPart, val jointId: JointId?) : PickHit
    data class Prop(val entityId: String) : PickHit
    data object Nothing : PickHit
}

private class GpuMesh(val data: MeshData) {
    private val ranges = data.materials
    private val textures = mutableMapOf<ByteArray, Int>()
    private var uvBuffer = 0
    private var texturePixels = 0

    private fun uploadTexture(bytes: ByteArray): Int {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) return 0
        // Bound total GPU memory for meshes with many material maps.
        val remaining = 8 * 1024 * 1024 - texturePixels
        if (remaining <= 0) return 0
        options.inJustDecodeBounds = false
        options.inSampleSize = 1
        while (true) {
            val width = (options.outWidth - 1) / options.inSampleSize + 1
            val height = (options.outHeight - 1) / options.inSampleSize + 1
            if (maxOf(width, height) <= 2048 && width.toLong() * height <= remaining) break
            if (options.inSampleSize > Int.MAX_VALUE / 2) return 0
            options.inSampleSize *= 2
        }
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options) ?: return 0
        texturePixels += bitmap.width * bitmap.height
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, ids[0])
        GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
        GLES30.glGenerateMipmap(GLES30.GL_TEXTURE_2D)
        bitmap.recycle()
        return ids[0]
    }

    fun drawLit(color: RgbColor, colorLocation: Int, useTexture: Int) {
        if (ranges.isEmpty()) return draw()
        GLES30.glBindVertexArray(vao)
        for ((i, range) in ranges.withIndex()) {
            val end = ranges.getOrNull(i + 1)?.firstIndex ?: indexCount
            val mat = range.material
            val id = mat.image?.let { textures[it] } ?: 0
            GLES30.glUniform3f(colorLocation, color.r * mat.color.x, color.g * mat.color.y, color.b * mat.color.z)
            GLES30.glUniform1i(useTexture, if (id == 0) 0 else 1)
            if (id != 0) GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, id)
            GLES30.glDrawElements(GLES30.GL_TRIANGLES, end - range.firstIndex, indexType, range.firstIndex * indexBytes)
        }
        GLES30.glUniform1i(useTexture, 0)
        GLES30.glBindVertexArray(0)
    }

    val vao: Int
    val vbo: Int
    val ibo: Int
    val skinVbo: Int
    private val indexType = if (data.intIndices != null) GLES30.GL_UNSIGNED_INT else GLES30.GL_UNSIGNED_SHORT
    private val indexBytes = if (data.intIndices != null) Int.SIZE_BYTES else Short.SIZE_BYTES
    val indexCount: Int = data.intIndices?.size ?: data.indices.size
    val isLines: Boolean = data.isLines

    init {
        val vaos = IntArray(1)
        val bufs = IntArray(2)
        GLES30.glGenVertexArrays(1, vaos, 0)
        GLES30.glGenBuffers(2, bufs, 0)
        vao = vaos[0]
        vbo = bufs[0]
        ibo = bufs[1]

        val vBuf: FloatBuffer = ByteBuffer.allocateDirect(data.vertices.size * 4)
            .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(data.vertices)
                position(0)
            }

        GLES30.glBindVertexArray(vao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, vbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, data.vertices.size * 4, vBuf, GLES30.GL_STATIC_DRAW)

        GLES30.glBindBuffer(GLES30.GL_ELEMENT_ARRAY_BUFFER, ibo)
        val intIdx = data.intIndices
        if (intIdx != null) {
            val iBuf: IntBuffer = ByteBuffer.allocateDirect(intIdx.size * 4)
                .order(ByteOrder.nativeOrder()).asIntBuffer().apply {
                    put(intIdx)
                    position(0)
                }
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, intIdx.size * 4, iBuf, GLES30.GL_STATIC_DRAW)
        } else {
            val iBuf: ShortBuffer = ByteBuffer.allocateDirect(data.indices.size * 2)
                .order(ByteOrder.nativeOrder()).asShortBuffer().apply {
                    put(data.indices)
                    position(0)
                }
            GLES30.glBufferData(GLES30.GL_ELEMENT_ARRAY_BUFFER, data.indices.size * 2, iBuf, GLES30.GL_STATIC_DRAW)
        }

        val stride = 6 * 4
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, stride, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, stride, 3 * 4)

        data.uv?.let { uv ->
            val ids = IntArray(1)
            GLES30.glGenBuffers(1, ids, 0)
            uvBuffer = ids[0]
            val buffer = ByteBuffer.allocateDirect(uv.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
            buffer.put(uv).position(0)
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, uvBuffer)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, uv.size * 4, buffer, GLES30.GL_STATIC_DRAW)
            GLES30.glEnableVertexAttribArray(4)
            GLES30.glVertexAttribPointer(4, 2, GLES30.GL_FLOAT, false, 8, 0)
            for (range in ranges) range.material.image?.let { bytes ->
                textures.getOrPut(bytes) { uploadTexture(bytes) }
            }
        }

        val vertCount = data.vertices.size / 6
        val bIdx = data.boneIndices
        val bWts = data.boneWeights
        if (bIdx != null && bWts != null && bIdx.size >= vertCount * 4 && bWts.size >= vertCount * 4) {
            val sBufs = IntArray(1)
            GLES30.glGenBuffers(1, sBufs, 0)
            skinVbo = sBufs[0]

            val packed = FloatArray(vertCount * 8)
            for (v in 0 until vertCount) {
                val src = v * 4
                val dst = v * 8
                packed[dst] = bIdx[src]
                packed[dst + 1] = bIdx[src + 1]
                packed[dst + 2] = bIdx[src + 2]
                packed[dst + 3] = bIdx[src + 3]
                packed[dst + 4] = bWts[src]
                packed[dst + 5] = bWts[src + 1]
                packed[dst + 6] = bWts[src + 2]
                packed[dst + 7] = bWts[src + 3]
            }
            val sBuf = ByteBuffer.allocateDirect(packed.size * 4)
                .order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                    put(packed)
                    position(0)
                }
            GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skinVbo)
            GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, packed.size * 4, sBuf, GLES30.GL_STATIC_DRAW)
            val skinStride = 8 * 4
            GLES30.glEnableVertexAttribArray(2)
            GLES30.glVertexAttribPointer(2, 4, GLES30.GL_FLOAT, false, skinStride, 0)
            GLES30.glEnableVertexAttribArray(3)
            GLES30.glVertexAttribPointer(3, 4, GLES30.GL_FLOAT, false, skinStride, 4 * 4)
        } else {
            skinVbo = 0
            GLES30.glDisableVertexAttribArray(2)
            GLES30.glVertexAttrib4f(2, 0f, 0f, 0f, 0f)
            GLES30.glDisableVertexAttribArray(3)
            GLES30.glVertexAttrib4f(3, 1f, 0f, 0f, 0f)
        }

        GLES30.glBindVertexArray(0)
    }

    fun draw() {
        GLES30.glBindVertexArray(vao)
        val mode = if (isLines) GLES30.GL_LINES else GLES30.GL_TRIANGLES
        GLES30.glDrawElements(mode, indexCount, indexType, 0)
        GLES30.glBindVertexArray(0)
    }

    fun release() {
        if (uvBuffer != 0) GLES30.glDeleteBuffers(1, intArrayOf(uvBuffer), 0)
        if (textures.isNotEmpty()) GLES30.glDeleteTextures(textures.size, textures.values.toIntArray(), 0)
        if (skinVbo != 0) {
            GLES30.glDeleteBuffers(3, intArrayOf(vbo, ibo, skinVbo), 0)
        } else {
            GLES30.glDeleteBuffers(2, intArrayOf(vbo, ibo), 0)
        }
        GLES30.glDeleteVertexArrays(1, intArrayOf(vao), 0)
    }
}

class PoserGLRenderer(
    private val onInitProgress: (Float) -> Unit = {}
) : GLSurfaceView.Renderer {

    @Volatile
    var snapshot: StudioRenderSnapshot = StudioRenderSnapshot()

    @Volatile
    private var viewWidth: Int = 1
    @Volatile
    private var viewHeight: Int = 1

    private val viewMatrix = FloatArray(16)
    private val projMatrix = FloatArray(16)
    private val viewProjMatrix = FloatArray(16)
    private val mvpMatrix = FloatArray(16)
    private val normalMatBuf = FloatArray(9)

    @Volatile
    private var lastViewProj = FloatArray(16)

    private var mainProgram = 0
    private var skyProgram = 0
    private var shadowProgram = 0
    private var skyVao = 0
    private var startupPhase = 0
    private var firstSceneFrameRendered = false

    // Real directional shadow map resources
    private var shadowFbo = 0
    private var shadowTex = 0
    private var shadowMapReady = false
    private val shadowMapSize = 1024
    private val lightViewMatrix = FloatArray(16)
    private val lightProjMatrix = FloatArray(16)
    private val lightViewProjMatrix = FloatArray(16)
    private val shadowMvpMatrix = FloatArray(16)

    // Shadow shader uniforms
    private var uShadowMvpLoc = -1
    private var uShadowSkinnedLoc = -1
    private var uShadowBoneMatsLoc = -1

    private val morphCache = HashMap<SegmentMorph, GpuMesh>()

    private fun characterMesh(item: RenderItem): GpuMesh? = when {
        item.hairStyle != null -> getHairMesh(item.hairStyle)
        item.morph != null -> morphCache.getOrPut(item.morph) { GpuMesh(item.morph.mesh()) }
        else -> getMesh(item.meshKey)
    }

    private val meshCache = HashMap<RenderMeshKey, GpuMesh>()
    private val hairCache = HashMap<HairStyle, GpuMesh>()
    private val customMeshCache = HashMap<String, GpuMesh>()
    private var gridMesh: GpuMesh? = null
    private val ringMeshes = arrayOfNulls<GpuMesh>(3)
    private val arrowMeshes = arrayOfNulls<GpuMesh>(3)
    private var skeletonLineVao = 0
    private var skeletonLineVbo = 0
    private val skeletonLineBuf: FloatBuffer = ByteBuffer.allocateDirect(256 * 6 * 4)
        .order(ByteOrder.nativeOrder()).asFloatBuffer()

    // Uniforms
    private var uMvpLoc = 0
    private var uModelLoc = 0
    private var uNormalMatLoc = 0
    private var uLightSpaceMatLoc = -1
    private var uColorLoc = 0
    private var useTextureLoc = -1
    private var uLightDirLoc = 0
    private var uCamPosLoc = 0
    private var uBrightnessLoc = 0
    private var uLightColorLoc = 0
    private var uGiLoc = 0
    private var uUnlitLoc = 0
    private var uHighlightLoc = 0
    private var uSkinnedLoc = 0
    private var uBoneMatsLoc = 0
    private var uRoughnessLoc = 0
    private var uMetallicLoc = 0
    private var uAlphaLoc = 0
    private var uShadowMapLoc = -1
    private var uShadowsEnabledLoc = -1
    private var uIsGroundLoc = -1
    private var uGroundBaseAlphaLoc = -1
    private var uExtraLightCountLoc = 0
    private var uExtraLightPosLoc = 0
    private var uExtraLightColorLoc = 0
    private var uExtraLightParamsLoc = 0 // x=intensity, y=radius, z=type
    private var uSkyHorizonLoc = 0
    private var uSkyZenithLoc = 0
    private var uSkyGroundLoc = 0

    // Reusable buffers for extra light uniforms
    private val extraLightPosBuf = FloatArray(4 * 3)
    private val extraLightColorBuf = FloatArray(4 * 3)
    private val extraLightParamsBuf = FloatArray(4 * 3)

    @Volatile
    private var pendingCaptureCallback: ((Bitmap?) -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    fun requestCapture(callback: (Bitmap?) -> Unit) {
        pendingCaptureCallback = callback
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_CULL_FACE)
        GLES30.glCullFace(GLES30.GL_BACK)
        GLES30.glLineWidth(2.0f)

        // Reset all GPU handles/caches in case the EGL context was recreated.
        morphCache.clear()
        meshCache.clear()
        hairCache.clear()
        customMeshCache.clear()
        gridMesh = null
        ringMeshes.fill(null)
        arrowMeshes.fill(null)
        mainProgram = 0
        shadowProgram = 0
        shadowFbo = 0
        shadowTex = 0
        shadowMapReady = false
        skeletonLineVao = 0
        skeletonLineVbo = 0
        startupPhase = 0
        firstSceneFrameRendered = false

        // Keep onSurfaceCreated minimal so the first eglSwapBuffers completes well under
        // Android's 1000ms SurfaceSyncGroup timeout. Heavy programs, shadow FBO, and meshes
        // are initialized progressively across the next few frames and lazily on first use.
        skyProgram = buildProgram(SKY_VERTEX_SHADER, SKY_FRAGMENT_SHADER)
        uSkyHorizonLoc = GLES30.glGetUniformLocation(skyProgram, "uSkyHorizon")
        uSkyZenithLoc = GLES30.glGetUniformLocation(skyProgram, "uSkyZenith")
        uSkyGroundLoc = GLES30.glGetUniformLocation(skyProgram, "uSkyGround")

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        skyVao = vaos[0]

        onInitProgress(0.20f)
    }

    private fun initMainProgramsAndBuffers() {
        mainProgram = buildProgram(VERTEX_SHADER, FRAGMENT_SHADER)
        shadowProgram = buildProgram(SHADOW_VERTEX_SHADER, SHADOW_FRAGMENT_SHADER)

        uShadowMvpLoc = GLES30.glGetUniformLocation(shadowProgram, "uLightMVP")
        uShadowSkinnedLoc = GLES30.glGetUniformLocation(shadowProgram, "uSkinned")
        uShadowBoneMatsLoc = GLES30.glGetUniformLocation(shadowProgram, "uBoneMats")

        uMvpLoc = GLES30.glGetUniformLocation(mainProgram, "uMVP")
        uModelLoc = GLES30.glGetUniformLocation(mainProgram, "uModel")
        uNormalMatLoc = GLES30.glGetUniformLocation(mainProgram, "uNormalMat")
        uLightSpaceMatLoc = GLES30.glGetUniformLocation(mainProgram, "uLightSpaceMat")
        useTextureLoc = GLES30.glGetUniformLocation(mainProgram, "uUseTexture")
        uColorLoc = GLES30.glGetUniformLocation(mainProgram, "uColor")
        uLightDirLoc = GLES30.glGetUniformLocation(mainProgram, "uLightDir")
        uCamPosLoc = GLES30.glGetUniformLocation(mainProgram, "uCamPos")
        uBrightnessLoc = GLES30.glGetUniformLocation(mainProgram, "uBrightness")
        uLightColorLoc = GLES30.glGetUniformLocation(mainProgram, "uLightColor")
        uGiLoc = GLES30.glGetUniformLocation(mainProgram, "uGI")
        uUnlitLoc = GLES30.glGetUniformLocation(mainProgram, "uUnlit")
        uHighlightLoc = GLES30.glGetUniformLocation(mainProgram, "uHighlight")
        uSkinnedLoc = GLES30.glGetUniformLocation(mainProgram, "uSkinned")
        uBoneMatsLoc = GLES30.glGetUniformLocation(mainProgram, "uBoneMats")
        uRoughnessLoc = GLES30.glGetUniformLocation(mainProgram, "uRoughness")
        uMetallicLoc = GLES30.glGetUniformLocation(mainProgram, "uMetallic")
        uAlphaLoc = GLES30.glGetUniformLocation(mainProgram, "uAlpha")
        uShadowMapLoc = GLES30.glGetUniformLocation(mainProgram, "uShadowMap")
        uShadowsEnabledLoc = GLES30.glGetUniformLocation(mainProgram, "uShadowsEnabled")
        uIsGroundLoc = GLES30.glGetUniformLocation(mainProgram, "uIsGround")
        uGroundBaseAlphaLoc = GLES30.glGetUniformLocation(mainProgram, "uGroundBaseAlpha")
        uExtraLightCountLoc = GLES30.glGetUniformLocation(mainProgram, "uExtraLightCount")
        uExtraLightPosLoc = GLES30.glGetUniformLocation(mainProgram, "uExtraLightPos")
        uExtraLightColorLoc = GLES30.glGetUniformLocation(mainProgram, "uExtraLightColor")
        uExtraLightParamsLoc = GLES30.glGetUniformLocation(mainProgram, "uExtraLightParams")

        val skelVaos = IntArray(1)
        val skelVbos = IntArray(1)
        GLES30.glGenVertexArrays(1, skelVaos, 0)
        GLES30.glGenBuffers(1, skelVbos, 0)
        skeletonLineVao = skelVaos[0]
        skeletonLineVbo = skelVbos[0]
        GLES30.glBindVertexArray(skeletonLineVao)
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skeletonLineVbo)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, 256 * 6 * 4, null, GLES30.GL_DYNAMIC_DRAW)
        GLES30.glEnableVertexAttribArray(0)
        GLES30.glVertexAttribPointer(0, 3, GLES30.GL_FLOAT, false, 6 * 4, 0)
        GLES30.glEnableVertexAttribArray(1)
        GLES30.glVertexAttribPointer(1, 3, GLES30.GL_FLOAT, false, 6 * 4, 3 * 4)
        GLES30.glBindVertexArray(0)
    }

    private fun initGizmoAndGridMeshes() {
        gridMesh = GpuMesh(MeshGenerator.gridLines(6))
        for (axis in 0..2) {
            ringMeshes[axis] = GpuMesh(MeshGenerator.gizmoRing(axis, 0.26f))
            arrowMeshes[axis] = GpuMesh(MeshGenerator.gizmoArrow(axis, 0.38f))
        }
    }

    private fun getMesh(key: RenderMeshKey): GpuMesh {
        return meshCache.getOrPut(key) {
            val data = when (key) {
                RenderMeshKey.SPHERE -> MeshGenerator.sphere(0.5f)
                RenderMeshKey.CUBE -> MeshGenerator.box(1f, 1f, 1f)
                RenderMeshKey.CONE -> MeshGenerator.cone()
                RenderMeshKey.CYLINDER -> MeshGenerator.cylinder()
                RenderMeshKey.HEX -> MeshGenerator.hexPrism()
                RenderMeshKey.PYRAMID -> MeshGenerator.pyramid()
                RenderMeshKey.RECTANGLE -> MeshGenerator.rectangle()
                RenderMeshKey.STAIRS -> MeshGenerator.stairs()
                RenderMeshKey.TORUS -> MeshGenerator.torus()
                RenderMeshKey.WALL -> MeshGenerator.wall()
                RenderMeshKey.CHAIR -> MeshGenerator.chair()
                RenderMeshKey.STOOL -> MeshGenerator.stool()
                RenderMeshKey.TABLE -> MeshGenerator.table()
                RenderMeshKey.SOFA -> MeshGenerator.sofa()
                RenderMeshKey.LAMP -> MeshGenerator.lamp()
                RenderMeshKey.PEDESTAL -> MeshGenerator.pedestal()
                RenderMeshKey.HEAD -> MeshGenerator.headSculpt()
                RenderMeshKey.PLANAR_HEAD -> MeshGenerator.planarHead()
                RenderMeshKey.LIMB_CAPSULE -> MeshGenerator.limbCapsule()
                RenderMeshKey.TORSO_WEDGE -> MeshGenerator.torsoWedge()
                RenderMeshKey.SCULPTED_TORSO -> MeshGenerator.sculptedTorso()
                RenderMeshKey.SCULPTED_PELVIS -> MeshGenerator.sculptedPelvis()
                RenderMeshKey.SCULPTED_ABDOMEN -> MeshGenerator.sculptedAbdomen()
                RenderMeshKey.SCULPTED_UPPER_ARM -> MeshGenerator.sculptedUpperArm()
                RenderMeshKey.SCULPTED_FOREARM -> MeshGenerator.sculptedForearm()
                RenderMeshKey.SCULPTED_THIGH -> MeshGenerator.sculptedThigh()
                RenderMeshKey.SCULPTED_SHIN -> MeshGenerator.sculptedShin()
                RenderMeshKey.SCULPTED_HAND -> MeshGenerator.sculptedHand()
                RenderMeshKey.SCULPTED_FOOT -> MeshGenerator.sculptedFoot()
                RenderMeshKey.SHADOW_DISC -> MeshGenerator.shadowDisc(28)
                RenderMeshKey.FLOOR_PLANE -> MeshGenerator.floorPlane(8f)
            }
            GpuMesh(data)
        }
    }

    private fun getHairMesh(style: HairStyle): GpuMesh? {
        if (style == HairStyle.NAKED) return null
        return hairCache.getOrPut(style) {
            GpuMesh(MeshGenerator.hairMesh(style))
        }
    }

    private fun drawSkyBackdrop(state: StudioRenderSnapshot) {
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)

        val tod = state.light.timeOfDay
        if (state.showSky) {
            GLES30.glClearColor(tod.horizonRgb.r, tod.horizonRgb.g, tod.horizonRgb.b, 1f)
        } else {
            GLES30.glClearColor(0.11f, 0.125f, 0.16f, 1f)
        }
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT or GLES30.GL_DEPTH_BUFFER_BIT)

        if (state.showSky && skyProgram != 0) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            GLES30.glUseProgram(skyProgram)
            GLES30.glUniform3f(uSkyHorizonLoc, tod.horizonRgb.r, tod.horizonRgb.g, tod.horizonRgb.b)
            GLES30.glUniform3f(uSkyZenithLoc, tod.zenithRgb.r, tod.zenithRgb.g, tod.zenithRgb.b)
            GLES30.glUniform3f(uSkyGroundLoc, tod.groundRgb.r, tod.groundRgb.g, tod.groundRgb.b)
            GLES30.glBindVertexArray(skyVao)
            GLES30.glDrawArrays(GLES30.GL_TRIANGLES, 0, 3)
            GLES30.glBindVertexArray(0)
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        }
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        viewWidth = width.coerceAtLeast(1)
        viewHeight = height.coerceAtLeast(1)
        GLES30.glViewport(0, 0, viewWidth, viewHeight)
    }

    override fun onDrawFrame(gl: GL10?) {
        val state = snapshot

        when (startupPhase) {
            0 -> {
                // Swap a fast sky frame immediately to satisfy SurfaceSyncGroup.
                drawSkyBackdrop(state)
                startupPhase = 1
                onInitProgress(0.45f)
                return
            }
            1 -> {
                initMainProgramsAndBuffers()
                drawSkyBackdrop(state)
                startupPhase = 2
                onInitProgress(0.75f)
                return
            }
            2 -> {
                initShadowMap()
                initGizmoAndGridMeshes()
                drawSkyBackdrop(state)
                startupPhase = 3
                onInitProgress(0.95f)
                return
            }
        }
        if (mainProgram == 0) return

        val lightDir = computeLightDirection(state.light)

        // A library entry can outlive its last scene instance. Remapping a skeleton
        // also replaces the skin buffers without changing the model ID.
        if (customMeshCache.isNotEmpty()) {
            val active = state.characters.mapNotNullTo(mutableSetOf()) { it.customMeshId }
            state.props.mapNotNullTo(active) { it.customMeshId }
            customMeshCache.entries.removeAll { (id, gpu) ->
                val stale = id !in active || state.importedMeshes[id]?.meshData !== gpu.data
                if (stale) gpu.release()
                stale
            }
        }

        // Build all character scenes once per frame and reuse across shadow & main passes
        val preparedChars = ArrayList<PreparedCharacter>(state.characters.size)
        val builtCharacters = ArrayList<Pair<CharacterEntity, BuiltCharacterScene>>(state.characters.size)
        for (ch in state.characters) {
            val customMeshId = ch.customMeshId
            val customAsset = if (customMeshId != null) state.importedMeshes[customMeshId] else null
            if (customAsset != null && customMeshId != null) {
                val (charMat, centerWorld) = characterCustomModelMatrix(ch, customAsset)
                val gpuMesh = customMeshCache[customMeshId]
                    ?: GpuMesh(customAsset.meshData).also { customMeshCache[customMeshId] = it }
                val built = SkeletonBuilder.buildRiggedAssetScene(
                    ch = ch,
                    asset = customAsset,
                    selectedEntityId = state.selectedEntityId,
                    selectedJoint = state.selectedJoint,
                    selectedPart = state.selectedPart
                )
                builtCharacters.add(ch to built)
                preparedChars.add(PreparedCharacter(ch, built, gpuMesh, charMat, centerWorld))
            } else {
                val built = SkeletonBuilder.buildCharacter(
                    ch = ch,
                    showSportswear = state.showSportswear,
                    selectedEntityId = state.selectedEntityId,
                    selectedJoint = state.selectedJoint,
                    selectedPart = state.selectedPart
                )
                builtCharacters.add(ch to built)
                preparedChars.add(PreparedCharacter(ch, built, null, null, null))
            }
        }

        // Both passes share the same deformed vertices. Retire obsolete slider values promptly.
        if (morphCache.isNotEmpty()) {
            val active = mutableSetOf<SegmentMorph>()
            for (pc in preparedChars) pc.built.renderItems.mapNotNullTo(active) { it.morph }
            morphCache.entries.removeAll { (shape, mesh) ->
                if (shape in active) false else {
                    mesh.release()
                    true
                }
            }
        }

        // 1. Real Directional Shadow Map Depth Pass (characters, rigged imports, props)
        val useShadowMap = state.light.showShadows && shadowMapReady && shadowProgram != 0
        if (useShadowMap) {
            renderShadowMapPass(state, lightDir, preparedChars)
        }

        // 2. Restore main viewport and draw sky backdrop
        drawSkyBackdrop(state)

        val camPos = computeCameraPosition(state.camera)
        val up = if (kotlin.math.abs(state.camera.elevationDeg) > 88f) {
            val azRad = state.camera.azimuthDeg * PI.toFloat() / 180f
            Vec3(-sin(azRad), 0f, -cos(azRad))
        } else {
            Vec3(0f, 1f, 0f)
        }
        Matrix.setLookAtM(
            viewMatrix, 0,
            camPos.x, camPos.y, camPos.z,
            state.camera.target.x, state.camera.target.y, state.camera.target.z,
            up.x, up.y, up.z
        )
        val aspect = viewWidth.toFloat() / viewHeight.toFloat()
        if (state.camera.projection == CameraProjection.ORTHOGRAPHIC) {
            val halfH = (state.camera.distance * tan((state.camera.fovDeg * 0.5f * PI.toFloat() / 180f).toDouble()).toFloat())
                .coerceIn(0.45f, 8.0f)
            val halfW = halfH * aspect
            Matrix.orthoM(projMatrix, 0, -halfW, halfW, -halfH, halfH, -25f, 80f)
        } else {
            Matrix.perspectiveM(projMatrix, 0, state.camera.fovDeg, aspect, 0.1f, 100f)
        }
        Matrix.multiplyMM(viewProjMatrix, 0, projMatrix, 0, viewMatrix, 0)
        lastViewProj = viewProjMatrix.copyOf()

        GLES30.glUseProgram(mainProgram)
        val lightColor = kelvinToRgb(state.light.colorTemperatureK)
        GLES30.glUniform3f(uLightDirLoc, lightDir.x, lightDir.y, lightDir.z)
        GLES30.glUniform3f(uCamPosLoc, camPos.x, camPos.y, camPos.z)
        GLES30.glUniform1f(uBrightnessLoc, state.light.brightness)
        GLES30.glUniform3f(uLightColorLoc, lightColor.r, lightColor.g, lightColor.b)
        GLES30.glUniform1f(uGiLoc, state.light.giStrength)
        GLES30.glUniform1f(uAlphaLoc, 1.0f)
        GLES30.glUniform1f(uRoughnessLoc, 0.62f)
        GLES30.glUniform1f(uMetallicLoc, 0.0f)
        if (uIsGroundLoc >= 0) GLES30.glUniform1f(uIsGroundLoc, 0f)
        if (uLightSpaceMatLoc >= 0) {
            GLES30.glUniformMatrix4fv(uLightSpaceMatLoc, 1, false, lightViewProjMatrix, 0)
        }
        if (uShadowsEnabledLoc >= 0) {
            GLES30.glUniform1f(uShadowsEnabledLoc, if (useShadowMap) 1f else 0f)
        }
        if (uShadowMapLoc >= 0 && shadowTex != 0) {
            GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
            GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
            GLES30.glUniform1i(uShadowMapLoc, 1)
            GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        }

        // Upload up to 4 active extra scene lights
        val activeExtras = state.light.extraLights.filter { it.enabled }.take(4)
        for (i in activeExtras.indices) {
            val l = activeExtras[i]
            val o = i * 3
            extraLightPosBuf[o] = l.position.x
            extraLightPosBuf[o + 1] = l.position.y
            extraLightPosBuf[o + 2] = l.position.z
            extraLightColorBuf[o] = l.color.r
            extraLightColorBuf[o + 1] = l.color.g
            extraLightColorBuf[o + 2] = l.color.b
            extraLightParamsBuf[o] = l.intensity
            extraLightParamsBuf[o + 1] = l.radius.coerceAtLeast(0.5f)
            extraLightParamsBuf[o + 2] = when (l.type) {
                SceneLightType.DIRECTIONAL -> 0f
                SceneLightType.POINT -> 1f
                SceneLightType.SPOT -> 2f
            }
        }
        if (uExtraLightCountLoc >= 0) {
            GLES30.glUniform1i(uExtraLightCountLoc, activeExtras.size)
        }
        if (activeExtras.isNotEmpty()) {
            if (uExtraLightPosLoc >= 0) {
                GLES30.glUniform3fv(uExtraLightPosLoc, activeExtras.size, extraLightPosBuf, 0)
            }
            if (uExtraLightColorLoc >= 0) {
                GLES30.glUniform3fv(uExtraLightColorLoc, activeExtras.size, extraLightColorBuf, 0)
            }
            if (uExtraLightParamsLoc >= 0) {
                GLES30.glUniform3fv(uExtraLightParamsLoc, activeExtras.size, extraLightParamsBuf, 0)
            }
        }

        // Draw Ground Grid
        if (state.showGrid && !state.previewMode) {
            val gridColor = if (state.showSky) RgbColor(0.75f, 0.82f, 0.90f) else RgbColor(0.32f, 0.36f, 0.44f)
            drawMeshUnlit(gridMesh, Math3D.identity(), gridColor)
        }

        // Draw Real Shadow Receiver Plane + Subtle Ground Contact AO
        if (state.light.showShadows) {
            if (useShadowMap) {
                drawShadowReceiverPlane(state)
            }
            drawGroundShadows(state, lightDir, includeDirectionalBlob = !useShadowMap)
        }

        // Draw Characters
        var activeGizmoPos: Vec3? = null
        var activeGizmoRotMat: FloatArray? = null

        for (pc in preparedChars) {
            val ch = pc.character
            val built = pc.built
            val gpuMesh = pc.customGpuMesh
            val charMat = pc.customWorldMat
            val centerWorld = pc.customCenterWorld
            if (gpuMesh != null && charMat != null && centerWorld != null) {
                val isSel = !state.previewMode && state.selectedEntityId == ch.id
                GLES30.glDisable(GLES30.GL_CULL_FACE)
                drawMeshLit(
                    mesh = gpuMesh,
                    model = charMat,
                    color = ch.bodyColor,
                    highlight = if (isSel) 1f else 0f,
                    boneMatrices = built.skinMatrices,
                    roughness = ch.material.roughness,
                    metallic = ch.material.metallic
                )
                GLES30.glEnable(GLES30.GL_CULL_FACE)
                if (!state.previewMode && !state.skeletonDragMode && state.selectedEntityId == ch.id) {
                    if (state.selectedPart == SelectedPart.SKEL_MODEL) {
                        activeGizmoPos = centerWorld
                        activeGizmoRotMat = Math3D.rotateEulerDeg(
                            Math3D.translate(Math3D.identity(), centerWorld.x, centerWorld.y, centerWorld.z),
                            ch.rotationEuler.x, ch.rotationEuler.y, ch.rotationEuler.z
                        )
                    } else {
                        val jId = state.selectedJoint ?: JointId.HEAD
                        val jm = built.jointTransforms[jId]
                        if (jm != null) {
                            val p = Math3D.transformPoint(jm, Vec3())
                            activeGizmoPos = p
                            activeGizmoRotMat = Math3D.translate(Math3D.identity(), p.x, p.y, p.z)
                        }
                    }
                }
                continue
            }

            for (item in built.renderItems) {
                val mesh = characterMesh(item)
                drawMeshLit(
                    mesh = mesh,
                    model = item.modelMatrix,
                    color = item.color,
                    highlight = if (!state.previewMode && item.isHighlighted) 1f else 0f,
                    roughness = item.roughness,
                    metallic = item.metallic
                )
            }
            if (!state.previewMode && !state.skeletonDragMode && state.selectedEntityId == ch.id) {
                when (state.selectedPart) {
                    SelectedPart.SKEL_MODEL -> {
                        activeGizmoPos = ch.position + Vec3(0f, 0.9f * ch.scale, 0f)
                        activeGizmoRotMat = Math3D.rotateEulerDeg(
                            Math3D.translate(Math3D.identity(), activeGizmoPos.x, activeGizmoPos.y, activeGizmoPos.z),
                            ch.rotationEuler.x, ch.rotationEuler.y, ch.rotationEuler.z
                        )
                    }
                    SelectedPart.HEAD, SelectedPart.HAIR -> {
                        val jm = built.jointTransforms[JointId.HEAD]
                        if (jm != null) {
                            activeGizmoPos = built.headCenter
                            activeGizmoRotMat = Math3D.translate(Math3D.identity(), activeGizmoPos.x, activeGizmoPos.y, activeGizmoPos.z)
                        }
                    }
                    SelectedPart.CONTROL, SelectedPart.HAND -> {
                        val jId = state.selectedJoint
                        val jm = if (jId != null) built.jointTransforms[jId] else null
                        if (jm != null) {
                            val p = Math3D.transformPoint(jm, Vec3())
                            activeGizmoPos = p
                            activeGizmoRotMat = Math3D.translate(Math3D.identity(), p.x, p.y, p.z)
                        }
                    }
                    else -> Unit
                }
            }
        }

        // Draw Props
        for (prop in state.props) {
            var m = Math3D.identity()
            m = Math3D.translate(m, prop.position.x, prop.position.y, prop.position.z)
            m = Math3D.rotateEulerDeg(m, prop.rotationEuler.x, prop.rotationEuler.y, prop.rotationEuler.z)
            m = Math3D.scale(m, prop.scale.x, prop.scale.y, prop.scale.z)
            val meshId = prop.customMeshId.takeIf { prop.type == PropType.CUSTOM_MODEL }
            val isCustom = meshId != null
            val mesh = if (meshId != null) {
                customMeshCache[meshId] ?: state.importedMeshes[meshId]?.let { asset ->
                    GpuMesh(asset.meshData).also { customMeshCache[meshId] = it }
                }
            } else {
                getMesh(propMeshKey(prop.type))
            }
            val isSel = !state.previewMode && state.selectedEntityId == prop.id && state.selectedPart == SelectedPart.MODEL
            if (isCustom) GLES30.glDisable(GLES30.GL_CULL_FACE)
            drawMeshLit(
                mesh = mesh,
                model = m,
                color = prop.color,
                highlight = if (isSel) 1f else 0f,
                roughness = prop.material.roughness,
                metallic = prop.material.metallic
            )
            if (isCustom) GLES30.glEnable(GLES30.GL_CULL_FACE)
            if (isSel) {
                activeGizmoPos = prop.position
                activeGizmoRotMat = Math3D.rotateEulerDeg(
                    Math3D.translate(Math3D.identity(), prop.position.x, prop.position.y, prop.position.z),
                    prop.rotationEuler.x, prop.rotationEuler.y, prop.rotationEuler.z
                )
            }
        }

        // Draw Directional Light Sphere Gizmo & Extra Light Indicators
        if (!state.previewMode) {
            val lightPos = lightGizmoPosition(state.light)
            val isLightSel = state.selectedPart == SelectedPart.LIGHT
            var lm = Math3D.translate(Math3D.identity(), lightPos.x, lightPos.y, lightPos.z)
            lm = Math3D.scale(lm, 0.22f, 0.22f, 0.22f)
            val sunColor = if (isLightSel) {
                RgbColor(
                    (lightColor.r * 0.7f + 0.3f).coerceIn(0f, 1f),
                    (lightColor.g * 0.7f + 0.3f).coerceIn(0f, 1f),
                    (lightColor.b * 0.7f + 0.3f).coerceIn(0f, 1f)
                )
            } else {
                lightColor
            }
            drawMeshUnlit(getMesh(RenderMeshKey.SPHERE), lm, sunColor)
            if (isLightSel) {
                activeGizmoPos = lightPos
                activeGizmoRotMat = Math3D.translate(Math3D.identity(), lightPos.x, lightPos.y, lightPos.z)
            }

            // Extra light bulb markers
            for (extra in state.light.extraLights) {
                if (!extra.enabled) continue
                var em = Math3D.translate(Math3D.identity(), extra.position.x, extra.position.y, extra.position.z)
                val sz = when (extra.type) {
                    SceneLightType.DIRECTIONAL -> 0.16f
                    SceneLightType.POINT -> 0.12f
                    SceneLightType.SPOT -> 0.14f
                }
                em = Math3D.scale(em, sz, sz, sz)
                drawMeshUnlit(getMesh(RenderMeshKey.SPHERE), em, extra.color)
            }
        }

        // Draw X-Ray Skeleton Drag Rig Overlay (when Skeleton Drag Mode is active)
        if (!state.previewMode && state.skeletonDragMode && builtCharacters.isNotEmpty()) {
            drawSkeletonOverlay(state, builtCharacters)
        }

        // Draw Active 3D Transform Gizmo on top (depth test disabled for clean studio visibility)
        if (!state.previewMode && activeGizmoPos != null && activeGizmoRotMat != null) {
            GLES30.glDisable(GLES30.GL_DEPTH_TEST)
            val axisColors = arrayOf(
                RgbColor(0.96f, 0.30f, 0.30f), // X Red
                RgbColor(0.30f, 0.92f, 0.45f), // Y Green
                RgbColor(0.30f, 0.62f, 0.98f)  // Z Blue
            )
            val useTranslate = state.manipulatorMode == ManipulatorMode.TRANSLATE &&
                (state.selectedPart == SelectedPart.MODEL || state.selectedPart == SelectedPart.SKEL_MODEL)
            for (axis in 0..2) {
                val c = if (state.activeGizmoAxis == axis) RgbColor(1f, 0.95f, 0.35f) else axisColors[axis]
                val gizMesh = if (useTranslate) arrowMeshes[axis] else ringMeshes[axis]
                drawMeshUnlit(gizMesh, activeGizmoRotMat, c)
            }
            GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        }

        // Handle pending PNG screenshot capture from UI
        val captureCb = pendingCaptureCallback
        if (captureCb != null) {
            pendingCaptureCallback = null
            val bmp = readFramebufferBitmap(viewWidth, viewHeight)
            mainHandler.post { captureCb(bmp) }
        }

        if (!firstSceneFrameRendered) {
            firstSceneFrameRendered = true
            onInitProgress(1.0f)
        }
    }

    private data class PreparedCharacter(
        val character: CharacterEntity,
        val built: BuiltCharacterScene,
        val customGpuMesh: GpuMesh?,
        val customWorldMat: FloatArray?,
        val customCenterWorld: Vec3?
    )

    private fun initShadowMap() {
        shadowMapReady = false
        val fbos = IntArray(1)
        val texs = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        GLES30.glGenTextures(1, texs, 0)
        shadowFbo = fbos[0]
        shadowTex = texs[0]

        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, shadowTex)
        GLES30.glTexImage2D(
            GLES30.GL_TEXTURE_2D,
            0,
            GLES30.GL_DEPTH_COMPONENT24,
            shadowMapSize,
            shadowMapSize,
            0,
            GLES30.GL_DEPTH_COMPONENT,
            GLES30.GL_UNSIGNED_INT,
            null
        )
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_NEAREST)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER,
            GLES30.GL_DEPTH_ATTACHMENT,
            GLES30.GL_TEXTURE_2D,
            shadowTex,
            0
        )
        val noneBuf = intArrayOf(GLES30.GL_NONE)
        GLES30.glDrawBuffers(1, noneBuf, 0)
        GLES30.glReadBuffer(GLES30.GL_NONE)

        var status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        if (status != GLES30.GL_FRAMEBUFFER_COMPLETE) {
            // Fallback to 16-bit depth for older/software drivers
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D,
                0,
                GLES30.GL_DEPTH_COMPONENT16,
                shadowMapSize,
                shadowMapSize,
                0,
                GLES30.GL_DEPTH_COMPONENT,
                GLES30.GL_UNSIGNED_SHORT,
                null
            )
            GLES30.glFramebufferTexture2D(
                GLES30.GL_FRAMEBUFFER,
                GLES30.GL_DEPTH_ATTACHMENT,
                GLES30.GL_TEXTURE_2D,
                shadowTex,
                0
            )
            status = GLES30.glCheckFramebufferStatus(GLES30.GL_FRAMEBUFFER)
        }
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, 0)
        shadowMapReady = status == GLES30.GL_FRAMEBUFFER_COMPLETE
        if (!shadowMapReady) {
            Log.e("PoserGLRenderer", "Shadow map FBO incomplete: status=$status")
        }
    }

    private fun renderShadowMapPass(
        state: StudioRenderSnapshot,
        lightDir: Vec3,
        preparedChars: List<PreparedCharacter>
    ) {
        // Compute tight bounding center around characters and props
        var cx = 0f
        var cz = 0f
        var count = 0
        var maxDistSq = 1.6f * 1.6f
        for (pc in preparedChars) {
            cx += pc.character.position.x
            cz += pc.character.position.z
            count++
        }
        for (p in state.props) {
            cx += p.position.x
            cz += p.position.z
            count++
        }
        if (count > 0) {
            cx /= count
            cz /= count
        }
        for (pc in preparedChars) {
            val dx = pc.character.position.x - cx
            val dz = pc.character.position.z - cz
            val r = dx * dx + dz * dz + 2.2f * pc.character.scale * pc.character.scale
            if (r > maxDistSq) maxDistSq = r
        }
        for (p in state.props) {
            val dx = p.position.x - cx
            val dz = p.position.z - cz
            val r = dx * dx + dz * dz + 1.4f
            if (r > maxDistSq) maxDistSq = r
        }
        val halfExtent = kotlin.math.sqrt(maxDistSq).coerceIn(3.2f, 6.8f)
        val centerY = 0.85f
        val lightDist = 10.0f
        val lx = cx + lightDir.x * lightDist
        val ly = centerY + lightDir.y * lightDist
        val lz = cz + lightDir.z * lightDist
        val upY = if (kotlin.math.abs(lightDir.y) > 0.96f) 0f else 1f
        val upZ = if (kotlin.math.abs(lightDir.y) > 0.96f) 1f else 0f

        Matrix.setLookAtM(lightViewMatrix, 0, lx, ly, lz, cx, centerY, cz, 0f, upY, upZ)
        Matrix.orthoM(lightProjMatrix, 0, -halfExtent, halfExtent, -halfExtent, halfExtent, 1.0f, 22.0f)
        Matrix.multiplyMM(lightViewProjMatrix, 0, lightProjMatrix, 0, lightViewMatrix, 0)

        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, shadowFbo)
        GLES30.glViewport(0, 0, shadowMapSize, shadowMapSize)
        GLES30.glDepthMask(true)
        GLES30.glClear(GLES30.GL_DEPTH_BUFFER_BIT)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
        GLES30.glEnable(GLES30.GL_POLYGON_OFFSET_FILL)
        GLES30.glPolygonOffset(1.8f, 2.5f)
        GLES30.glColorMask(false, false, false, false)

        GLES30.glUseProgram(shadowProgram)

        for (pc in preparedChars) {
            val gpuMesh = pc.customGpuMesh
            val charMat = pc.customWorldMat
            if (gpuMesh != null && charMat != null) {
                GLES30.glDisable(GLES30.GL_CULL_FACE)
                drawMeshShadow(gpuMesh, charMat, pc.built.skinMatrices)
                GLES30.glEnable(GLES30.GL_CULL_FACE)
            } else {
                for (item in pc.built.renderItems) {
                    val mesh = characterMesh(item)
                    drawMeshShadow(mesh, item.modelMatrix, null)
                }
            }
        }

        for (prop in state.props) {
            var m = Math3D.identity()
            m = Math3D.translate(m, prop.position.x, prop.position.y, prop.position.z)
            m = Math3D.rotateEulerDeg(m, prop.rotationEuler.x, prop.rotationEuler.y, prop.rotationEuler.z)
            m = Math3D.scale(m, prop.scale.x, prop.scale.y, prop.scale.z)
            val meshId = prop.customMeshId.takeIf { prop.type == PropType.CUSTOM_MODEL }
            val isCustom = meshId != null
            val mesh = if (meshId != null) {
                customMeshCache[meshId] ?: state.importedMeshes[meshId]?.let { asset ->
                    GpuMesh(asset.meshData).also { customMeshCache[meshId] = it }
                }
            } else {
                getMesh(propMeshKey(prop.type))
            }
            if (isCustom) GLES30.glDisable(GLES30.GL_CULL_FACE)
            drawMeshShadow(mesh, m, null)
            if (isCustom) GLES30.glEnable(GLES30.GL_CULL_FACE)
        }

        GLES30.glColorMask(true, true, true, true)
        GLES30.glDisable(GLES30.GL_POLYGON_OFFSET_FILL)
    }

    private fun drawMeshShadow(mesh: GpuMesh?, model: FloatArray, boneMatrices: FloatArray?) {
        if (mesh == null) return
        Matrix.multiplyMM(shadowMvpMatrix, 0, lightViewProjMatrix, 0, model, 0)
        if (uShadowMvpLoc >= 0) {
            GLES30.glUniformMatrix4fv(uShadowMvpLoc, 1, false, shadowMvpMatrix, 0)
        }
        if (boneMatrices != null && boneMatrices.size >= JointId.entries.size * 16) {
            if (uShadowSkinnedLoc >= 0) GLES30.glUniform1f(uShadowSkinnedLoc, 1f)
            if (uShadowBoneMatsLoc >= 0) {
                GLES30.glUniformMatrix4fv(uShadowBoneMatsLoc, JointId.entries.size, false, boneMatrices, 0)
            }
        } else {
            if (uShadowSkinnedLoc >= 0) GLES30.glUniform1f(uShadowSkinnedLoc, 0f)
        }
        mesh.draw()
    }

    private fun drawShadowReceiverPlane(state: StudioRenderSnapshot) {
        val floor = getMesh(RenderMeshKey.FLOOR_PLANE)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)

        val model = Math3D.translate(Math3D.identity(), 0f, -0.002f, 0f)
        Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, model, 0)
        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModelLoc, 1, false, model, 0)
        if (uNormalMatLoc >= 0) {
            computeNormalMatrix(model, normalMatBuf)
            GLES30.glUniformMatrix3fv(uNormalMatLoc, 1, false, normalMatBuf, 0)
        }
        GLES30.glUniform3f(uColorLoc, 0.04f, 0.06f, 0.11f)
        GLES30.glUniform1f(uUnlitLoc, 0f)
        GLES30.glUniform1f(uSkinnedLoc, 0f)
        GLES30.glUniform1f(uHighlightLoc, 0f)
        if (uIsGroundLoc >= 0) GLES30.glUniform1f(uIsGroundLoc, 1f)
        val baseAlpha = if (state.showSky) 0.34f else 0.48f
        if (uGroundBaseAlphaLoc >= 0) GLES30.glUniform1f(uGroundBaseAlphaLoc, baseAlpha)

        floor.draw()

        if (uIsGroundLoc >= 0) GLES30.glUniform1f(uIsGroundLoc, 0f)
        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun drawGroundShadows(
        state: StudioRenderSnapshot,
        lightDir: Vec3,
        includeDirectionalBlob: Boolean
    ) {
        val disc = getMesh(RenderMeshKey.SHADOW_DISC)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE_MINUS_SRC_ALPHA)
        GLES30.glDepthMask(false)

        val shadowCol = RgbColor(0.04f, 0.06f, 0.10f)
        val elevSin = lightDir.y.coerceAtLeast(0.24f)
        val shiftScale = (0.45f / elevSin).coerceIn(0.18f, 1.45f)
        val dirX = -lightDir.x * shiftScale
        val dirZ = -lightDir.z * shiftScale
        val baseAlpha = if (includeDirectionalBlob) {
            if (state.showSky) 0.24f else 0.38f
        } else {
            // Subtle contact AO only when real shadow map handles directional silhouettes
            if (state.showSky) 0.12f else 0.20f
        }

        for (ch in state.characters) {
            val s = ch.scale
            if (includeDirectionalBlob) {
                var castM = Math3D.translate(
                    Math3D.identity(),
                    ch.position.x + dirX * 0.65f * s,
                    0.002f,
                    ch.position.z + dirZ * 0.65f * s
                )
                val rotY = Math.toDegrees(kotlin.math.atan2(dirX.toDouble(), dirZ.toDouble())).toFloat()
                castM = Math3D.rotateEulerDeg(castM, 0f, rotY, 0f)
                castM = Math3D.scale(castM, 0.56f * s, 1f, (0.58f + shiftScale * 0.75f) * s)
                drawMeshUnlit(disc, castM, shadowCol, alpha = baseAlpha * 0.85f)
            }

            // Tight contact ambient occlusion under character stance
            var contactM = Math3D.translate(Math3D.identity(), ch.position.x, 0.001f, ch.position.z)
            contactM = Math3D.scale(contactM, 0.44f * s, 1f, 0.38f * s)
            drawMeshUnlit(disc, contactM, shadowCol, alpha = baseAlpha)
        }

        if (includeDirectionalBlob) {
            for (prop in state.props) {
                val rx = prop.scale.x.coerceAtLeast(0.2f)
                val rz = prop.scale.z.coerceAtLeast(0.2f)
                var pm = Math3D.translate(
                    Math3D.identity(),
                    prop.position.x + dirX * 0.22f * prop.scale.y,
                    0.002f,
                    prop.position.z + dirZ * 0.22f * prop.scale.y
                )
                pm = Math3D.scale(pm, rx * 0.92f, 1f, rz * 0.92f)
                drawMeshUnlit(disc, pm, shadowCol, alpha = baseAlpha * 0.78f)
            }
        }

        GLES30.glDepthMask(true)
        GLES30.glDisable(GLES30.GL_BLEND)
    }

    private fun readFramebufferBitmap(w: Int, h: Int): Bitmap? {
        if (w <= 0 || h <= 0) return null
        return try {
            val buf = ByteBuffer.allocateDirect(w * h * 4).order(ByteOrder.nativeOrder())
            buf.rewind()
            GLES30.glReadPixels(0, 0, w, h, GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, buf)
            buf.rewind()
            val pixels = IntArray(w * h)
            val flipped = IntArray(w * h)
            buf.asIntBuffer().get(pixels)
            for (y in 0 until h) {
                val srcRow = (h - 1 - y) * w
                val dstRow = y * w
                for (x in 0 until w) {
                    val rgba = pixels[srcRow + x]
                    val r = rgba and 0xFF
                    val g = (rgba shr 8) and 0xFF
                    val b = (rgba shr 16) and 0xFF
                    flipped[dstRow + x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            Bitmap.createBitmap(flipped, w, h, Bitmap.Config.ARGB_8888)
        } catch (_: Throwable) {
            null
        }
    }

    private fun drawSkeletonOverlay(
        state: StudioRenderSnapshot,
        builtCharacters: List<Pair<CharacterEntity, BuiltCharacterScene>>
    ) {
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        GLES30.glLineWidth(5.0f)

        val distScale = (state.camera.distance / 3.8f).coerceIn(0.8f, 1.45f)
        val sphereMesh = getMesh(RenderMeshKey.SPHERE)

        for ((ch, built) in builtCharacters) {
            // 1. Draw connected skeleton bone lines
            val maxVerts = 256
            skeletonLineBuf.clear()
            var vertCount = 0
            for ((a, b) in built.skeletonBoneSegments) {
                if (vertCount + 2 > maxVerts) break
                skeletonLineBuf.put(a.x); skeletonLineBuf.put(a.y); skeletonLineBuf.put(a.z)
                skeletonLineBuf.put(0f); skeletonLineBuf.put(1f); skeletonLineBuf.put(0f)
                skeletonLineBuf.put(b.x); skeletonLineBuf.put(b.y); skeletonLineBuf.put(b.z)
                skeletonLineBuf.put(0f); skeletonLineBuf.put(1f); skeletonLineBuf.put(0f)
                vertCount += 2
            }
            if (vertCount > 0) {
                skeletonLineBuf.position(0)
                GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, skeletonLineVbo)
                GLES30.glBufferSubData(GLES30.GL_ARRAY_BUFFER, 0, vertCount * 6 * 4, skeletonLineBuf)

                val lineColor = if (ch.locked) {
                    RgbColor(0.55f, 0.45f, 0.25f)
                } else if (state.selectedEntityId == ch.id) {
                    RgbColor(0.28f, 0.88f, 0.98f)
                } else {
                    RgbColor(0.65f, 0.75f, 0.88f)
                }
                val id = Math3D.identity()
                Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, id, 0)
                GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
                GLES30.glUniformMatrix4fv(uModelLoc, 1, false, id, 0)
                GLES30.glUniform3f(uColorLoc, lineColor.r, lineColor.g, lineColor.b)
                GLES30.glUniform1f(uUnlitLoc, 1f)
                GLES30.glUniform1f(uHighlightLoc, 0f)
                GLES30.glUniform1f(uSkinnedLoc, 0f)
                GLES30.glBindVertexArray(skeletonLineVao)
                GLES30.glDrawArrays(GLES30.GL_LINES, 0, vertCount)
                GLES30.glBindVertexArray(0)
            }

            // 2. Draw draggable joint spheres
            for (handle in built.skeletonHandles) {
                val isDragging = state.selectedEntityId == handle.entityId &&
                    state.activeSkeletonJoint == handle.jointId
                val isSelected = state.selectedEntityId == handle.entityId &&
                    state.selectedJoint == handle.jointId

                val isJointLocked = handle.jointId in ch.lockedJoints
                val hasPartialConstraint = !isJointLocked && (
                    ch.jointAxisLocks[handle.jointId]?.anyLocked == true ||
                        ch.customJointLimits.containsKey(handle.jointId)
                    )

                val r = handle.radius * distScale * when {
                    isDragging -> 1.42f
                    isSelected -> 1.22f
                    isJointLocked -> 1.12f
                    else -> 1.0f
                }

                // Dark crisp outer rim sphere (reddish-amber halo for locked pins)
                val rimColor = when {
                    isJointLocked -> RgbColor(0.95f, 0.28f, 0.26f)
                    hasPartialConstraint -> RgbColor(0.98f, 0.72f, 0.18f)
                    else -> RgbColor(0.06f, 0.08f, 0.12f)
                }
                val rimScale = if (isJointLocked) 2.75f else if (hasPartialConstraint) 2.55f else 2.35f
                var rimM = Math3D.translate(Math3D.identity(), handle.worldPos.x, handle.worldPos.y, handle.worldPos.z)
                rimM = Math3D.scale(rimM, r * rimScale, r * rimScale, r * rimScale)
                drawMeshUnlit(sphereMesh, rimM, rimColor)

                val col = when {
                    ch.locked -> RgbColor(0.62f, 0.48f, 0.26f)
                    isJointLocked -> RgbColor(0.96f, 0.36f, 0.34f)
                    isDragging -> RgbColor(1.00f, 0.95f, 0.30f)
                    isSelected -> RgbColor(0.98f, 0.78f, 0.24f)
                    handle.jointId == JointId.PELVIS -> RgbColor(0.22f, 0.92f, 0.64f)
                    handle.jointId.name.startsWith("L_") -> RgbColor(0.22f, 0.80f, 0.98f)
                    handle.jointId.name.startsWith("R_") -> RgbColor(0.58f, 0.64f, 0.98f)
                    else -> RgbColor(0.98f, 0.58f, 0.40f)
                }

                var m = Math3D.translate(Math3D.identity(), handle.worldPos.x, handle.worldPos.y, handle.worldPos.z)
                m = Math3D.scale(m, r * 2f, r * 2f, r * 2f)
                drawMeshUnlit(sphereMesh, m, col)
            }
        }

        GLES30.glLineWidth(2.0f)
        GLES30.glEnable(GLES30.GL_DEPTH_TEST)
    }

    private fun drawMeshLit(
        mesh: GpuMesh?,
        model: FloatArray,
        color: RgbColor,
        highlight: Float,
        boneMatrices: FloatArray? = null,
        roughness: Float = 0.62f,
        metallic: Float = 0.0f
    ) {
        if (mesh == null) return
        Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, model, 0)
        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModelLoc, 1, false, model, 0)
        if (uNormalMatLoc >= 0) {
            computeNormalMatrix(model, normalMatBuf)
            GLES30.glUniformMatrix3fv(uNormalMatLoc, 1, false, normalMatBuf, 0)
        }
        GLES30.glUniform3f(uColorLoc, color.r, color.g, color.b)
        GLES30.glUniform1f(uUnlitLoc, 0f)
        GLES30.glUniform1f(uAlphaLoc, 1.0f)
        GLES30.glUniform1f(uRoughnessLoc, roughness.coerceIn(0.08f, 1.0f))
        GLES30.glUniform1f(uMetallicLoc, metallic.coerceIn(0.0f, 1.0f))
        GLES30.glUniform1f(uHighlightLoc, highlight)
        if (boneMatrices != null && boneMatrices.size >= JointId.entries.size * 16) {
            GLES30.glUniform1f(uSkinnedLoc, 1f)
            GLES30.glUniformMatrix4fv(uBoneMatsLoc, JointId.entries.size, false, boneMatrices, 0)
        } else {
            GLES30.glUniform1f(uSkinnedLoc, 0f)
        }
        mesh.drawLit(color, uColorLoc, useTextureLoc)
    }

    private fun drawMeshUnlit(mesh: GpuMesh?, model: FloatArray, color: RgbColor, alpha: Float = 1.0f) {
        if (mesh == null) return
        Matrix.multiplyMM(mvpMatrix, 0, viewProjMatrix, 0, model, 0)
        GLES30.glUniformMatrix4fv(uMvpLoc, 1, false, mvpMatrix, 0)
        GLES30.glUniformMatrix4fv(uModelLoc, 1, false, model, 0)
        GLES30.glUniform3f(uColorLoc, color.r, color.g, color.b)
        GLES30.glUniform1f(uUnlitLoc, 1f)
        GLES30.glUniform1f(uAlphaLoc, alpha)
        GLES30.glUniform1f(uHighlightLoc, 0f)
        GLES30.glUniform1f(uSkinnedLoc, 0f)
        mesh.draw()
    }

    fun pickAt(screenX: Float, screenY: Float, includeGizmo: Boolean = true): PickHit {
        val state = snapshot
        val ray = Math3D.screenToRay(screenX, screenY, viewWidth.toFloat(), viewHeight.toFloat(), lastViewProj)
            ?: return PickHit.Nothing

        // 0. Check Skeleton Drag Handles first when Skeleton Drag Mode is active
        if (includeGizmo && !state.previewMode && state.skeletonDragMode) {
            var bestHandle: PickHit.SkeletonHandle? = null
            var bestHandleT = Float.MAX_VALUE
            val zoomScale = (state.camera.distance / 3.8f).coerceIn(0.75f, 1.8f)
            for (ch in state.characters) {
                val customAsset = ch.customMeshId?.let { state.importedMeshes[it] }
                val built = if (customAsset != null) {
                    SkeletonBuilder.buildRiggedAssetScene(
                        ch, customAsset, state.selectedEntityId, state.selectedJoint, state.selectedPart
                    )
                } else {
                    SkeletonBuilder.buildCharacter(
                        ch, state.showSportswear, state.selectedEntityId, state.selectedJoint, state.selectedPart
                    )
                }
                for (handle in built.skeletonHandles) {
                    val hitRadius = maxOf(handle.radius * 2.4f, 0.085f) * zoomScale
                    val t = Math3D.intersectRaySphere(ray, handle.worldPos, hitRadius)
                    if (t != null && t < bestHandleT) {
                        bestHandleT = t
                        bestHandle = PickHit.SkeletonHandle(handle.entityId, handle.jointId, handle.worldPos)
                    }
                }
            }
            if (bestHandle != null) {
                return bestHandle
            }
        }

        // 1. Check active Gizmo first if requested
        if (includeGizmo && !state.previewMode && !state.skeletonDragMode && state.selectedPart != SelectedPart.NOTHING) {
            val gizmoOrigin = resolveSelectedGizmoOrigin(state)
            if (gizmoOrigin != null) {
                val (pos, rotMat) = gizmoOrigin
                val useTranslate = state.manipulatorMode == ManipulatorMode.TRANSLATE &&
                    (state.selectedPart == SelectedPart.MODEL || state.selectedPart == SelectedPart.SKEL_MODEL)
                val axesDirs = arrayOf(
                    Math3D.transformDir(rotMat, Vec3(1f, 0f, 0f)),
                    Math3D.transformDir(rotMat, Vec3(0f, 1f, 0f)),
                    Math3D.transformDir(rotMat, Vec3(0f, 0f, 1f))
                )
                var bestAxis = -1
                var bestDist = Float.MAX_VALUE
                for (axis in 0..2) {
                    if (useTranslate) {
                        val (distToSeg, tRay) = Math3D.distanceRayToSegment(ray, pos, pos + axesDirs[axis] * 0.38f)
                        if (distToSeg < 0.065f && tRay < bestDist) {
                            bestDist = tRay
                            bestAxis = axis
                        }
                    } else {
                        val hit = Math3D.intersectRayRing(ray, pos, axesDirs[axis], 0.26f, 0.055f)
                        if (hit != null && hit < bestDist) {
                            bestDist = hit
                            bestAxis = axis
                        }
                    }
                }
                if (bestAxis != -1) {
                    return PickHit.GizmoAxis(bestAxis)
                }
            }
        }

        // 2. Check Light sphere
        var closestT = Float.MAX_VALUE
        var bestHit: PickHit = PickHit.Nothing

        val lightPos = lightGizmoPosition(state.light)
        Math3D.intersectRaySphere(ray, lightPos, 0.18f)?.let { t ->
            if (t < closestT) {
                closestT = t
                bestHit = PickHit.Light
            }
        }

        // 3. Check Character joints/parts (for both built-in and rigged imported models)
        for (ch in state.characters) {
            val customMeshId = ch.customMeshId
            val customAsset = if (customMeshId != null) state.importedMeshes[customMeshId] else null
            if (customAsset != null) {
                val built = SkeletonBuilder.buildRiggedAssetScene(
                    ch, customAsset, state.selectedEntityId, state.selectedJoint, state.selectedPart
                )
                var hitJoint = false
                for (vol in built.pickVolumes) {
                    val t = Math3D.intersectRaySphere(ray, vol.worldCenter, vol.pickRadius)
                    if (t != null && t < closestT) {
                        closestT = t
                        bestHit = PickHit.CharacterPart(vol.entityId, vol.part, vol.jointId)
                        hitJoint = true
                    }
                }
                if (!hitJoint) {
                    val (charMat, _) = characterCustomModelMatrix(ch, customAsset)
                    val t = Math3D.intersectRayOBB(ray, charMat, customAsset.halfExtents)
                    if (t != null && t < closestT) {
                        closestT = t
                        bestHit = PickHit.CharacterPart(ch.id, SelectedPart.SKEL_MODEL, JointId.PELVIS)
                    }
                }
                continue
            }
            val built = SkeletonBuilder.buildCharacter(
                ch, state.showSportswear, state.selectedEntityId, state.selectedJoint, state.selectedPart
            )
            for (vol in built.pickVolumes) {
                val t = Math3D.intersectRaySphere(ray, vol.worldCenter, vol.pickRadius)
                if (t != null && t < closestT) {
                    closestT = t
                    bestHit = PickHit.CharacterPart(vol.entityId, vol.part, vol.jointId)
                }
            }
        }

        // 4. Check Props
        for (prop in state.props) {
            var m = Math3D.identity()
            m = Math3D.translate(m, prop.position.x, prop.position.y, prop.position.z)
            m = Math3D.rotateEulerDeg(m, prop.rotationEuler.x, prop.rotationEuler.y, prop.rotationEuler.z)
            m = Math3D.scale(m, prop.scale.x, prop.scale.y, prop.scale.z)
            val ext = if (prop.type == PropType.CUSTOM_MODEL && prop.customMeshId != null) {
                state.importedMeshes[prop.customMeshId]?.halfExtents ?: propHalfExtents(prop.type)
            } else {
                propHalfExtents(prop.type)
            }
            val t = Math3D.intersectRayOBB(ray, m, ext)
            if (t != null && t < closestT) {
                closestT = t
                bestHit = PickHit.Prop(prop.id)
            }
        }

        return bestHit
    }

    fun getLastViewProj(): FloatArray = lastViewProj
    fun getViewSize(): Pair<Float, Float> = viewWidth.toFloat() to viewHeight.toFloat()

    fun getCameraForward(): Vec3 {
        val cam = snapshot.camera
        val camPos = computeCameraPosition(cam)
        return (cam.target - camPos).normalized()
    }

    fun projectScreenToPlane(
        screenX: Float,
        screenY: Float,
        planePoint: Vec3,
        planeNormal: Vec3
    ): Vec3? {
        val ray = Math3D.screenToRay(screenX, screenY, viewWidth.toFloat(), viewHeight.toFloat(), lastViewProj)
            ?: return null
        val denom = ray.dir.dot(planeNormal)
        if (kotlin.math.abs(denom) < 1e-4f) return null
        val t = (planePoint - ray.origin).dot(planeNormal) / denom
        if (t < 0.01f || t > 120f) return null
        return ray.origin + ray.dir * t
    }

    fun screenToGround(screenX: Float, screenY: Float): Vec3 {
        val ray = Math3D.screenToRay(screenX, screenY, viewWidth.toFloat(), viewHeight.toFloat(), lastViewProj)
        if (ray != null && kotlin.math.abs(ray.dir.y) > 1e-4f) {
            val t = -ray.origin.y / ray.dir.y
            if (t > 0.1f && t < 65f) {
                val hit = ray.origin + ray.dir * t
                return Vec3(
                    hit.x.coerceIn(-4.2f, 4.2f),
                    0f,
                    hit.z.coerceIn(-4.2f, 4.2f)
                )
            }
        }
        val camTarget = snapshot.camera.target
        return Vec3(camTarget.x.coerceIn(-3f, 3f), 0f, camTarget.z.coerceIn(-3f, 3f))
    }

    fun resolveSelectedGizmoOrigin(state: StudioRenderSnapshot = snapshot): Pair<Vec3, FloatArray>? {
        when (state.selectedPart) {
            SelectedPart.LIGHT -> {
                val pos = lightGizmoPosition(state.light)
                return pos to Math3D.translate(Math3D.identity(), pos.x, pos.y, pos.z)
            }
            SelectedPart.MODEL -> {
                val prop = state.props.firstOrNull { it.id == state.selectedEntityId } ?: return null
                val m = Math3D.rotateEulerDeg(
                    Math3D.translate(Math3D.identity(), prop.position.x, prop.position.y, prop.position.z),
                    prop.rotationEuler.x, prop.rotationEuler.y, prop.rotationEuler.z
                )
                return prop.position to m
            }
            SelectedPart.SKEL_MODEL, SelectedPart.CONTROL, SelectedPart.HAND, SelectedPart.HEAD, SelectedPart.HAIR -> {
                val ch = state.characters.firstOrNull { it.id == state.selectedEntityId } ?: return null
                val customAsset = ch.customMeshId?.let { state.importedMeshes[it] }
                if (customAsset != null) {
                    if (state.selectedPart == SelectedPart.SKEL_MODEL) {
                        val (_, centerWorld) = characterCustomModelMatrix(ch, customAsset)
                        val m = Math3D.rotateEulerDeg(
                            Math3D.translate(Math3D.identity(), centerWorld.x, centerWorld.y, centerWorld.z),
                            ch.rotationEuler.x, ch.rotationEuler.y, ch.rotationEuler.z
                        )
                        return centerWorld to m
                    }
                    val built = SkeletonBuilder.buildRiggedAssetScene(ch, customAsset, ch.id, state.selectedJoint, state.selectedPart)
                    val jId = state.selectedJoint ?: JointId.HEAD
                    val jm = built.jointTransforms[jId] ?: return null
                    val p = Math3D.transformPoint(jm, Vec3())
                    return p to Math3D.translate(Math3D.identity(), p.x, p.y, p.z)
                }
                if (state.selectedPart == SelectedPart.SKEL_MODEL) {
                    val p = ch.position + Vec3(0f, 0.9f * ch.scale, 0f)
                    val m = Math3D.rotateEulerDeg(
                        Math3D.translate(Math3D.identity(), p.x, p.y, p.z),
                        ch.rotationEuler.x, ch.rotationEuler.y, ch.rotationEuler.z
                    )
                    return p to m
                }
                val built = SkeletonBuilder.buildCharacter(ch, state.showSportswear, ch.id, state.selectedJoint, state.selectedPart)
                val jId = state.selectedJoint ?: JointId.HEAD
                val jm = built.jointTransforms[jId] ?: return null
                val p = if (jId == JointId.HEAD) built.headCenter else Math3D.transformPoint(jm, Vec3())
                return p to Math3D.translate(Math3D.identity(), p.x, p.y, p.z)
            }
            else -> return null
        }
    }

    companion object {
        fun characterMainModelScale(asset: ImportedMeshAsset): Float =
            SkeletonBuilder.customCharacterScale(asset)

        fun characterCustomModelMatrix(
            ch: CharacterEntity,
            asset: ImportedMeshAsset
        ): Pair<FloatArray, Vec3> {
            val baseScale = characterMainModelScale(asset)
            val totalScale = baseScale * ch.scale
            val liftY = asset.restingY * totalScale
            val centerWorld = ch.position + Vec3(0f, liftY, 0f)
            var m = Math3D.identity()
            m = Math3D.translate(m, ch.position.x, ch.position.y, ch.position.z)
            m = Math3D.rotateEulerDeg(m, ch.rotationEuler.x, ch.rotationEuler.y, ch.rotationEuler.z)
            m = Math3D.translate(m, 0f, liftY, 0f)
            m = Math3D.scale(m, totalScale, totalScale, totalScale)
            return m to centerWorld
        }
        fun computeCameraPosition(cam: CameraSettings): Vec3 {
            val az = cam.azimuthDeg * PI.toFloat() / 180f
            val el = cam.elevationDeg * PI.toFloat() / 180f
            val cosEl = cos(el)
            val x = cam.target.x + cam.distance * cosEl * sin(az)
            val y = cam.target.y + cam.distance * sin(el)
            val z = cam.target.z + cam.distance * cosEl * cos(az)
            return Vec3(x, y, z)
        }

        fun computeLightDirection(light: LightSettings): Vec3 {
            val az = light.azimuthDeg * PI.toFloat() / 180f
            val el = light.elevationDeg * PI.toFloat() / 180f
            val cosEl = cos(el)
            return Vec3(cosEl * sin(az), sin(el), cosEl * cos(az)).normalized()
        }

        fun lightGizmoPosition(light: LightSettings): Vec3 {
            val dir = computeLightDirection(light)
            return Vec3(0f, 1.0f, 0f) + dir * 1.9f
        }

        private fun propMeshKey(type: PropType): RenderMeshKey = when (type) {
            PropType.SPHERE -> RenderMeshKey.SPHERE
            PropType.CUBE -> RenderMeshKey.CUBE
            PropType.CONE -> RenderMeshKey.CONE
            PropType.CYLINDER -> RenderMeshKey.CYLINDER
            PropType.HEX -> RenderMeshKey.HEX
            PropType.PYRAMID -> RenderMeshKey.PYRAMID
            PropType.RECTANGLE -> RenderMeshKey.RECTANGLE
            PropType.STAIRS -> RenderMeshKey.STAIRS
            PropType.TORUS -> RenderMeshKey.TORUS
            PropType.WALL -> RenderMeshKey.WALL
            PropType.CHAIR -> RenderMeshKey.CHAIR
            PropType.STOOL -> RenderMeshKey.STOOL
            PropType.TABLE -> RenderMeshKey.TABLE
            PropType.SOFA -> RenderMeshKey.SOFA
            PropType.LAMP -> RenderMeshKey.LAMP
            PropType.PEDESTAL -> RenderMeshKey.PEDESTAL
            PropType.CUSTOM_MODEL -> RenderMeshKey.CUBE
        }

        private fun propHalfExtents(type: PropType): Vec3 = when (type) {
            PropType.RECTANGLE -> Vec3(0.65f, 0.4f, 0.15f)
            PropType.WALL -> Vec3(0.95f, 0.95f, 0.15f)
            PropType.CHAIR -> Vec3(0.28f, 0.48f, 0.28f)
            PropType.STOOL -> Vec3(0.24f, 0.38f, 0.24f)
            PropType.TABLE -> Vec3(0.55f, 0.40f, 0.36f)
            PropType.SOFA -> Vec3(0.66f, 0.42f, 0.38f)
            PropType.LAMP -> Vec3(0.26f, 0.80f, 0.26f)
            PropType.PEDESTAL -> Vec3(0.32f, 0.48f, 0.32f)
            else -> Vec3(0.55f, 0.55f, 0.55f)
        }

        private fun computeNormalMatrix(m: FloatArray, out: FloatArray) {
            // Column-major upper-left 3x3 inverse-transpose of model matrix
            val a00 = m[0]; val a01 = m[4]; val a02 = m[8]
            val a10 = m[1]; val a11 = m[5]; val a12 = m[9]
            val a20 = m[2]; val a21 = m[6]; val a22 = m[10]

            val c00 = a11 * a22 - a12 * a21
            val c01 = a12 * a20 - a10 * a22
            val c02 = a10 * a21 - a11 * a20
            val c10 = a02 * a21 - a01 * a22
            val c11 = a00 * a22 - a02 * a20
            val c12 = a01 * a20 - a00 * a21
            val c20 = a01 * a12 - a02 * a11
            val c21 = a02 * a10 - a00 * a12
            val c22 = a00 * a11 - a01 * a10

            val det = a00 * c00 + a01 * c01 + a02 * c02
            if (kotlin.math.abs(det) < 1e-8f) {
                out[0] = 1f; out[1] = 0f; out[2] = 0f
                out[3] = 0f; out[4] = 1f; out[5] = 0f
                out[6] = 0f; out[7] = 0f; out[8] = 1f
                return
            }
            val invDet = 1f / det
            // Inverse-transpose in column-major order = cofactor matrix * invDet stored column-major
            out[0] = c00 * invDet; out[1] = c10 * invDet; out[2] = c20 * invDet
            out[3] = c01 * invDet; out[4] = c11 * invDet; out[5] = c21 * invDet
            out[6] = c02 * invDet; out[7] = c12 * invDet; out[8] = c22 * invDet
        }

        private fun compileShader(type: Int, code: String): Int {
            val shader = GLES30.glCreateShader(type)
            GLES30.glShaderSource(shader, code)
            GLES30.glCompileShader(shader)
            val status = IntArray(1)
            GLES30.glGetShaderiv(shader, GLES30.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                Log.e("PoserGLRenderer", "Shader compile failed (type=$type): ${GLES30.glGetShaderInfoLog(shader)}")
            }
            return shader
        }

        private fun buildProgram(vs: String, fs: String): Int {
            val v = compileShader(GLES30.GL_VERTEX_SHADER, vs)
            val f = compileShader(GLES30.GL_FRAGMENT_SHADER, fs)
            val p = GLES30.glCreateProgram()
            GLES30.glAttachShader(p, v)
            GLES30.glAttachShader(p, f)
            GLES30.glLinkProgram(p)
            val status = IntArray(1)
            GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                Log.e("PoserGLRenderer", "Program link failed: ${GLES30.glGetProgramInfoLog(p)}")
            }
            GLES30.glDeleteShader(v)
            GLES30.glDeleteShader(f)
            return p
        }

        private const val SHADOW_VERTEX_SHADER = """#version 300 es
            layout(location = 0) in vec3 aPos;
            layout(location = 2) in vec4 aBoneIndices;
            layout(location = 3) in vec4 aBoneWeights;
            uniform mat4 uLightMVP;
            uniform float uSkinned;
            uniform mat4 uBoneMats[19];
            void main() {
                vec4 localPos = vec4(aPos, 1.0);
                if (uSkinned > 0.5) {
                    int i0 = clamp(int(aBoneIndices.x + 0.5), 0, 18);
                    int i1 = clamp(int(aBoneIndices.y + 0.5), 0, 18);
                    int i2 = clamp(int(aBoneIndices.z + 0.5), 0, 18);
                    int i3 = clamp(int(aBoneIndices.w + 0.5), 0, 18);
                    mat4 skinMat = uBoneMats[i0] * aBoneWeights.x
                                 + uBoneMats[i1] * aBoneWeights.y
                                 + uBoneMats[i2] * aBoneWeights.z
                                 + uBoneMats[i3] * aBoneWeights.w;
                    localPos = skinMat * localPos;
                }
                gl_Position = uLightMVP * localPos;
            }
        """

        private const val SHADOW_FRAGMENT_SHADER = """#version 300 es
            precision mediump float;
            void main() { }
        """

        private const val VERTEX_SHADER = """#version 300 es
            layout(location = 0) in vec3 aPos;
            layout(location = 1) in vec3 aNormal;
            layout(location = 4) in vec2 aUv;
            out vec2 vUv;
            layout(location = 2) in vec4 aBoneIndices;
            layout(location = 3) in vec4 aBoneWeights;
            uniform mat4 uMVP;
            uniform mat4 uModel;
            uniform mat3 uNormalMat;
            uniform mat4 uLightSpaceMat;
            uniform float uSkinned;
            uniform mat4 uBoneMats[19];
            out vec3 vNormal;
            out vec3 vWorldPos;
            out vec4 vLightSpacePos;
            void main() {
                vec4 localPos = vec4(aPos, 1.0);
                vUv = aUv;
                vec3 localNormal = aNormal;
                if (uSkinned > 0.5) {
                    int i0 = clamp(int(aBoneIndices.x + 0.5), 0, 18);
                    int i1 = clamp(int(aBoneIndices.y + 0.5), 0, 18);
                    int i2 = clamp(int(aBoneIndices.z + 0.5), 0, 18);
                    int i3 = clamp(int(aBoneIndices.w + 0.5), 0, 18);
                    mat4 skinMat = uBoneMats[i0] * aBoneWeights.x
                                 + uBoneMats[i1] * aBoneWeights.y
                                 + uBoneMats[i2] * aBoneWeights.z
                                 + uBoneMats[i3] * aBoneWeights.w;
                    localPos = skinMat * localPos;
                    localNormal = mat3(skinMat) * localNormal;
                }
                vec4 wp = uModel * localPos;
                vWorldPos = wp.xyz;
                vNormal = uNormalMat * localNormal;
                vLightSpacePos = uLightSpaceMat * wp;
                gl_Position = uMVP * localPos;
            }
        """

        private const val FRAGMENT_SHADER = """#version 300 es
            precision highp float;
            in vec3 vNormal;
            in vec3 vWorldPos;
            in vec4 vLightSpacePos;
            uniform vec3 uColor;
            in vec2 vUv;
            uniform sampler2D uDiffuse;
            uniform bool uUseTexture;
            uniform vec3 uLightDir;
            uniform vec3 uCamPos;
            uniform float uBrightness;
            uniform vec3 uLightColor;
            uniform float uGI;
            uniform float uUnlit;
            uniform float uHighlight;
            uniform float uRoughness;
            uniform float uMetallic;
            uniform float uAlpha;
            uniform sampler2D uShadowMap;
            uniform float uShadowsEnabled;
            uniform float uIsGround;
            uniform float uGroundBaseAlpha;
            uniform int uExtraLightCount;
            uniform vec3 uExtraLightPos[4];
            uniform vec3 uExtraLightColor[4];
            uniform vec3 uExtraLightParams[4];
            out vec4 fragColor;

            vec3 safeNormalize(vec3 v, vec3 fallback) {
                float len = length(v);
                return len > 0.0001 ? (v / len) : fallback;
            }

            float sampleShadowPcf(vec4 lightSpacePos, vec3 N, vec3 L, float baseBias) {
                if (uShadowsEnabled < 0.5) return 0.0;
                float invW = 1.0 / max(lightSpacePos.w, 0.0001);
                vec3 proj = lightSpacePos.xyz * invW * 0.5 + 0.5;
                if (proj.z > 1.0 || proj.z < 0.0 || proj.x < 0.002 || proj.x > 0.998 || proj.y < 0.002 || proj.y > 0.998) {
                    return 0.0;
                }
                float ndl = max(dot(N, L), 0.0);
                float bias = max(baseBias * (1.0 - ndl), baseBias * 0.35);
                float texel = 1.0 / 1024.0;
                float shadow = 0.0;
                for (int x = -1; x <= 1; x++) {
                    for (int y = -1; y <= 1; y++) {
                        float closest = texture(uShadowMap, proj.xy + vec2(float(x), float(y)) * texel).r;
                        shadow += (proj.z - bias > closest) ? 1.0 : 0.0;
                    }
                }
                return shadow / 9.0;
            }

            vec3 evalPbrLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float roughness, float metallic) {
                vec3 H = safeNormalize(L + V, N);
                float ndl = max(dot(N, L), 0.0);
                float ndh = max(dot(N, H), 0.0);
                float ndv = max(dot(N, V), 0.0);
                float a = max(roughness * roughness, 0.015);
                float a2 = a * a;
                float denom = (ndh * ndh * (a2 - 1.0) + 1.0);
                float D = a2 / max(3.14159265 * denom * denom, 0.001);
                vec3 F0 = mix(vec3(0.04), albedo, metallic);
                float vdh = clamp(dot(V, H), 0.0, 1.0);
                vec3 F = F0 + (1.0 - F0) * pow(max(1.0 - vdh, 0.0001), 5.0);
                vec3 kD = (1.0 - F) * (1.0 - metallic);
                vec3 spec = clamp(D * F * (0.28 / max(4.0 * ndv * ndl + 0.08, 0.12)), vec3(0.0), vec3(2.2));
                return (kD * albedo + spec) * radiance * ndl;
            }

            void main() {
                if (uUnlit > 0.5) {
                    fragColor = vec4(uColor, uAlpha);
                    return;
                }
                vec3 N = safeNormalize(vNormal, vec3(0.0, 1.0, 0.0));
                vec3 L = safeNormalize(uLightDir, vec3(0.0, 1.0, 0.0));

                if (uIsGround > 0.5) {
                    float s = sampleShadowPcf(vLightSpacePos, N, L, 0.0028);
                    float dist = length(vWorldPos.xz);
                    float radialFade = 1.0 - smoothstep(4.2, 7.6, dist);
                    float alpha = s * uGroundBaseAlpha * radialFade;
                    if (alpha < 0.005) discard;
                    fragColor = vec4(uColor, alpha);
                    return;
                }

                vec3 V = safeNormalize(uCamPos - vWorldPos, vec3(0.0, 0.0, 1.0));
                float shadow = sampleShadowPcf(vLightSpacePos, N, L, 0.0042) * 0.72;

                float hemi = 0.5 + 0.5 * N.y;
                vec3 giSky = vec3(0.75, 0.85, 0.98) * mix(vec3(1.0), uLightColor, 0.32);
                vec3 giGround = vec3(0.28, 0.24, 0.22) * mix(vec3(1.0), uLightColor, 0.20);
                vec3 albedo = uColor;
                if (uUseTexture) albedo *= texture(uDiffuse, vUv).rgb;
                vec3 F0env = mix(vec3(0.04), albedo, uMetallic);
                float ndv = clamp(dot(N, V), 0.0, 1.0);
                float oneMinusNdv = max(1.0 - ndv, 0.0001);
                float fresnel3 = pow(oneMinusNdv, 3.0);
                float reflPow = fresnel3 * (1.0 - uRoughness * 0.72);
                vec3 envBounce = mix(giGround, giSky, hemi) * (0.22 + 0.65 * uGI);
                vec3 ambient = albedo * (1.0 - uMetallic * 0.55) * envBounce + F0env * envBounce * reflPow * 0.9;

                vec3 sunLit = evalPbrLight(N, V, L, uLightColor * (1.22 * uBrightness), albedo, uRoughness, uMetallic);
                vec3 lit = ambient + sunLit * (1.0 - shadow);

                for (int i = 0; i < 4; i++) {
                    if (i >= uExtraLightCount) break;
                    vec3 params = uExtraLightParams[i];
                    float intensity = params.x;
                    float radius = max(params.y, 0.5);
                    float lType = params.z;
                    vec3 eL;
                    float atten = 1.0;
                    if (lType < 0.5) {
                        eL = safeNormalize(uExtraLightPos[i], vec3(0.0, 1.0, 0.0));
                    } else {
                        vec3 toLight = uExtraLightPos[i] - vWorldPos;
                        float dist = length(toLight);
                        eL = toLight / max(dist, 0.001);
                        float dNorm = clamp(1.0 - dist / radius, 0.0, 1.0);
                        atten = dNorm * dNorm;
                        if (lType > 1.5) {
                            vec3 spotDir = safeNormalize(vec3(0.0, 1.0, 0.0) - uExtraLightPos[i], vec3(0.0, -1.0, 0.0));
                            float spotCos = dot(-eL, spotDir);
                            atten *= smoothstep(0.62, 0.88, spotCos);
                        }
                    }
                    lit += evalPbrLight(N, V, eL, uExtraLightColor[i] * intensity * atten * 1.35, albedo, uRoughness, uMetallic);
                }

                vec3 rim = vec3(fresnel3 * (0.05 + 0.09 * uBrightness)) * mix(vec3(1.0), uLightColor, 0.5);
                lit += rim;
                vec3 finalCol = mix(lit, vec3(0.30, 0.85, 0.92), uHighlight * 0.22);
                fragColor = vec4(clamp(finalCol, 0.0, 1.0), uAlpha);
            }
        """

        private const val SKY_VERTEX_SHADER = """#version 300 es
            out vec2 vUv;
            void main() {
                vec2 pos[3] = vec2[](
                    vec2(-1.0, -1.0),
                    vec2(3.0, -1.0),
                    vec2(-1.0, 3.0)
                );
                vUv = pos[gl_VertexID] * 0.5 + 0.5;
                gl_Position = vec4(pos[gl_VertexID], 0.999, 1.0);
            }
        """

        private const val SKY_FRAGMENT_SHADER = """#version 300 es
            precision mediump float;
            in vec2 vUv;
            uniform vec3 uSkyHorizon;
            uniform vec3 uSkyZenith;
            uniform vec3 uSkyGround;
            out vec4 fragColor;
            void main() {
                float t = clamp((vUv.y - 0.35) / 0.65, 0.0001, 1.0);
                vec3 skyCol = mix(uSkyHorizon, uSkyZenith, pow(t, 0.78));
                vec3 col = vUv.y < 0.35 ? mix(uSkyGround, uSkyHorizon, clamp(vUv.y / 0.35, 0.0, 1.0)) : skyCol;
                fragColor = vec4(col, 1.0);
            }
        """
    }
}
