package com.example.engine

import com.example.model.BodyMeshStyle
import com.example.model.BodyPart
import com.example.model.CharacterEntity
import com.example.model.HairStyle
import com.example.model.HandFingerState
import com.example.model.JointId
import com.example.model.RgbColor
import com.example.model.SelectedPart
import com.example.model.Vec3

enum class RenderMeshKey {
    SPHERE,
    CUBE,
    CONE,
    CYLINDER,
    HEX,
    PYRAMID,
    RECTANGLE,
    STAIRS,
    TORUS,
    WALL,
    CHAIR,
    STOOL,
    TABLE,
    SOFA,
    LAMP,
    PEDESTAL,
    HEAD,
    PLANAR_HEAD,
    LIMB_CAPSULE,
    TORSO_WEDGE,
    SCULPTED_TORSO,
    SCULPTED_PELVIS,
    SCULPTED_ABDOMEN,
    SCULPTED_UPPER_ARM,
    SCULPTED_FOREARM,
    SCULPTED_THIGH,
    SCULPTED_SHIN,
    SCULPTED_HAND,
    SCULPTED_FOOT,
    SHADOW_DISC,
    FLOOR_PLANE
}

data class RenderItem(
    val meshKey: RenderMeshKey,
    val hairStyle: HairStyle? = null,
    val modelMatrix: FloatArray,
    val color: RgbColor,
    val isHighlighted: Boolean = false,
    val roughness: Float = 0.62f,
    val metallic: Float = 0.0f,
    val morph: SegmentMorph? = null
)

data class PickBoneVolume(
    val entityId: String,
    val part: SelectedPart,
    val jointId: JointId?,
    val worldCenter: Vec3,
    val pickRadius: Float,
    val worldMatrix: FloatArray,
    val halfExtents: Vec3? = null
)

data class JointGizmoTransform(
    val entityId: String,
    val jointId: JointId?,
    val worldMatrix: FloatArray, // rotation + translation at gizmo origin
    val worldPos: Vec3
)

data class SkeletonHandleNode(
    val entityId: String,
    val jointId: JointId,
    val worldPos: Vec3,
    val radius: Float
)

data class BuiltCharacterScene(
    val renderItems: List<RenderItem>,
    val pickVolumes: List<PickBoneVolume>,
    val jointTransforms: Map<JointId, FloatArray>,
    val headCenter: Vec3,
    val leftHandCenter: Vec3,
    val rightHandCenter: Vec3,
    val skeletonHandles: List<SkeletonHandleNode>,
    val skeletonBoneSegments: List<Pair<Vec3, Vec3>>,
    val restBoneDirs: Map<JointId, Vec3> = emptyMap(),
    val skinMatrices: FloatArray? = null
)

object SkeletonBuilder {

