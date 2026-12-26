package com.example.engine

import com.example.model.JointId
import com.example.model.Vec3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class SkeletonSource {
    EMBEDDED,
    AUTO_ATTACHED
}

data class EmbeddedJoint(
    val name: String,
    val position: Vec3
)

data class RiggedSkeletonData(
    val restPositions: Map<JointId, Vec3>,
    val source: SkeletonSource,
    val embeddedBoneCount: Int = 0,
    val mapping: Map<Int, JointId> = emptyMap()
)

object SkeletonAutoRigger {

    private data class BoneSegment(
        val jointId: JointId,
        val start: Vec3,
        val end: Vec3,
        val side: Int, // -1 = left (-X), 0 = center, +1 = right (+X)
        val region: Region
    )

    private enum class Region {
        TORSO,
        HEAD,
        ARM,
        LEG
    }

    fun attachOrMapSkeleton(
        verts: FloatArray,
        halfExtents: Vec3,
        embeddedJoints: List<EmbeddedJoint> = emptyList(),
        rawSkinJointIndices: IntArray? = null,
        rawSkinWeights: FloatArray? = null,
        mapping: Map<Int, JointId>? = null
    ): Pair<RiggedSkeletonData, Pair<FloatArray, FloatArray>> {
        val autoPositions = fitHumanoidRestPositions(verts, halfExtents)

        if (embeddedJoints.isEmpty()) {
            val weights = computeSmoothSkinWeights(verts, halfExtents, autoPositions)
            return RiggedSkeletonData(
                restPositions = autoPositions,
                source = SkeletonSource.AUTO_ATTACHED,
                embeddedBoneCount = 0
            ) to weights
        }

        // Map embedded joints to our 19-joint humanoid rig by bone name + spatial fallback
        val mappedRest = HashMap<JointId, Vec3>(19)
        val embeddedToJointId = IntArray(embeddedJoints.size) { -1 }

        for ((idx, ej) in embeddedJoints.withIndex()) {
            val matched = if (mapping == null) matchJointIdByName(ej.name) else mapping[idx]
            if (matched != null) {
                embeddedToJointId[idx] = matched.ordinal
                if (!mappedRest.containsKey(matched)) {
                    mappedRest[matched] = ej.position
                }
            }
        }

        // Spatial fallback for unnamed or custom bone names
        if (mapping == null && mappedRest.size < 6) {
            for ((idx, ej) in embeddedJoints.withIndex()) {
                if (embeddedToJointId[idx] >= 0) continue
                var bestJ: JointId? = null
                var bestDist = Float.MAX_VALUE
                for (j in JointId.entries) {
                    val autoP = autoPositions[j] ?: continue
                    val d = (ej.position - autoP).length()
                    if (d < bestDist) {
                        bestDist = d
                        bestJ = j
                    }
                }
                if (bestJ != null) {
                    embeddedToJointId[idx] = bestJ.ordinal
                    if (!mappedRest.containsKey(bestJ)) {
                        mappedRest[bestJ] = ej.position
                    }
                }
            }
        }

        // Fill any unmapped joints smoothly from auto-fitted positions
        val mergedRest = HashMap<JointId, Vec3>(19)
        for (j in JointId.entries) {
            mergedRest[j] = mappedRest[j] ?: autoPositions.getValue(j)
        }

        val vertCount = verts.size / 6
        val remappedWeights = if (
            rawSkinJointIndices != null &&
            rawSkinWeights != null &&
            rawSkinJointIndices.size >= vertCount * 4 &&
            rawSkinWeights.size >= vertCount * 4
        ) {
            remapEmbeddedVertexWeights(
                vertCount = vertCount,
                rawIndices = rawSkinJointIndices,
                rawWeights = rawSkinWeights,
                embeddedToJointId = embeddedToJointId
            )
        } else {
            null
        }

        val finalWeights = remappedWeights ?: computeSmoothSkinWeights(verts, halfExtents, mergedRest)
        return RiggedSkeletonData(
            restPositions = mergedRest,
            source = SkeletonSource.EMBEDDED,
            embeddedBoneCount = embeddedJoints.size,
            mapping = buildMap {
                for ((i, ordinal) in embeddedToJointId.withIndex()) {
                    if (ordinal >= 0) put(i, JointId.entries[ordinal])
                }
            }
        ) to finalWeights
    }

