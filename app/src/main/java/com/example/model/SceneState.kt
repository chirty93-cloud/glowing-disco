package com.example.model

import com.example.i18n.StudioStrings
import kotlin.math.roundToInt

data class Vec3(
    val x: Float = 0f,
    val y: Float = 0f,
    val z: Float = 0f
) {
    operator fun plus(other: Vec3) = Vec3(x + other.x, y + other.y, z + other.z)
    operator fun minus(other: Vec3) = Vec3(x - other.x, y - other.y, z - other.z)
    operator fun times(s: Float) = Vec3(x * s, y * s, z * s)

    fun length(): Float = kotlin.math.sqrt(x * x + y * y + z * z)
    fun normalized(): Vec3 {
        val len = length()
        return if (len > 1e-6f) Vec3(x / len, y / len, z / len) else Vec3(0f, 1f, 0f)
    }

    fun dot(other: Vec3): Float = x * other.x + y * other.y + z * other.z
    fun cross(other: Vec3): Vec3 = Vec3(
        y * other.z - z * other.y,
        z * other.x - x * other.z,
        x * other.y - y * other.x
    )
}

data class RgbColor(
    val r: Float = 0.88f,
    val g: Float = 0.85f,
    val b: Float = 0.82f
)

enum class JointId(val label: String) {
    PELVIS("Pelvis"),
    SPINE("Spine"),
    CHEST("Chest"),
    NECK("Neck"),
    HEAD("Head"),
    L_SHOULDER("L Shoulder"),
    L_UPPER_ARM("L Upper Arm"),
    L_FOREARM("L Forearm"),
    L_HAND("L Hand"),
    R_SHOULDER("R Shoulder"),
    R_UPPER_ARM("R Upper Arm"),
    R_FOREARM("R Forearm"),
    R_HAND("R Hand"),
    L_THIGH("L Thigh"),
    L_SHIN("L Shin"),
    L_FOOT("L Foot"),
    R_THIGH("R Thigh"),
    R_SHIN("R Shin"),
    R_FOOT("R Foot")
}

data class HandFingerState(
    val thumbCurl: Float = 0.15f,
    val indexCurl: Float = 0.12f,
    val middleCurl: Float = 0.14f,
    val ringCurl: Float = 0.18f,
    val pinkyCurl: Float = 0.22f,
    val spread: Float = 0.15f
)

enum class BodyPart(val key: String) {
    CHEST("chest"), BREASTS("breasts"), SHOULDERS("shoulders"), WAIST("waist"),
    HIPS("hips"), BUTTOCKS("buttocks"), THIGHS("thighs"), UPPER_ARMS("upperArms"), CALVES("calves")
}

data class BodyMorphs(
    val muscle: Float = 0.0f, // 0..1
    val weight: Float = 0.0f, // 0..1 (fuller/curvier)
    val skinny: Float = 0.0f, // 0..1 (lean/slender)
    val parts: Map<BodyPart, Int> = emptyMap()
) {
    operator fun get(part: BodyPart): Int = parts[part] ?: 0

    fun withPart(part: BodyPart, percent: Int): BodyMorphs = copy(
        parts = if (percent == 0) parts - part else parts + (part to percent.coerceIn(-100, 100))
    )
}

/**
 * Nine regional body morph channels matching the magicpose-rebuild WebGL2 vertex shader
 * uniforms: [chest, breasts, shoulders, waist, hips, buttocks, thighs, upperArms, calves].
 * Each value is normalized in [-1f, +1f], where 0f keeps the original mesh volume.
 */
