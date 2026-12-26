package com.example.engine

import com.example.model.BodyMorphs
import com.example.model.BodyPart
import com.example.model.Vec3
import kotlin.math.abs
import kotlin.math.max

/** Local deformation of a unit-height segment, before joint rotation and character scale. */
@ConsistentCopyVisibility
data class SegmentMorph private constructor(
    val region: BodyPart,
    val width: Float,
    val depth: Float,
    val projection: Float = 0f,
    val shoulder: Float = 0f,
    val side: Float = 0f,
    private val clearance: MorphClearance? = null
) {
    companion object {
        // Only include controls affecting this mesh so unrelated edits reuse its GPU buffers.
        fun from(m: BodyMorphs, region: BodyPart, side: Float = 0f): SegmentMorph? {
            if (m.parts.isEmpty()) return null
            val amount = m[region] / 100f
            val shoulder = m[BodyPart.SHOULDERS] / 100f
            val shape = when (region) {
                BodyPart.CHEST -> SegmentMorph(region, .17f * amount, .13f * amount,
                    m[BodyPart.BREASTS] * .0018f, shoulder)
                BodyPart.WAIST -> SegmentMorph(region, .23f * amount, .18f * amount)
                BodyPart.HIPS -> SegmentMorph(region, .22f * amount, 0f, m[BodyPart.BUTTOCKS] * .0019f)
                BodyPart.THIGHS -> SegmentMorph(region, .34f * amount, .34f * amount, side = side)
                BodyPart.UPPER_ARMS -> SegmentMorph(region, .42f * amount, .42f * amount, shoulder = shoulder)
                BodyPart.CALVES -> SegmentMorph(region, .38f * amount, .38f * amount)
                else -> error("Expected a segment, got $region")
            }
            return shape.takeUnless { it.width == 0f && it.projection == 0f && it.shoulder == 0f }
        }
    }

    internal fun withClearance(value: MorphClearance?) = copy(clearance = value)

    private fun band(y: Float, center: Float, radius: Float): Float {
        val t = (1f - abs(y - center) / radius).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    // Sculpted and organic meshes share the same ring coordinates. Keep joint ends anchored.
    fun deform(x: Float, y: Float, z: Float): Vec3 {
        val taper = when (region) {
            BodyPart.UPPER_ARMS -> band(y, .06f, .46f)
            BodyPart.CALVES -> band(y, .12f, .38f)
            BodyPart.THIGHS -> band(y, .05f, .5f)
            else -> band(y, 0f, .56f)
        }
        var dx = x * width * taper
        var dz = z * depth * taper
        when (region) {
            BodyPart.CHEST -> {
                val cap = band(y, .37f, .28f) * shoulder
                dx += x * .16f * cap
                dz += z * .10f * cap
                // Two rounded front volumes, tapering to zero at the sternum and ribs.
                val u = (abs(x) - .22f) / .265f
                val v = (y - .045f) / .34f
                val lens = max(0f, 1f - u * u - v * v)
                val front = ((z - .09f) / .34f).coerceIn(0f, 1f)
                dz += projection * lens * lens * front
            }
            BodyPart.HIPS -> {
                val rear = (-z / .45f).coerceIn(0f, 1f)
                dz -= projection * rear * band(y, -.12f, .49f) * (.75f + .25f * band(abs(x), .21f, .28f))
            }
            BodyPart.UPPER_ARMS -> {
                val cap = .22f * shoulder * band(y, .4f, .25f)
                dx += x * cap
                dz += z * cap
            }
            BodyPart.THIGHS -> if (side * dx < 0f && width > 0f) dx *= .35f
            else -> Unit
        }
        val room = clearance?.limit(x, y, z, dx, dz) ?: 1f
        return Vec3(x + dx * room, y, z + dz * room)
    }

    // Flat-sided styles have no intermediate rings. Preserve the opposite face on depth edits.
    fun primitiveMatrix(matrix: FloatArray): FloatArray {
        val offset = if (region == BodyPart.HIPS) -projection else projection
        val shifted = Math3D.translate(matrix, 0f, 0f, offset * .5f)
        return Math3D.scale(shifted, 1f + width + .12f * shoulder, 1f, 1f + depth + projection)
    }

    val pickScale: Float
        get() = 1f + max(width + .12f * shoulder, depth + projection).coerceAtLeast(0f)

    fun mesh(): MeshData = when (region) {
        BodyPart.CHEST -> MeshGenerator.sculptedTorso(this)
        BodyPart.WAIST -> MeshGenerator.sculptedAbdomen(this)
        BodyPart.HIPS -> MeshGenerator.sculptedPelvis(this)
        BodyPart.THIGHS -> MeshGenerator.sculptedThigh(this)
        BodyPart.UPPER_ARMS -> MeshGenerator.sculptedUpperArm(this)
        BodyPart.CALVES -> MeshGenerator.sculptedShin(this)
        else -> error("Unexpected segment $region")
    }
}
