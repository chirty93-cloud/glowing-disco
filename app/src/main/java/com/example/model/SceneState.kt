package com.example.model

import com.example.i18n.StudioStrings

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
    val leftHand: HandFingerState = HandFingerState(),
    val rightHand: HandFingerState = HandFingerState(),
    val bodyShapePresetId: String? = null,
    val bodyMeshStyleOverride: BodyMeshStyle? = null,
    val bodyProportionsOverride: BodyProportions? = null,
    val bodyMorphs: BodyMorphs = BodyMorphs(),
    val material: PbrMaterial = PbrMaterial(),
    val customMeshId: String? = null,
    val customName: String? = null
) {
    val isCustomMainModel: Boolean
        get() = customMeshId != null

    fun displayName(strings: StudioStrings): String = customName ?: type.label(strings)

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
            val bulkFactor = 1f + m.muscle * 0.26f + m.weight * 0.34f - m.skinny * 0.24f
            val shoulderFactor = 1f + m.muscle * 0.18f + m.weight * 0.12f - m.skinny * 0.12f
            val hipFactor = 1f + m.weight * 0.24f + m.muscle * 0.05f - m.skinny * 0.12f
            val depthFactor = 1f + m.muscle * 0.14f + m.weight * 0.28f - m.skinny * 0.16f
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
