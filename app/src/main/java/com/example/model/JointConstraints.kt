package com.example.model

/**
 * Anatomical Euler (YXZ degrees) rotation constraints for all 19 skeleton joints.
 * Keeps IK dragging, gizmo rotation, and manual sliders inside natural human ranges
 * while still allowing dramatic action poses when needed.
 */
data class JointLimit(
    val min: Vec3,
    val max: Vec3
) {
    fun clamp(euler: Vec3): Vec3 = Vec3(
        euler.x.coerceIn(min.x, max.x),
        euler.y.coerceIn(min.y, max.y),
        euler.z.coerceIn(min.z, max.z)
    )

    fun isNearLimit(euler: Vec3, marginDeg: Float = 1.5f): Boolean =
        euler.x <= min.x + marginDeg || euler.x >= max.x - marginDeg ||
            euler.y <= min.y + marginDeg || euler.y >= max.y - marginDeg ||
            euler.z <= min.z + marginDeg || euler.z >= max.z - marginDeg
}

object JointConstraints {
    private val limits: Map<JointId, JointLimit> = mapOf(
        // Root / Torso
        JointId.PELVIS to JointLimit(Vec3(-75f, -180f, -50f), Vec3(75f, 180f, 50f)),
        JointId.SPINE to JointLimit(Vec3(-40f, -45f, -35f), Vec3(55f, 45f, 35f)),
        JointId.CHEST to JointLimit(Vec3(-35f, -45f, -30f), Vec3(45f, 45f, 30f)),
        JointId.NECK to JointLimit(Vec3(-35f, -45f, -30f), Vec3(35f, 45f, 30f)),
        JointId.HEAD to JointLimit(Vec3(-45f, -65f, -35f), Vec3(45f, 65f, 35f)),

        // Left Arm (mirrored Z limits vs Right Arm)
        JointId.L_SHOULDER to JointLimit(Vec3(-28f, -32f, -42f), Vec3(28f, 32f, 28f)),
        JointId.L_UPPER_ARM to JointLimit(Vec3(-170f, -110f, -165f), Vec3(95f, 110f, 65f)),
        JointId.L_FOREARM to JointLimit(Vec3(-148f, -85f, -18f), Vec3(6f, 85f, 18f)),
        JointId.L_HAND to JointLimit(Vec3(-75f, -40f, -35f), Vec3(75f, 40f, 35f)),

        // Right Arm
        JointId.R_SHOULDER to JointLimit(Vec3(-28f, -32f, -28f), Vec3(28f, 32f, 42f)),
        JointId.R_UPPER_ARM to JointLimit(Vec3(-170f, -110f, -65f), Vec3(95f, 110f, 165f)),
        JointId.R_FOREARM to JointLimit(Vec3(-148f, -85f, -18f), Vec3(6f, 85f, 18f)),
        JointId.R_HAND to JointLimit(Vec3(-75f, -40f, -35f), Vec3(75f, 40f, 35f)),

        // Left Leg
        JointId.L_THIGH to JointLimit(Vec3(-135f, -55f, -75f), Vec3(65f, 55f, 32f)),
        JointId.L_SHIN to JointLimit(Vec3(-4f, -18f, -10f), Vec3(148f, 18f, 10f)),
        JointId.L_FOOT to JointLimit(Vec3(-45f, -35f, -28f), Vec3(55f, 35f, 28f)),

        // Right Leg
        JointId.R_THIGH to JointLimit(Vec3(-135f, -55f, -32f), Vec3(65f, 55f, 75f)),
        JointId.R_SHIN to JointLimit(Vec3(-4f, -18f, -10f), Vec3(148f, 18f, 10f)),
        JointId.R_FOOT to JointLimit(Vec3(-45f, -35f, -28f), Vec3(55f, 35f, 28f))
    )

    private val freeLimit = JointLimit(Vec3(-180f, -180f, -180f), Vec3(180f, 180f, 180f))

    fun limitFor(jointId: JointId, enforce: Boolean = true): JointLimit =
        if (enforce) limits[jointId] ?: freeLimit else freeLimit

    fun clamp(jointId: JointId, eulerDeg: Vec3, enforce: Boolean = true): Vec3 =
        limitFor(jointId, enforce).clamp(eulerDeg)

    fun axisRange(jointId: JointId, axis: Int, enforce: Boolean = true): ClosedFloatingPointRange<Float> {
        val l = limitFor(jointId, enforce)
        return when (axis) {
            0 -> l.min.x..l.max.x
            1 -> l.min.y..l.max.y
            else -> l.min.z..l.max.z
        }
    }
}
