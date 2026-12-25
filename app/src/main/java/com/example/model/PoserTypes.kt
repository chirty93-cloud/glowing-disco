package com.example.model

import com.example.i18n.StudioStrings

enum class SelectedPart(val id: Int) {
    NOTHING(0),
    MODEL(1),
    CONTROL(2),
    LIGHT(3),
    FINGER(4),
    SKEL_MODEL(5),
    HAND(6),
    HEAD(7),
    HAIR(8)
}

enum class ManipulatorMode {
    TRANSLATE,
    ROTATE
}

enum class CameraProjection {
    PERSPECTIVE,
    ORTHOGRAPHIC
}

enum class CameraPreset {
    LEFT,
    RIGHT,
    BOTTOM,
    TOP,
    FRONT,
    BACK,
    ISOMETRIC
}

enum class SideMenu {
    NONE,
    ADD_MENU,
    PROPS_MENU,
    POSE_PRESET_MENU,
    BODY_SHAPE_MENU,
    HAND_MENU,
    SWAP_MODEL_MENU,
    TRANSFORM_MENU,
    CAMERA_MENU,
    BRIGHTNESS_MENU,
    MATERIAL_MENU,
    HAIR_MENU,
    JOINT_MENU,
    IMPORT_MODEL_MENU,
    SCENES_MENU
}

enum class BodyMeshStyle(val key: String) {
    ORGANIC("organic"),
    PLANAR("planar"),
    CYLINDRICAL("cylindrical"),
    SCULPTED("sculpted"),
    ROBOTIC("robotic");

    fun label(s: StudioStrings): String = when (this) {
        ORGANIC -> s.meshOrganic
        PLANAR -> s.meshPlanar
        CYLINDRICAL -> s.meshCylindrical
        SCULPTED -> s.meshSculpted
        ROBOTIC -> s.meshRobotic
    }
}

data class BodyProportions(
    val heightScale: Float,
    val shoulderWidth: Float,
    val hipWidth: Float,
    val headScale: Float,
    val limbThickness: Float,
    val chestDepth: Float
)

data class BodyShapePreset(
    val id: String,
    val meshStyle: BodyMeshStyle,
    val proportions: BodyProportions,
    val accentHex: Long
) {
    fun label(s: StudioStrings): String = when (id) {
        "organic_standard" -> s.shapeNatural
        "planar_bridgman" -> s.shapePlanarBridgman
        "wooden_cylinder" -> s.shapeLayFigure
        "sculpted_heroic" -> s.shapeHeroic
        "robotic_mecha" -> s.shapeMecha
        "organic_curvy" -> s.shapeCurvy
        "sculpted_slender" -> s.shapeSlender
        "planar_heavy" -> s.shapeHeavy
        "organic_chibi" -> s.shapeChibi
        "cylindrical_petite" -> s.shapePetite
        else -> id
    }
}

