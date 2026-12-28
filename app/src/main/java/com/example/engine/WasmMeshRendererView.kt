package com.example.engine

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.webkit.RenderProcessGoneDetail
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.delay
import com.example.i18n.StudioStrings
import com.example.model.CameraPreset
import com.example.model.CharacterType
import com.example.model.HairStyle
import com.example.model.PropType
import com.example.model.RgbColor
import com.example.model.Vec3
import com.example.ui.components.EngineLoadingOverlay
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.util.Locale
import kotlin.math.abs

private const val RENDERER_ORIGIN_HOST = "appassets.androidplatform.net"
private const val RENDERER_VIEWER_URL = "https://$RENDERER_ORIGIN_HOST/renderer/viewer.html"
private const val RENDERER_BG_COLOR = 0xFF141720.toInt()
private const val MAX_RENDERER_ASSET_BYTES = 250L * 1024L * 1024L
private const val INIT_STALL_TIMEOUT_MS = 22_000L
private const val INIT_TOTAL_TIMEOUT_MS = 65_000L
private const val MODEL_HEARTBEAT_DELAY_MS = 4_000L
private const val MODEL_HEARTBEAT_TIMEOUT_MS = 12_000L

private val ALLOWED_RENDERER_FILES = setOf(
    "viewer.html",
    "index.js",
    "index.wasm",
    "index.data",
    "initWasmFunctions.js",
    "mesh_gestures.js",
    "mesh_loader_worker.js"
)

data class WasmRendererState(
    val ready: Boolean = false,
    val progress: Float = 0.0f,
    val stage: String = "worker",
    val loadingDetail: String = "",
    val isModelLoading: Boolean = false,
    val loadingModelLabel: String = "",
    val supportsBodyMorphs: Boolean = false,
    val timedOut: Boolean = false,
    val error: String? = null
)

class WasmRendererController {
    private var webView: WebView? = null
    private var isReady: Boolean = false

    internal fun attach(view: WebView) {
        webView = view
        isReady = false
    }

    internal fun isAttached(view: WebView) = webView === view

    internal fun detach(view: WebView) {
        if (!isAttached(view)) return
        webView = null
        isReady = false
    }

    internal fun markReady(ready: Boolean) {
        isReady = ready
    }

    private fun eval(script: String) {
        val view = webView ?: return
        if (!isReady) return
        view.post {
            if (isAttached(view) && isReady) view.evaluateJavascript(script, null)
        }
    }

