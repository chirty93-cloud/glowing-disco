package com.example.ui.components

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.engine.Math3D
import com.example.model.BodyPosePreset
import com.example.model.CharacterType
import com.example.model.HairStyle
import com.example.model.HandFingerState
import com.example.model.JointId
import com.example.model.PropType
import com.example.model.Vec3
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioCyanContainer
import com.example.ui.theme.StudioSurfaceSolid
import com.example.ui.theme.TextPrimary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.cos
import kotlin.math.sin

private object AssetBitmapCache {
    private val cache = LruCache<String, ImageBitmap>(120)

    fun get(path: String): ImageBitmap? = cache.get(path)

    fun put(path: String, bmp: ImageBitmap) {
        cache.put(path, bmp)
    }

    suspend fun load(context: Context, assetPath: String): ImageBitmap? {
        get(assetPath)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                context.assets.open(assetPath).use { stream ->
                    BitmapFactory.decodeStream(stream)?.asImageBitmap()
                }
            }.getOrNull()?.also { bmp ->
                put(assetPath, bmp)
            }
        }
    }
}

@Composable
fun AssetThumbnailImage(
    assetPath: String,
    contentDescription: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Crop
) {
    val context = LocalContext.current
    val bitmapState = produceState<ImageBitmap?>(
        initialValue = AssetBitmapCache.get(assetPath),
        key1 = assetPath
    ) {
        if (value == null && assetPath.isNotBlank()) {
            value = AssetBitmapCache.load(context, assetPath)
        }
    }

    val bmp = bitmapState.value
    if (bmp != null) {
        Image(
            bitmap = bmp,
            contentDescription = contentDescription,
            contentScale = contentScale,
            modifier = modifier
        )
    } else {
        Box(
            modifier = modifier.background(StudioSurfaceSolid)
        )
    }
}

@Composable
fun StudioItemCard(
    assetPath: String,
    label: String?,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    thumbnailContent: (@Composable () -> Unit)? = null
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (selected) StudioCyanContainer else StudioSurfaceSolid
        ),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) StudioCyan else StudioBorder),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag(testTag)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
            ) {
                if (thumbnailContent != null) {
                    thumbnailContent()
                } else {
                    AssetThumbnailImage(
                        assetPath = assetPath,
                        contentDescription = label ?: testTag,
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
            if (!label.isNullOrBlank()) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) StudioCyan else TextPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 4.dp, vertical = 6.dp)
                )
            }
        }
    }
}

private val thumbBgTop = Color(0xFF1F2734)
private val thumbBgBottom = Color(0xFF121720)