data class BodyPartMorphs(
    val chest: Float = 0f,
    val breasts: Float = 0f,
    val shoulders: Float = 0f,
    val waist: Float = 0f,
    val hips: Float = 0f,
    val buttocks: Float = 0f,
    val thighs: Float = 0f,
    val upperArms: Float = 0f,
    val calves: Float = 0f
) {
    fun clamped(): BodyPartMorphs = BodyPartMorphs(
        chest = chest.coerceIn(-1f, 1f),
        breasts = breasts.coerceIn(-1f, 1f),
        shoulders = shoulders.coerceIn(-1f, 1f),
        waist = waist.coerceIn(-1f, 1f),
        hips = hips.coerceIn(-1f, 1f),
        buttocks = buttocks.coerceIn(-1f, 1f),
        thighs = thighs.coerceIn(-1f, 1f),
        upperArms = upperArms.coerceIn(-1f, 1f),
        calves = calves.coerceIn(-1f, 1f)
    )

    fun toFloatArray(): FloatArray = floatArrayOf(
        chest, breasts, shoulders, waist, hips, buttocks, thighs, upperArms, calves
    )

    // Older scenes can have a second set of regional sliders in Sculpt.
    fun without(part: BodyPart): BodyPartMorphs = when (part) {
        BodyPart.CHEST -> copy(chest = 0f)
        BodyPart.BREASTS -> copy(breasts = 0f)
        BodyPart.SHOULDERS -> copy(shoulders = 0f)
        BodyPart.WAIST -> copy(waist = 0f)
        BodyPart.HIPS -> copy(hips = 0f)
        BodyPart.BUTTOCKS -> copy(buttocks = 0f)
        BodyPart.THIGHS -> copy(thighs = 0f)
        BodyPart.UPPER_ARMS -> copy(upperArms = 0f)
        BodyPart.CALVES -> copy(calves = 0f)
    }

    fun isNeutral(): Boolean =
        chest == 0f && breasts == 0f && shoulders == 0f &&
            waist == 0f && hips == 0f && buttocks == 0f &&
            thighs == 0f && upperArms == 0f && calves == 0f

    companion object {
        fun fromEffective(global: BodyMorphs, parts: BodyPartMorphs): FloatArray {
            val m = global.muscle.coerceIn(0f, 1f)
            val w = global.weight.coerceIn(0f, 1f)
            val s = global.skinny.coerceIn(0f, 1f)
            // Sculpt sliders and the percentage editor are separate in saved scenes.
            // Combine both contributions before limiting the shader uniform.
            fun channel(part: BodyPart, sculpt: Float) =
                (sculpt + global[part] / 100f).coerceIn(-1f, 1f)

            return floatArrayOf(
                channel(BodyPart.CHEST, parts.chest + m * 0.55f + w * 0.45f - s * 0.45f),
                channel(BodyPart.BREASTS, parts.breasts + w * 0.35f - s * 0.30f),
                channel(BodyPart.SHOULDERS, parts.shoulders + m * 0.85f + w * 0.15f - s * 0.30f),
                channel(BodyPart.WAIST, parts.waist - m * 0.25f + w * 0.85f - s * 0.65f),
                channel(BodyPart.HIPS, parts.hips + m * 0.10f + w * 0.75f - s * 0.50f),
                channel(BodyPart.BUTTOCKS, parts.buttocks + m * 0.20f + w * 0.75f - s * 0.45f),
                channel(BodyPart.THIGHS, parts.thighs + m * 0.55f + w * 0.65f - s * 0.55f),
                channel(BodyPart.UPPER_ARMS, parts.upperArms + m * 0.80f + w * 0.45f - s * 0.50f),
                channel(BodyPart.CALVES, parts.calves + m * 0.50f + w * 0.35f - s * 0.45f)
            )
        }
    }
}

data class PbrMaterial(
    val roughness: Float = 0.62f, // 0.08..1.0
    val metallic: Float = 0.0f    // 0.0..1.0
)

enum class SceneLightType(val label: String) {
    DIRECTIONAL("Sun"),
    POINT("Point"),
    SPOT("Spot")
}

data class ExtraLightEntity(
    val id: String,
    val name: String,
    val type: SceneLightType = SceneLightType.POINT,
    val position: Vec3 = Vec3(-1.4f, 1.8f, 1.2f),
    val color: RgbColor = RgbColor(0.55f, 0.78f, 1.0f),
    val intensity: Float = 0.9f,
    val radius: Float = 4.2f,
    val enabled: Boolean = true
)