    private fun remapEmbeddedVertexWeights(
        vertCount: Int,
        rawIndices: IntArray,
        rawWeights: FloatArray,
        embeddedToJointId: IntArray
    ): Pair<FloatArray, FloatArray>? {
        val outIdx = FloatArray(vertCount * 4)
        val outWt = FloatArray(vertCount * 4)
        var validCount = 0

        for (v in 0 until vertCount) {
            val base = v * 4
            var totalW = 0f
            val slots = IntArray(4)
            val wts = FloatArray(4)
            var count = 0

            for (k in 0..3) {
                val srcBone = rawIndices[base + k]
                val w = rawWeights[base + k]
                if (w <= 1e-4f || srcBone !in embeddedToJointId.indices) continue
                val mapped = embeddedToJointId[srcBone]
                if (mapped < 0) continue

                // Merge duplicate target joints
                var merged = false
                for (m in 0 until count) {
                    if (slots[m] == mapped) {
                        wts[m] += w
                        merged = true
                        break
                    }
                }
                if (!merged && count < 4) {
                    slots[count] = mapped
                    wts[count] = w
                    count++
                }
                totalW += w
            }

            if (totalW > 1e-4f && count > 0) {
                validCount++
                for (k in 0 until count) {
                    outIdx[base + k] = slots[k].toFloat()
                    outWt[base + k] = wts[k] / totalW
                }
            } else {
                outIdx[base] = JointId.PELVIS.ordinal.toFloat()
                outWt[base] = 1f
            }
        }

        return if (validCount > vertCount / 4) outIdx to outWt else null
    }