@Composable
fun CharacterThumbnailCanvas(type: CharacterType, modifier: Modifier = Modifier) {
    val skin = Color(type.defaultSkinColor.r, type.defaultSkinColor.g, type.defaultSkinColor.b)
    val hair = Color(type.defaultHairColor.r, type.defaultHairColor.g, type.defaultHairColor.b)
    val wear = if (type.isAnime) Color(0xFF284359) else Color(0xFF2E3A4D)
    val p = type.proportions

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(thumbBgTop, thumbBgBottom)))
    ) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val groundY = h * 0.89f
        val scale = (h * 0.72f / 1.72f) * p.heightScale.coerceIn(0.72f, 1.15f)

        // Studio floor shadow oval
        drawOval(
            color = Color.Black.copy(alpha = 0.35f),
            topLeft = Offset(cx - w * 0.24f, groundY - h * 0.025f),
            size = Size(w * 0.48f, h * 0.06f)
        )

        val footY = groundY
        val kneeY = footY - 0.40f * scale
        val hipY = kneeY - 0.42f * scale
        val waistY = hipY - 0.16f * scale
        val shoulderY = waistY - 0.28f * scale
        val headY = shoulderY - 0.15f * scale * p.headScale.coerceIn(0.85f, 1.35f)
        val headR = (0.095f * scale * p.headScale.coerceIn(0.85f, 1.45f)).coerceAtMost(w * 0.22f)

        val legX = 0.095f * scale * p.hipWidth
        val legW = (0.056f * scale * p.limbThickness).coerceAtLeast(3.5f)
        val shX = 0.175f * scale * p.shoulderWidth
        val armW = (0.040f * scale * p.limbThickness).coerceAtLeast(3f)

        // Legs
        drawLine(skin, Offset(cx - legX, hipY), Offset(cx - legX * 1.05f, footY), legW, StrokeCap.Round)
        drawLine(skin, Offset(cx + legX, hipY), Offset(cx + legX * 1.05f, footY), legW, StrokeCap.Round)

        // Arms
        drawLine(skin, Offset(cx - shX, shoulderY), Offset(cx - shX * 1.28f, hipY + 0.08f * scale), armW, StrokeCap.Round)
        drawLine(skin, Offset(cx + shX, shoulderY), Offset(cx + shX * 1.28f, hipY + 0.08f * scale), armW, StrokeCap.Round)

        // Pelvis / Shorts
        drawOval(
            color = wear,
            topLeft = Offset(cx - 0.14f * scale * p.hipWidth, hipY - 0.06f * scale),
            size = Size(0.28f * scale * p.hipWidth, 0.16f * scale)
        )

        // Abdomen
        drawLine(skin, Offset(cx, hipY), Offset(cx, waistY), (0.17f * scale * p.shoulderWidth).coerceAtLeast(5f), StrokeCap.Round)

        // Torso
        val torsoPath = Path().apply {
            moveTo(cx - 0.16f * scale * p.shoulderWidth, shoulderY)
            lineTo(cx + 0.16f * scale * p.shoulderWidth, shoulderY)
            lineTo(cx + 0.11f * scale * p.shoulderWidth * 0.9f, waistY + 0.04f * scale)
            lineTo(cx - 0.11f * scale * p.shoulderWidth * 0.9f, waistY + 0.04f * scale)
            close()
        }
        drawPath(torsoPath, color = wear)

        // Neck & Head
        drawLine(skin, Offset(cx, shoulderY), Offset(cx, headY + headR * 0.4f), (0.06f * scale).coerceAtLeast(3f))
        if (type.defaultHair != HairStyle.NAKED) {
            drawCircle(hair, radius = headR * 1.15f, center = Offset(cx, headY - headR * 0.08f))
            if (type.defaultHair == HairStyle.MIKU || type.defaultHair == HairStyle.GZYM) {
                drawLine(hair, Offset(cx - headR * 0.9f, headY - headR * 0.2f), Offset(cx - headR * 1.35f, shoulderY + 0.14f * scale), armW * 0.95f, StrokeCap.Round)
                drawLine(hair, Offset(cx + headR * 0.9f, headY - headR * 0.2f), Offset(cx + headR * 1.35f, shoulderY + 0.14f * scale), armW * 0.95f, StrokeCap.Round)
            }
        }
        drawOval(
            color = skin,
            topLeft = Offset(cx - headR * 0.85f, headY - headR * 0.82f),
            size = Size(headR * 1.70f, headR * 1.85f)
        )
        // Top hair cap
        if (type.defaultHair != HairStyle.NAKED) {
            drawArc(
                color = hair,
                startAngle = 190f,
                sweepAngle = 160f,
                useCenter = true,
                topLeft = Offset(cx - headR * 1.05f, headY - headR * 1.15f),
                size = Size(headR * 2.10f, headR * 1.45f)
            )
        }
        // Subtle category dot in corner (cyan=anime, amber=hero/realistic)
        drawCircle(
            color = if (type.isAnime) StudioCyan else Color(0xFFE0A458),
            radius = w * 0.045f,
            center = Offset(w * 0.86f, h * 0.14f)
        )
    }
}

