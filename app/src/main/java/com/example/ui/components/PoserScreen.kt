package com.example.ui.components

import androidx.activity.compose.BackHandler
import java.util.Locale
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Redo
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.LockOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.PoserGLView
import com.example.engine.ViewportProjector
import com.example.engine.WasmMeshRendererView
import com.example.engine.WasmRendererController
import com.example.engine.WasmRendererState
import com.example.i18n.Localization
import com.example.model.ManipulatorMode
import com.example.model.RendererMode
import com.example.model.SelectedPart
import com.example.model.SideMenu
import com.example.model.Vec3
import com.example.ui.theme.DangerRed
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBackground
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.PoserUiState
import com.example.viewmodel.PoserViewModel
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

@Composable
fun PoserScreen(
    uiState: PoserUiState,
    viewModel: PoserViewModel
) {
    val strings = Localization.forLanguage(uiState.language)
    val context = LocalContext.current
    val viewportProjector = remember { ViewportProjector() }
    val wasmController = remember { WasmRendererController() }
    var wasmState by remember { mutableStateOf(WasmRendererState()) }
    var activePropDrag by remember { mutableStateOf<PropDragSession?>(null) }
    var propsDrawerTopY by remember { mutableFloatStateOf(Float.MAX_VALUE) }
    // Stage heavy child attachment after Frame 1 so VRI[MainActivity] finishes SurfaceSyncGroup well under 1000ms.
    var mountStage by remember { mutableIntStateOf(0) }
    val isWasmMode = uiState.rendererMode == RendererMode.WASM_MESH
    val activeMorphChar = uiState.selectedCharacter ?: uiState.characters.firstOrNull()

    LaunchedEffect(Unit) {
        withFrameNanos { }
        withFrameNanos { }
        mountStage = 1
        withFrameNanos { }
        mountStage = 2
        viewModel.loadPreparedModels(context)
    }

    val renderSnapshot = remember(
        uiState.characters,
        uiState.props,
        uiState.light,
        uiState.camera,
        uiState.showGrid,
        uiState.showSky,
        uiState.showSportswear,
        uiState.previewMode,
        uiState.selectedEntityId,
        uiState.selectedJoint,
        uiState.selectedPart,
        uiState.manipulatorMode,
        uiState.activeGizmoAxis,
        uiState.importedMeshes,
        uiState.skeletonDragMode,
        uiState.activeSkeletonJoint
    ) {
        uiState.toRenderSnapshot()
    }

    LaunchedEffect(
        isWasmMode,
        wasmState.ready,
        activeMorphChar?.id,
        activeMorphChar?.type,
        activeMorphChar?.bodyMorphs,
        activeMorphChar?.bodyPartMorphs
    ) {
        if (isWasmMode && wasmState.ready && activeMorphChar != null) {
            wasmController.setBodyPartMorphValues(
                values = activeMorphChar.effectiveWasmBodyPartMorphs(),
                modelId = activeMorphChar.type.wasmModelId
            )
        }
    }

    BackHandler(enabled = uiState.showComposePlaceholderViewer || uiState.previewMode || uiState.sideMenu != SideMenu.NONE || uiState.skeletonDragMode) {
        if (uiState.showComposePlaceholderViewer) {
            viewModel.closeComposePlaceholderViewer()
        } else if (uiState.previewMode) {
            if (isWasmMode) wasmController.setPreview(false)
            viewModel.disablePreviewMode()
        } else if (uiState.sideMenu != SideMenu.NONE) {
            viewModel.closeSideMenu()
        } else if (uiState.skeletonDragMode) {
            viewModel.setSkeletonDragMode(false)
        }
    }

    Box(modifier = Modifier.fillMaxSize().background(StudioBackground)) {
        if (isWasmMode) {
            // Full-bleed WebGL2 + WebAssembly Mesh Visual Renderer (magicpose-rebuild)
            WasmMeshRendererView(
                controller = wasmController,
                strings = strings,
                onStateChanged = { wasmState = it },
                onReady = {
                    val ch = uiState.selectedCharacter ?: uiState.characters.firstOrNull()
                    if (ch != null) {
                        wasmController.syncInitialCharacter(
                            modelId = ch.type.wasmModelId,
                            hairId = ch.hairStyle.key,
                            bodyColor = ch.bodyColor,
                            hairColor = ch.hairColor,
                            morphValues = ch.effectiveWasmBodyPartMorphs(),
                            grid = uiState.showGrid,
                            sky = uiState.showSky,
                            sportswear = uiState.showSportswear,
                            brightness = uiState.light.brightness,
                            giStrength = uiState.light.giStrength,
                            fov = uiState.camera.fovDeg
                        )
                    } else {
                        // The renderer starts with its own selected mannequin.
                        wasmController.remove()
                    }
                },
                onFallbackToNative = { viewModel.setRendererMode(RendererMode.NATIVE_GLES) },
                modifier = Modifier.fillMaxSize()
            )
        } else if (mountStage >= 1) {
            // Full-bleed OpenGL ES 3.0 3D Posing Viewport (deferred past Frame 1)
            PoserGLView(
                renderSnapshot = renderSnapshot,
                modifier = Modifier.fillMaxSize(),
                projector = viewportProjector,
                onInitProgress = viewModel::onEngineInitProgress,
                onTapHit = viewModel::onTapHit,
                onOrbitCamera = viewModel::orbitCamera,
                onZoomCamera = viewModel::zoomCamera,
                onPanCamera = viewModel::panCamera,
                onGizmoDragStart = viewModel::onGizmoDragStart,
                onGizmoDrag = viewModel::onGizmoDrag,
                onGizmoDragEnd = viewModel::onGizmoDragEnd,
                onSkeletonDragStart = viewModel::onSkeletonDragStart,
                onSkeletonDrag = viewModel::onSkeletonDrag,
                onSkeletonDragEnd = viewModel::onSkeletonDragEnd
            )
        }

        // Top Floating Studio Toolbar (hidden in Preview Mode and deferred past initial frames)
        AnimatedVisibility(
            visible = mountStage >= 2 && !uiState.previewMode,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.TopStart)
                .statusBarsPadding()
                .fillMaxWidth()
        ) {
            Column {
                TopToolbar(
                    uiState = uiState,
                    strings = strings,
                    onToggleMenu = { menu ->
                        if (isWasmMode && menu == SideMenu.HAND_MENU) {
                            wasmController.setHandMode(uiState.sideMenu != SideMenu.HAND_MENU)
                        }
                        viewModel.toggleMenu(menu)
                    },
                    onToggleHandMode = {
                        if (isWasmMode) {
                            wasmController.setHandMode(uiState.sideMenu != SideMenu.HAND_MENU)
                        }
                        viewModel.toggleHandMode()
                    },
                    onEnablePreview = {
                        if (isWasmMode) wasmController.setPreview(true)
                        viewModel.enablePreviewMode()
                    },
                    onUndo = {
                        if (isWasmMode) wasmController.undo()
                        viewModel.undo()
                    },
                    onRedo = {
                        if (isWasmMode) wasmController.redo()
                        viewModel.redo()
                    },
                    onToggleGrid = {
                        if (isWasmMode) wasmController.setGrid(!uiState.showGrid)
                        viewModel.toggleGrid()
                    },
                    onToggleSky = {
                        if (isWasmMode) wasmController.setSky(!uiState.showSky)
                        viewModel.toggleSky()
                    },
                    onToggleSportswear = {
                        if (isWasmMode) wasmController.setUnderwear(!uiState.showSportswear)
                        viewModel.toggleSportswear()
                    },
                    onChangeLanguage = viewModel::setLanguage,
                    onFrameSelected = {
                        if (isWasmMode) wasmController.frameSelected()
                        viewModel.frameSelected()
                    },
                    onSelectCameraPreset = { preset ->
                        if (isWasmMode) wasmController.setCameraPreset(preset)
                        viewModel.setCameraPreset(preset)
                    },
                    onToggleLock = {
                        if (isWasmMode) {
                            val currentlyLocked = uiState.selectedCharacter?.locked == true || uiState.selectedProp?.locked == true
                            wasmController.setLock(!currentlyLocked)
                        }
                        viewModel.toggleLockSelected()
                    },
                    onToggleManipulator = {
                        if (isWasmMode) {
                            wasmController.setManipulatorMode(uiState.manipulatorMode != ManipulatorMode.ROTATE)
                        }
                        viewModel.toggleManipulatorMode()
                    },
                    onDuplicate = {
                        if (isWasmMode) wasmController.duplicate()
                        viewModel.duplicateSelected()
                    },
                    onRemove = {
                        if (isWasmMode) wasmController.remove()
                        viewModel.removeSelected()
                    },
                    onTogglePlaceholder3D = viewModel::toggleComposePlaceholderViewer,
                    onToggleSkeletonDrag = viewModel::toggleSkeletonDragMode,
                    onConvertPropToMain = viewModel::convertPropToRiggedMain,
                    onSaveScene = { viewModel.saveScene(context) },
                    onLoadScene = { viewModel.loadScene(context) },
                    onExportPng = {
                        viewportProjector.requestCapturePng?.invoke { bitmap ->
                            viewModel.handleCapturedPng(context, bitmap)
                        }
                    },
                    onToggleShadows = viewModel::toggleShadows,
                    onToggleRendererMode = {
                        if (isWasmMode) wasmState = WasmRendererState()
                        viewModel.toggleRendererMode()
                    }
                )

                // Skeleton Drag Mode floating HUD strip
                AnimatedVisibility(
                    visible = uiState.skeletonDragMode && uiState.sideMenu == SideMenu.NONE,
                    enter = fadeIn(),
                    exit = fadeOut(),
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, StudioCyan),
                        modifier = Modifier
                            .widthIn(max = 520.dp)
                            .testTag("skeleton_drag_hud")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Timeline,
                                contentDescription = stringResource(R.string.cd_skeleton_drag),
                                tint = StudioCyan,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = strings.skeletonDragTitle,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = StudioCyan,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val activeJointName = (uiState.activeSkeletonJoint ?: uiState.selectedJoint)?.label
                                val hintText = if (activeJointName != null && uiState.activeSkeletonJoint != null) {
                                    activeJointName
                                } else {
                                    strings.skeletonDragHint
                                }
                                Text(
                                    text = hintText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val hudJoint = uiState.activeSkeletonJoint ?: uiState.selectedJoint
                            val hudChar = uiState.selectedCharacter
                            if (hudJoint != null && hudChar != null) {
                                val hudLocked = hudJoint in hudChar.lockedJoints
                                IconButton(
                                    onClick = { viewModel.toggleJointLock(hudJoint) },
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("skeleton_drag_lock_joint_button")
                                ) {
                                    Icon(
                                        imageVector = if (hudLocked) Icons.Filled.Lock else Icons.Filled.LockOpen,
                                        contentDescription = stringResource(
                                            if (hudLocked) R.string.cd_unlock_joint else R.string.cd_lock_joint
                                        ),
                                        tint = if (hudLocked) DangerRed else TextPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            IconButton(
                                onClick = viewModel::resetAllJoints,
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("skeleton_drag_reset_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Refresh,
                                    contentDescription = strings.resetPose,
                                    tint = TextPrimary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                            OutlinedButton(
                                onClick = { viewModel.setSkeletonDragMode(false) },
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, StudioCyan),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = StudioCyan),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("skeleton_drag_done_button")
                            ) {
                                Text(
                                    text = strings.exitDrag,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = StudioCyan
                                )
                            }
                        }
                    }
                }

                // Floating Left Side Menu Panel
                AnimatedVisibility(
                    visible = uiState.sideMenu != SideMenu.NONE && uiState.sideMenu != SideMenu.PROPS_MENU,
                    enter = slideInHorizontally(initialOffsetX = { -it / 2 }) + fadeIn(),
                    exit = slideOutHorizontally(targetOffsetX = { -it / 2 }) + fadeOut()
                ) {
                    Surface(
                        color = StudioSurface,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, StudioBorder),
                        modifier = Modifier
                            .padding(start = 10.dp, top = 4.dp, bottom = 68.dp)
                            .widthIn(min = 216.dp, max = 264.dp)
                            .navigationBarsPadding()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    IconButton(
                                        onClick = viewModel::undo,
                                        enabled = uiState.canUndo,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("panel_undo_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Undo,
                                            contentDescription = stringResource(R.string.cd_undo),
                                            tint = if (uiState.canUndo) StudioCyan else TextSecondary.copy(alpha = 0.35f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    IconButton(
                                        onClick = viewModel::redo,
                                        enabled = uiState.canRedo,
                                        modifier = Modifier
                                            .minimumInteractiveComponentSize()
                                            .testTag("panel_redo_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Filled.Redo,
                                            contentDescription = stringResource(R.string.cd_redo),
                                            tint = if (uiState.canRedo) StudioCyan else TextSecondary.copy(alpha = 0.35f),
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                    val historyHint = uiState.lastUndoLabel
                                        ?: uiState.lastRedoLabel?.let { "${strings.redo}: $it" }
                                    if (!historyHint.isNullOrBlank()) {
                                        Text(
                                            text = historyHint,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = TextSecondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(end = 4.dp)
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = viewModel::closeSideMenu,
                                    modifier = Modifier
                                        .minimumInteractiveComponentSize()
                                        .testTag("close_side_menu_button")
                                ) {
                                    Icon(
                                        imageVector = Icons.Filled.Close,
                                        contentDescription = stringResource(R.string.cd_close_menu),
                                        tint = TextSecondary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                            val orderedAssets = remember(uiState.importedMeshes) {
                                uiState.importedMeshes.values
                                    .sortedWith(
                                        compareByDescending<com.example.engine.ImportedMeshAsset> { it.isBundled }
                                            .thenBy { it.name.lowercase(Locale.ROOT) }
                                    )
                            }
                            when (uiState.sideMenu) {
                                SideMenu.ADD_MENU -> AddObjectMenuContent(
                                    strings = strings,
                                    onAddCharacter = { type ->
                                        if (isWasmMode) wasmController.addModel(type, resetMorphs = true)
                                        viewModel.addModel(type)
                                    },
                                    onAddProp = { propType ->
                                        if (isWasmMode) wasmController.addProp(propType)
                                        viewModel.addProp(propType)
                                    },
                                    importedAssets = orderedAssets,
                                    onAddImportedCharacter = viewModel::addCharacterFromAsset,
                                    onOpenImporter = { viewModel.toggleMenu(SideMenu.IMPORT_MODEL_MENU) }
                                )
                                SideMenu.POSE_PRESET_MENU -> PosePresetMenuContent(
                                    strings = strings,
                                    savedStances = uiState.savedStances,
                                    activePoseId = uiState.activePoseId,
                                    onApplyPose = { idx ->
                                        if (isWasmMode) wasmController.applyBodyPose(idx)
                                        viewModel.applyBodyPose(idx)
                                    },
                                    onSaveCurrentStance = viewModel::saveCurrentStance,
                                    onApplySavedStance = viewModel::applySavedStance,
                                    onDeleteSavedStance = viewModel::deleteSavedStance,
                                    onMirrorPose = viewModel::mirrorPose,
                                    onSnapToFloor = viewModel::snapSelectedToFloor
                                )
                                SideMenu.BODY_SHAPE_MENU -> BodyShapePanel(
                                    uiState = uiState,
                                    strings = strings,
                                    onApplyPreset = viewModel::applyBodyShapePreset,
                                    onSelectMeshStyle = viewModel::setBodyMeshStyle,
                                    onProportionsChange = viewModel::setBodyProportions,
                                    onEditBodyPart = viewModel::editBodyPart,
                                    // The effect above syncs only edits accepted by the view model.
                                    onBodyMorphsChange = viewModel::setBodyMorphs,
                                    onBodyPartMorphsChange = viewModel::setBodyPartMorphs,
                                    onResetBodyPartMorphs = viewModel::resetBodyPartMorphs,
                                    onResetBodyShape = viewModel::resetBodyShape,
                                    onBeginHistory = viewModel::beginHistoryBatch,
                                    onEndHistory = viewModel::endHistoryBatch,
                                    isWasmRenderer = isWasmMode,
                                    wasmMorphStatus = wasmState.morphStatus,
                                    wasmLockedModelId = wasmState.lockedModelId,
                                    wasmSupportsBodyMorphs = wasmState.supportsBodyMorphs,
                                    onLockWasmMorphTarget = {
                                        val modelId = activeMorphChar?.type?.wasmModelId ?: "female_new"
                                        wasmController.lockBodyMorphToSelected(modelId)
                                    }
                                )
                                SideMenu.HAND_MENU -> HandControlsPanel(
                                    uiState = uiState,
                                    strings = strings,
                                    onSelectSide = viewModel::setHandSide,
                                    onApplyHandPose = { idx, isLeft ->
                                        if (isWasmMode) wasmController.applyHandPose(idx, isLeft)
                                        viewModel.applyHandPose(idx, isLeft)
                                    },
                                    onFingerStateChange = viewModel::setHandFingerState,
                                    onWristRotationChange = viewModel::setJointRotation,
                                    onMirrorHand = viewModel::mirrorHand,
                                    onResetHand = viewModel::resetHand,
                                    onBeginHistory = viewModel::beginHistoryBatch,
                                    onEndHistory = viewModel::endHistoryBatch
                                )
                                SideMenu.SWAP_MODEL_MENU -> if (uiState.selectedPart == SelectedPart.SKEL_MODEL) {
                                    ReplaceModelMenuContent(
                                        strings = strings,
                                        onReplaceModel = { type ->
                                            if (isWasmMode) wasmController.changeModel(type)
                                            viewModel.changeModel(type)
                                        },
                                        importedAssets = orderedAssets,
                                        activeCustomMeshId = uiState.selectedCharacter?.customMeshId,
                                        onReplaceWithImported = viewModel::setAsMainModel
                                    )
                                }
                                SideMenu.TRANSFORM_MENU -> if (uiState.selectedPart == SelectedPart.SKEL_MODEL || uiState.selectedPart == SelectedPart.MODEL) {
                                    TransformMenuContent(
                                        uiState = uiState,
                                        strings = strings,
                                        onPositionChange = { pos ->
                                            if (isWasmMode) wasmController.setObjectPos(pos)
                                            viewModel.setObjectPosition(pos)
                                        },
                                        onCharScaleChange = { s ->
                                            if (isWasmMode) wasmController.setScale(s)
                                            viewModel.setCharacterScale(s)
                                        },
                                        onPropScaleChange = { s ->
                                            if (isWasmMode) wasmController.setPropScale(s)
                                            viewModel.setPropScale(s)
                                        },
                                        onBeginHistory = viewModel::beginHistoryBatch,
                                        onEndHistory = viewModel::endHistoryBatch
                                    )
                                }
                                SideMenu.CAMERA_MENU -> CameraControlPanel(
                                    camera = uiState.camera,
                                    strings = strings,
                                    onSelectProjection = viewModel::setCameraProjection,
                                    onSelectPreset = { preset, projection ->
                                        if (isWasmMode) wasmController.setCameraPreset(preset)
                                        viewModel.setCameraPreset(preset, projection)
                                    },
                                    onFovChange = { fov ->
                                        if (isWasmMode) wasmController.setFov(fov)
                                        viewModel.setPerspectiveFov(fov)
                                    },
                                    onDistanceChange = viewModel::setCameraDistance,
                                    onFrameSelected = {
                                        if (isWasmMode) wasmController.frameSelected()
                                        viewModel.frameSelected()
                                    },
                                    onResetCamera = viewModel::resetCamera,
                                    savedViews = uiState.savedCameraViews,
                                    onSaveCameraView = viewModel::saveCameraView,
                                    onApplyCameraView = viewModel::applyCameraView,
                                    onDeleteCameraView = viewModel::deleteCameraView
                                )
                                SideMenu.BRIGHTNESS_MENU -> BrightnessMenuContent(
                                    brightness = uiState.light.brightness,
                                    colorTemperatureK = uiState.light.colorTemperatureK,
                                    giStrength = uiState.light.giStrength,
                                    azimuthDeg = uiState.light.azimuthDeg,
                                    elevationDeg = uiState.light.elevationDeg,
                                    strings = strings,
                                    onBrightnessChange = { v ->
                                        if (isWasmMode) wasmController.setBrightness(v)
                                        viewModel.setBrightness(v)
                                    },
                                    onColorTempChange = viewModel::setColorTemperature,
                                    onColorTempPreset = viewModel::applyColorTempPreset,
                                    onGiStrengthChange = { v ->
                                        if (isWasmMode) wasmController.setGiStrength(v)
                                        viewModel.setGiStrength(v)
                                    },
                                    onDirectionChange = viewModel::setLightDirection,
                                    onBeginHistory = viewModel::beginHistoryBatch,
                                    onEndHistory = viewModel::endHistoryBatch,
                                    activeTimeOfDay = uiState.light.timeOfDay,
                                    showShadows = uiState.light.showShadows,
                                    extraLights = uiState.light.extraLights,
                                    onSelectTimeOfDay = viewModel::applyTimeOfDayPreset,
                                    onToggleShadows = viewModel::toggleShadows,
                                    onAddExtraLight = viewModel::addExtraLight,
                                    onToggleExtraLight = viewModel::toggleExtraLight,
                                    onUpdateExtraLightIntensity = viewModel::updateExtraLightIntensity,
                                    onRemoveExtraLight = viewModel::removeExtraLight
                                )
                                SideMenu.MATERIAL_MENU -> if (
                                    uiState.selectedPart == SelectedPart.MODEL ||
                                    uiState.selectedPart == SelectedPart.SKEL_MODEL ||
                                    uiState.selectedPart == SelectedPart.HEAD ||
                                    uiState.selectedPart == SelectedPart.HAIR
                                ) {
                                    MaterialMenuContent(
                                        uiState = uiState,
                                        strings = strings,
                                        onToggleBodyHair = viewModel::setMaterialEditBody,
                                        onColorChange = { color ->
                                            if (isWasmMode) {
                                                val isHairTarget = uiState.selectedPart == SelectedPart.HEAD ||
                                                    uiState.selectedPart == SelectedPart.HAIR ||
                                                    (uiState.selectedPart == SelectedPart.SKEL_MODEL && !uiState.materialEditBody)
                                                if (isHairTarget) {
                                                    wasmController.setHairColor(color)
                                                } else {
                                                    wasmController.setBodyColor(color)
                                                }
                                            }
                                            viewModel.updateSelectedColor(color)
                                        },
                                        onBeginHistory = viewModel::beginHistoryBatch,
                                        onEndHistory = viewModel::endHistoryBatch,
                                        onCommitSwatchHistory = viewModel::commitHistorySnapshot,
                                        onMaterialChange = viewModel::updateSelectedMaterial
                                    )
                                }
                                SideMenu.HAIR_MENU -> if (
                                    uiState.selectedPart == SelectedPart.SKEL_MODEL ||
                                    uiState.selectedPart == SelectedPart.HEAD ||
                                    uiState.selectedPart == SelectedPart.HAIR
                                ) {
                                    HairMenuContent(
                                        strings = strings,
                                        onSelectHair = { style ->
                                            if (isWasmMode) wasmController.selectHair(style)
                                            viewModel.selectHair(style)
                                        }
                                    )
                                }
                                SideMenu.JOINT_MENU -> if (
                                    uiState.selectedPart == SelectedPart.SKEL_MODEL ||
                                    uiState.selectedPart == SelectedPart.CONTROL ||
                                    uiState.selectedPart == SelectedPart.HAND ||
                                    uiState.selectedPart == SelectedPart.HEAD ||
                                    uiState.selectedPart == SelectedPart.HAIR
                                ) {
                                    JointControlsMenuContent(
                                        uiState = uiState,
                                        strings = strings,
                                        onJointRotationChange = viewModel::setJointRotation,
                                        onResetJoint = viewModel::resetJoint,
                                        onResetAll = viewModel::resetAllJoints,
                                        onBeginHistory = viewModel::beginHistoryBatch,
                                        onEndHistory = viewModel::endHistoryBatch,
                                        onMirrorPose = viewModel::mirrorPose,
                                        onSnapToFloor = viewModel::snapSelectedToFloor,
                                        onToggleConstraints = viewModel::toggleJointConstraints,
                                        onToggleJointLock = viewModel::toggleJointLock,
                                        onToggleJointAxisLock = viewModel::toggleJointAxisLock,
                                        onUnlockAllJoints = viewModel::unlockAllJoints,
                                        onSetCustomJointLimit = viewModel::setCustomJointLimit,
                                        onResetCustomJointLimit = viewModel::resetCustomJointLimit,
                                        onResetAllCustomJointLimits = viewModel::resetAllCustomJointLimits
                                    )
                                }
                                SideMenu.IMPORT_MODEL_MENU -> ImportModelPanel(
                                    uiState = uiState,
                                    strings = strings,
                                    onImport = { viewModel.importFiles(context, it) },
                                    onExport = { uri, pose -> viewModel.exportJson(context.applicationContext, uri, pose) },
                                    onMapBones = viewModel::mapBones,
                                    onSetAsMainModel = viewModel::setAsMainModel,
                                    onAddImportedProp = viewModel::addImportedProp,
                                    onRemoveImportedAsset = viewModel::removeImportedAsset,
                                    onClearError = viewModel::clearImportError
                                )
                                SideMenu.SCENES_MENU -> ScenesPanel(
                                    strings = strings,
                                    sceneSlots = uiState.sceneSlots,
                                    activeSlotId = uiState.activeSceneSlotId,
                                    onSaveNewSlot = { name -> viewModel.saveNewSceneSlot(context, name) },
                                    onOverwriteSlot = { slotId -> viewModel.overwriteSceneSlot(context, slotId) },
                                    onLoadSlot = { slotId -> viewModel.loadSceneSlot(context, slotId) },
                                    onRenameSlot = { slotId, newName -> viewModel.renameSceneSlot(context, slotId, newName) },
                                    onDeleteSlot = { slotId -> viewModel.deleteSceneSlot(context, slotId) },
                                    onExportPng = {
                                        viewportProjector.requestCapturePng?.invoke { bitmap ->
                                            viewModel.handleCapturedPng(context, bitmap)
                                        }
                                    }
                                )
                                SideMenu.NONE, SideMenu.PROPS_MENU -> Unit
                            }
                        }
                    }
                }
            }
        }

        // Bottom Drag-and-Drop Props Drawer
        AnimatedVisibility(
            visible = !uiState.previewMode && uiState.sideMenu == SideMenu.PROPS_MENU,
            enter = slideInVertically(initialOffsetY = { it / 2 }) + fadeIn(),
            exit = slideOutVertically(targetOffsetY = { it / 2 }) + fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 8.dp)
                .onGloballyPositioned { coords ->
                    propsDrawerTopY = coords.positionInRoot().y
                }
        ) {
            PropsDrawer(
                strings = strings,
                onClose = viewModel::closeSideMenu,
                onTapProp = viewModel::addProp,
                onDragPropStart = { prop, pos ->
                    activePropDrag = PropDragSession(propType = prop, screenPosition = pos)
                },
                onDragPropMove = { pos ->
                    activePropDrag = activePropDrag?.copy(screenPosition = pos)
                },
                onDragPropEnd = { prop, pos ->
                    if (pos.y < propsDrawerTopY) {
                        val ground = viewportProjector.projectScreenToGround?.invoke(pos.x, pos.y) ?: Vec3()
                        viewModel.dropPropAt(prop, ground)
                    }
                    activePropDrag = null
                },
                onDragPropCancel = {
                    activePropDrag = null
                }
            )
        }

        // Bottom Context / Preview Pill
        val statusText = buildStatusLabel(uiState, strings)
        val showStatusPill = mountStage >= 2 && (uiState.previewMode || (statusText != null && uiState.sideMenu != SideMenu.PROPS_MENU))
        if (showStatusPill) {
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 12.dp)
                    .testTag("studio_status_pill")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                ) {
                    val isLocked = uiState.selectedCharacter?.locked == true || uiState.selectedProp?.locked == true
                    if (!uiState.previewMode && isLocked) {
                        Icon(
                            imageVector = Icons.Filled.Lock,
                            contentDescription = null,
                            tint = StudioAmber,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                    Text(
                        text = if (uiState.previewMode) strings.tapToExitPreview else statusText.orEmpty(),
                        style = MaterialTheme.typography.bodySmall,
                        color = if (uiState.previewMode) StudioCyan else TextPrimary
                    )
                }
            }
        }

        // Transient Action Toast / Feedback Pill (Save, Load, PNG Export, Mirror, Ground)
        LaunchedEffect(uiState.statusMessage) {
            if (uiState.statusMessage != null) {
                delay(2200)
                viewModel.clearStatusMessage()
            }
        }
        AnimatedVisibility(
            visible = uiState.statusMessage != null,
            enter = fadeIn() + slideInVertically(initialOffsetY = { -it / 2 }),
            exit = fadeOut() + slideOutVertically(targetOffsetY = { -it / 2 }),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .statusBarsPadding()
                .padding(top = 84.dp)
        ) {
            Surface(
                color = StudioSurface,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, StudioCyan),
                modifier = Modifier.testTag("studio_toast_pill")
            ) {
                Text(
                    text = uiState.statusMessage.orEmpty(),
                    style = MaterialTheme.typography.labelMedium,
                    color = StudioCyan,
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                )
            }
        }

        // Pure Compose 3D Geometric Placeholder Viewer Dialog
        if (uiState.showComposePlaceholderViewer) {
            ComposePlaceholder3DDialog(
                strings = strings,
                onDismiss = viewModel::closeComposePlaceholderViewer
            )
        }

        // Polished Asset & Engine Download Progress Overlay (Native GLES mode)
        EngineLoadingOverlay(
            visible = !isWasmMode && uiState.isLoadingOverlayVisible,
            progress = uiState.loadingProgress,
            strings = strings
        )

        // Floating Drag Ghost when dragging a prop from the Props Drawer onto the 3D scene
        val dragSession = activePropDrag
        if (dragSession != null) {
            PropDragGhost(
                session = dragSession,
                isOverScene = dragSession.screenPosition.y < propsDrawerTopY,
                strings = strings,
                modifier = Modifier
                    .offset {
                        IntOffset(
                            x = (dragSession.screenPosition.x - 160).roundToInt(),
                            y = (dragSession.screenPosition.y - 110).roundToInt()
                        )
                    }
                    .testTag("prop_drag_ghost")
            )
        }
    }
}

private fun buildStatusLabel(uiState: PoserUiState, strings: com.example.i18n.StudioStrings): String? {
    val modeLabel = if (uiState.manipulatorMode == ManipulatorMode.ROTATE) strings.rotate else strings.translate
    return when (uiState.selectedPart) {
        SelectedPart.NOTHING -> null
        SelectedPart.LIGHT -> "${strings.lightLabel} • $modeLabel"
        SelectedPart.MODEL -> {
            val prop = uiState.selectedProp ?: return null
            val name = prop.customName ?: prop.type.label(strings)
            "$name • $modeLabel"
        }
        SelectedPart.SKEL_MODEL -> {
            val name = uiState.selectedCharacter?.displayName(strings) ?: return null
            "$name • $modeLabel"
        }
        SelectedPart.HEAD, SelectedPart.HAIR -> {
            val name = uiState.selectedCharacter?.displayName(strings) ?: return null
            "$name • ${strings.hair} / Head"
        }
        SelectedPart.CONTROL, SelectedPart.HAND, SelectedPart.FINGER -> {
            val jointName = uiState.selectedJoint?.label ?: "Joint"
            "$jointName • ${strings.rotate}"
        }
    }
}