enum class CharacterType(
    val key: String,
    val assetPath: String,
    val proportions: BodyProportions,
    val defaultMeshStyle: BodyMeshStyle = BodyMeshStyle.SCULPTED,
    val isAnime: Boolean = false,
    val defaultHair: HairStyle = HairStyle.MIKU,
    val defaultSkinColor: RgbColor = RgbColor(0.95f, 0.85f, 0.79f),
    val defaultHairColor: RgbColor = RgbColor(0.24f, 0.72f, 0.80f),
    val wasmAssetName: String = ""
) {
    FEMALE_NEW(
        key = "female_new",
        assetPath = "imgs/character_models/female_new.jpg",
        proportions = BodyProportions(0.98f, 0.88f, 1.00f, 0.94f, 0.88f, 0.92f),
        defaultMeshStyle = BodyMeshStyle.SCULPTED,
        isAnime = false,
        defaultHair = HairStyle.ALICE,
        defaultSkinColor = RgbColor(0.95f, 0.84f, 0.78f),
        defaultHairColor = RgbColor(0.36f, 0.24f, 0.18f),
        wasmAssetName = "female_new / woman_new"
    ),
    MAN(
        key = "man",
        assetPath = "imgs/character_models/man.jpg",
        proportions = BodyProportions(1.06f, 1.14f, 0.94f, 0.93f, 1.04f, 1.04f),
        defaultMeshStyle = BodyMeshStyle.SCULPTED,
        isAnime = false,
        defaultHair = HairStyle.YSL,
        defaultSkinColor = RgbColor(0.90f, 0.77f, 0.69f),
        defaultHairColor = RgbColor(0.18f, 0.16f, 0.15f),
        wasmAssetName = "man / man_new"
    ),
    FEMALE_1_8(
        key = "female_1_8",
        assetPath = "imgs/character_models/female_1_8.jpg",
        proportions = BodyProportions(1.08f, 0.86f, 0.96f, 0.84f, 0.84f, 0.90f),
        defaultMeshStyle = BodyMeshStyle.SCULPTED,
        isAnime = false,
        defaultHair = HairStyle.SJWL,
        defaultSkinColor = RgbColor(0.96f, 0.87f, 0.81f),
        defaultHairColor = RgbColor(0.28f, 0.20f, 0.17f),
        wasmAssetName = "female_1_8"
    ),
    HERO(
        key = "hero",
        assetPath = "imgs/character_models/hero.jpg",
        proportions = BodyProportions(1.12f, 1.28f, 0.96f, 0.88f, 1.22f, 1.18f),
        defaultMeshStyle = BodyMeshStyle.SCULPTED,
        isAnime = false,
        defaultHair = HairStyle.ARCHER,
        defaultSkinColor = RgbColor(0.87f, 0.73f, 0.64f),
        defaultHairColor = RgbColor(0.14f, 0.15f, 0.18f),
        wasmAssetName = "hero"
    ),
    AIKO(
        key = "aiko",
        assetPath = "imgs/character_models/aiko.jpg",
        proportions = BodyProportions(0.95f, 0.84f, 0.92f, 1.10f, 0.82f, 0.88f),
        defaultMeshStyle = BodyMeshStyle.ORGANIC,
        isAnime = true,
        defaultHair = HairStyle.MIKU,
        defaultSkinColor = RgbColor(0.98f, 0.89f, 0.85f),
        defaultHairColor = RgbColor(0.24f, 0.76f, 0.82f),
        wasmAssetName = "aiko"
    ),
    ANIME_GIRL(
        key = "anime_girl",
        assetPath = "imgs/character_models/anime_girl.jpg",
        proportions = BodyProportions(0.90f, 0.80f, 0.86f, 1.20f, 0.78f, 0.84f),
        defaultMeshStyle = BodyMeshStyle.ORGANIC,
        isAnime = true,
        defaultHair = HairStyle.GZYM,
        defaultSkinColor = RgbColor(0.99f, 0.90f, 0.86f),
        defaultHairColor = RgbColor(0.90f, 0.44f, 0.56f),
        wasmAssetName = "anime_girl"
    ),
    CHIBI_FEMALE(
        key = "chibi_female",
        assetPath = "imgs/character_models/chibi_female.jpg",
        proportions = BodyProportions(0.72f, 0.88f, 0.94f, 1.48f, 0.90f, 0.92f),
        defaultMeshStyle = BodyMeshStyle.ORGANIC,
        isAnime = true,
        defaultHair = HairStyle.REM,
        defaultSkinColor = RgbColor(0.98f, 0.89f, 0.84f),
        defaultHairColor = RgbColor(0.38f, 0.62f, 0.94f),
        wasmAssetName = "chibi_female"
    ),
    CHIBI_MALE(
        key = "chibi_male",
        assetPath = "imgs/character_models/chibi_male.jpg",
        proportions = BodyProportions(0.74f, 0.96f, 0.90f, 1.44f, 0.94f, 0.94f),
        defaultMeshStyle = BodyMeshStyle.ORGANIC,
        isAnime = true,
        defaultHair = HairStyle.NARUTO,
        defaultSkinColor = RgbColor(0.95f, 0.83f, 0.75f),
        defaultHairColor = RgbColor(0.94f, 0.74f, 0.24f),
        wasmAssetName = "chibi_male"
    ),
    ANIME_KYO_FEMALE(
        key = "anime_kyo_female",
        assetPath = "imgs/character_models/anime_kyo_female.jpg",
        proportions = BodyProportions(0.95f, 0.86f, 0.92f, 1.14f, 0.84f, 0.88f),
        defaultMeshStyle = BodyMeshStyle.ORGANIC,
        isAnime = true,
        defaultHair = HairStyle.MIKU,
        defaultSkinColor = RgbColor(0.97f, 0.88f, 0.83f),
        defaultHairColor = RgbColor(0.24f, 0.76f, 0.82f),
        wasmAssetName = "anime_kyo_female"
    ),
    ANIME_KYO_MALE(
        key = "anime_kyo_male",
        assetPath = "imgs/character_models/anime_kyo_male.jpg",
        proportions = BodyProportions(1.02f, 1.04f, 0.92f, 1.10f, 0.94f, 0.96f),
        defaultMeshStyle = BodyMeshStyle.ORGANIC,
        isAnime = true,
        defaultHair = HairStyle.NARUTO,
        defaultSkinColor = RgbColor(0.94f, 0.82f, 0.74f),
        defaultHairColor = RgbColor(0.24f, 0.28f, 0.42f),
        wasmAssetName = "anime_kyo_male"
    ),
    FEMALE_1_7(
        key = "female_1_7",
        assetPath = "imgs/character_models/1_7_female.jpg",
        proportions = BodyProportions(1.04f, 0.88f, 0.96f, 0.90f, 0.86f, 0.90f),
        defaultMeshStyle = BodyMeshStyle.SCULPTED,
        isAnime = false,
        defaultHair = HairStyle.MIO,
        defaultSkinColor = RgbColor(0.95f, 0.85f, 0.80f),
        defaultHairColor = RgbColor(0.20f, 0.18f, 0.24f),
        wasmAssetName = "female_1_7"
    );

    fun label(s: StudioStrings): String = when (this) {
        FEMALE_NEW -> s.woman
        MAN -> s.man
        FEMALE_1_8 -> s.woman18
        HERO -> s.heroModel
        AIKO -> s.aikoModel
        ANIME_GIRL -> s.girl15
        CHIBI_FEMALE -> s.chibiFemale
        CHIBI_MALE -> s.chibiMale
        ANIME_KYO_FEMALE -> s.animeGirl16
        ANIME_KYO_MALE -> s.animeBoy16
        FEMALE_1_7 -> s.woman17
    }
}