@Composable
fun BodyPoseThumbnailCanvas(
    jointRotations: Map<JointId, Vec3>,
    pelvisOffsetY: Float,
    modifier: Modifier = Modifier,
    selected: Boolean = false
) {
    val boneColor = if (selected) StudioCyan else Color(0xFFCAD8EA)
    val accentColor = if (selected) Color(0xFFFFE066) else StudioCyan

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(thumbBgTop, thumbBgBottom)))
    ) {
        val jointPos = HashMap<JointId, Vec3>(19)
        fun rot(id: JointId): Vec3 = jointRotations[id] ?: Vec3()
        fun apply(parent: FloatArray, off: Vec3, id: JointId): FloatArray {
            val m = Math3D.rotateEulerDeg(Math3D.translate(parent, off.x, off.y, off.z), rot(id).x, rot(id).y, rot(id).z)
            jointPos[id] = Math3D.transformPoint(m, Vec3())
            return m
        }

        val root = Math3D.identity()
        val pelvis = apply(root, Vec3(0f, 0.88f + pelvisOffsetY, 0f), JointId.PELVIS)
        val spine = apply(pelvis, Vec3(0f, 0.14f, 0f), JointId.SPINE)
        val chest = apply(spine, Vec3(0f, 0.16f, 0f), JointId.CHEST)
        val neck = apply(chest, Vec3(0f, 0.22f, 0f), JointId.NECK)
        apply(neck, Vec3(0f, 0.16f, 0f), JointId.HEAD)

        val lSh = apply(chest, Vec3(-0.16f, 0.19f, 0f), JointId.L_SHOULDER)
        val lUp = apply(lSh, Vec3(0f, 0f, 0f), JointId.L_UPPER_ARM)
        val lFo = apply(lUp, Vec3(0f, -0.25f, 0f), JointId.L_FOREARM)
        apply(lFo, Vec3(0f, -0.23f, 0f), JointId.L_HAND)

        val rSh = apply(chest, Vec3(0.16f, 0.19f, 0f), JointId.R_SHOULDER)
        val rUp = apply(rSh, Vec3(0f, 0f, 0f), JointId.R_UPPER_ARM)
        val rFo = apply(rUp, Vec3(0f, -0.25f, 0f), JointId.R_FOREARM)
        apply(rFo, Vec3(0f, -0.23f, 0f), JointId.R_HAND)

        val lTh = apply(pelvis, Vec3(-0.09f, 0.01f, 0f), JointId.L_THIGH)
        val lSn = apply(lTh, Vec3(0f, -0.40f, 0f), JointId.L_SHIN)
        apply(lSn, Vec3(0f, -0.40f, 0f), JointId.L_FOOT)

        val rTh = apply(pelvis, Vec3(0.09f, 0.01f, 0f), JointId.R_THIGH)
        val rSn = apply(rTh, Vec3(0f, -0.40f, 0f), JointId.R_SHIN)
        apply(rSn, Vec3(0f, -0.40f, 0f), JointId.R_FOOT)

        // Subtle 3/4 view projection so forward/backward limb bends read clearly
        val yaw = 0.34f
        val cy = cos(yaw)
        val sy = sin(yaw)
        val minY = jointPos.values.minOf { it.y }
        val maxY = jointPos.values.maxOf { it.y }
        val centerY = (minY + maxY) * 0.5f
        val span = (maxY - minY).coerceAtLeast(1.1f)
        val s = size.height * 0.72f / span
        val cx = size.width * 0.5f
        val midY = size.height * 0.50f

        fun proj(id: JointId): Offset {
            val v = jointPos[id] ?: Vec3()
            val rx = v.x * cy - v.z * sy
            return Offset(cx + rx * s, midY - (v.y - centerY) * s)
        }

        // Ground line
        val floorY = (midY - (0f - centerY) * s).coerceIn(size.height * 0.78f, size.height * 0.92f)
        drawLine(Color.White.copy(alpha = 0.14f), Offset(size.width * 0.15f, floorY), Offset(size.width * 0.85f, floorY), 2f)

        val stroke = (size.width * 0.055f).coerceAtLeast(3.5f)
        val segments = listOf(
            JointId.PELVIS to JointId.SPINE,
            JointId.SPINE to JointId.CHEST,
            JointId.CHEST to JointId.NECK,
            JointId.L_SHOULDER to JointId.R_SHOULDER,
            JointId.L_UPPER_ARM to JointId.L_FOREARM,
            JointId.L_FOREARM to JointId.L_HAND,
            JointId.R_UPPER_ARM to JointId.R_FOREARM,
            JointId.R_FOREARM to JointId.R_HAND,
            JointId.L_THIGH to JointId.L_SHIN,
            JointId.L_SHIN to JointId.L_FOOT,
            JointId.R_THIGH to JointId.R_SHIN,
            JointId.R_SHIN to JointId.R_FOOT,
            JointId.L_THIGH to JointId.R_THIGH
        )
        segments.forEach { (a, b) ->
            drawLine(boneColor, proj(a), proj(b), stroke, StrokeCap.Round)
        }
        drawCircle(boneColor, radius = (size.width * 0.095f).coerceAtLeast(6f), center = proj(JointId.HEAD))
        listOf(JointId.PELVIS, JointId.L_HAND, JointId.R_HAND, JointId.L_FOOT, JointId.R_FOOT).forEach { id ->
            drawCircle(accentColor, radius = (size.width * 0.036f).coerceAtLeast(2.5f), center = proj(id))
        }
    }
}