enum class TimeOfDayPreset(
    val label: String,
    val azimuthDeg: Float,
    val elevationDeg: Float,
    val brightness: Float,
    val giStrength: Float,
    val colorTempK: Float,
    val horizonRgb: RgbColor,
    val zenithRgb: RgbColor,
    val groundRgb: RgbColor
) {
    STUDIO(
        label = "Studio",
        azimuthDeg = 42f, elevationDeg = 52f, brightness = 0.90f, giStrength = 0.50f, colorTempK = 6500f,
        horizonRgb = RgbColor(0.68f, 0.78f, 0.88f),
        zenithRgb = RgbColor(0.22f, 0.40f, 0.64f),
        groundRgb = RgbColor(0.24f, 0.27f, 0.33f)
    ),
    DAWN(
        label = "Dawn",
        azimuthDeg = -72f, elevationDeg = 16f, brightness = 0.82f, giStrength = 0.42f, colorTempK = 3400f,
        horizonRgb = RgbColor(0.95f, 0.64f, 0.52f),
        zenithRgb = RgbColor(0.28f, 0.34f, 0.58f),
        groundRgb = RgbColor(0.26f, 0.20f, 0.22f)
    ),
    NOON(
        label = "Noon",
        azimuthDeg = 18f, elevationDeg = 76f, brightness = 1.12f, giStrength = 0.62f, colorTempK = 5800f,
        horizonRgb = RgbColor(0.76f, 0.86f, 0.96f),
        zenithRgb = RgbColor(0.18f, 0.46f, 0.82f),
        groundRgb = RgbColor(0.30f, 0.32f, 0.34f)
    ),
    DUSK(
        label = "Dusk",
        azimuthDeg = 78f, elevationDeg = 14f, brightness = 0.78f, giStrength = 0.36f, colorTempK = 2700f,
        horizonRgb = RgbColor(0.92f, 0.48f, 0.30f),
        zenithRgb = RgbColor(0.18f, 0.20f, 0.42f),
        groundRgb = RgbColor(0.20f, 0.14f, 0.16f)
    ),
    MIDNIGHT(
        label = "Midnight",
        azimuthDeg = -35f, elevationDeg = 46f, brightness = 0.42f, giStrength = 0.22f, colorTempK = 9200f,
        horizonRgb = RgbColor(0.14f, 0.20f, 0.34f),
        zenithRgb = RgbColor(0.04f, 0.06f, 0.14f),
        groundRgb = RgbColor(0.07f, 0.08f, 0.12f)
    )
}

data class SavedCameraView(
    val id: String,
    val name: String,
    val camera: CameraSettings
)

data class CharacterEntity(
    val id: String,
    val type: CharacterType = CharacterType.FEMALE_NEW,
    val position: Vec3 = Vec3(0f, 0f, 0f),
    val rotationEuler: Vec3 = Vec3(0f, 0f, 0f),
    val scale: Float = 1.0f,
    val bodyColor: RgbColor = RgbColor(0.95f, 0.86f, 0.82f),
    val hairStyle: HairStyle = HairStyle.ALICE,
    val hairColor: RgbColor = RgbColor(0.36f, 0.24f, 0.18f),
    val locked: Boolean = false,
    val pelvisOffsetY: Float = 0f,
    val jointRotations: Map<JointId, Vec3> = emptyMap(),
    val lockedJoints: Set<JointId> = emptySet(),
    val jointAxisLocks: Map<JointId, JointAxisLock> = emptyMap(),
    val customJointLimits: Map<JointId, JointLimit> = emptyMap(),
    val leftHand: HandFingerState = HandFingerState(),
    val rightHand: HandFingerState = HandFingerState(),
    val bodyShapePresetId: String? = null,
    val bodyMeshStyleOverride: BodyMeshStyle? = null,
    val bodyProportionsOverride: BodyProportions? = null,
    val bodyMorphs: BodyMorphs = BodyMorphs(),
    val bodyPartMorphs: BodyPartMorphs = BodyPartMorphs(),
    val material: PbrMaterial = PbrMaterial(),
    val customMeshId: String? = null,
    val customName: String? = null
) {
    val isCustomMainModel: Boolean
        get() = customMeshId != null

    fun displayName(strings: StudioStrings): String = customName ?: type.label(strings)

    fun regionalPercent(part: BodyPart): Int =
        (bodyMorphs[part] + (bodyPartMorphs.toFloatArray()[part.ordinal] * 100).roundToInt()).coerceIn(-100, 100)

    fun effectiveWasmBodyPartMorphs(): FloatArray =
        BodyPartMorphs.fromEffective(bodyMorphs, bodyPartMorphs)

    val effectiveMeshStyle: BodyMeshStyle
        get() = bodyMeshStyleOverride
            ?: PosePresets.bodyShapePresetById(bodyShapePresetId)?.meshStyle
            ?: type.defaultMeshStyle

    val baseProportions: BodyProportions
        get() = bodyProportionsOverride
            ?: PosePresets.bodyShapePresetById(bodyShapePresetId)?.proportions
            ?: type.proportions

    val effectiveProportions: BodyProportions
        get() {
            val base = baseProportions
            val m = bodyMorphs
            val p = bodyPartMorphs
            val bulkFactor = 1f + m.muscle * 0.26f + m.weight * 0.34f - m.skinny * 0.24f +
                (p.upperArms + p.thighs + p.calves) * 0.08f
            val shoulderFactor = 1f + m.muscle * 0.18f + m.weight * 0.12f - m.skinny * 0.12f +
                p.shoulders * 0.22f
            val hipFactor = 1f + m.weight * 0.24f + m.muscle * 0.05f - m.skinny * 0.12f +
                p.hips * 0.20f + p.buttocks * 0.06f
            val depthFactor = 1f + m.muscle * 0.14f + m.weight * 0.28f - m.skinny * 0.16f +
                p.chest * 0.18f + p.breasts * 0.12f + p.waist * 0.10f
            return BodyProportions(
                heightScale = base.heightScale,
                shoulderWidth = (base.shoulderWidth * shoulderFactor).coerceIn(0.65f, 1.55f),
                hipWidth = (base.hipWidth * hipFactor).coerceIn(0.65f, 1.50f),
                headScale = base.headScale,
                limbThickness = (base.limbThickness * bulkFactor).coerceIn(0.58f, 1.55f),
                chestDepth = (base.chestDepth * depthFactor).coerceIn(0.65f, 1.50f)
            )
        }
}