enum class PropCategory {
    SHAPE,
    FURNITURE,
    IMPORTED
}

enum class PropType(
    val key: String,
    val assetPath: String,
    val category: PropCategory,
    val restingY: Float,
    val defaultColor: RgbColor
) {
    SPHERE("sphere", "imgs/geometries/sphere_prop.png", PropCategory.SHAPE, 0.5f, RgbColor(0.78f, 0.82f, 0.88f)),
    CUBE("cube_prop", "imgs/geometries/cube_prop.png", PropCategory.SHAPE, 0.5f, RgbColor(0.78f, 0.82f, 0.88f)),
    CONE("cone_prop", "imgs/geometries/cone_prop.png", PropCategory.SHAPE, 0.5f, RgbColor(0.78f, 0.82f, 0.88f)),
    CYLINDER("cylinder_prop", "imgs/geometries/cylinder_prop.png", PropCategory.SHAPE, 0.5f, RgbColor(0.78f, 0.82f, 0.88f)),
    HEX("hex_prop", "imgs/geometries/hex_prop.png", PropCategory.SHAPE, 0.45f, RgbColor(0.78f, 0.82f, 0.88f)),
    PYRAMID("pyramid_prop", "imgs/geometries/pyramid_prop.png", PropCategory.SHAPE, 0.5f, RgbColor(0.78f, 0.82f, 0.88f)),
    RECTANGLE("rectangle_prop", "imgs/geometries/rectangle_prop.png", PropCategory.SHAPE, 0.35f, RgbColor(0.78f, 0.82f, 0.88f)),
    STAIRS("stairs_prop", "imgs/geometries/stairs_prop.jpg", PropCategory.SHAPE, 0.5f, RgbColor(0.78f, 0.82f, 0.88f)),
    TORUS("torus_prop", "imgs/geometries/torus_prop.jpg", PropCategory.SHAPE, 0.14f, RgbColor(0.78f, 0.82f, 0.88f)),
    WALL("wall_prop", "imgs/geometries/wall_prop.jpg", PropCategory.SHAPE, 0.9f, RgbColor(0.78f, 0.82f, 0.88f)),
    CHAIR("chair_furniture", "", PropCategory.FURNITURE, 0.45f, RgbColor(0.68f, 0.50f, 0.36f)),
    STOOL("stool_furniture", "", PropCategory.FURNITURE, 0.36f, RgbColor(0.76f, 0.60f, 0.42f)),
    TABLE("table_furniture", "", PropCategory.FURNITURE, 0.38f, RgbColor(0.72f, 0.56f, 0.40f)),
    SOFA("sofa_furniture", "", PropCategory.FURNITURE, 0.40f, RgbColor(0.32f, 0.48f, 0.58f)),
    LAMP("lamp_furniture", "", PropCategory.FURNITURE, 0.78f, RgbColor(0.86f, 0.76f, 0.56f)),
    PEDESTAL("pedestal_furniture", "", PropCategory.FURNITURE, 0.45f, RgbColor(0.82f, 0.80f, 0.76f)),
    CUSTOM_MODEL("custom_model", "", PropCategory.IMPORTED, 0.5f, RgbColor(0.80f, 0.84f, 0.90f));

    fun label(s: StudioStrings): String = when (this) {
        SPHERE -> s.sphere
        CUBE -> s.cube
        CONE -> s.cone
        CYLINDER -> s.cylinder
        HEX -> s.hex
        PYRAMID -> s.pyramid
        RECTANGLE -> s.rectangle
        STAIRS -> s.stairs
        TORUS -> s.torus
        WALL -> s.wall
        CHAIR -> s.chair
        STOOL -> s.stool
        TABLE -> s.table
        SOFA -> s.sofa
        LAMP -> s.lamp
        PEDESTAL -> s.pedestal
        CUSTOM_MODEL -> s.customModel
    }
}