@Composable
fun BodyPosePresetThumbnail(pose: BodyPosePreset, selected: Boolean = false) {
    BodyPoseThumbnailCanvas(
        jointRotations = pose.jointRotations,
        pelvisOffsetY = pose.pelvisOffsetY,
        selected = selected
    )
}

@Composable
fun HandPoseThumbnailCanvas(
    fingerState: HandFingerState,
    modifier: Modifier = Modifier,
    selected: Boolean = false
) {
    val palmCol = if (selected) StudioCyan.copy(alpha = 0.85f) else Color(0xFFD8B8A2)
    val lineCol = if (selected) Color.White else Color(0xFF8C6E5B)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(thumbBgTop, thumbBgBottom)))
    ) {
        val w = size.width
        val h = size.height
        val cx = w * 0.50f
        val palmBottom = h * 0.78f
        val palmTop = h * 0.48f
        val palmW = w * 0.34f

        // Fingers drawn upwards with curl shortening and angle
        val curls = floatArrayOf(fingerState.indexCurl, fingerState.middleCurl, fingerState.ringCurl, fingerState.pinkyCurl)
        val baseLen = floatArrayOf(h * 0.28f, h * 0.32f, h * 0.29f, h * 0.23f)
        val xOff = floatArrayOf(-0.36f, -0.12f, 0.13f, 0.35f)
        val strokeW = (w * 0.072f).coerceAtLeast(4f)

        for (i in 0..3) {
            val spreadAngle = (i - 1.5f) * (0.08f + fingerState.spread * 0.24f)
            val len = baseLen[i] * (1f - curls[i] * 0.68f).coerceAtLeast(0.24f)
            val bx = cx + xOff[i] * palmW
            val by = palmTop + h * 0.03f
            val tx = bx + sin(spreadAngle) * len
            val ty = by - cos(spreadAngle) * len
            drawLine(palmCol, Offset(bx, by), Offset(tx, ty), strokeW, StrokeCap.Round)
        }

        // Thumb
        val thumbLen = h * 0.24f * (1f - fingerState.thumbCurl * 0.55f).coerceAtLeast(0.32f)
        val thumbAng = -0.78f - fingerState.spread * 0.35f + fingerState.thumbCurl * 0.65f
        val tbx = cx - palmW * 0.44f
        val tby = h * 0.64f
        drawLine(
            palmCol,
            Offset(tbx, tby),
            Offset(tbx + sin(thumbAng) * thumbLen, tby - cos(thumbAng) * thumbLen),
            strokeW * 1.15f,
            StrokeCap.Round
        )

        // Palm body
        drawRoundRect(
            color = palmCol,
            topLeft = Offset(cx - palmW * 0.5f, palmTop),
            size = Size(palmW, palmBottom - palmTop),
            cornerRadius = CornerRadius(w * 0.09f, w * 0.09f)
        )
        drawRoundRect(
            color = lineCol.copy(alpha = 0.45f),
            topLeft = Offset(cx - palmW * 0.5f, palmTop),
            size = Size(palmW, palmBottom - palmTop),
            cornerRadius = CornerRadius(w * 0.09f, w * 0.09f),
            style = Stroke(1.5f)
        )
    }
}