    fun ping(seq: Int) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.ping($seq);")
    }

    private fun jsString(raw: String): String = JSONObject.quote(raw)

    fun addModel(type: CharacterType, characterId: String) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.addModel(${jsString(type.wasmModelId)}, true, ${jsString(characterId)});")
    }

    fun changeModel(type: CharacterType) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.changeModel(${jsString(type.wasmModelId)});")
    }

    fun addProp(type: PropType) {
        val propKey = when (type) {
            PropType.SPHERE,
            PropType.CUBE,
            PropType.CONE,
            PropType.CYLINDER,
            PropType.HEX,
            PropType.PYRAMID,
            PropType.RECTANGLE,
            PropType.STAIRS,
            PropType.TORUS,
            PropType.WALL -> type.key
            else -> "cube_prop"
        }
        eval("window.MagicPoserBridge && window.MagicPoserBridge.addProp(${jsString(propKey)});")
    }

    fun applyBodyPose(poseIndex: Int) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.applyBodyPose($poseIndex);")
    }

    fun applyHandPose(poseIndex: Int, isLeft: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.applyHandPose($poseIndex, $isLeft);")
    }

    fun setHandMode(enabled: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setHandMode($enabled);")
    }

    fun selectHair(style: HairStyle) {
        if (style == HairStyle.NAKED) {
            eval("window.MagicPoserBridge && window.MagicPoserBridge.removeHair();")
        } else {
            eval("window.MagicPoserBridge && window.MagicPoserBridge.addHair(${jsString(style.key)});")
        }
    }

    fun setBodyColor(color: RgbColor) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setBodyColor(${color.r}, ${color.g}, ${color.b});")
    }

    fun setHairColor(color: RgbColor) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setHairColor(${color.r}, ${color.g}, ${color.b});")
    }

    fun setGrid(on: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setGrid($on);")
    }

    fun setSky(on: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setSky($on);")
    }

    fun setUnderwear(on: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setUnderwear($on);")
    }

    fun setPreview(on: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setPreview($on);")
    }

    fun setBrightness(value: Float) {
        val v = value.coerceIn(0f, 1f)
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setBrightness($v);")
    }

    fun setGiStrength(value: Float) {
        val v = value.coerceIn(0f, 1f)
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setGiStrength($v);")
    }

    fun setFov(fovDeg: Float) {
        val v = fovDeg.coerceIn(30f, 90f)
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setFov($v);")
    }

    fun setCameraPreset(preset: CameraPreset) {
        val idx = when (preset) {
            CameraPreset.LEFT -> 0
            CameraPreset.RIGHT -> 1
            CameraPreset.BOTTOM -> 2
            CameraPreset.TOP -> 3
            CameraPreset.FRONT -> 4
            CameraPreset.BACK -> 5
            CameraPreset.ISOMETRIC -> 4
        }
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setView($idx);")
    }

    fun frameSelected() {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.frameSelected();")
    }

    fun setLock(on: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setLock($on);")
    }

    fun setManipulatorMode(rotate: Boolean) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setManipulatorMode($rotate);")
    }

    fun setObjectPos(pos: Vec3) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setObjectPos(${pos.x}, ${pos.y}, ${pos.z});")
    }

    fun setScale(scale: Float) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setScale(${scale.coerceAtLeast(0.1f)});")
    }

    fun setPropScale(scale: Vec3) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setPropScale(${scale.x}, ${scale.y}, ${scale.z});")
    }

    fun duplicate(characterId: String?) {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.duplicate(${characterId?.let(::jsString) ?: "null"});")
    }

    fun remove() {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.remove();")
    }

    fun resetPose() {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.resetPose();")
    }

    fun undo() {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.undo();")
    }

    fun redo() {
        eval("window.MagicPoserBridge && window.MagicPoserBridge.redo();")
    }

    fun setBodyPartMorphValues(values: FloatArray, modelId: String?) {
        val arrayLiteral = values.take(9).joinToString(prefix = "[", postfix = "]") {
            String.format(Locale.US, "%.4f", it.coerceIn(-1f, 1f))
        }
        val idArg = modelId?.let { jsString(it) } ?: "null"
        eval("window.MagicPoserBridge && window.MagicPoserBridge.setBodyPartMorphValues($arrayLiteral, $idArg);")
    }

    fun syncInitialCharacter(
        characterId: String,
        modelId: String,
        hairId: String,
        bodyColor: RgbColor,
        hairColor: RgbColor,
        morphValues: FloatArray,
        grid: Boolean,
        sky: Boolean,
        sportswear: Boolean,
        brightness: Float,
        giStrength: Float,
        fov: Float
    ) {
        val morphJson = morphValues.take(9).joinToString(prefix = "[", postfix = "]") {
            String.format(Locale.US, "%.4f", it.coerceIn(-1f, 1f))
        }
        val settingsJson = JSONObject().apply {
            put("grid", grid)
            put("sky", sky)
            put("sportswear", sportswear)
            put("brightness", brightness.coerceIn(0f, 1f).toDouble())
            put("giStrength", giStrength.coerceIn(0f, 1f).toDouble())
            put("fov", fov.coerceIn(30f, 90f).toDouble())
        }.toString()
        val script = buildString {
            append("window.MagicPoserBridge && window.MagicPoserBridge.syncInitialCharacter(")
            append(jsString(modelId)).append(", ")
            append(jsString(hairId)).append(", ")
            append("[${bodyColor.r},${bodyColor.g},${bodyColor.b}], ")
            append("[${hairColor.r},${hairColor.g},${hairColor.b}], ")
            append(morphJson).append(", ")
            append(settingsJson).append(", ").append(jsString(characterId))
            append(");")
        }
        eval(script)
    }
}