enum class HairStyle(
    val key: String,
    val assetPath: String,
    val displayTag: String
) {
    NAKED("naked", "imgs/hair/Naked.PNG", "None"),
    ALICE("Rig_Alice_v2", "imgs/hair/alice.png", "Alice"),
    ARCHER("Rig_archer_v2", "imgs/hair/Archer.png", "Archer"),
    DONGTIAOXI("Rig_Dongtiaoxi_v2", "imgs/hair/dongtiaoxi.png", "Nozomi"),
    DUBIANYAO("Rig_Dubianyao_v2", "imgs/hair/Dubianyao.PNG", "You"),
    GZYM("gzym_v2", "imgs/hair/gzym.png", "Twintail"),
    IKAROSU("Rig_ikarosu_v2", "imgs/hair/ikarosu.png", "Ikaros"),
    MIKU("Rig_Miku_v2", "imgs/hair/miku.png", "Miku"),
    MIO("Rig_Mio_v2", "imgs/hair/Mio.PNG", "Mio"),
    NARUTO("naruto_v2", "imgs/hair/naruto.png", "Spiky"),
    NICO("Rig_Nico_v2", "imgs/hair/Nico.png", "Nico"),
    REM("Rig_Rem_v2", "imgs/hair/Rem.PNG", "Rem"),
    SJWL("sjwl_v2", "imgs/hair/sjwl.PNG", "Long"),
    TATARA("tatara_v2", "imgs/hair/tatara.PNG", "Bob"),
    UMI("Rig_Umi_v2", "imgs/hair/umi.png", "Umi"),
    YSFX("ysfx_v2", "imgs/hair/ysfx.PNG", "Side"),
    YSL("ysl_v2", "imgs/hair/ysl.png", "Short")
}