@Composable
fun HairStyleThumbnailCanvas(style: HairStyle, modifier: Modifier = Modifier) {
    val skin = Color(0xFFEBD0BF)
    val hairCol = when (style) {
        HairStyle.MIKU -> Color(0xFF39C5D2)
        HairStyle.NARUTO -> Color(0xFFF0B43C)
        HairStyle.REM -> Color(0xFF6EA5F5)
        HairStyle.GZYM, HairStyle.NICO -> Color(0xFFE07592)
        HairStyle.ALICE -> Color(0xFF6B4B3A)
        HairStyle.ARCHER -> Color(0xFFDDE3EC)
        else -> Color(0xFF3A4458)
    }

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(thumbBgTop, thumbBgBottom)))
    ) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.50f
        val r = w * 0.22f

        // Back hair volume based on style
        when (style) {
            HairStyle.NAKED -> Unit
            HairStyle.MIKU, HairStyle.GZYM, HairStyle.NICO -> {
                val tailW = w * 0.13f
                val drop = if (style == HairStyle.MIKU) h * 0.88f else if (style == HairStyle.GZYM) h * 0.78f else h * 0.64f
                drawLine(hairCol, Offset(cx - r * 0.9f, cy - r * 0.2f), Offset(cx - r * 1.45f, drop), tailW, StrokeCap.Round)
                drawLine(hairCol, Offset(cx + r * 0.9f, cy - r * 0.2f), Offset(cx + r * 1.45f, drop), tailW, StrokeCap.Round)
            }
            HairStyle.NARUTO, HairStyle.ARCHER -> {
                val p = Path().apply {
                    moveTo(cx - r * 1.1f, cy)
                    lineTo(cx - r * 1.45f, cy - r * 1.1f)
                    lineTo(cx - r * 0.45f, cy - r * 0.8f)
                    lineTo(cx, cy - r * 1.65f)
                    lineTo(cx + r * 0.5f, cy - r * 0.8f)
                    lineTo(cx + r * 1.45f, cy - r * 1.05f)
                    lineTo(cx + r * 1.1f, cy)
                    close()
                }
                drawPath(p, color = hairCol)
            }
            HairStyle.REM, HairStyle.TATARA, HairStyle.DUBIANYAO, HairStyle.YSL -> {
                val len = if (style == HairStyle.YSL) cy + r * 0.55f else cy + r * 1.05f
                drawRoundRect(hairCol, Offset(cx - r * 1.18f, cy - r * 1.1f), Size(r * 2.36f, len - (cy - r * 1.1f)), CornerRadius(r * 0.8f, r * 0.8f))
            }
            else -> {
                drawRoundRect(hairCol, Offset(cx - r * 1.22f, cy - r * 1.12f), Size(r * 2.44f, h * 0.58f), CornerRadius(r * 0.9f, r * 0.9f))
                if (style == HairStyle.DONGTIAOXI || style == HairStyle.YSFX) {
                    drawLine(hairCol, Offset(cx + r * 0.9f, cy), Offset(cx + r * 1.35f, h * 0.86f), w * 0.14f, StrokeCap.Round)
                }
            }
        }

        // Head
        drawOval(skin, Offset(cx - r * 0.86f, cy - r * 0.86f), Size(r * 1.72f, r * 1.92f))

        // Bangs & Crown
        if (style != HairStyle.NAKED) {
            drawArc(hairCol, 185f, 170f, true, Offset(cx - r * 1.06f, cy - r * 1.12f), Size(r * 2.12f, r * 1.50f))
            if (style == HairStyle.ALICE) {
                drawRoundRect(Color(0xFF1F2A3A), Offset(cx - r * 0.72f, cy - r * 1.25f), Size(r * 1.44f, r * 0.30f), CornerRadius(6f, 6f))
            }
        }
    }
}