    fun buildCharacter(
        ch: CharacterEntity,
        showSportswear: Boolean,
        selectedEntityId: String?,
        selectedJoint: JointId?,
        selectedPart: SelectedPart
    ): BuiltCharacterScene {
        val items = ArrayList<RenderItem>(48)
        val picks = ArrayList<PickBoneVolume>(32)
        val jointMats = HashMap<JointId, FloatArray>(20)

        val p = ch.effectiveProportions
        val meshStyle = ch.effectiveMeshStyle

        val torsoMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_TORSO
            BodyMeshStyle.PLANAR -> RenderMeshKey.TORSO_WEDGE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val abdomenMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_ABDOMEN
            BodyMeshStyle.PLANAR -> RenderMeshKey.CUBE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val pelvisMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_PELVIS
            BodyMeshStyle.PLANAR -> RenderMeshKey.CUBE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val upperArmMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_UPPER_ARM
            BodyMeshStyle.PLANAR -> RenderMeshKey.CUBE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val forearmMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_FOREARM
            BodyMeshStyle.PLANAR -> RenderMeshKey.CUBE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val thighMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_THIGH
            BodyMeshStyle.PLANAR -> RenderMeshKey.CUBE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val shinMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_SHIN
            BodyMeshStyle.PLANAR -> RenderMeshKey.CUBE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val limbMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC -> RenderMeshKey.SPHERE
            BodyMeshStyle.PLANAR -> RenderMeshKey.CUBE
            BodyMeshStyle.CYLINDRICAL -> RenderMeshKey.CYLINDER
            BodyMeshStyle.SCULPTED -> RenderMeshKey.LIMB_CAPSULE
            BodyMeshStyle.ROBOTIC -> RenderMeshKey.HEX
        }
        val handMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_HAND
            else -> RenderMeshKey.CUBE
        }
        val footMeshKey = when (meshStyle) {
            BodyMeshStyle.ORGANIC, BodyMeshStyle.SCULPTED -> RenderMeshKey.SCULPTED_FOOT
            else -> RenderMeshKey.CUBE
        }
        val jointMeshKey = when (meshStyle) {
            BodyMeshStyle.PLANAR, BodyMeshStyle.ROBOTIC -> RenderMeshKey.CUBE
            else -> RenderMeshKey.SPHERE
        }
        val headMeshKey = when (meshStyle) {
            BodyMeshStyle.PLANAR, BodyMeshStyle.ROBOTIC -> RenderMeshKey.PLANAR_HEAD
            else -> RenderMeshKey.HEAD
        }

        val isCharSelected = (selectedEntityId == ch.id)
        val baseColor = ch.bodyColor
        val mat = ch.material
        val wearColor = if (showSportswear) {
            RgbColor(0.20f, 0.25f, 0.34f)
        } else {
            baseColor
        }
        val jointBallColor = RgbColor(
            (baseColor.r * 0.88f).coerceIn(0f, 1f),
            (baseColor.g * 0.88f).coerceIn(0f, 1f),
            (baseColor.b * 0.88f).coerceIn(0f, 1f)
        )

        fun rot(id: JointId): Vec3 = ch.jointRotations[id] ?: Vec3()

        fun applyJoint(parent: FloatArray, offset: Vec3, id: JointId): FloatArray {
            val t = Math3D.translate(parent, offset.x, offset.y, offset.z)
            val r = rot(id)
            val rotated = Math3D.rotateEulerDeg(t, r.x, r.y, r.z)
            jointMats[id] = rotated
            return rotated
        }

        val sculpted = meshStyle == BodyMeshStyle.SCULPTED || meshStyle == BodyMeshStyle.ORGANIC
        val obstacles = if (sculpted && ch.bodyMorphs.parts.isNotEmpty()) mutableMapOf<Int, MorphObstacle>() else null

        fun addSegment(
            jointMat: FloatArray,
            lenY: Float,
            rx: Float,
            rz: Float,
            color: RgbColor,
            highlighted: Boolean,
            meshKey: RenderMeshKey,
            roughness: Float = mat.roughness,
            metallic: Float = mat.metallic,
            morph: SegmentMorph? = null
        ) {
            val m = Math3D.translate(jointMat, 0f, lenY * 0.5f, 0f)
            val scaled = Math3D.scale(m, rx * 2f, kotlin.math.abs(lenY), rz * 2f)
            val model = if (morph != null && !sculpted) morph.primitiveMatrix(scaled) else scaled
            items.add(RenderItem(meshKey, null, model, color, highlighted, roughness, metallic,
                morph = if (sculpted) morph else null))
            obstacles?.put(items.lastIndex, MorphObstacle(items.last()))
        }

        fun addJointBall(jointMat: FloatArray, radius: Float, highlighted: Boolean) {
            val scaled = Math3D.scale(jointMat, radius * 2f, radius * 2f, radius * 2f)
            items.add(RenderItem(jointMeshKey, null, scaled, jointBallColor, highlighted, (mat.roughness + 0.08f).coerceAtMost(1f), mat.metallic))
        }

        fun isJointHighlighted(jointId: JointId, fallbackPart: SelectedPart? = null): Boolean {
            if (!isCharSelected) return false
            if (selectedPart == SelectedPart.SKEL_MODEL) return true
            if (selectedJoint == jointId) return true
            if (fallbackPart != null && selectedPart == fallbackPart) return true
            return false
        }

        // Root matrix
        var rootMat = Math3D.identity()
        rootMat = Math3D.translate(rootMat, ch.position.x, ch.position.y, ch.position.z)
        rootMat = Math3D.rotateEulerDeg(rootMat, ch.rotationEuler.x, ch.rotationEuler.y, ch.rotationEuler.z)
        rootMat = Math3D.scale(rootMat, ch.scale, ch.scale, ch.scale)

        val legLenScale = p.heightScale
        val hipHeight = 0.88f * legLenScale + ch.pelvisOffsetY
        val pickBulk = (0.72f + 0.28f * p.limbThickness)

        // Pelvis
        val pelvisMat = applyJoint(rootMat, Vec3(0f, hipHeight, 0f), JointId.PELVIS)
        val pelvisHighlight = isJointHighlighted(JointId.PELVIS)
        val wearRough = if (showSportswear) 0.78f else mat.roughness
        val pelvisMorph = SegmentMorph.from(ch.bodyMorphs, BodyPart.HIPS)
        addSegment(pelvisMat, 0.15f, 0.132f * p.hipWidth, 0.095f * p.chestDepth, wearColor, pelvisHighlight, pelvisMeshKey, wearRough, if (showSportswear) 0.04f else mat.metallic,
            morph = pelvisMorph)
        picks.add(
            PickBoneVolume(
                ch.id, SelectedPart.SKEL_MODEL, JointId.PELVIS,
                Math3D.transformPoint(pelvisMat, Vec3(0f, 0.07f, 0f)),
                (pelvisMorph?.pickScale ?: 1f) * 0.15f * p.hipWidth.coerceAtLeast(0.85f) * ch.scale, pelvisMat
            )
        )

        // Spine / Abdomen
        val spineMat = applyJoint(pelvisMat, Vec3(0f, 0.14f, 0f), JointId.SPINE)
        val spineMorph = SegmentMorph.from(ch.bodyMorphs, BodyPart.WAIST)
        addSegment(spineMat, 0.17f * legLenScale, 0.106f * p.shoulderWidth, 0.082f * p.chestDepth, baseColor, isJointHighlighted(JointId.SPINE), abdomenMeshKey,
            morph = spineMorph)
        picks.add(
            PickBoneVolume(
                ch.id, SelectedPart.CONTROL, JointId.SPINE,
                Math3D.transformPoint(spineMat, Vec3(0f, 0.08f, 0f)),
                (spineMorph?.pickScale ?: 1f) * 0.12f * pickBulk * ch.scale, spineMat
            )
        )

        // Chest / Ribcage
        val chestMat = applyJoint(spineMat, Vec3(0f, 0.16f * legLenScale, 0f), JointId.CHEST)
        val chestMorph = SegmentMorph.from(ch.bodyMorphs, BodyPart.CHEST)
        addSegment(chestMat, 0.23f * legLenScale, 0.142f * p.shoulderWidth, 0.102f * p.chestDepth, wearColor, isJointHighlighted(JointId.CHEST), torsoMeshKey, wearRough, if (showSportswear) 0.04f else mat.metallic,
            morph = chestMorph)
        picks.add(
            PickBoneVolume(
                ch.id, SelectedPart.CONTROL, JointId.CHEST,
                Math3D.transformPoint(chestMat, Vec3(0f, 0.11f, 0f)),
                (chestMorph?.pickScale ?: 1f) * 0.14f * p.shoulderWidth.coerceAtLeast(0.85f) * ch.scale, chestMat
            )
        )

        // Neck & Head
        val neckMat = applyJoint(chestMat, Vec3(0f, 0.22f * legLenScale, 0f), JointId.NECK)
        addSegment(neckMat, 0.085f, 0.042f * p.limbThickness, 0.044f * p.limbThickness, baseColor, isJointHighlighted(JointId.NECK), limbMeshKey)

        val headMat = applyJoint(neckMat, Vec3(0f, 0.075f, 0f), JointId.HEAD)
        val headScaled = Math3D.scale(headMat, p.headScale, p.headScale, p.headScale)
        val headHighlight = isJointHighlighted(JointId.HEAD, SelectedPart.HEAD) || isJointHighlighted(JointId.HEAD, SelectedPart.HAIR)
        items.add(RenderItem(headMeshKey, null, headScaled, baseColor, headHighlight, mat.roughness, mat.metallic))
        if (ch.hairStyle != HairStyle.NAKED) {
            items.add(RenderItem(RenderMeshKey.HEAD, ch.hairStyle, headScaled, ch.hairColor, headHighlight, 0.44f, 0.08f))
        }
        val headCenter = Math3D.transformPoint(headMat, Vec3(0f, 0.11f * p.headScale, 0f))
        picks.add(
            PickBoneVolume(
                ch.id, SelectedPart.HEAD, JointId.HEAD,
                headCenter, 0.13f * p.headScale * ch.scale, headMat
            )
        )

        // Arms helper
        fun buildArm(isLeft: Boolean): Vec3 {
            val side = if (isLeft) -1f else 1f
            val shoulderId = if (isLeft) JointId.L_SHOULDER else JointId.R_SHOULDER
            val upperId = if (isLeft) JointId.L_UPPER_ARM else JointId.R_UPPER_ARM
            val foreId = if (isLeft) JointId.L_FOREARM else JointId.R_FOREARM
            val handId = if (isLeft) JointId.L_HAND else JointId.R_HAND
            val fingerState = if (isLeft) ch.leftHand else ch.rightHand

            val shoulderOffsetX = side * 0.155f * p.shoulderWidth
            val shoulderMat = applyJoint(chestMat, Vec3(shoulderOffsetX, 0.19f * legLenScale, 0f), shoulderId)
            val upperMat = applyJoint(shoulderMat, Vec3(0f, 0f, 0f), upperId)
            addJointBall(upperMat, 0.046f * p.limbThickness * (1f + .0022f * ch.bodyMorphs[BodyPart.SHOULDERS]), isJointHighlighted(upperId))
            val upperMorph = SegmentMorph.from(ch.bodyMorphs, BodyPart.UPPER_ARMS)
            addSegment(upperMat, -0.25f * legLenScale, 0.046f * p.limbThickness, 0.046f * p.limbThickness, baseColor, isJointHighlighted(upperId), upperArmMeshKey,
                morph = upperMorph)
            picks.add(
                PickBoneVolume(
                    ch.id, SelectedPart.CONTROL, upperId,
                    Math3D.transformPoint(upperMat, Vec3(0f, -0.12f * legLenScale, 0f)),
                    (upperMorph?.pickScale ?: 1f) * 0.075f * pickBulk * ch.scale, upperMat
                )
            )

            val foreMat = applyJoint(upperMat, Vec3(0f, -0.25f * legLenScale, 0f), foreId)
            addJointBall(foreMat, 0.036f * p.limbThickness, isJointHighlighted(foreId))
            addSegment(foreMat, -0.23f * legLenScale, 0.038f * p.limbThickness, 0.038f * p.limbThickness, baseColor, isJointHighlighted(foreId), forearmMeshKey)
            picks.add(
                PickBoneVolume(
                    ch.id, SelectedPart.CONTROL, foreId,
                    Math3D.transformPoint(foreMat, Vec3(0f, -0.11f * legLenScale, 0f)),
                    0.07f * pickBulk * ch.scale, foreMat
                )
            )

            val handMat = applyJoint(foreMat, Vec3(0f, -0.23f * legLenScale, 0f), handId)
            val handHi = isJointHighlighted(handId, SelectedPart.HAND)
            addJointBall(handMat, 0.025f * p.limbThickness, handHi)
            // Palm
            val palmM = Math3D.translate(handMat, 0f, -0.042f, 0f)
            val palmScaled = Math3D.scale(palmM, 0.046f * p.limbThickness, 0.076f, 0.026f)
            items.add(RenderItem(handMeshKey, null, palmScaled, baseColor, handHi, mat.roughness, mat.metallic))

            obstacles?.put(items.lastIndex, MorphObstacle(items.last()))

            // 5 Articulated Fingers
            addFingers(items, handMat, side, fingerState, p.limbThickness, baseColor, handHi, mat.roughness, mat.metallic)

            val handCenter = Math3D.transformPoint(handMat, Vec3(0f, -0.05f, 0f))
            picks.add(
                PickBoneVolume(
                    ch.id, SelectedPart.HAND, handId,
                    handCenter, 0.085f * ch.scale, handMat
                )
            )
            return handCenter
        }

        val lHandCenter = buildArm(true)
        val rHandCenter = buildArm(false)

        // Legs helper
        fun buildLeg(isLeft: Boolean) {
            val side = if (isLeft) -1f else 1f
            val thighId = if (isLeft) JointId.L_THIGH else JointId.R_THIGH
            val shinId = if (isLeft) JointId.L_SHIN else JointId.R_SHIN
            val footId = if (isLeft) JointId.L_FOOT else JointId.R_FOOT

            val thighMat = applyJoint(pelvisMat, Vec3(side * 0.088f * p.hipWidth, 0.01f, 0f), thighId)
            addJointBall(thighMat, 0.056f * p.limbThickness, isJointHighlighted(thighId))
            val thighMorph = SegmentMorph.from(ch.bodyMorphs, BodyPart.THIGHS, side)
            addSegment(thighMat, -0.40f * legLenScale, 0.068f * p.limbThickness, 0.070f * p.limbThickness, baseColor, isJointHighlighted(thighId), thighMeshKey,
                morph = thighMorph)
            picks.add(
                PickBoneVolume(
                    ch.id, SelectedPart.CONTROL, thighId,
                    Math3D.transformPoint(thighMat, Vec3(0f, -0.20f * legLenScale, 0f)),
                    (thighMorph?.pickScale ?: 1f) * 0.09f * pickBulk * ch.scale, thighMat
                )
            )

            val shinMat = applyJoint(thighMat, Vec3(0f, -0.40f * legLenScale, 0f), shinId)
            addJointBall(shinMat, 0.044f * p.limbThickness, isJointHighlighted(shinId))
            val shinMorph = SegmentMorph.from(ch.bodyMorphs, BodyPart.CALVES)
            addSegment(shinMat, -0.40f * legLenScale, 0.050f * p.limbThickness, 0.054f * p.limbThickness, baseColor, isJointHighlighted(shinId), shinMeshKey,
                morph = shinMorph)
            picks.add(
                PickBoneVolume(
                    ch.id, SelectedPart.CONTROL, shinId,
                    Math3D.transformPoint(shinMat, Vec3(0f, -0.20f * legLenScale, 0f)),
                    (shinMorph?.pickScale ?: 1f) * 0.085f * pickBulk * ch.scale, shinMat
                )
            )

            val footMat = applyJoint(shinMat, Vec3(0f, -0.40f * legLenScale, 0f), footId)
            val footHi = isJointHighlighted(footId)
            addJointBall(footMat, 0.032f * p.limbThickness, footHi)
            val footM = Math3D.translate(footMat, 0f, -0.04f, 0.045f)
            val footScaled = Math3D.scale(footM, 0.072f * p.limbThickness, 0.054f, 0.165f)
            items.add(RenderItem(footMeshKey, null, footScaled, baseColor, footHi, mat.roughness, mat.metallic))
            picks.add(
                PickBoneVolume(
                    ch.id, SelectedPart.CONTROL, footId,
                    Math3D.transformPoint(footMat, Vec3(0f, -0.03f, 0.04f)),
                    0.08f * ch.scale, footMat
                )
            )
        }

        buildLeg(true)
        buildLeg(false)

        // All limbs must be posed before evaluating hand, knee and torso contacts.
        if (obstacles != null) {
            val posed = obstacles.values.toList()
            for ((index, obstacle) in obstacles) {
                val item = items[index]
                val morph = item.morph ?: continue
                val clearance = MorphClearance.forSegment(obstacle, posed)
                items[index] = item.copy(morph = morph.withClearance(clearance))
            }
        }

        val handles = ArrayList<SkeletonHandleNode>(16)
        val bones = ArrayList<Pair<Vec3, Vec3>>(16)

        fun jPos(id: JointId): Vec3? = jointMats[id]?.let { Math3D.transformPoint(it, Vec3()) }

        val pPelvis = jPos(JointId.PELVIS)
        val pSpine = jPos(JointId.SPINE)
        val pChest = jPos(JointId.CHEST)
        val pNeck = jPos(JointId.NECK)
        val pHead = headCenter

        if (pPelvis != null) handles.add(SkeletonHandleNode(ch.id, JointId.PELVIS, pPelvis, 0.044f * ch.scale))
        if (pSpine != null) handles.add(SkeletonHandleNode(ch.id, JointId.SPINE, pSpine, 0.036f * ch.scale))
        if (pChest != null) handles.add(SkeletonHandleNode(ch.id, JointId.CHEST, pChest, 0.040f * ch.scale))
        handles.add(SkeletonHandleNode(ch.id, JointId.HEAD, pHead, 0.044f * ch.scale))

        if (pPelvis != null && pSpine != null) bones.add(pPelvis to pSpine)
        if (pSpine != null && pChest != null) bones.add(pSpine to pChest)
        if (pChest != null && pNeck != null) bones.add(pChest to pNeck)
        if (pNeck != null) bones.add(pNeck to pHead)

        fun collectLimb(rootJ: JointId, midJ: JointId, endJ: JointId, parentTorso: Vec3?, shoulderJ: JointId? = null) {
            val pShoulder = shoulderJ?.let { jPos(it) }
            val pRoot = jPos(rootJ)
            val pMid = jPos(midJ)
            val pEnd = jPos(endJ)
            if (pShoulder != null) {
                handles.add(SkeletonHandleNode(ch.id, shoulderJ, pShoulder, 0.030f * ch.scale))
                if (parentTorso != null) bones.add(parentTorso to pShoulder)
            } else if (parentTorso != null && pRoot != null) {
                bones.add(parentTorso to pRoot)
            }
            if (pRoot != null && pMid != null) bones.add(pRoot to pMid)
            if (pMid != null && pEnd != null) bones.add(pMid to pEnd)
            if (pMid != null) handles.add(SkeletonHandleNode(ch.id, midJ, pMid, 0.036f * ch.scale))
            if (pEnd != null) handles.add(SkeletonHandleNode(ch.id, endJ, pEnd, 0.044f * ch.scale))
        }

        collectLimb(JointId.L_UPPER_ARM, JointId.L_FOREARM, JointId.L_HAND, pChest, JointId.L_SHOULDER)
        collectLimb(JointId.R_UPPER_ARM, JointId.R_FOREARM, JointId.R_HAND, pChest, JointId.R_SHOULDER)
        collectLimb(JointId.L_THIGH, JointId.L_SHIN, JointId.L_FOOT, pPelvis)
        collectLimb(JointId.R_THIGH, JointId.R_SHIN, JointId.R_FOOT, pPelvis)

        return BuiltCharacterScene(
            renderItems = items,
            pickVolumes = picks,
            jointTransforms = jointMats,
            headCenter = headCenter,
            leftHandCenter = lHandCenter,
            rightHandCenter = rHandCenter,
            skeletonHandles = handles,
            skeletonBoneSegments = bones
        )
    }

    fun customCharacterScale(asset: ImportedMeshAsset): Float {
        val fullHeight = (asset.halfExtents.y * 2f).coerceAtLeast(0.1f)
        return (1.68f / fullHeight).coerceIn(0.85f, 1.35f)
    }

    fun buildRiggedAssetScene(
        ch: CharacterEntity,
        asset: ImportedMeshAsset,
        selectedEntityId: String?,
        selectedJoint: JointId?,
        selectedPart: SelectedPart
    ): BuiltCharacterScene {
        val rest = asset.riggedSkeleton.restPositions
        if (rest.size < JointId.entries.size) {
            return buildCharacter(ch, false, selectedEntityId, selectedJoint, selectedPart)
        }

        val baseScale = customCharacterScale(asset)
        val totalScale = baseScale * ch.scale
        val liftY = asset.restingY * totalScale

        var rootMat = Math3D.identity()
        rootMat = Math3D.translate(rootMat, ch.position.x, ch.position.y, ch.position.z)
        rootMat = Math3D.rotateEulerDeg(rootMat, ch.rotationEuler.x, ch.rotationEuler.y, ch.rotationEuler.z)
        rootMat = Math3D.translate(rootMat, 0f, liftY, 0f)
        rootMat = Math3D.scale(rootMat, totalScale, totalScale, totalScale)

        val localPoseMats = HashMap<JointId, FloatArray>(19)
        val jointMats = HashMap<JointId, FloatArray>(19)

        fun rot(id: JointId): Vec3 = ch.jointRotations[id] ?: Vec3()

        fun computeJoint(id: JointId, parentId: JointId?) {
            val rPos = rest.getValue(id)
            val parentMat = if (parentId == null) Math3D.identity() else localPoseMats.getValue(parentId)
            val offset = if (parentId == null) {
                Vec3(rPos.x, rPos.y + ch.pelvisOffsetY / baseScale, rPos.z)
            } else {
                rPos - rest.getValue(parentId)
            }
            val t = Math3D.translate(parentMat, offset.x, offset.y, offset.z)
            val r = rot(id)
            val localPose = Math3D.rotateEulerDeg(t, r.x, r.y, r.z)
            localPoseMats[id] = localPose
            jointMats[id] = Math3D.multiply(rootMat, localPose)
        }

        // Compute FK in parent-before-child topological order
        computeJoint(JointId.PELVIS, null)
        computeJoint(JointId.SPINE, JointId.PELVIS)
        computeJoint(JointId.CHEST, JointId.SPINE)
        computeJoint(JointId.NECK, JointId.CHEST)
        computeJoint(JointId.HEAD, JointId.NECK)

        computeJoint(JointId.L_SHOULDER, JointId.CHEST)
        computeJoint(JointId.L_UPPER_ARM, JointId.L_SHOULDER)
        computeJoint(JointId.L_FOREARM, JointId.L_UPPER_ARM)
        computeJoint(JointId.L_HAND, JointId.L_FOREARM)

        computeJoint(JointId.R_SHOULDER, JointId.CHEST)
        computeJoint(JointId.R_UPPER_ARM, JointId.R_SHOULDER)
        computeJoint(JointId.R_FOREARM, JointId.R_UPPER_ARM)
        computeJoint(JointId.R_HAND, JointId.R_FOREARM)

        computeJoint(JointId.L_THIGH, JointId.PELVIS)
        computeJoint(JointId.L_SHIN, JointId.L_THIGH)
        computeJoint(JointId.L_FOOT, JointId.L_SHIN)

        computeJoint(JointId.R_THIGH, JointId.PELVIS)
        computeJoint(JointId.R_SHIN, JointId.R_THIGH)
        computeJoint(JointId.R_FOOT, JointId.R_SHIN)

        // Skinning matrices in mesh-local space: localPoseMat[j] * T(-restPos[j])
        val skinMatrices = FloatArray(JointId.entries.size * 16)
        for (j in JointId.entries) {
            val rp = rest.getValue(j)
            val skinMat = Math3D.translate(localPoseMats.getValue(j), -rp.x, -rp.y, -rp.z)
            System.arraycopy(skinMat, 0, skinMatrices, j.ordinal * 16, 16)
        }

        fun restDir(from: JointId, to: JointId): Vec3 {
            val d = rest.getValue(to) - rest.getValue(from)
            return if (d.length() > 1e-4f) d.normalized() else Vec3(0f, -1f, 0f)
        }

        val restBoneDirs = mapOf(
            JointId.L_UPPER_ARM to restDir(JointId.L_UPPER_ARM, JointId.L_FOREARM),
            JointId.L_FOREARM to restDir(JointId.L_FOREARM, JointId.L_HAND),
            JointId.R_UPPER_ARM to restDir(JointId.R_UPPER_ARM, JointId.R_FOREARM),
            JointId.R_FOREARM to restDir(JointId.R_FOREARM, JointId.R_HAND),
            JointId.L_THIGH to restDir(JointId.L_THIGH, JointId.L_SHIN),
            JointId.L_SHIN to restDir(JointId.L_SHIN, JointId.L_FOOT),
            JointId.R_THIGH to restDir(JointId.R_THIGH, JointId.R_SHIN),
            JointId.R_SHIN to restDir(JointId.R_SHIN, JointId.R_FOOT)
        )

        fun jWorld(id: JointId): Vec3 = Math3D.transformPoint(jointMats.getValue(id), Vec3())

        val pPelvis = jWorld(JointId.PELVIS)
        val pSpine = jWorld(JointId.SPINE)
        val pChest = jWorld(JointId.CHEST)
        val pNeck = jWorld(JointId.NECK)
        val pHead = jWorld(JointId.HEAD)
        val pLHand = jWorld(JointId.L_HAND)
        val pRHand = jWorld(JointId.R_HAND)

        // Pick volumes along posed bones for direct tapping of joints
        val picks = ArrayList<PickBoneVolume>(20)
        fun addPick(id: JointId, part: SelectedPart, childId: JointId? = null, radius: Float) {
            val jm = jointMats.getValue(id)
            val center = if (childId != null) {
                (jWorld(id) + jWorld(childId)) * 0.5f
            } else {
                jWorld(id)
            }
            picks.add(PickBoneVolume(ch.id, part, id, center, radius * ch.scale, jm))
        }

        addPick(JointId.PELVIS, SelectedPart.SKEL_MODEL, null, 0.14f)
        addPick(JointId.SPINE, SelectedPart.CONTROL, JointId.CHEST, 0.12f)
        addPick(JointId.CHEST, SelectedPart.CONTROL, JointId.NECK, 0.14f)
        addPick(JointId.HEAD, SelectedPart.HEAD, null, 0.13f)
        addPick(JointId.L_UPPER_ARM, SelectedPart.CONTROL, JointId.L_FOREARM, 0.08f)
        addPick(JointId.L_FOREARM, SelectedPart.CONTROL, JointId.L_HAND, 0.075f)
        addPick(JointId.L_HAND, SelectedPart.HAND, null, 0.09f)
        addPick(JointId.R_UPPER_ARM, SelectedPart.CONTROL, JointId.R_FOREARM, 0.08f)
        addPick(JointId.R_FOREARM, SelectedPart.CONTROL, JointId.R_HAND, 0.075f)
        addPick(JointId.R_HAND, SelectedPart.HAND, null, 0.09f)
        addPick(JointId.L_THIGH, SelectedPart.CONTROL, JointId.L_SHIN, 0.095f)
        addPick(JointId.L_SHIN, SelectedPart.CONTROL, JointId.L_FOOT, 0.085f)
        addPick(JointId.L_FOOT, SelectedPart.CONTROL, null, 0.085f)
        addPick(JointId.R_THIGH, SelectedPart.CONTROL, JointId.R_SHIN, 0.095f)
        addPick(JointId.R_SHIN, SelectedPart.CONTROL, JointId.R_FOOT, 0.085f)
        addPick(JointId.R_FOOT, SelectedPart.CONTROL, null, 0.085f)

        val handles = ArrayList<SkeletonHandleNode>(16)
        val bones = ArrayList<Pair<Vec3, Vec3>>(16)

        handles.add(SkeletonHandleNode(ch.id, JointId.PELVIS, pPelvis, 0.044f * ch.scale))
        handles.add(SkeletonHandleNode(ch.id, JointId.SPINE, pSpine, 0.036f * ch.scale))
        handles.add(SkeletonHandleNode(ch.id, JointId.CHEST, pChest, 0.040f * ch.scale))
        handles.add(SkeletonHandleNode(ch.id, JointId.HEAD, pHead, 0.044f * ch.scale))

        bones.add(pPelvis to pSpine)
        bones.add(pSpine to pChest)
        bones.add(pChest to pNeck)
        bones.add(pNeck to pHead)

        fun collectLimb(rootJ: JointId, midJ: JointId, endJ: JointId, parentTorso: Vec3, shoulderJ: JointId? = null) {
            val pRoot = jWorld(rootJ)
            val pMid = jWorld(midJ)
            val pEnd = jWorld(endJ)
            if (shoulderJ != null) {
                val pShoulder = jWorld(shoulderJ)
                handles.add(SkeletonHandleNode(ch.id, shoulderJ, pShoulder, 0.030f * ch.scale))
                bones.add(parentTorso to pShoulder)
                bones.add(pShoulder to pRoot)
            } else {
                bones.add(parentTorso to pRoot)
            }
            bones.add(pRoot to pMid)
            bones.add(pMid to pEnd)
            handles.add(SkeletonHandleNode(ch.id, midJ, pMid, 0.036f * ch.scale))
            handles.add(SkeletonHandleNode(ch.id, endJ, pEnd, 0.044f * ch.scale))
        }

        collectLimb(JointId.L_UPPER_ARM, JointId.L_FOREARM, JointId.L_HAND, pChest, JointId.L_SHOULDER)
        collectLimb(JointId.R_UPPER_ARM, JointId.R_FOREARM, JointId.R_HAND, pChest, JointId.R_SHOULDER)
        collectLimb(JointId.L_THIGH, JointId.L_SHIN, JointId.L_FOOT, pPelvis)
        collectLimb(JointId.R_THIGH, JointId.R_SHIN, JointId.R_FOOT, pPelvis)

        return BuiltCharacterScene(
            renderItems = emptyList(),
            pickVolumes = picks,
            jointTransforms = jointMats,
            headCenter = pHead,
            leftHandCenter = pLHand,
            rightHandCenter = pRHand,
            skeletonHandles = handles,
            skeletonBoneSegments = bones,
            restBoneDirs = restBoneDirs,
            skinMatrices = skinMatrices
        )
    }

    private fun addFingers(
        items: MutableList<RenderItem>,
        handMat: FloatArray,
        side: Float, // -1 left, +1 right
        fingers: HandFingerState,
        thickness: Float,
        color: RgbColor,
        highlighted: Boolean,
        roughness: Float = 0.62f,
        metallic: Float = 0.0f
    ) {
        val curls = floatArrayOf(
            fingers.thumbCurl,
            fingers.indexCurl,
            fingers.middleCurl,
            fingers.ringCurl,
            fingers.pinkyCurl
        )
        val lengths = floatArrayOf(0.036f, 0.048f, 0.054f, 0.048f, 0.038f)
        val xOffsets = floatArrayOf(-side * 0.024f, -side * 0.015f, -side * 0.005f, side * 0.006f, side * 0.016f)
        val yOffsets = floatArrayOf(-0.042f, -0.076f, -0.078f, -0.076f, -0.072f)
        val spreadAngles = floatArrayOf(side * (22f + fingers.spread * 16f), side * fingers.spread * 12f, 0f, -side * fingers.spread * 10f, -side * fingers.spread * 18f)

        for (i in 0..4) {
            val curlDeg = curls[i] * 85f
            var fm = Math3D.translate(handMat, xOffsets[i], yOffsets[i], 0.004f)
            fm = Math3D.rotateEulerDeg(fm, curlDeg, 0f, spreadAngles[i])
            val segLen = lengths[i] * 0.55f
            val s1 = Math3D.translate(fm, 0f, -segLen * 0.5f, 0f)
            items.add(
                RenderItem(
                    RenderMeshKey.SPHERE, null,
                    Math3D.scale(s1, 0.011f * thickness, segLen, 0.011f * thickness),
                    color, highlighted, roughness, metallic
                )
            )
            // Distal phalanx
            var fm2 = Math3D.translate(fm, 0f, -segLen, 0f)
            fm2 = Math3D.rotateEulerDeg(fm2, curlDeg * 0.9f, 0f, 0f)
            val segLen2 = lengths[i] * 0.45f
            val s2 = Math3D.translate(fm2, 0f, -segLen2 * 0.5f, 0f)
            items.add(
                RenderItem(
                    RenderMeshKey.SPHERE, null,
                    Math3D.scale(s2, 0.009f * thickness, segLen2, 0.009f * thickness),
                    color, highlighted, roughness, metallic
                )
            )
        }
    }
}