    private fun fitHumanoidRestPositions(verts: FloatArray, halfExtents: Vec3): Map<JointId, Vec3> {
        val vertCount = verts.size / 6
        val minY = -halfExtents.y
        val maxY = halfExtents.y
        val h = (maxY - minY).coerceAtLeast(0.2f)
        val hx = halfExtents.x.coerceAtLeast(0.08f)

        // 1. Torso center X/Z from middle height band
        var sumX = 0f
        var sumZ = 0f
        var midCount = 0
        for (v in 0 until vertCount) {
            val o = v * 6
            val x = verts[o]
            val y = verts[o + 1]
            val z = verts[o + 2]
            val t = (y - minY) / h
            if (t in 0.45f..0.75f && abs(x) < hx * 0.45f) {
                sumX += x
                sumZ += z
                midCount++
            }
        }
        val cx = if (midCount > 0) (sumX / midCount).coerceIn(-hx * 0.25f, hx * 0.25f) else 0f
        val cz = if (midCount > 0) (sumZ / midCount).coerceIn(-halfExtents.z * 0.35f, halfExtents.z * 0.35f) else 0f

        // 2. Detect arm tips in upper/mid height (handles T-pose, A-pose, and arms-down silhouettes)
        var leftTipX = cx
        var leftTipY = minY + 0.50f * h
        var leftTipZ = cz
        var rightTipX = cx
        var rightTipY = minY + 0.50f * h
        var rightTipZ = cz

        var leftLegXSum = 0f
        var leftLegCount = 0
        var rightLegXSum = 0f
        var rightLegCount = 0

        for (v in 0 until vertCount) {
            val o = v * 6
            val x = verts[o]
            val y = verts[o + 1]
            val z = verts[o + 2]
            val t = (y - minY) / h

            if (t in 0.38f..0.88f) {
                if (x < leftTipX) {
                    leftTipX = x
                    leftTipY = y
                    leftTipZ = z
                }
                if (x > rightTipX) {
                    rightTipX = x
                    rightTipY = y
                    rightTipZ = z
                }
            }
            if (t in 0.04f..0.38f) {
                if (x < cx - 0.01f * h) {
                    leftLegXSum += x
                    leftLegCount++
                } else if (x > cx + 0.01f * h) {
                    rightLegXSum += x
                    rightLegCount++
                }
            }
        }

        val spanRatio = (hx * 2f) / h
        val hasExtendedArms = spanRatio > 0.52f &&
            (cx - leftTipX) > 0.22f * h &&
            (rightTipX - cx) > 0.22f * h

        val shoulderY = minY + 0.78f * h
        val shoulderInnerX = (0.045f * h).coerceAtMost(hx * 0.32f)
        val shoulderOuterX = if (hasExtendedArms) {
            (0.115f * h).coerceAtMost((cx - leftTipX) * 0.36f)
        } else {
            (hx * 0.68f).coerceIn(0.06f * h, 0.14f * h)
        }

        val lUpperPos = Vec3(cx - shoulderOuterX, shoulderY, cz)
        val rUpperPos = Vec3(cx + shoulderOuterX, shoulderY, cz)

        val lHandPos: Vec3
        val rHandPos: Vec3
        val lForePos: Vec3
        val rForePos: Vec3

        if (hasExtendedArms) {
            val lTipClamped = Vec3(
                (leftTipX + 0.03f * h).coerceAtMost(lUpperPos.x - 0.14f * h),
                leftTipY.coerceIn(minY + 0.36f * h, minY + 0.86f * h),
                (cz * 0.65f + leftTipZ * 0.35f)
            )
            val rTipClamped = Vec3(
                (rightTipX - 0.03f * h).coerceAtLeast(rUpperPos.x + 0.14f * h),
                rightTipY.coerceIn(minY + 0.36f * h, minY + 0.86f * h),
                (cz * 0.65f + rightTipZ * 0.35f)
            )
            lHandPos = lTipClamped
            rHandPos = rTipClamped
            lForePos = (lUpperPos + lHandPos) * 0.5f
            rForePos = (rUpperPos + rHandPos) * 0.5f
        } else {
            val armDropX = (hx * 0.78f).coerceIn(shoulderOuterX, 0.18f * h)
            lForePos = Vec3(cx - armDropX, minY + 0.62f * h, cz)
            rForePos = Vec3(cx + armDropX, minY + 0.62f * h, cz)
            lHandPos = Vec3(cx - armDropX * 1.04f, minY + 0.47f * h, cz)
            rHandPos = Vec3(cx + armDropX * 1.04f, minY + 0.47f * h, cz)
        }

        val rawLeftHipX = if (leftLegCount > 0) abs(cx - (leftLegXSum / leftLegCount)) else 0.07f * h
        val rawRightHipX = if (rightLegCount > 0) abs((rightLegXSum / rightLegCount) - cx) else 0.07f * h
        val hipHalfW = ((rawLeftHipX + rawRightHipX) * 0.5f)
            .coerceIn(0.055f * h, (hx * 0.48f).coerceAtLeast(0.06f * h))

        val hipY = minY + 0.49f * h
        val kneeY = minY + 0.26f * h
        val ankleY = minY + 0.05f * h

        return mapOf(
            JointId.PELVIS to Vec3(cx, minY + 0.50f * h, cz),
            JointId.SPINE to Vec3(cx, minY + 0.60f * h, cz),
            JointId.CHEST to Vec3(cx, minY + 0.72f * h, cz),
            JointId.NECK to Vec3(cx, minY + 0.82f * h, cz),
            JointId.HEAD to Vec3(cx, minY + 0.89f * h, cz),
            JointId.L_SHOULDER to Vec3(cx - shoulderInnerX, shoulderY, cz),
            JointId.L_UPPER_ARM to lUpperPos,
            JointId.L_FOREARM to lForePos,
            JointId.L_HAND to lHandPos,
            JointId.R_SHOULDER to Vec3(cx + shoulderInnerX, shoulderY, cz),
            JointId.R_UPPER_ARM to rUpperPos,
            JointId.R_FOREARM to rForePos,
            JointId.R_HAND to rHandPos,
            JointId.L_THIGH to Vec3(cx - hipHalfW, hipY, cz),
            JointId.L_SHIN to Vec3(cx - hipHalfW, kneeY, cz),
            JointId.L_FOOT to Vec3(cx - hipHalfW, ankleY, cz),
            JointId.R_THIGH to Vec3(cx + hipHalfW, hipY, cz),
            JointId.R_SHIN to Vec3(cx + hipHalfW, kneeY, cz),
            JointId.R_FOOT to Vec3(cx + hipHalfW, ankleY, cz)
        )
    }