@Composable
fun PropThumbnailCanvas(type: PropType, modifier: Modifier = Modifier) {
    val fill = Color(type.defaultColor.r, type.defaultColor.g, type.defaultColor.b)
    val dark = fill.copy(alpha = 0.65f)
    val stroke = Stroke(width = 3f, join = StrokeJoin.Round, cap = StrokeCap.Round)

    Canvas(
        modifier = modifier
            .fillMaxSize()
            .background(Brush.verticalGradient(listOf(thumbBgTop, thumbBgBottom)))
    ) {
        val w = size.width
        val h = size.height
        val cx = w * 0.5f
        val cy = h * 0.52f
        val r = w * 0.27f

        when (type) {
            PropType.SPHERE -> {
                drawCircle(
                    brush = Brush.radialGradient(listOf(Color.White, fill, dark), Offset(cx - r * 0.3f, cy - r * 0.3f), r * 1.6f),
                    radius = r,
                    center = Offset(cx, cy)
                )
            }
            PropType.CUBE, PropType.PEDESTAL -> {
                val top = Path().apply {
                    moveTo(cx, cy - r * 0.9f); lineTo(cx + r * 0.95f, cy - r * 0.35f)
                    lineTo(cx, cy + r * 0.15f); lineTo(cx - r * 0.95f, cy - r * 0.35f); close()
                }
                val left = Path().apply {
                    moveTo(cx - r * 0.95f, cy - r * 0.35f); lineTo(cx, cy + r * 0.15f)
                    lineTo(cx, cy + r * 1.0f); lineTo(cx - r * 0.95f, cy + r * 0.48f); close()
                }
                val right = Path().apply {
                    moveTo(cx + r * 0.95f, cy - r * 0.35f); lineTo(cx, cy + r * 0.15f)
                    lineTo(cx, cy + r * 1.0f); lineTo(cx + r * 0.95f, cy + r * 0.48f); close()
                }
                drawPath(top, fill.copy(alpha = 0.95f))
                drawPath(left, dark)
                drawPath(right, fill.copy(alpha = 0.78f))
            }
            PropType.CONE, PropType.PYRAMID -> {
                val cone = Path().apply {
                    moveTo(cx, cy - r * 1.05f); lineTo(cx + r * 0.9f, cy + r * 0.85f); lineTo(cx - r * 0.9f, cy + r * 0.85f); close()
                }
                drawPath(cone, fill)
                drawOval(dark, Offset(cx - r * 0.9f, cy + r * 0.65f), Size(r * 1.8f, r * 0.36f))
            }
            PropType.CYLINDER, PropType.HEX -> {
                drawRect(dark, Offset(cx - r * 0.7f, cy - r * 0.6f), Size(r * 1.4f, r * 1.35f))
                drawOval(fill, Offset(cx - r * 0.7f, cy - r * 0.85f), Size(r * 1.4f, r * 0.48f))
                drawOval(dark, Offset(cx - r * 0.7f, cy + r * 0.52f), Size(r * 1.4f, r * 0.46f))
            }
            PropType.TORUS -> {
                drawCircle(fill, radius = r * 0.85f, center = Offset(cx, cy), style = Stroke(width = w * 0.14f))
            }
            PropType.RECTANGLE, PropType.WALL -> {
                drawRoundRect(fill, Offset(cx - r * 1.05f, cy - r * 0.58f), Size(r * 2.1f, r * 1.16f), CornerRadius(6f, 6f))
            }
            PropType.STAIRS -> {
                val steps = 4
                val sw = r * 1.8f / steps
                val sh = r * 1.6f / steps
                for (i in 0 until steps) {
                    val left = cx - r * 0.9f + i * sw
                    val top = cy + r * 0.8f - (i + 1) * sh
                    drawRect(fill, Offset(left, top), Size(sw + 1f, (i + 1) * sh))
                }
            }
            PropType.CHAIR -> {
                drawLine(fill, Offset(cx - r * 0.6f, cy - r * 0.9f), Offset(cx - r * 0.6f, cy + r * 0.9f), 6f, StrokeCap.Round)
                drawLine(fill, Offset(cx + r * 0.6f, cy + r * 0.1f), Offset(cx + r * 0.6f, cy + r * 0.9f), 6f, StrokeCap.Round)
                drawRect(fill, Offset(cx - r * 0.65f, cy + r * 0.05f), Size(r * 1.3f, r * 0.18f))
                drawRect(fill, Offset(cx - r * 0.68f, cy - r * 0.9f), Size(r * 0.2f, r * 0.95f))
            }
            PropType.STOOL -> {
                drawOval(fill, Offset(cx - r * 0.8f, cy - r * 0.55f), Size(r * 1.6f, r * 0.42f))
                drawLine(dark, Offset(cx - r * 0.5f, cy - r * 0.25f), Offset(cx - r * 0.72f, cy + r * 0.9f), 5f, StrokeCap.Round)
                drawLine(dark, Offset(cx + r * 0.5f, cy - r * 0.25f), Offset(cx + r * 0.72f, cy + r * 0.9f), 5f, StrokeCap.Round)
            }
            PropType.TABLE -> {
                drawRect(fill, Offset(cx - r * 1.05f, cy - r * 0.35f), Size(r * 2.1f, r * 0.24f))
                drawLine(dark, Offset(cx - r * 0.8f, cy - r * 0.15f), Offset(cx - r * 0.8f, cy + r * 0.85f), 6f, StrokeCap.Round)
                drawLine(dark, Offset(cx + r * 0.8f, cy - r * 0.15f), Offset(cx + r * 0.8f, cy + r * 0.85f), 6f, StrokeCap.Round)
            }
            PropType.SOFA -> {
                drawRoundRect(dark, Offset(cx - r * 1.05f, cy - r * 0.45f), Size(r * 2.1f, r * 0.85f), CornerRadius(10f, 10f))
                drawRoundRect(fill, Offset(cx - r * 0.88f, cy + r * 0.05f), Size(r * 1.76f, r * 0.55f), CornerRadius(8f, 8f))
            }
            PropType.LAMP -> {
                val shade = Path().apply {
                    moveTo(cx - r * 0.42f, cy - r * 1.0f); lineTo(cx + r * 0.42f, cy - r * 1.0f)
                    lineTo(cx + r * 0.78f, cy - r * 0.28f); lineTo(cx - r * 0.78f, cy - r * 0.28f); close()
                }
                drawPath(shade, fill)
                drawLine(dark, Offset(cx, cy - r * 0.28f), Offset(cx, cy + r * 0.85f), 5f)
                drawOval(fill, Offset(cx - r * 0.48f, cy + r * 0.72f), Size(r * 0.96f, r * 0.22f))
            }
            PropType.CUSTOM_MODEL -> {
                drawCircle(StudioCyan, radius = r * 0.72f, center = Offset(cx, cy), style = stroke)
            }
        }
    }
}