private class WasmAssetWebViewClient(
    private val context: Context,
    private val onLoadError: (String) -> Unit
) : WebViewClient() {

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        // The error state removes this WebView. Retry always creates a fresh one.
        onLoadError("Mesh viewer process stopped. Retry or switch to Native 3D.")
        return true
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val uri = request.url
        return !(uri.scheme == "https" && uri.host == RENDERER_ORIGIN_HOST && uri.path?.startsWith("/renderer/") == true)
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val uri = request.url
        if (uri.scheme != "https" || uri.host != RENDERER_ORIGIN_HOST) {
            return emptyResponse(403, "Forbidden")
        }
        val rawPath = uri.path ?: return emptyResponse(404, "Not Found")
        if (!rawPath.startsWith("/renderer/") || rawPath.contains("..")) {
            return emptyResponse(404, "Not Found")
        }
        val fileName = rawPath.removePrefix("/renderer/")
        if (!ALLOWED_RENDERER_FILES.contains(fileName)) {
            return emptyResponse(404, "Not Found")
        }
        val mime = when {
            fileName.endsWith(".html") -> "text/html"
            fileName.endsWith(".js") -> "application/javascript"
            fileName.endsWith(".wasm") -> "application/wasm"
            fileName.endsWith(".data") -> "application/octet-stream"
            else -> "application/octet-stream"
        }
        val encoding = if (fileName.endsWith(".html") || fileName.endsWith(".js")) "UTF-8" else null
        return try {
            val assetSize = runCatching {
                context.assets.openFd("renderer/$fileName").use { it.length }
            }.getOrNull() ?: -1L
            if (assetSize > MAX_RENDERER_ASSET_BYTES) {
                onLoadError("Renderer asset exceeds 250 MB limit: $fileName")
                return emptyResponse(413, "Payload Too Large")
            }
            val stream = BufferedInputStream(context.assets.open("renderer/$fileName"), 65536)
            val headers = HashMap<String, String>()
            headers["Cache-Control"] = "no-store"
            headers["X-Content-Type-Options"] = "nosniff"
            if (assetSize > 0L) {
                headers["Content-Length"] = assetSize.toString()
            }
            WebResourceResponse(mime, encoding, 200, "OK", headers, stream)
        } catch (ex: Exception) {
            onLoadError(ex.message ?: "Missing renderer asset: $fileName")
            emptyResponse(500, "Asset Error")
        }
    }

    private fun emptyResponse(code: Int, reason: String): WebResourceResponse =
        WebResourceResponse(
            "text/plain",
            "UTF-8",
            code,
            reason,
            mapOf("Cache-Control" to "no-store"),
            ByteArrayInputStream(ByteArray(0))
        )
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WasmMeshRendererView(
    controller: WasmRendererController,
    strings: StudioStrings,
    onStateChanged: (WasmRendererState) -> Unit,
    onSelectCharacter: (String) -> Unit,
    onReady: () -> Unit,
    onFallbackToNative: () -> Unit,
    modifier: Modifier = Modifier
) {
    var localState by remember { mutableStateOf(WasmRendererState()) }
    var progress by remember { mutableFloatStateOf(0.02f) }
    var initStartMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var lastEventMs by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    var pingSeq by remember { mutableIntStateOf(0) }
    var lastPongSeq by remember { mutableIntStateOf(0) }
    val currentOnStateChanged by rememberUpdatedState(onStateChanged)
    val currentSelectCharacter by rememberUpdatedState(onSelectCharacter)
    val currentOnReady by rememberUpdatedState(onReady)

    fun updateState(transform: (WasmRendererState) -> WasmRendererState) {
        val next = transform(localState)
        localState = next
        currentOnStateChanged(next)
    }

    fun triggerRetry() {
        val now = SystemClock.elapsedRealtime()
        initStartMs = now
        lastEventMs = now
        progress = 0.02f
        pingSeq = 0
        lastPongSeq = 0
        updateState { WasmRendererState() }
    }

    // Independent Kotlin-side watchdog timer for frozen JS/WebGL init
    LaunchedEffect(localState.ready, localState.error) {
        if (localState.ready || localState.error != null) return@LaunchedEffect
        while (!localState.ready && localState.error == null) {
            delay(1000L)
            val now = SystemClock.elapsedRealtime()
            val stalledFor = now - lastEventMs
            val totalElapsed = now - initStartMs
            if (stalledFor >= INIT_STALL_TIMEOUT_MS || totalElapsed >= INIT_TOTAL_TIMEOUT_MS) {
                controller.markReady(false)
                updateState {
                    it.copy(
                        ready = false,
                        isModelLoading = false,
                        timedOut = true,
                        error = strings.meshLoading.wasmLoadTimeout
                    )
                }
                break
            }
        }
    }

    // Heartbeat watchdog for complex model operations after ready
    LaunchedEffect(localState.ready, localState.isModelLoading, localState.error) {
        if (!localState.ready || !localState.isModelLoading || localState.error != null) return@LaunchedEffect
        val expectedSeq = pingSeq + 1
        pingSeq = expectedSeq
        delay(MODEL_HEARTBEAT_DELAY_MS)
        if (!localState.isModelLoading || localState.error != null) return@LaunchedEffect
        controller.ping(expectedSeq)
        delay(MODEL_HEARTBEAT_TIMEOUT_MS)
        if (localState.isModelLoading && lastPongSeq < expectedSeq && localState.error == null) {
            controller.markReady(false)
            updateState {
                it.copy(
                    ready = false,
                    isModelLoading = false,
                    timedOut = true,
                    error = strings.meshLoading.wasmLoadTimeout
                )
            }
        }
    }

    val stageMessage = when (localState.stage) {
        "worker" -> strings.meshLoading.wasmLoadingWorker
        "streaming" -> strings.meshLoading.wasmLoadingAssets
        "mounting", "initializing" -> strings.meshLoading.wasmInitializingGl
        else -> strings.preparingStudio
    }
    val isIndeterminateStage = localState.stage == "mounting" || localState.stage == "initializing"

    Box(modifier = modifier.fillMaxSize()) {
        if (localState.error == null) {
            AndroidView(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("wasm_mesh_renderer_view"),
                factory = { ctx ->
                    WebView(ctx).apply {
                        controller.attach(this)
                        setBackgroundColor(RENDERER_BG_COLOR)
                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, true)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            mediaPlaybackRequiresUserGesture = true
                            setSupportMultipleWindows(false)
                            loadWithOverviewMode = true
                            useWideViewPort = true
                        }
                        val rendererView = this
                        val mainHandler = Handler(Looper.getMainLooper())
                        webViewClient = WasmAssetWebViewClient(
                            context = ctx,
                            onLoadError = { message ->
                                mainHandler.post {
                                    if (!controller.isAttached(rendererView) || localState.error != null) return@post
                                    controller.markReady(false)
                                    updateState {
                                        it.copy(ready = false, isModelLoading = false, error = message)
                                    }
                                }
                            }
                        )
                        addJavascriptInterface(object {
                            @JavascriptInterface
                            fun onEvent(rawJson: String) {
                                mainHandler.post {
                                    if (!controller.isAttached(rendererView) || localState.error != null) return@post
                                    runCatching {
                                        val obj = JSONObject(rawJson)
                                        lastEventMs = SystemClock.elapsedRealtime()
                                        when (obj.optString("type")) {
                                            "progress" -> {
                                                val value = obj.optDouble("value", 0.0).toFloat().coerceIn(0f, 1f)
                                                val stage = obj.optString("stage").ifBlank { localState.stage }
                                                val detail = obj.optString("message")
                                                val stageChanged = stage != localState.stage
                                                if (!stageChanged && value < 0.90f && abs(value - progress) < 0.015f) {
                                                    return@post
                                                }
                                                progress = maxOf(progress, value)
                                                updateState {
                                                    it.copy(
                                                        progress = progress,
                                                        stage = stage,
                                                        loadingDetail = detail
                                                    )
                                                }
                                            }
                                            "ready" -> {
                                                controller.markReady(true)
                                                progress = 1f
                                                updateState {
                                                    it.copy(
                                                        ready = true,
                                                        progress = 1f,
                                                        stage = "ready",
                                                        loadingDetail = "",
                                                        isModelLoading = false,
                                                        supportsBodyMorphs = obj.optBoolean("supportsBodyMorphs", true),
                                                        timedOut = false,
                                                        error = null
                                                    )
                                                }
                                                currentOnReady()
                                            }
                                            "modelLoading" -> {
                                                val busy = obj.optBoolean("busy", false)
                                                val label = obj.optString("label")
                                                updateState {
                                                    it.copy(
                                                        isModelLoading = busy,
                                                        loadingModelLabel = if (busy) label else ""
                                                    )
                                                }
                                            }
                                            "pong" -> {
                                                lastPongSeq = maxOf(lastPongSeq, obj.optInt("seq", 0))
                                            }
                                            "characterSelected" -> {
                                                currentSelectCharacter(obj.getString("characterId"))
                                            }
                                            "timeout" -> {
                                                controller.markReady(false)
                                                updateState {
                                                    it.copy(
                                                        ready = false,
                                                        isModelLoading = false,
                                                        timedOut = true,
                                                        error = obj.optString("reason", strings.meshLoading.wasmLoadTimeout)
                                                    )
                                                }
                                            }
                                            "unsupported", "error" -> {
                                                controller.markReady(false)
                                                updateState {
                                                    it.copy(
                                                        ready = false,
                                                        isModelLoading = false,
                                                        timedOut = false,
                                                        error = obj.optString("reason", strings.wasmRendererUnsupported)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }, "AndroidBridge")
                        loadUrl(RENDERER_VIEWER_URL)
                    }
                },
                onRelease = { view ->
                    controller.detach(view)
                    view.destroy()
                }
            )
        }

        if (!localState.ready && localState.error == null) {
            EngineLoadingOverlay(
                visible = true,
                progress = progress,
                strings = strings,
                statusMessage = stageMessage,
                detailText = localState.loadingDetail.ifBlank { null },
                isIndeterminate = isIndeterminateStage,
                onCancel = onFallbackToNative,
                cancelLabel = strings.switchToNativeRenderer,
                modifier = Modifier.fillMaxSize()
            )
        }

        // Non-blocking overlay pill while switching/adding complex models after ready
        if (localState.ready && localState.isModelLoading && localState.error == null) {
            Surface(
                color = StudioSurfaceElevated,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, StudioCyan.copy(alpha = 0.7f)),
                shadowElevation = 6.dp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 64.dp, start = 16.dp, end = 16.dp)
                    .testTag("wasm_model_loading_pill")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    CircularProgressIndicator(
                        color = StudioCyan,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = if (localState.loadingModelLabel.isNotBlank()) {
                            "${strings.meshLoading.wasmLoadingModel} (${localState.loadingModelLabel})"
                        } else {
                            strings.meshLoading.wasmLoadingModel
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        val err = localState.error
        if (err != null) {
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.background.copy(alpha = 0.92f))
                    .padding(24.dp)
                    .testTag("wasm_renderer_error_card")
            ) {
                Surface(
                    color = StudioSurfaceElevated,
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, StudioBorder),
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 360.dp)
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.padding(20.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.ErrorOutline,
                            contentDescription = null,
                            tint = StudioCoral,
                            modifier = Modifier.size(34.dp)
                        )
                        Text(
                            text = if (localState.timedOut) strings.meshLoading.wasmLoadTimeout else strings.wasmRendererUnsupported,
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary,
                            textAlign = TextAlign.Center
                        )
                        if (!localState.timedOut || err != strings.meshLoading.wasmLoadTimeout) {
                            Text(
                                text = err,
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary,
                                textAlign = TextAlign.Center
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        OutlinedButton(
                            onClick = ::triggerRetry,
                            shape = RoundedCornerShape(12.dp),
                            border = BorderStroke(1.dp, StudioCyan),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCyan),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("wasm_retry_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Refresh,
                                contentDescription = null,
                                tint = StudioCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(text = strings.meshLoading.retryMeshView)
                        }
                        Button(
                            onClick = onFallbackToNative,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = StudioCyan,
                                contentColor = MaterialTheme.colorScheme.onPrimary
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .minimumInteractiveComponentSize()
                                .testTag("wasm_fallback_native_button")
                        ) {
                            Text(text = strings.switchToNativeRenderer)
                        }
                    }
                }
            }
        }
    }
}