    private fun computeSmoothSkinWeights(
        verts: FloatArray,
        halfExtents: Vec3,
        rest: Map<JointId, Vec3>
    ): Pair<FloatArray, FloatArray> {
        val vertCount = verts.size / 6
        val boneIdxOut = FloatArray(vertCount * 4)
        val boneWtOut = FloatArray(vertCount * 4)

        val h = (halfExtents.y * 2f).coerceAtLeast(0.2f)
        fun j(id: JointId) = rest.getValue(id)

        val pelvis = j(JointId.PELVIS)
        val spine = j(JointId.SPINE)
        val chest = j(JointId.CHEST)
        val neck = j(JointId.NECK)
        val head = j(JointId.HEAD)
        val headTop = head + Vec3(0f, 0.08f * h, 0f)

        val lUpper = j(JointId.L_UPPER_ARM)
        val lFore = j(JointId.L_FOREARM)
        val lHand = j(JointId.L_HAND)
        val lArmDir = (lHand - lFore).let { if (it.length() > 1e-4f) it.normalized() else Vec3(-1f, 0f, 0f) }
        val lHandTip = lHand + lArmDir * (0.08f * h)

        val rUpper = j(JointId.R_UPPER_ARM)
        val rFore = j(JointId.R_FOREARM)
        val rHand = j(JointId.R_HAND)
        val rArmDir = (rHand - rFore).let { if (it.length() > 1e-4f) it.normalized() else Vec3(1f, 0f, 0f) }
        val rHandTip = rHand + rArmDir * (0.08f * h)

        val lThigh = j(JointId.L_THIGH)
        val lShin = j(JointId.L_SHIN)
        val lFoot = j(JointId.L_FOOT)
        val lFootTip = lFoot + Vec3(0f, -0.04f * h, 0.08f * h)

        val rThigh = j(JointId.R_THIGH)
        val rShin = j(JointId.R_SHIN)
        val rFoot = j(JointId.R_FOOT)
        val rFootTip = rFoot + Vec3(0f, -0.04f * h, 0.08f * h)

        val segments = listOf(
            BoneSegment(JointId.PELVIS, pelvis, spine, 0, Region.TORSO),
            BoneSegment(JointId.SPINE, spine, chest, 0, Region.TORSO),
            BoneSegment(JointId.CHEST, chest, neck, 0, Region.TORSO),
            BoneSegment(JointId.NECK, neck, head, 0, Region.HEAD),
            BoneSegment(JointId.HEAD, head, headTop, 0, Region.HEAD),
            BoneSegment(JointId.L_SHOULDER, chest, lUpper, -1, Region.TORSO),
            BoneSegment(JointId.L_UPPER_ARM, lUpper, lFore, -1, Region.ARM),
            BoneSegment(JointId.L_FOREARM, lFore, lHand, -1, Region.ARM),
            BoneSegment(JointId.L_HAND, lHand, lHandTip, -1, Region.ARM),
            BoneSegment(JointId.R_SHOULDER, chest, rUpper, 1, Region.TORSO),
            BoneSegment(JointId.R_UPPER_ARM, rUpper, rFore, 1, Region.ARM),
            BoneSegment(JointId.R_FOREARM, rFore, rHand, 1, Region.ARM),
            BoneSegment(JointId.R_HAND, rHand, rHandTip, 1, Region.ARM),
            BoneSegment(JointId.L_THIGH, lThigh, lShin, -1, Region.LEG),
            BoneSegment(JointId.L_SHIN, lShin, lFoot, -1, Region.LEG),
            BoneSegment(JointId.L_FOOT, lFoot, lFootTip, -1, Region.LEG),
            BoneSegment(JointId.R_THIGH, rThigh, rShin, 1, Region.LEG),
            BoneSegment(JointId.R_SHIN, rShin, rFoot, 1, Region.LEG),
            BoneSegment(JointId.R_FOOT, rFoot, rFootTip, 1, Region.LEG)
        )

        val centerX = pelvis.x
        val hipBoundaryX = ((abs(lThigh.x - centerX) + abs(rThigh.x - centerX)) * 0.5f) * 1.9f
        val minY = -halfExtents.y
        val sideDeadzone = 0.018f * h

        val topIdx = IntArray(4)
        val topW = FloatArray(4)

        for (v in 0 until vertCount) {
            val vo = v * 6
            val px = verts[vo]
            val py = verts[vo + 1]
            val pz = verts[vo + 2]
            val p = Vec3(px, py, pz)
            val t = (py - minY) / h
            val dxCenter = px - centerX

            topIdx.fill(0)
            topW.fill(0f)

            for (seg in segments) {
                var d = distPointToSegment(p, seg.start, seg.end)

                // Bilateral left/right isolation so limbs on opposite sides stay independent
                if (seg.side != 0 && abs(dxCenter) > sideDeadzone) {
                    val vSide = if (dxCenter < 0f) -1 else 1
                    if (vSide != seg.side) {
                        d *= 3.4f
                    }
                }

                // Region affinity hints
                when (seg.region) {
                    Region.HEAD -> if (t > 0.83f) d *= 0.72f else if (t < 0.75f) d *= 1.8f
                    Region.LEG -> if (t < 0.48f && abs(dxCenter) <= hipBoundaryX) d *= 0.78f else if (t > 0.55f) d *= 2.0f
                    Region.ARM -> if (abs(dxCenter) > hipBoundaryX && t > 0.34f) d *= 0.74f
                    Region.TORSO -> if (abs(dxCenter) < hipBoundaryX * 0.75f && t in 0.48f..0.82f) d *= 0.85f
                }

                val dNorm = d / h
                val w = 1f / ((dNorm * dNorm + 0.0022f) * (dNorm * dNorm + 0.0022f))

                // Insert into top 4
                var minSlot = 0
                for (k in 1..3) {
                    if (topW[k] < topW[minSlot]) minSlot = k
                }
                if (w > topW[minSlot]) {
                    topW[minSlot] = w
                    topIdx[minSlot] = seg.jointId.ordinal
                }
            }

            val sum = topW[0] + topW[1] + topW[2] + topW[3]
            val base = v * 4
            if (sum > 1e-6f) {
                for (k in 0..3) {
                    boneIdxOut[base + k] = topIdx[k].toFloat()
                    boneWtOut[base + k] = topW[k] / sum
                }
            } else {
                boneIdxOut[base] = JointId.PELVIS.ordinal.toFloat()
                boneWtOut[base] = 1f
            }
        }

        return boneIdxOut to boneWtOut
    }