data class PropEntity(
    val id: String,
    val type: PropType = PropType.CUBE,
    val position: Vec3 = Vec3(0f, 0.5f, 0f),
    val rotationEuler: Vec3 = Vec3(0f, 0f, 0f),
    val scale: Vec3 = Vec3(1f, 1f, 1f),
    val color: RgbColor = RgbColor(0.78f, 0.82f, 0.88f),
    val material: PbrMaterial = PbrMaterial(roughness = 0.50f, metallic = 0.08f),
    val locked: Boolean = false,
    val customMeshId: String? = null,
    val customName: String? = null
)

data class LightSettings(
    val azimuthDeg: Float = 42f,
    val elevationDeg: Float = 52f,
    val brightness: Float = 0.90f,
    val giStrength: Float = 0.50f,
    val colorTemperatureK: Float = 6500f,
    val timeOfDay: TimeOfDayPreset = TimeOfDayPreset.STUDIO,
    val showShadows: Boolean = true,
    val extraLights: List<ExtraLightEntity> = listOf(
        ExtraLightEntity(
            id = "rim_cool",
            name = "Rim Light",
            type = SceneLightType.POINT,
            position = Vec3(-1.8f, 2.0f, -1.6f),
            color = RgbColor(0.45f, 0.72f, 1.0f),
            intensity = 0.65f,
            radius = 5.5f,
            enabled = true
        )
    )
)

data class SavedStance(
    val id: String,
    val name: String,
    val pelvisOffsetY: Float,
    val jointRotations: Map<JointId, Vec3>
)

fun kelvinToRgb(kelvin: Float): RgbColor {
    val temp = (kelvin.coerceIn(1800f, 12000f)) / 100f
    val r: Float
    val g: Float
    val b: Float

    if (temp <= 66f) {
        r = 255f
        g = (99.4708025861f * kotlin.math.ln(temp.toDouble()) - 161.1195681661f).toFloat()
        b = if (temp <= 19f) {
            0f
        } else {
            (138.5177312231f * kotlin.math.ln((temp - 10f).toDouble()) - 305.0447927307f).toFloat()
        }
    } else {
        r = (329.698727446f * Math.pow((temp - 60f).toDouble(), -0.1332047592)).toFloat()
        g = (288.1221695283f * Math.pow((temp - 60f).toDouble(), -0.0755148492)).toFloat()
        b = 255f
    }

    return RgbColor(
        r = (r / 255f).coerceIn(0f, 1f),
        g = (g / 255f).coerceIn(0f, 1f),
        b = (b / 255f).coerceIn(0f, 1f)
    )
}

data class CameraSettings(
    val target: Vec3 = Vec3(0f, 0.95f, 0f),
    val distance: Float = 3.8f,
    val azimuthDeg: Float = 22f,
    val elevationDeg: Float = 14f,
    val fovDeg: Float = 42f,
    val projection: CameraProjection = CameraProjection.PERSPECTIVE,
    val activePreset: CameraPreset? = null
)

data class SceneSnapshot(
    val characters: List<CharacterEntity>,
    val props: List<PropEntity>,
    val light: LightSettings,
    val selectedEntityId: String?,
    val selectedJoint: JointId?,
    val selectedPart: SelectedPart,
    val activePoseId: String? = null,
    val actionLabel: String = ""
)