    private fun distPointToSegment(p: Vec3, a: Vec3, b: Vec3): Float {
        val ab = b - a
        val lenSq = ab.dot(ab)
        if (lenSq < 1e-8f) return (p - a).length()
        val u = ((p - a).dot(ab) / lenSq).coerceIn(0f, 1f)
        val proj = a + ab * u
        return (p - proj).length()
    }

    internal fun matchJointIdByName(rawName: String): JointId? {
        val n = rawName.lowercase()
            .replace("mixamorig:", "")
            .replace("bip01", "")
            .replace("bip001", "")
            .trim()

        val isLeft = n.contains("left") || n.endsWith("_l") || n.endsWith(".l") ||
            n.startsWith("l_") || n.contains("_l_") || n.contains(".l.")
        val isRight = n.contains("right") || n.endsWith("_r") || n.endsWith(".r") ||
            n.startsWith("r_") || n.contains("_r_") || n.contains(".r.")

        return when {
            n.contains("pelvis") || n.contains("hips") || n == "hip" || n == "root" -> JointId.PELVIS
            n.contains("upperchest") || n.contains("chest") || n.contains("spine2") || n.contains("spine_02") || n.contains("spine1") -> JointId.CHEST
            n.contains("spine") -> JointId.SPINE
            n.contains("neck") -> JointId.NECK
            n.contains("head") && !n.contains("end") && !n.contains("top") -> JointId.HEAD

            (n.contains("clavicle") || n.contains("shoulder")) && isLeft -> JointId.L_SHOULDER
            (n.contains("clavicle") || n.contains("shoulder")) && isRight -> JointId.R_SHOULDER

            (n.contains("upperarm") || n.contains("upper_arm") || (n.contains("arm") && !n.contains("fore"))) && isLeft -> JointId.L_UPPER_ARM
            (n.contains("upperarm") || n.contains("upper_arm") || (n.contains("arm") && !n.contains("fore"))) && isRight -> JointId.R_UPPER_ARM

            (n.contains("forearm") || n.contains("lowerarm") || n.contains("lower_arm") || n.contains("elbow")) && isLeft -> JointId.L_FOREARM
            (n.contains("forearm") || n.contains("lowerarm") || n.contains("lower_arm") || n.contains("elbow")) && isRight -> JointId.R_FOREARM

            (n.contains("hand") || n.contains("wrist")) && isLeft -> JointId.L_HAND
            (n.contains("hand") || n.contains("wrist")) && isRight -> JointId.R_HAND

            (n.contains("thigh") || n.contains("upleg") || n.contains("upperleg") || n.contains("upper_leg")) && isLeft -> JointId.L_THIGH
            (n.contains("thigh") || n.contains("upleg") || n.contains("upperleg") || n.contains("upper_leg")) && isRight -> JointId.R_THIGH

            (n.contains("shin") || n.contains("calf") || n.contains("lowerleg") || n.contains("lower_leg") || n.contains("knee") || n.endsWith("leg")) && isLeft -> JointId.L_SHIN
            (n.contains("shin") || n.contains("calf") || n.contains("lowerleg") || n.contains("lower_leg") || n.contains("knee") || n.endsWith("leg")) && isRight -> JointId.R_SHIN

            (n.contains("foot") || n.contains("ankle")) && isLeft -> JointId.L_FOOT
            (n.contains("foot") || n.contains("ankle")) && isRight -> JointId.R_FOOT

            else -> null
        }
    }
}
