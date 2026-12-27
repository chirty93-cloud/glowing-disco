package com.example.viewmodel

import android.content.Context
import java.util.Locale
import android.graphics.Bitmap
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.PersistedSceneData
import com.example.data.SceneRepository
import com.example.data.SceneSlotMeta
import com.example.data.StudioLibraryData
import com.example.engine.ImportedMeshAsset
import com.example.engine.Math3D
import com.example.engine.ModelLoader
import com.example.engine.ImportBundle
import com.example.engine.PickHit
import com.example.engine.PoserGLRenderer
import com.example.engine.SkeletonBuilder
import com.example.engine.SkeletonIKSolver
import com.example.engine.StudioRenderSnapshot
import com.example.i18n.AppLanguage
import com.example.model.BodyMeshStyle
import com.example.model.BodyMorphs
import com.example.model.BodyPart
import com.example.model.BodyPartMorphs
import com.example.model.BodyProportions
import com.example.model.CameraPreset
import com.example.model.CameraProjection
import com.example.model.CameraSettings
import com.example.model.CharacterEntity
import com.example.model.CharacterType
import com.example.model.ExtraLightEntity
import com.example.model.HairStyle
import com.example.model.HandFingerState
import com.example.model.JointAxisLock
import com.example.model.JointConstraints
import com.example.model.JointId
import com.example.model.JointLimit
import com.example.model.LightSettings
import com.example.model.ManipulatorMode
import com.example.model.PbrMaterial
import com.example.model.PosePresets
import com.example.model.PropEntity
import com.example.model.PropType
import com.example.model.RendererMode
import com.example.model.RgbColor
import com.example.model.SavedCameraView
import com.example.model.SavedStance
import com.example.model.SceneLightType
import com.example.model.SceneSnapshot
import com.example.model.SelectedPart
import com.example.model.SideMenu
import com.example.model.TimeOfDayPreset
import com.example.model.Vec3
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

data class PoserUiState(
    val characters: List<CharacterEntity> = listOf(
        CharacterEntity(
            id = "char_initial",
            type = CharacterType.FEMALE_NEW,
            bodyColor = CharacterType.FEMALE_NEW.defaultSkinColor,
            hairStyle = CharacterType.FEMALE_NEW.defaultHair,
            hairColor = CharacterType.FEMALE_NEW.defaultHairColor,
            jointRotations = PosePresets.bodyPoses[0].jointRotations
        )
    ),
    val props: List<PropEntity> = emptyList(),
    val light: LightSettings = LightSettings(),
    val camera: CameraSettings = CameraSettings(),
    val selectedEntityId: String? = "char_initial",
    val selectedJoint: JointId? = JointId.PELVIS,
    val selectedPart: SelectedPart = SelectedPart.SKEL_MODEL,
    val sideMenu: SideMenu = SideMenu.NONE,
    val previewMode: Boolean = false,
    val manipulatorMode: ManipulatorMode = ManipulatorMode.ROTATE,
    val activeGizmoAxis: Int = -1,
    val showGrid: Boolean = true,
    val showSky: Boolean = true,
    val showSportswear: Boolean = true,
    val language: AppLanguage = AppLanguage.EN,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
    val undoCount: Int = 0,
    val redoCount: Int = 0,
    val lastUndoLabel: String? = null,
    val lastRedoLabel: String? = null,
    val handLeftSelected: Boolean = true,
    val materialEditBody: Boolean = true,
    val loadingProgress: Float = 0.0f,
    val isLoadingOverlayVisible: Boolean = true,
    val showComposePlaceholderViewer: Boolean = false,
    val savedStances: List<SavedStance> = emptyList(),
    val savedCameraViews: List<SavedCameraView> = emptyList(),
    val statusMessage: String? = null,
    val activePoseId: String? = "preset_0",
    val importedMeshes: Map<String, ImportedMeshAsset> = emptyMap(),
    val isImportingModel: Boolean = false,
    val importError: String? = null,
    val skeletonDragMode: Boolean = false,
    val activeSkeletonJoint: JointId? = null,
    val enforceJointConstraints: Boolean = true,
    val sceneSlots: List<SceneSlotMeta> = emptyList(),
    val activeSceneSlotId: String? = null,
    val rendererMode: RendererMode = RendererMode.NATIVE_GLES
) {
    val selectedCharacter: CharacterEntity?
        get() = characters.firstOrNull { it.id == selectedEntityId }

    val selectedProp: PropEntity?
        get() = props.firstOrNull { it.id == selectedEntityId }

    fun toRenderSnapshot(): StudioRenderSnapshot = StudioRenderSnapshot(
        characters = characters,
        props = props,
        light = light,
        camera = camera,
        showGrid = showGrid,
        showSky = showSky,
        showSportswear = showSportswear,
        previewMode = previewMode,
        selectedEntityId = selectedEntityId,
        selectedJoint = selectedJoint,
        selectedPart = selectedPart,
        manipulatorMode = manipulatorMode,
        activeGizmoAxis = activeGizmoAxis,
        importedMeshes = importedMeshes,
        skeletonDragMode = skeletonDragMode,
        activeSkeletonJoint = activeSkeletonJoint
    )
}

class PoserViewModel : ViewModel() {

    private val _uiState = MutableStateFlow(PoserUiState())
    val uiState: StateFlow<PoserUiState> = _uiState.asStateFlow()

    private val undoStack = ArrayDeque<SceneSnapshot>()
    private val redoStack = ArrayDeque<SceneSnapshot>()
    private var gizmoHistoryCaptured = false
    private var inContinuousBatch = false
    private var prevSkeletonTargetWorld: Vec3? = null
    private var preparedModelsLoaded = false
    private var appContextRef: Context? = null

    @Volatile
    private var reportedEngineProgress = 0.1f

    init {
        viewModelScope.launch {
            delay(120)
            var display = 0.0f
            var lastEmitted = -1.0f
            while (display < 1.0f) {
                val target = reportedEngineProgress.coerceIn(0.1f, 1.0f)
                display = if (display < target) {
                    (display + 0.12f).coerceAtMost(target)
                } else if (reportedEngineProgress >= 1.0f) {
                    1.0f
                } else {
                    (display + 0.04f).coerceAtMost(0.92f)
                }
                if (kotlin.math.abs(display - lastEmitted) >= 0.005f || display >= 1.0f) {
                    lastEmitted = display
                    _uiState.update { it.copy(loadingProgress = display) }
                }
                if (display >= 1.0f && reportedEngineProgress >= 1.0f) break
                delay(80)
            }
            delay(220)
            _uiState.update { it.copy(loadingProgress = 1.0f, isLoadingOverlayVisible = false) }
        }
    }

    fun onEngineInitProgress(progress: Float) {
        reportedEngineProgress = maxOf(reportedEngineProgress, progress.coerceIn(0f, 1f))
    }

    fun loadPreparedModels(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        if (preparedModelsLoaded) return
        preparedModelsLoaded = true
        viewModelScope.launch {
            val (result, cachedAssets, slots, library) = withContext(Dispatchers.IO) {
                val bundled = ModelLoader.loadFromAssetsFolder(appContext, "models")
                val cached = SceneRepository.loadCachedImportedModels(appContext)
                val savedSlots = SceneRepository.listSceneSlots(appContext)
                val lib = SceneRepository.loadStudioLibrary(appContext)
                Quadruple(bundled.copy(assets = bundled.assets.map { SceneRepository.restoreBoneMap(appContext, it) }),
                    cached.map { SceneRepository.restoreBoneMap(appContext, it) }, savedSlots, lib)
            }

            _uiState.update { cur ->
                val mergedMeshes = cur.importedMeshes.toMutableMap()
                result.assets.forEach { asset ->
                    mergedMeshes[asset.id] = asset
                }
                cachedAssets.forEach { asset ->
                    mergedMeshes[asset.id] = asset
                }
                val autoMainAsset = result.assets.firstOrNull {
                    it.name.equals("main", ignoreCase = true)
                }
                val updatedCharacters = if (autoMainAsset != null) {
                    val hasCustomMain = cur.characters.any { it.customMeshId != null }
                    if (!hasCustomMain && cur.characters.isNotEmpty()) {
                        val targetId = cur.characters.first().id
                        cur.characters.map { ch ->
                            if (ch.id == targetId) {
                                ch.copy(
                                    customMeshId = autoMainAsset.id,
                                    customName = autoMainAsset.name,
                                    bodyColor = autoMainAsset.characterTint
                                )
                            } else ch
                        }
                    } else cur.characters
                } else cur.characters

                val mergedViews = if (library != null && cur.savedCameraViews.isEmpty()) {
                    library.savedViews
                } else cur.savedCameraViews

                val mergedStances = if (library != null && cur.savedStances.isEmpty()) {
                    library.savedStances
                } else cur.savedStances

                cur.copy(
                    importedMeshes = mergedMeshes,
                    characters = updatedCharacters,
                    sceneSlots = slots,
                    savedCameraViews = mergedViews,
                    savedStances = mergedStances,
                    activePoseId = if (autoMainAsset != null && updatedCharacters != cur.characters) null else cur.activePoseId,
                    importError = result.errors.firstOrNull() ?: cur.importError
                )
            }
        }
    }

    private data class Quadruple<A, B, C, D>(
        val first: A,
        val second: B,
        val third: C,
        val fourth: D
    )

    fun toggleComposePlaceholderViewer() {
        _uiState.update { it.copy(showComposePlaceholderViewer = !it.showComposePlaceholderViewer) }
    }

    fun closeComposePlaceholderViewer() {
        _uiState.update { it.copy(showComposePlaceholderViewer = false) }
    }

    private fun snapshotOf(s: PoserUiState, label: String = ""): SceneSnapshot = SceneSnapshot(
        characters = s.characters,
        props = s.props,
        light = s.light,
        selectedEntityId = s.selectedEntityId,
        selectedJoint = s.selectedJoint,
        selectedPart = s.selectedPart,
        activePoseId = s.activePoseId,
        actionLabel = label
    )

    private fun PoserUiState.withHistoryMeta(): PoserUiState = copy(
        canUndo = undoStack.isNotEmpty(),
        canRedo = redoStack.isNotEmpty(),
        undoCount = undoStack.size,
        redoCount = redoStack.size,
        lastUndoLabel = undoStack.lastOrNull()?.actionLabel?.takeIf { it.isNotEmpty() },
        lastRedoLabel = redoStack.lastOrNull()?.actionLabel?.takeIf { it.isNotEmpty() }
    )

    private fun pushHistory(s: PoserUiState, label: String = "") {
        if (undoStack.size >= 50) undoStack.removeFirst()
        undoStack.addLast(snapshotOf(s, label))
        redoStack.clear()
    }

    private fun applySnapshot(snap: SceneSnapshot) {
        _uiState.update { cur ->
            cur.copy(
                characters = snap.characters,
                props = snap.props,
                light = snap.light,
                selectedEntityId = snap.selectedEntityId,
                selectedJoint = snap.selectedJoint,
                selectedPart = snap.selectedPart,
                activePoseId = snap.activePoseId
            ).withHistoryMeta()
        }
    }

    fun beginHistoryBatch(label: String = "") {
        if (inContinuousBatch) return
        inContinuousBatch = true
        _uiState.update { cur ->
            pushHistory(cur, label)
            cur.withHistoryMeta()
        }
    }

    fun endHistoryBatch() {
        inContinuousBatch = false
    }

    fun undo() {
        endHistoryBatch()
        gizmoHistoryCaptured = false
        if (undoStack.isEmpty()) return
        val cur = _uiState.value
        val prev = undoStack.removeLast()
        redoStack.addLast(snapshotOf(cur, prev.actionLabel))
        applySnapshot(prev)
    }

    fun redo() {
        endHistoryBatch()
        gizmoHistoryCaptured = false
        if (redoStack.isEmpty()) return
        val cur = _uiState.value
        val next = redoStack.removeLast()
        undoStack.addLast(snapshotOf(cur, next.actionLabel))
        applySnapshot(next)
    }

    fun enablePreviewMode() {
        endHistoryBatch()
        _uiState.update { it.copy(previewMode = true, sideMenu = SideMenu.NONE) }
    }

    fun disablePreviewMode() {
        _uiState.update { it.copy(previewMode = false) }
    }

    fun toggleMenu(menu: SideMenu) {
        endHistoryBatch()
        _uiState.update { cur ->
            val next = if (cur.sideMenu == menu) SideMenu.NONE else menu
            cur.copy(sideMenu = next)
        }
    }

    fun closeSideMenu() {
        endHistoryBatch()
        _uiState.update { it.copy(sideMenu = SideMenu.NONE) }
    }

    fun toggleHandMode() {
        toggleMenu(SideMenu.HAND_MENU)
    }

    fun setHandSide(left: Boolean) {
        _uiState.update { it.copy(handLeftSelected = left) }
    }

    fun setMaterialEditBody(body: Boolean) {
        _uiState.update { it.copy(materialEditBody = body) }
    }

    fun onTapHit(hit: PickHit) {
        _uiState.update { cur ->
            val exitedPreview = if (cur.previewMode) false else cur.previewMode
            when (hit) {
                is PickHit.Nothing -> cur.copy(
                    previewMode = exitedPreview,
                    sideMenu = SideMenu.NONE,
                    selectedEntityId = null,
                    selectedJoint = null,
                    selectedPart = SelectedPart.NOTHING
                )
                is PickHit.Light -> cur.copy(
                    previewMode = exitedPreview,
                    sideMenu = SideMenu.NONE,
                    selectedEntityId = null,
                    selectedJoint = null,
                    selectedPart = SelectedPart.LIGHT
                )
                is PickHit.Prop -> cur.copy(
                    previewMode = exitedPreview,
                    sideMenu = SideMenu.NONE,
                    selectedEntityId = hit.entityId,
                    selectedJoint = null,
                    selectedPart = SelectedPart.MODEL
                )
                is PickHit.CharacterPart -> cur.copy(
                    previewMode = exitedPreview,
                    sideMenu = if (cur.sideMenu == SideMenu.BODY_SHAPE_MENU) cur.sideMenu else SideMenu.NONE,
                    selectedEntityId = hit.entityId,
                    selectedJoint = hit.jointId,
                    selectedPart = hit.part,
                    handLeftSelected = when (hit.jointId) {
                        JointId.L_HAND -> true
                        JointId.R_HAND -> false
                        else -> cur.handLeftSelected
                    },
                    materialEditBody = hit.part != SelectedPart.HEAD && hit.part != SelectedPart.HAIR
                )
                is PickHit.GizmoAxis -> cur.copy(previewMode = exitedPreview)
                is PickHit.SkeletonHandle -> {
                    val part = when (hit.jointId) {
                        JointId.PELVIS -> SelectedPart.SKEL_MODEL
                        JointId.HEAD -> SelectedPart.HEAD
                        JointId.L_HAND, JointId.R_HAND -> SelectedPart.HAND
                        else -> SelectedPart.CONTROL
                    }
                    cur.copy(
                        previewMode = exitedPreview,
                        sideMenu = SideMenu.NONE,
                        selectedEntityId = hit.entityId,
                        selectedJoint = hit.jointId,
                        selectedPart = part,
                        handLeftSelected = when (hit.jointId) {
                            JointId.L_HAND -> true
                            JointId.R_HAND -> false
                            else -> cur.handLeftSelected
                        }
                    )
                }
            }
        }
    }

    fun toggleSkeletonDragMode() {
        endHistoryBatch()
        _uiState.update { cur ->
            val next = !cur.skeletonDragMode
            cur.copy(
                skeletonDragMode = next,
                activeSkeletonJoint = null,
                sideMenu = if (next) SideMenu.NONE else cur.sideMenu
            )
        }
    }

    fun setSkeletonDragMode(enabled: Boolean) {
        endHistoryBatch()
        _uiState.update { cur ->
            cur.copy(
                skeletonDragMode = enabled,
                activeSkeletonJoint = null
            )
        }
    }

    fun addModel(type: CharacterType) {
        endHistoryBatch()
        _uiState.update { cur ->
            pushHistory(cur, "Add Character")
            val offset = cur.characters.size * 0.55f
            val newChar = CharacterEntity(
                id = "char_${UUID.randomUUID().toString().take(8)}",
                type = type,
                position = Vec3(offset, 0f, 0f),
                bodyColor = type.defaultSkinColor,
                hairStyle = type.defaultHair,
                hairColor = type.defaultHairColor,
                jointRotations = PosePresets.bodyPoses[0].jointRotations
            )
            cur.copy(
                characters = cur.characters + newChar,
                selectedEntityId = newChar.id,
                selectedJoint = JointId.PELVIS,
                selectedPart = SelectedPart.SKEL_MODEL
            ).withHistoryMeta()
        }
    }

    fun addProp(type: PropType) {
        endHistoryBatch()
        _uiState.update { cur ->
            pushHistory(cur, "Add Prop")
            val offset = (cur.props.size % 5) * 0.55f - 0.8f
            val newProp = PropEntity(
                id = "prop_${UUID.randomUUID().toString().take(8)}",
                type = type,
                position = Vec3(offset, type.restingY, 0.35f),
                color = type.defaultColor
            )
            cur.copy(
                props = cur.props + newProp,
                selectedEntityId = newProp.id,
                selectedJoint = null,
                selectedPart = SelectedPart.MODEL,
                manipulatorMode = ManipulatorMode.TRANSLATE
            ).withHistoryMeta()
        }
    }

    fun dropPropAt(type: PropType, groundPos: Vec3) {
        endHistoryBatch()
        _uiState.update { cur ->
            pushHistory(cur, "Drop ${type.key.substringBefore('_').replaceFirstChar { it.uppercase(Locale.ROOT) }}")
            val newProp = PropEntity(
                id = "prop_${UUID.randomUUID().toString().take(8)}",
                type = type,
                position = Vec3(groundPos.x, type.restingY, groundPos.z),
                color = type.defaultColor
            )
            cur.copy(
                props = cur.props + newProp,
                selectedEntityId = newProp.id,
                selectedJoint = null,
                selectedPart = SelectedPart.MODEL,
                manipulatorMode = ManipulatorMode.TRANSLATE
            ).withHistoryMeta()
        }
    }

    fun clearImportError() {
        _uiState.update { it.copy(importError = null) }
    }

    fun importFiles(context: Context, uris: List<Uri>, release: () -> Unit = {}) {
        if (_uiState.value.isImportingModel || uris.isEmpty()) {
            release()
            return
        }
        val app = context.applicationContext
        appContextRef = app
        _uiState.update { it.copy(isImportingModel = true, importError = null) }
        viewModelScope.launch {
            try {
                val files = withContext(Dispatchers.IO) {
                    var remaining = ImportBundle.LIMIT
                    require(uris.size <= 512) { "Too many files" }
                    uris.map { uri ->
                        require(uri.scheme == "content") { "Select a file from a document provider" }
                        ModelLoader.readUriBytes(app, uri, remaining.takeIf { uris.size > 1 }).getOrThrow().also {
                            remaining -= it.second.size
                        }
                    }
                }
                val json = files.singleOrNull()?.takeIf { it.first.endsWith(".json", true) }
                if (json != null) {
                    val doc = withContext(Dispatchers.Default) {
                        SceneRepository.readDocument(json.second.decodeToString(), json.first.substringBeforeLast('.'))
                    }
                    importDocument(app, doc)
                } else {
                    val assets = withContext(Dispatchers.IO) {
                        val parsed = ImportBundle.selection(files).map { it to ModelLoader.parseBundle(it) }
                        parsed.map { (bundle, asset) ->
                            val (name, data) = bundle.cacheFile()
                            check(SceneRepository.cacheImportedModel(app, asset, data, name)) { "Could not cache ${asset.name}" }
                            asset
                        }
                    }
                    endHistoryBatch()
                    _uiState.update { cur ->
                        pushHistory(cur, "Import ${assets.size}")
                        val props = assets.mapIndexed { i, asset ->
                            PropEntity(
                                id = "prop_${UUID.randomUUID()}",
                                type = PropType.CUSTOM_MODEL,
                                position = Vec3((cur.props.size + i) % 5 * .55f - .6f, asset.restingY, .45f),
                                color = asset.propTint,
                                customMeshId = asset.id, customName = asset.name
                            )
                        }
                        cur.copy(
                            // Mesh View only supports its built-in models.
                            rendererMode = RendererMode.NATIVE_GLES,
                            importedMeshes = cur.importedMeshes + assets.associateBy { it.id },
                            props = cur.props + props, selectedEntityId = props.last().id,
                            selectedJoint = null, selectedPart = SelectedPart.MODEL,
                            manipulatorMode = ManipulatorMode.TRANSLATE
                        ).withHistoryMeta()
                    }
                }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _uiState.update { it.copy(importError = e.message ?: "Import failed",
                    sideMenu = SideMenu.IMPORT_MODEL_MENU, previewMode = false) }
            } finally {
                release()
                _uiState.update { it.copy(isImportingModel = false) }
            }
        }
    }

    private suspend fun importDocument(context: Context, doc: SceneRepository.Document) {
        endHistoryBatch()
        when (doc) {
            is SceneRepository.Document.Scene -> {
                val scene = doc.data
                val refs = scene.characters.mapNotNull { it.customMeshId } + scene.props.mapNotNull { it.customMeshId }
                require(refs.all { it in _uiState.value.importedMeshes }) { "Scene references missing model assets" }
                val meta = SceneRepository.saveSceneSlot(context, scene.slotName ?: "Imported", scene)
                    ?: error("Could not save imported scene")
                val slots = SceneRepository.listSceneSlots(context)
                applyLoadedSceneData(scene, meta.id, "Imported ${meta.name}")
                _uiState.update { it.copy(sceneSlots = slots, sideMenu = SideMenu.NONE) }
            }
            is SceneRepository.Document.Pose -> {
                _uiState.update { it.copy(savedStances = listOf(doc.preset) + it.savedStances,
                    sideMenu = SideMenu.POSE_PRESET_MENU, statusMessage = "Imported ${doc.preset.name}") }
                persistStudioLibrary()
            }
        }
    }

    fun exportJson(context: Context, uri: Uri, pose: Boolean) {
        val state = _uiState.value
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val text = if (pose) SceneRepository.poseJson(requireNotNull(state.selectedCharacter), "Pose")
                    else SceneRepository.sceneJson(PersistedSceneData(state.characters, state.props, state.light,
                        state.camera, state.savedCameraViews, state.savedStances))
                    requireNotNull(context.contentResolver.openOutputStream(uri, "wt")).bufferedWriter().use { it.write(text) }
                }
            }
            _uiState.update { it.copy(statusMessage = if (result.isSuccess) "JSON exported" else "Export failed") }
        }
    }

    fun mapBones(id: String, mapping: Map<Int, JointId>) {
        val asset = _uiState.value.importedMeshes[id] ?: return
        viewModelScope.launch {
            val updated = withContext(Dispatchers.Default) { asset.remap(mapping) }
            if (_uiState.value.importedMeshes[id] !== asset) return@launch
            appContextRef?.let { SceneRepository.saveBoneMap(it, updated) }
            _uiState.update { it.copy(
                rendererMode = RendererMode.NATIVE_GLES,
                importedMeshes = it.importedMeshes + (id to updated)
            ) }
        }
    }

    // A colored default would tint both the imported base color and its texture.
    private val ImportedMeshAsset.characterTint: RgbColor
        get() = if (meshData.materials.isEmpty()) RgbColor(0.84f, 0.87f, 0.92f) else RgbColor(1f, 1f, 1f)

    private val ImportedMeshAsset.propTint: RgbColor
        get() = if (meshData.materials.isEmpty()) PropType.CUSTOM_MODEL.defaultColor else RgbColor(1f, 1f, 1f)

    fun addImportedProp(meshId: String) {
        endHistoryBatch()
        _uiState.update { cur ->
            val asset = cur.importedMeshes[meshId] ?: return@update cur
            pushHistory(cur, "Place ${asset.name}")
            val offset = (cur.props.size % 5) * 0.55f - 0.6f
            val newProp = PropEntity(
                id = "prop_${UUID.randomUUID().toString().take(8)}",
                type = PropType.CUSTOM_MODEL,
                position = Vec3(offset, asset.restingY, 0.45f),
                color = asset.propTint,
                customMeshId = asset.id,
                customName = asset.name
            )
            cur.copy(
                rendererMode = RendererMode.NATIVE_GLES,
                props = cur.props + newProp,
                selectedEntityId = newProp.id,
                selectedJoint = null,
                selectedPart = SelectedPart.MODEL,
                manipulatorMode = ManipulatorMode.TRANSLATE
            ).withHistoryMeta()
        }
    }

    fun removeImportedAsset(meshId: String) {
        endHistoryBatch()
        val assetToRemove = _uiState.value.importedMeshes[meshId] ?: return
        if (assetToRemove.isBundled) return
        appContextRef?.let { ctx ->
            viewModelScope.launch {
                SceneRepository.deleteCachedImportedModel(ctx, meshId)
            }
        }
        _uiState.update { cur ->
            val asset = cur.importedMeshes[meshId] ?: return@update cur
            if (asset.isBundled) return@update cur
            val removedSelectedProp = cur.selectedProp?.customMeshId == meshId
            val removedSelectedChar = cur.selectedCharacter?.customMeshId == meshId
            val removedSelected = removedSelectedProp || removedSelectedChar
            if (cur.props.any { it.customMeshId == meshId } || cur.characters.any { it.customMeshId == meshId }) {
                pushHistory(cur, "Delete Asset")
            }
            cur.copy(
                importedMeshes = cur.importedMeshes - meshId,
                props = cur.props.filterNot { it.customMeshId == meshId },
                characters = cur.characters.filterNot { it.customMeshId == meshId },
                selectedEntityId = if (removedSelected) null else cur.selectedEntityId,
                selectedJoint = if (removedSelected) null else cur.selectedJoint,
                selectedPart = if (removedSelected) SelectedPart.NOTHING else cur.selectedPart
            ).withHistoryMeta()
        }
    }

    fun setAsMainModel(meshId: String) {
        endHistoryBatch()
        _uiState.update { cur ->
            val asset = cur.importedMeshes[meshId] ?: return@update cur
            val targetChar = cur.selectedCharacter ?: cur.characters.firstOrNull()
            if (targetChar?.locked == true) return@update cur
            pushHistory(cur, "Main: ${asset.name}")
            val updatedChars = if (targetChar != null) {
                cur.characters.map { ch ->
                    if (ch.id == targetChar.id) {
                        ch.copy(
                            customMeshId = asset.id,
                            customName = asset.name,
                            bodyColor = asset.characterTint,
                            pelvisOffsetY = 0f,
                            jointRotations = emptyMap()
                        )
                    } else ch
                }
            } else {
                listOf(
                    CharacterEntity(
                        id = "char_${UUID.randomUUID().toString().take(8)}",
                        bodyColor = asset.characterTint,
                        customMeshId = asset.id,
                        customName = asset.name
                    )
                )
            }
            val newSelectedId = targetChar?.id ?: updatedChars.first().id
            cur.copy(
                rendererMode = RendererMode.NATIVE_GLES,
                characters = updatedChars,
                selectedEntityId = newSelectedId,
                selectedJoint = JointId.PELVIS,
                selectedPart = SelectedPart.SKEL_MODEL,
                activePoseId = null,
                skeletonDragMode = false,
                activeSkeletonJoint = null
            ).withHistoryMeta()
        }
    }

    fun convertPropToRiggedMain(propId: String) {
        endHistoryBatch()
        _uiState.update { cur ->
            val prop = cur.props.firstOrNull { it.id == propId } ?: return@update cur
            val meshId = prop.customMeshId ?: return@update cur
            val asset = cur.importedMeshes[meshId] ?: return@update cur
            pushHistory(cur, "Pose Rig: ${asset.name}")
            val uniformScale = ((prop.scale.x + prop.scale.y + prop.scale.z) / 3f).coerceIn(0.2f, 3.0f)
            val newChar = CharacterEntity(
                id = "char_${UUID.randomUUID().toString().take(8)}",
                position = Vec3(prop.position.x, 0f, prop.position.z),
                rotationEuler = prop.rotationEuler,
                scale = uniformScale,
                bodyColor = prop.color,
                customMeshId = asset.id,
                customName = asset.name
            )
            cur.copy(
                rendererMode = RendererMode.NATIVE_GLES,
                props = cur.props.filterNot { it.id == propId },
                characters = cur.characters + newChar,
                selectedEntityId = newChar.id,
                selectedJoint = JointId.PELVIS,
                selectedPart = SelectedPart.SKEL_MODEL,
                activePoseId = null,
                skeletonDragMode = true,
                activeSkeletonJoint = null,
                sideMenu = SideMenu.NONE
            ).withHistoryMeta()
        }
    }

    fun addCharacterFromAsset(meshId: String) {
        endHistoryBatch()
        _uiState.update { cur ->
            val asset = cur.importedMeshes[meshId] ?: return@update cur
            pushHistory(cur, "Add ${asset.name}")
            val offset = cur.characters.size * 0.65f
            val newChar = CharacterEntity(
                id = "char_${UUID.randomUUID().toString().take(8)}",
                position = Vec3(offset, 0f, 0f),
                bodyColor = asset.characterTint,
                customMeshId = asset.id,
                customName = asset.name
            )
            cur.copy(
                rendererMode = RendererMode.NATIVE_GLES,
                characters = cur.characters + newChar,
                selectedEntityId = newChar.id,
                selectedJoint = JointId.PELVIS,
                selectedPart = SelectedPart.SKEL_MODEL,
                skeletonDragMode = false,
                activeSkeletonJoint = null
            ).withHistoryMeta()
        }
    }

    fun changeModel(type: CharacterType) {
        endHistoryBatch()
        _uiState.update { cur ->
            val targetId = cur.selectedCharacter?.id ?: cur.characters.firstOrNull()?.id ?: return@update cur
            pushHistory(cur, "Replace Model")
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == targetId) {
                        it.copy(
                            type = type,
                            bodyShapePresetId = null,
                            bodyMeshStyleOverride = null,
                            bodyProportionsOverride = null,
                            customMeshId = null,
                            customName = null
                        )
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun duplicateSelected() {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            when (cur.selectedPart) {
                SelectedPart.MODEL -> {
                    val src = cur.props.firstOrNull { it.id == selId } ?: return@update cur
                    pushHistory(cur, "Duplicate Prop")
                    val dup = src.copy(
                        id = "prop_${UUID.randomUUID().toString().take(8)}",
                        position = src.position + Vec3(0.4f, 0f, 0.2f)
                    )
                    cur.copy(
                        props = cur.props + dup,
                        selectedEntityId = dup.id
                    ).withHistoryMeta()
                }
                SelectedPart.SKEL_MODEL, SelectedPart.HEAD, SelectedPart.HAIR, SelectedPart.CONTROL, SelectedPart.HAND -> {
                    val src = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
                    pushHistory(cur, "Duplicate Character")
                    val dup = src.copy(
                        id = "char_${UUID.randomUUID().toString().take(8)}",
                        position = src.position + Vec3(0.55f, 0f, 0f)
                    )
                    cur.copy(
                        characters = cur.characters + dup,
                        selectedEntityId = dup.id,
                        selectedPart = SelectedPart.SKEL_MODEL,
                        selectedJoint = JointId.PELVIS
                    ).withHistoryMeta()
                }
                else -> cur
            }
        }
    }

    fun removeSelected() {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            pushHistory(cur, "Remove")
            val newChars = cur.characters.filterNot { it.id == selId }
            val newProps = cur.props.filterNot { it.id == selId }
            cur.copy(
                characters = newChars,
                props = newProps,
                selectedEntityId = null,
                selectedJoint = null,
                selectedPart = SelectedPart.NOTHING,
                sideMenu = SideMenu.NONE
            ).withHistoryMeta()
        }
    }

    fun toggleLockSelected() {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            pushHistory(cur, "Toggle Lock")
            cur.copy(
                characters = cur.characters.map { if (it.id == selId) it.copy(locked = !it.locked) else it },
                props = cur.props.map { if (it.id == selId) it.copy(locked = !it.locked) else it }
            ).withHistoryMeta()
        }
    }

    fun toggleManipulatorMode() {
        _uiState.update { cur ->
            val next = if (cur.manipulatorMode == ManipulatorMode.ROTATE) {
                ManipulatorMode.TRANSLATE
            } else {
                ManipulatorMode.ROTATE
            }
            cur.copy(manipulatorMode = next)
        }
    }

    fun applyBodyPose(poseIndex: Int) {
        val preset = PosePresets.bodyPoses.getOrNull(poseIndex) ?: return
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            pushHistory(cur, "Pose: ${preset.name}")
            cur.copy(
                selectedEntityId = ch.id,
                selectedPart = if (cur.selectedPart == SelectedPart.NOTHING || cur.selectedPart == SelectedPart.LIGHT || cur.selectedPart == SelectedPart.MODEL) {
                    SelectedPart.SKEL_MODEL
                } else {
                    cur.selectedPart
                },
                activePoseId = "preset_$poseIndex",
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        val mergedRotations = mergeRespectingLocks(
                            current = it.jointRotations,
                            target = preset.jointRotations,
                            enforce = cur.enforceJointConstraints,
                            lockedJoints = it.lockedJoints,
                            axisLocks = it.jointAxisLocks,
                            customLimits = it.customJointLimits
                        )
                        it.copy(
                            pelvisOffsetY = if (JointId.PELVIS in it.lockedJoints) it.pelvisOffsetY else preset.pelvisOffsetY,
                            jointRotations = mergedRotations
                        )
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    private fun persistStudioLibrary() {
        val ctx = appContextRef ?: return
        val cur = _uiState.value
        viewModelScope.launch {
            SceneRepository.saveStudioLibrary(
                ctx,
                StudioLibraryData(
                    savedViews = cur.savedCameraViews,
                    savedStances = cur.savedStances
                )
            )
        }
    }

    fun saveCurrentStance() {
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            val nextNumber = cur.savedStances.size + 1
            val stanceId = "saved_${UUID.randomUUID().toString().take(8)}"
            val stance = SavedStance(
                id = stanceId,
                name = "Stance $nextNumber",
                pelvisOffsetY = ch.pelvisOffsetY,
                jointRotations = ch.jointRotations.toMap()
            )
            cur.copy(
                savedStances = listOf(stance) + cur.savedStances,
                activePoseId = stanceId
            )
        }
        persistStudioLibrary()
    }

    fun applySavedStance(stanceId: String) {
        endHistoryBatch()
        _uiState.update { cur ->
            val stance = cur.savedStances.firstOrNull { it.id == stanceId } ?: return@update cur
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            pushHistory(cur, "Stance: ${stance.name}")
            cur.copy(
                selectedEntityId = ch.id,
                selectedPart = if (cur.selectedPart == SelectedPart.NOTHING || cur.selectedPart == SelectedPart.LIGHT || cur.selectedPart == SelectedPart.MODEL) {
                    SelectedPart.SKEL_MODEL
                } else {
                    cur.selectedPart
                },
                activePoseId = stance.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        val mergedRotations = mergeRespectingLocks(
                            current = it.jointRotations,
                            target = stance.jointRotations,
                            enforce = cur.enforceJointConstraints,
                            lockedJoints = it.lockedJoints,
                            axisLocks = it.jointAxisLocks,
                            customLimits = it.customJointLimits
                        )
                        it.copy(
                            pelvisOffsetY = if (JointId.PELVIS in it.lockedJoints) it.pelvisOffsetY else stance.pelvisOffsetY,
                            jointRotations = mergedRotations
                        )
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun deleteSavedStance(stanceId: String) {
        _uiState.update { cur ->
            cur.copy(
                savedStances = cur.savedStances.filterNot { it.id == stanceId },
                activePoseId = if (cur.activePoseId == stanceId) null else cur.activePoseId
            )
        }
        persistStudioLibrary()
    }

    fun applyHandPose(poseIndex: Int, left: Boolean) {
        val preset = PosePresets.handPoses.getOrNull(poseIndex) ?: return
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            pushHistory(cur, "Hand: ${preset.name}")
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        if (left) it.copy(leftHand = preset.fingerState) else it.copy(rightHand = preset.fingerState)
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun setHandFingerState(left: Boolean, fingerState: HandFingerState) {
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            val clamped = HandFingerState(
                thumbCurl = fingerState.thumbCurl.coerceIn(0f, 1f),
                indexCurl = fingerState.indexCurl.coerceIn(0f, 1f),
                middleCurl = fingerState.middleCurl.coerceIn(0f, 1f),
                ringCurl = fingerState.ringCurl.coerceIn(0f, 1f),
                pinkyCurl = fingerState.pinkyCurl.coerceIn(0f, 1f),
                spread = fingerState.spread.coerceIn(0f, 1f)
            )
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        if (left) it.copy(leftHand = clamped) else it.copy(rightHand = clamped)
                    } else it
                }
            )
        }
    }

    fun mirrorHand(fromLeft: Boolean) {
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            pushHistory(cur, "Mirror Hand")
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        if (fromLeft) it.copy(rightHand = it.leftHand) else it.copy(leftHand = it.rightHand)
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun resetHand(left: Boolean) {
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            val wristJoint = if (left) JointId.L_HAND else JointId.R_HAND
            pushHistory(cur, "Reset Hand")
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        val updatedJoints = it.jointRotations.toMutableMap().apply {
                            remove(wristJoint)
                        }
                        if (left) {
                            it.copy(leftHand = HandFingerState(), jointRotations = updatedJoints)
                        } else {
                            it.copy(rightHand = HandFingerState(), jointRotations = updatedJoints)
                        }
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun applyBodyShapePreset(presetId: String) {
        val preset = PosePresets.bodyShapePresetById(presetId) ?: return
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            pushHistory(cur, "Body Shape")
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        it.copy(
                            bodyShapePresetId = preset.id,
                            bodyMeshStyleOverride = null,
                            bodyProportionsOverride = null
                        )
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun setBodyMeshStyle(style: BodyMeshStyle) {
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            if (ch.effectiveMeshStyle == style) return@update cur
            pushHistory(cur, "Mesh: ${style.key}")
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        it.copy(bodyMeshStyleOverride = style)
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun setBodyProportions(proportions: BodyProportions) {
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            val clamped = BodyProportions(
                heightScale = proportions.heightScale.coerceIn(0.65f, 1.35f),
                shoulderWidth = proportions.shoulderWidth.coerceIn(0.65f, 1.50f),
                hipWidth = proportions.hipWidth.coerceIn(0.65f, 1.45f),
                headScale = proportions.headScale.coerceIn(0.70f, 1.55f),
                limbThickness = proportions.limbThickness.coerceIn(0.60f, 1.50f),
                chestDepth = proportions.chestDepth.coerceIn(0.65f, 1.45f)
            )
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) it.copy(bodyProportionsOverride = clamped) else it
                }
            )
        }
    }

    fun setRendererMode(mode: RendererMode) {
        _uiState.update { it.copy(rendererMode = mode) }
    }

    fun toggleRendererMode() {
        _uiState.update { cur ->
            val next = if (cur.rendererMode == RendererMode.NATIVE_GLES) {
                RendererMode.WASM_MESH
            } else {
                RendererMode.NATIVE_GLES
            }
            cur.copy(rendererMode = next)
        }
    }

    fun setBodyMorphs(morphs: BodyMorphs) {
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            val clamped = ch.bodyMorphs.copy(
                muscle = morphs.muscle.coerceIn(0f, 1f),
                weight = morphs.weight.coerceIn(0f, 1f),
                skinny = morphs.skinny.coerceIn(0f, 1f)
            )
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) it.copy(bodyMorphs = clamped) else it
                }
            )
        }
    }

    // A null part resets only regional edits. Preserve the preset and whole-body sliders.
    fun editBodyPart(targetId: String, part: BodyPart?, percent: Int, label: String) {
        val cur = _uiState.value
        val target = cur.characters.firstOrNull { it.id == targetId } ?: return
        if (target.locked || target.isCustomMainModel) return
        val morphs = if (part == null) target.bodyMorphs.copy(parts = emptyMap())
            else target.bodyMorphs.withPart(part, percent)
        if (morphs == target.bodyMorphs) return
        beginHistoryBatch(label)
        _uiState.update { state ->
            state.copy(characters = state.characters.map {
                if (it.id == targetId) it.copy(bodyMorphs = morphs) else it
            })
        }
    }

    fun setBodyPartMorphs(partMorphs: BodyPartMorphs) {
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            val clamped = partMorphs.clamped()
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) it.copy(bodyPartMorphs = clamped) else it
                }
            )
        }
    }

    fun resetBodyPartMorphs() {
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked || ch.bodyPartMorphs.isNeutral()) return@update cur
            pushHistory(cur, "Reset Body Parts")
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) it.copy(bodyPartMorphs = BodyPartMorphs()) else it
                }
            ).withHistoryMeta()
        }
    }

    fun resetBodyShape() {
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            if (ch.bodyShapePresetId == null &&
                ch.bodyMeshStyleOverride == null &&
                ch.bodyProportionsOverride == null &&
                ch.bodyMorphs == BodyMorphs() &&
                ch.bodyPartMorphs.isNeutral()
            ) {
                return@update cur
            }
            pushHistory(cur, "Reset Body Shape")
            cur.copy(
                selectedEntityId = ch.id,
                characters = cur.characters.map {
                    if (it.id == ch.id) {
                        it.copy(
                            bodyShapePresetId = null,
                            bodyMeshStyleOverride = null,
                            bodyProportionsOverride = null,
                            bodyMorphs = BodyMorphs(),
                            bodyPartMorphs = BodyPartMorphs()
                        )
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun selectHair(style: HairStyle) {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            pushHistory(cur, "Hair Style")
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(hairStyle = style) else it
                }
            ).withHistoryMeta()
        }
    }

    fun updateSelectedColor(color: RgbColor) {
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            if (cur.selectedPart == SelectedPart.MODEL) {
                cur.copy(
                    props = cur.props.map { if (it.id == selId) it.copy(color = color) else it }
                )
            } else {
                val editHair = (cur.selectedPart == SelectedPart.HEAD || cur.selectedPart == SelectedPart.HAIR) || !cur.materialEditBody
                cur.copy(
                    characters = cur.characters.map {
                        if (it.id == selId) {
                            if (editHair) it.copy(hairColor = color) else it.copy(bodyColor = color)
                        } else it
                    }
                )
            }
        }
    }

    fun updateSelectedMaterial(material: PbrMaterial) {
        val clamped = PbrMaterial(
            roughness = material.roughness.coerceIn(0.08f, 1.0f),
            metallic = material.metallic.coerceIn(0.0f, 1.0f)
        )
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            if (cur.selectedPart == SelectedPart.MODEL) {
                cur.copy(
                    props = cur.props.map { if (it.id == selId) it.copy(material = clamped) else it }
                )
            } else {
                cur.copy(
                    characters = cur.characters.map { if (it.id == selId) it.copy(material = clamped) else it }
                )
            }
        }
    }

    fun commitHistorySnapshot(label: String = "") {
        pushHistory(_uiState.value, label)
        _uiState.update { it.withHistoryMeta() }
    }

    fun setObjectPosition(pos: Vec3) {
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            if (cur.selectedPart == SelectedPart.MODEL) {
                val prop = cur.props.firstOrNull { it.id == selId } ?: return@update cur
                if (prop.locked) return@update cur
                cur.copy(props = cur.props.map { if (it.id == selId) it.copy(position = pos) else it })
            } else {
                val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
                if (ch.locked) return@update cur
                cur.copy(characters = cur.characters.map { if (it.id == selId) it.copy(position = pos) else it })
            }
        }
    }

    fun setCharacterScale(scale: Float) {
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked) return@update cur
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(scale = scale.coerceIn(0.2f, 3.0f)) else it
                }
            )
        }
    }

    fun toggleJointConstraints() {
        _uiState.update { cur ->
            cur.copy(enforceJointConstraints = !cur.enforceJointConstraints)
        }
    }

    fun toggleJointLock(jointId: JointId) {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked) return@update cur
            val locking = jointId !in ch.lockedJoints
            pushHistory(cur, if (locking) "Lock ${jointId.label}" else "Unlock ${jointId.label}")
            val nextLocks = if (locking) ch.lockedJoints + jointId else ch.lockedJoints - jointId
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(lockedJoints = nextLocks) else it
                }
            ).withHistoryMeta()
        }
    }

    fun toggleJointAxisLock(jointId: JointId, axis: Int) {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked) return@update cur
            val currentLock = ch.jointAxisLocks[jointId] ?: JointAxisLock()
            val updatedLock = currentLock.toggle(axis)
            val axisLabel = when (axis) { 0 -> "X"; 1 -> "Y"; else -> "Z" }
            pushHistory(
                cur,
                if (updatedLock.isLocked(axis)) "Lock ${jointId.label} $axisLabel" else "Unlock ${jointId.label} $axisLabel"
            )
            val nextAxisLocks = ch.jointAxisLocks.toMutableMap().apply {
                if (updatedLock.anyLocked) put(jointId, updatedLock) else remove(jointId)
            }
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(jointAxisLocks = nextAxisLocks) else it
                }
            ).withHistoryMeta()
        }
    }

    fun unlockAllJoints() {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked || (ch.lockedJoints.isEmpty() && ch.jointAxisLocks.isEmpty())) return@update cur
            pushHistory(cur, "Unlock All Joints")
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(lockedJoints = emptySet(), jointAxisLocks = emptyMap()) else it
                }
            ).withHistoryMeta()
        }
    }

    fun setCustomJointLimit(jointId: JointId, limit: JointLimit) {
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked) return@update cur
            val normalized = limit.normalized()
            val nextLimits = ch.customJointLimits.toMutableMap().apply {
                put(jointId, normalized)
            }
            val currentRot = ch.jointRotations[jointId] ?: Vec3()
            val clampedRot = normalized.clamp(currentRot)
            val nextRotations = if (clampedRot != currentRot) {
                ch.jointRotations.toMutableMap().apply { put(jointId, clampedRot) }
            } else {
                ch.jointRotations
            }
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(
                        customJointLimits = nextLimits,
                        jointRotations = nextRotations
                    ) else it
                }
            )
        }
    }

    fun resetCustomJointLimit(jointId: JointId) {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked || jointId !in ch.customJointLimits) return@update cur
            pushHistory(cur, "Reset Limit: ${jointId.label}")
            val nextLimits = ch.customJointLimits.toMutableMap().apply { remove(jointId) }
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(customJointLimits = nextLimits) else it
                }
            ).withHistoryMeta()
        }
    }

    fun resetAllCustomJointLimits() {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked || ch.customJointLimits.isEmpty()) return@update cur
            pushHistory(cur, "Reset All Limits")
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == selId) it.copy(customJointLimits = emptyMap()) else it
                }
            ).withHistoryMeta()
        }
    }

    private fun mergeRespectingLocks(
        current: Map<JointId, Vec3>,
        target: Map<JointId, Vec3>,
        enforce: Boolean,
        lockedJoints: Set<JointId>,
        axisLocks: Map<JointId, JointAxisLock>,
        customLimits: Map<JointId, JointLimit>
    ): Map<JointId, Vec3> {
        val result = HashMap<JointId, Vec3>()
        for (id in JointId.entries) {
            val prev = current[id] ?: Vec3()
            val candidate = target[id] ?: Vec3()
            val resolved = JointConstraints.applyConstraintsAndLocks(
                jointId = id,
                previousEulerDeg = prev,
                candidateEulerDeg = candidate,
                enforce = enforce,
                lockedJoints = lockedJoints,
                axisLocks = axisLocks,
                customLimits = customLimits
            )
            if (resolved.x != 0f || resolved.y != 0f || resolved.z != 0f || id in current || id in target) {
                result[id] = resolved
            }
        }
        return result
    }

    fun setJointRotation(jointId: JointId, eulerDeg: Vec3) {
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked || jointId in ch.lockedJoints) return@update cur
            val prev = ch.jointRotations[jointId] ?: Vec3()
            val resolved = JointConstraints.applyConstraintsAndLocks(
                jointId = jointId,
                previousEulerDeg = prev,
                candidateEulerDeg = eulerDeg,
                enforce = cur.enforceJointConstraints,
                lockedJoints = ch.lockedJoints,
                axisLocks = ch.jointAxisLocks,
                customLimits = ch.customJointLimits
            )
            cur.copy(
                selectedJoint = jointId,
                activePoseId = null,
                characters = cur.characters.map {
                    if (it.id == selId) {
                        val updated = it.jointRotations.toMutableMap().apply {
                            put(jointId, resolved)
                        }
                        it.copy(jointRotations = updated)
                    } else it
                }
            )
        }
    }

    fun resetJoint(jointId: JointId) {
        endHistoryBatch()
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val ch = cur.characters.firstOrNull { it.id == selId } ?: return@update cur
            if (ch.locked || jointId in ch.lockedJoints) return@update cur
            val defaultRot = if (ch.isCustomMainModel) {
                Vec3()
            } else {
                PosePresets.bodyPoses[0].jointRotations[jointId] ?: Vec3()
            }
            val prev = ch.jointRotations[jointId] ?: Vec3()
            val resolved = JointConstraints.applyConstraintsAndLocks(
                jointId = jointId,
                previousEulerDeg = prev,
                candidateEulerDeg = defaultRot,
                enforce = cur.enforceJointConstraints,
                lockedJoints = ch.lockedJoints,
                axisLocks = ch.jointAxisLocks,
                customLimits = ch.customJointLimits
            )
            if (prev == resolved) return@update cur
            pushHistory(cur, "Reset ${jointId.label}")
            cur.copy(
                activePoseId = null,
                characters = cur.characters.map {
                    if (it.id == selId) {
                        val updated = it.jointRotations.toMutableMap().apply {
                            put(jointId, resolved)
                        }
                        it.copy(jointRotations = updated)
                    } else it
                }
            ).withHistoryMeta()
        }
    }

    fun resetAllJoints() {
        val ch = _uiState.value.selectedCharacter ?: _uiState.value.characters.firstOrNull()
        if (ch != null && ch.isCustomMainModel) {
            endHistoryBatch()
            _uiState.update { cur ->
                val target = cur.characters.firstOrNull { it.id == ch.id } ?: return@update cur
                if (target.locked) return@update cur
                val mergedRotations = mergeRespectingLocks(
                    current = target.jointRotations,
                    target = emptyMap(),
                    enforce = cur.enforceJointConstraints,
                    lockedJoints = target.lockedJoints,
                    axisLocks = target.jointAxisLocks,
                    customLimits = target.customJointLimits
                )
                val nextPelvisY = if (JointId.PELVIS in target.lockedJoints) target.pelvisOffsetY else 0f
                if (target.pelvisOffsetY == nextPelvisY && target.jointRotations == mergedRotations) return@update cur
                pushHistory(cur, "Reset Pose")
                cur.copy(
                    activePoseId = null,
                    characters = cur.characters.map {
                        if (it.id == target.id) it.copy(pelvisOffsetY = nextPelvisY, jointRotations = mergedRotations) else it
                    }
                ).withHistoryMeta()
            }
        } else {
            applyBodyPose(0)
        }
    }

    fun setPropScale(scale: Vec3) {
        _uiState.update { cur ->
            val selId = cur.selectedEntityId ?: return@update cur
            val prop = cur.props.firstOrNull { it.id == selId } ?: return@update cur
            if (prop.locked) return@update cur
            cur.copy(
                props = cur.props.map {
                    if (it.id == selId) it.copy(
                        scale = Vec3(
                            scale.x.coerceIn(0.1f, 5.0f),
                            scale.y.coerceIn(0.1f, 5.0f),
                            scale.z.coerceIn(0.1f, 5.0f)
                        )
                    ) else it
                }
            )
        }
    }

    fun setBrightness(v: Float) {
        _uiState.update { it.copy(light = it.light.copy(brightness = v.coerceIn(0f, 1.5f))) }
    }

    fun setGiStrength(v: Float) {
        _uiState.update { it.copy(light = it.light.copy(giStrength = v.coerceIn(0f, 1f))) }
    }

    fun setColorTemperature(kelvin: Float) {
        _uiState.update { it.copy(light = it.light.copy(colorTemperatureK = kelvin.coerceIn(2000f, 10000f))) }
    }

    fun applyColorTempPreset(kelvin: Float) {
        val target = kelvin.coerceIn(2000f, 10000f)
        endHistoryBatch()
        _uiState.update { cur ->
            if (kotlin.math.abs(cur.light.colorTemperatureK - target) < 0.5f) return@update cur
            pushHistory(cur, "Color Temp ${target.toInt()}K")
            cur.copy(light = cur.light.copy(colorTemperatureK = target)).withHistoryMeta()
        }
    }

    fun setLightDirection(azimuthDeg: Float, elevationDeg: Float) {
        _uiState.update {
            it.copy(
                light = it.light.copy(
                    azimuthDeg = azimuthDeg.coerceIn(-180f, 180f),
                    elevationDeg = elevationDeg.coerceIn(5f, 88f)
                )
            )
        }
    }

    fun applyTimeOfDayPreset(preset: TimeOfDayPreset) {
        endHistoryBatch()
        _uiState.update { cur ->
            pushHistory(cur, "Sky: ${preset.label}")
            cur.copy(
                light = cur.light.copy(
                    timeOfDay = preset,
                    azimuthDeg = preset.azimuthDeg,
                    elevationDeg = preset.elevationDeg,
                    brightness = preset.brightness,
                    giStrength = preset.giStrength,
                    colorTemperatureK = preset.colorTempK
                ),
                showSky = true
            ).withHistoryMeta()
        }
    }

    fun toggleShadows() {
        _uiState.update { cur ->
            cur.copy(light = cur.light.copy(showShadows = !cur.light.showShadows))
        }
    }

    fun addExtraLight(type: SceneLightType = SceneLightType.POINT) {
        _uiState.update { cur ->
            if (cur.light.extraLights.size >= 4) return@update cur
            pushHistory(cur, "Add ${type.label} Light")
            val idx = cur.light.extraLights.size + 1
            val defaultPos = when (idx % 4) {
                1 -> Vec3(1.6f, 2.0f, 1.5f)
                2 -> Vec3(-1.8f, 1.8f, 1.2f)
                3 -> Vec3(0.0f, 2.4f, -1.8f)
                else -> Vec3(1.4f, 1.4f, -1.5f)
            }
            val defaultCol = when (type) {
                SceneLightType.DIRECTIONAL -> RgbColor(1.0f, 0.94f, 0.84f)
                SceneLightType.POINT -> RgbColor(0.55f, 0.80f, 1.0f)
                SceneLightType.SPOT -> RgbColor(1.0f, 0.82f, 0.56f)
            }
            val newLight = ExtraLightEntity(
                id = "light_${UUID.randomUUID().toString().take(6)}",
                name = "${type.label} $idx",
                type = type,
                position = defaultPos,
                color = defaultCol,
                intensity = if (type == SceneLightType.SPOT) 1.2f else 0.85f,
                radius = 5.5f,
                enabled = true
            )
            cur.copy(light = cur.light.copy(extraLights = cur.light.extraLights + newLight)).withHistoryMeta()
        }
    }

    fun toggleExtraLight(id: String) {
        _uiState.update { cur ->
            cur.copy(
                light = cur.light.copy(
                    extraLights = cur.light.extraLights.map {
                        if (it.id == id) it.copy(enabled = !it.enabled) else it
                    }
                )
            )
        }
    }

    fun updateExtraLightIntensity(id: String, intensity: Float) {
        _uiState.update { cur ->
            cur.copy(
                light = cur.light.copy(
                    extraLights = cur.light.extraLights.map {
                        if (it.id == id) it.copy(intensity = intensity.coerceIn(0f, 2.5f)) else it
                    }
                )
            )
        }
    }

    fun removeExtraLight(id: String) {
        _uiState.update { cur ->
            pushHistory(cur, "Remove Light")
            cur.copy(
                light = cur.light.copy(extraLights = cur.light.extraLights.filterNot { it.id == id })
            ).withHistoryMeta()
        }
    }

    fun mirrorPose() {
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            pushHistory(cur, "Mirror Pose")
            val pairs = listOf(
                JointId.L_SHOULDER to JointId.R_SHOULDER,
                JointId.L_UPPER_ARM to JointId.R_UPPER_ARM,
                JointId.L_FOREARM to JointId.R_FOREARM,
                JointId.L_HAND to JointId.R_HAND,
                JointId.L_THIGH to JointId.R_THIGH,
                JointId.L_SHIN to JointId.R_SHIN,
                JointId.L_FOOT to JointId.R_FOOT
            )
            val src = ch.jointRotations
            val mirrored = HashMap<JointId, Vec3>()
            fun flip(v: Vec3) = Vec3(v.x, -v.y, -v.z)
            listOf(JointId.PELVIS, JointId.SPINE, JointId.CHEST, JointId.NECK, JointId.HEAD).forEach { id ->
                src[id]?.let { mirrored[id] = flip(it) }
            }
            pairs.forEach { (l, r) ->
                src[l]?.let { mirrored[r] = flip(it) }
                src[r]?.let { mirrored[l] = flip(it) }
            }
            val dst = mergeRespectingLocks(
                current = src,
                target = mirrored,
                enforce = cur.enforceJointConstraints,
                lockedJoints = ch.lockedJoints,
                axisLocks = ch.jointAxisLocks,
                customLimits = ch.customJointLimits
            )
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == ch.id) it.copy(
                        jointRotations = dst,
                        leftHand = ch.rightHand,
                        rightHand = ch.leftHand
                    ) else it
                },
                activePoseId = null,
                statusMessage = "Pose mirrored"
            ).withHistoryMeta()
        }
    }

    fun snapSelectedToFloor() {
        endHistoryBatch()
        _uiState.update { cur ->
            val ch = cur.selectedCharacter ?: cur.characters.firstOrNull() ?: return@update cur
            if (ch.locked) return@update cur
            pushHistory(cur, "Ground Character")
            val customAsset = ch.customMeshId?.let { cur.importedMeshes[it] }
            val built = if (customAsset != null) {
                SkeletonBuilder.buildRiggedAssetScene(ch, customAsset, ch.id, null, SelectedPart.SKEL_MODEL)
            } else {
                SkeletonBuilder.buildCharacter(ch, cur.showSportswear, ch.id, null, SelectedPart.SKEL_MODEL)
            }
            val footOffset = 0.068f * ch.scale
            val lFootY = built.jointTransforms[JointId.L_FOOT]?.let { Math3D.transformPoint(it, Vec3()).y } ?: 0.08f
            val rFootY = built.jointTransforms[JointId.R_FOOT]?.let { Math3D.transformPoint(it, Vec3()).y } ?: 0.08f
            val minY = minOf(lFootY, rFootY) - footOffset
            val deltaY = -minY / ch.scale.coerceAtLeast(0.1f)
            cur.copy(
                characters = cur.characters.map {
                    if (it.id == ch.id) it.copy(pelvisOffsetY = (it.pelvisOffsetY + deltaY).coerceIn(-0.9f, 1.2f)) else it
                },
                statusMessage = "Grounded to floor"
            ).withHistoryMeta()
        }
    }

    fun saveCameraView() {
        _uiState.update { cur ->
            val idx = cur.savedCameraViews.size + 1
            val view = SavedCameraView(
                id = "view_${UUID.randomUUID().toString().take(6)}",
                name = "View $idx",
                camera = cur.camera
            )
            cur.copy(
                savedCameraViews = cur.savedCameraViews + view,
                statusMessage = "Saved camera ${view.name}"
            )
        }
        persistStudioLibrary()
    }

    fun applyCameraView(id: String) {
        _uiState.update { cur ->
            val view = cur.savedCameraViews.firstOrNull { it.id == id } ?: return@update cur
            cur.copy(camera = view.camera)
        }
    }

    fun deleteCameraView(id: String) {
        _uiState.update { cur ->
            cur.copy(savedCameraViews = cur.savedCameraViews.filterNot { it.id == id })
        }
        persistStudioLibrary()
    }

    fun saveScene(context: Context) {
        val cur = _uiState.value
        val appContext = context.applicationContext
        appContextRef = appContext
        viewModelScope.launch {
            val ok = SceneRepository.saveScene(
                appContext,
                PersistedSceneData(
                    characters = cur.characters,
                    props = cur.props,
                    light = cur.light,
                    camera = cur.camera,
                    savedViews = cur.savedCameraViews,
                    savedStances = cur.savedStances
                )
            )
            _uiState.update {
                it.copy(statusMessage = if (ok) "Scene saved" else "Save failed")
            }
        }
    }

    fun loadScene(context: Context) {
        val appContext = context.applicationContext
        appContextRef = appContext
        viewModelScope.launch {
            val data = SceneRepository.loadScene(appContext)
            if (data == null || data.characters.isEmpty()) {
                _uiState.update { it.copy(statusMessage = "No saved scene yet") }
                return@launch
            }
            applyLoadedSceneData(data, slotId = null, statusText = "Scene loaded")
        }
    }

    fun saveNewSceneSlot(context: Context, name: String) {
        val appContext = context.applicationContext
        appContextRef = appContext
        val cur = _uiState.value
        viewModelScope.launch {
            val meta = SceneRepository.saveSceneSlot(
                appContext,
                name = name,
                data = PersistedSceneData(
                    characters = cur.characters,
                    props = cur.props,
                    light = cur.light,
                    camera = cur.camera,
                    savedViews = cur.savedCameraViews,
                    savedStances = cur.savedStances
                )
            )
            val slots = SceneRepository.listSceneSlots(appContext)
            _uiState.update { state ->
                state.copy(
                    sceneSlots = slots,
                    activeSceneSlotId = meta?.id ?: state.activeSceneSlotId,
                    statusMessage = if (meta != null) "Saved \"${meta.name}\"" else "Save failed"
                )
            }
        }
    }

    fun overwriteSceneSlot(context: Context, slotId: String) {
        val appContext = context.applicationContext
        appContextRef = appContext
        val cur = _uiState.value
        val existingName = cur.sceneSlots.firstOrNull { it.id == slotId }?.name ?: "Scene"
        viewModelScope.launch {
            val meta = SceneRepository.saveSceneSlot(
                appContext,
                name = existingName,
                data = PersistedSceneData(
                    characters = cur.characters,
                    props = cur.props,
                    light = cur.light,
                    camera = cur.camera,
                    savedViews = cur.savedCameraViews,
                    savedStances = cur.savedStances
                ),
                existingId = slotId
            )
            val slots = SceneRepository.listSceneSlots(appContext)
            _uiState.update { state ->
                state.copy(
                    sceneSlots = slots,
                    activeSceneSlotId = meta?.id ?: state.activeSceneSlotId,
                    statusMessage = if (meta != null) "Updated \"${meta.name}\"" else "Save failed"
                )
            }
        }
    }

    fun loadSceneSlot(context: Context, slotId: String) {
        val appContext = context.applicationContext
        appContextRef = appContext
        viewModelScope.launch {
            val data = SceneRepository.loadSceneSlot(appContext, slotId)
            if (data == null) {
                _uiState.update { it.copy(statusMessage = "Scene slot missing") }
                return@launch
            }
            val label = data.slotName ?: "Scene"
            applyLoadedSceneData(data, slotId = slotId, statusText = "Loaded \"$label\"")
        }
    }

    fun renameSceneSlot(context: Context, slotId: String, newName: String) {
        val appContext = context.applicationContext
        appContextRef = appContext
        viewModelScope.launch {
            val ok = SceneRepository.renameSceneSlot(appContext, slotId, newName)
            val slots = SceneRepository.listSceneSlots(appContext)
            _uiState.update {
                it.copy(
                    sceneSlots = slots,
                    statusMessage = if (ok) "Renamed \"$newName\"" else "Rename failed"
                )
            }
        }
    }

    fun deleteSceneSlot(context: Context, slotId: String) {
        val appContext = context.applicationContext
        appContextRef = appContext
        viewModelScope.launch {
            val ok = SceneRepository.deleteSceneSlot(appContext, slotId)
            val slots = SceneRepository.listSceneSlots(appContext)
            _uiState.update { state ->
                state.copy(
                    sceneSlots = slots,
                    activeSceneSlotId = if (state.activeSceneSlotId == slotId) null else state.activeSceneSlotId,
                    statusMessage = if (ok) "Scene deleted" else "Delete failed"
                )
            }
        }
    }

    private fun applyLoadedSceneData(
        data: PersistedSceneData,
        slotId: String?,
        statusText: String
    ) {
        _uiState.update { cur ->
            pushHistory(cur, "Load Scene")
            val resolvedViews = if (data.savedViews.isNotEmpty()) data.savedViews else cur.savedCameraViews
            val resolvedStances = if (data.savedStances.isNotEmpty()) data.savedStances else cur.savedStances
            val firstChar = data.characters.firstOrNull()
            val firstProp = data.props.firstOrNull()
            cur.copy(
                rendererMode = RendererMode.NATIVE_GLES,
                characters = data.characters,
                props = data.props,
                light = data.light,
                camera = data.camera,
                savedCameraViews = resolvedViews,
                savedStances = resolvedStances,
                selectedEntityId = firstChar?.id ?: firstProp?.id,
                selectedPart = when {
                    firstChar != null -> SelectedPart.SKEL_MODEL
                    firstProp != null -> SelectedPart.MODEL
                    else -> SelectedPart.NOTHING
                },
                selectedJoint = if (firstChar != null) JointId.PELVIS else null,
                activeSceneSlotId = slotId ?: cur.activeSceneSlotId,
                activePoseId = null,
                statusMessage = statusText
            ).withHistoryMeta()
        }
    }

    fun handleCapturedPng(context: Context, bitmap: Bitmap?) {
        if (bitmap == null) {
            _uiState.update { it.copy(statusMessage = "Capture failed") }
            return
        }
        val appContext = context.applicationContext
        viewModelScope.launch {
            val savedName = SceneRepository.exportPngToGallery(appContext, bitmap)
            _uiState.update {
                it.copy(statusMessage = if (savedName != null) "Exported $savedName" else "Export failed")
            }
        }
    }

    fun clearStatusMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun setPerspectiveFov(fov: Float) {
        _uiState.update { it.copy(camera = it.camera.copy(fovDeg = fov.coerceIn(25f, 90f))) }
    }

    fun setCameraProjection(projection: CameraProjection) {
        _uiState.update { it.copy(camera = it.camera.copy(projection = projection)) }
    }

    fun setCameraDistance(distance: Float) {
        _uiState.update { it.copy(camera = it.camera.copy(distance = distance.coerceIn(1.1f, 12.0f))) }
    }

    fun resetCamera() {
        _uiState.update { it.copy(camera = CameraSettings()) }
    }

    fun frameSelected() {
        _uiState.update { cur ->
            val newTarget = when (cur.selectedPart) {
                SelectedPart.MODEL -> cur.selectedProp?.position ?: Vec3(0f, 0.9f, 0f)
                SelectedPart.SKEL_MODEL, SelectedPart.CONTROL, SelectedPart.HEAD, SelectedPart.HAIR, SelectedPart.HAND -> {
                    val ch = cur.selectedCharacter
                    val customAsset = ch?.customMeshId?.let { cur.importedMeshes[it] }
                    when {
                        ch != null && customAsset != null -> {
                            val liftY = customAsset.restingY * PoserGLRenderer.characterMainModelScale(customAsset) * ch.scale
                            ch.position + Vec3(0f, liftY, 0f)
                        }
                        ch != null -> ch.position + Vec3(0f, 0.95f * ch.scale, 0f)
                        else -> Vec3(0f, 0.95f, 0f)
                    }
                }
                else -> Vec3(0f, 0.95f, 0f)
            }
            cur.copy(camera = cur.camera.copy(target = newTarget, distance = 3.6f))
        }
    }

    fun setCameraPreset(preset: CameraPreset, projection: CameraProjection? = null) {
        val (az, el) = when (preset) {
            CameraPreset.LEFT -> -90f to 0f
            CameraPreset.RIGHT -> 90f to 0f
            CameraPreset.BOTTOM -> 0f to -89.5f
            CameraPreset.TOP -> 0f to 89.5f
            CameraPreset.FRONT -> 0f to 0f
            CameraPreset.BACK -> 180f to 0f
            CameraPreset.ISOMETRIC -> 45f to 35.264f
        }
        _uiState.update { cur ->
            cur.copy(
                camera = cur.camera.copy(
                    azimuthDeg = az,
                    elevationDeg = el,
                    projection = projection ?: cur.camera.projection,
                    activePreset = preset
                )
            )
        }
    }

    fun toggleGrid() {
        _uiState.update { it.copy(showGrid = !it.showGrid) }
    }

    fun toggleSky() {
        _uiState.update { it.copy(showSky = !it.showSky) }
    }

    fun toggleSportswear() {
        _uiState.update { it.copy(showSportswear = !it.showSportswear) }
    }

    fun setLanguage(lang: AppLanguage) {
        _uiState.update { it.copy(language = lang) }
    }

    fun orbitCamera(dx: Float, dy: Float) {
        _uiState.update { cur ->
            val az = (cur.camera.azimuthDeg - dx * 0.35f) % 360f
            val el = (cur.camera.elevationDeg + dy * 0.35f).coerceIn(-89.5f, 89.5f)
            cur.copy(camera = cur.camera.copy(azimuthDeg = az, elevationDeg = el, activePreset = null))
        }
    }

    fun zoomCamera(scaleFactor: Float) {
        _uiState.update { cur ->
            val d = (cur.camera.distance / scaleFactor).coerceIn(1.1f, 12.0f)
            cur.copy(camera = cur.camera.copy(distance = d))
        }
    }

    fun panCamera(dx: Float, dy: Float) {
        _uiState.update { cur ->
            val cam = cur.camera
            val az = cam.azimuthDeg * PI.toFloat() / 180f
            val right = Vec3(cos(az), 0f, -sin(az))
            val speed = cam.distance * 0.0012f
            val newTarget = cam.target - right * (dx * speed) + Vec3(0f, dy * speed, 0f)
            cur.copy(camera = cam.copy(target = newTarget))
        }
    }

    fun onGizmoDragStart(axis: Int) {
        gizmoHistoryCaptured = false
        _uiState.update { it.copy(activeGizmoAxis = axis) }
    }

    fun onGizmoDragEnd() {
        gizmoHistoryCaptured = false
        _uiState.update { it.copy(activeGizmoAxis = -1) }
    }

    fun onGizmoDrag(
        axis: Int,
        dx: Float,
        dy: Float,
        viewProj: FloatArray,
        viewW: Float,
        viewH: Float
    ) {
        val cur = _uiState.value
        if (cur.selectedPart == SelectedPart.LIGHT) {
            if (!gizmoHistoryCaptured) {
                pushHistory(cur, "Light Direction")
                gizmoHistoryCaptured = true
            }
            _uiState.update { s ->
                val az = (s.light.azimuthDeg + dx * 0.45f) % 360f
                val el = (s.light.elevationDeg - dy * 0.45f).coerceIn(5f, 88f)
                s.copy(
                    light = s.light.copy(azimuthDeg = az, elevationDeg = el)
                ).withHistoryMeta()
            }
            return
        }

        val selId = cur.selectedEntityId ?: return
        val isLocked = cur.selectedCharacter?.locked == true || cur.selectedProp?.locked == true
        if (isLocked) return

        if (!gizmoHistoryCaptured) {
            val gizmoLabel = when (cur.selectedPart) {
                SelectedPart.CONTROL, SelectedPart.HAND, SelectedPart.HEAD, SelectedPart.HAIR ->
                    "Joint: ${(cur.selectedJoint ?: JointId.HEAD).label}"
                else -> "Transform"
            }
            pushHistory(cur, gizmoLabel)
            gizmoHistoryCaptured = true
        }

        val useTranslate = cur.manipulatorMode == ManipulatorMode.TRANSLATE &&
            (cur.selectedPart == SelectedPart.MODEL || cur.selectedPart == SelectedPart.SKEL_MODEL)

        val axisVec = when (axis) {
            0 -> Vec3(1f, 0f, 0f)
            1 -> Vec3(0f, 1f, 0f)
            else -> Vec3(0f, 0f, 1f)
        }

        val origin = when (cur.selectedPart) {
            SelectedPart.MODEL -> cur.selectedProp?.position ?: Vec3()
            else -> {
                val ch = cur.selectedCharacter
                val customAsset = ch?.customMeshId?.let { cur.importedMeshes[it] }
                when {
                    ch != null && customAsset != null && cur.selectedPart == SelectedPart.SKEL_MODEL -> {
                        val liftY = customAsset.restingY * PoserGLRenderer.characterMainModelScale(customAsset) * ch.scale
                        ch.position + Vec3(0f, liftY, 0f)
                    }
                    ch != null && customAsset != null -> {
                        val built = SkeletonBuilder.buildRiggedAssetScene(ch, customAsset, ch.id, cur.selectedJoint, cur.selectedPart)
                        val jm = built.jointTransforms[cur.selectedJoint ?: JointId.HEAD]
                        if (jm != null) Math3D.transformPoint(jm, Vec3()) else ch.position + Vec3(0f, 0.9f, 0f)
                    }
                    ch != null -> ch.position + Vec3(0f, 0.9f, 0f)
                    else -> Vec3()
                }
            }
        }
        val p0 = Math3D.projectToScreen(origin, viewProj, viewW, viewH)
        val p1 = Math3D.projectToScreen(origin + axisVec * 0.5f, viewProj, viewW, viewH)
        val projectedDelta = if (p0 != null && p1 != null) {
            val ax = p1.first - p0.first
            val ay = p1.second - p0.second
            val len = kotlin.math.hypot(ax, ay).coerceAtLeast(1f)
            (dx * (ax / len) + dy * (ay / len))
        } else {
            dx - dy
        }

        if (useTranslate) {
            val moveAmt = projectedDelta * 0.0045f * cur.camera.distance
            val delta = axisVec * moveAmt
            _uiState.update { s ->
                when (s.selectedPart) {
                    SelectedPart.MODEL -> s.copy(
                        props = s.props.map { if (it.id == selId) it.copy(position = it.position + delta) else it }
                    ).withHistoryMeta()
                    SelectedPart.SKEL_MODEL -> s.copy(
                        characters = s.characters.map { if (it.id == selId) it.copy(position = it.position + delta) else it }
                    ).withHistoryMeta()
                    else -> s
                }
            }
        } else {
            val rotAmt = (dx - dy * 0.6f) * 0.45f
            val rotDelta = axisVec * rotAmt
            _uiState.update { s ->
                when (s.selectedPart) {
                    SelectedPart.MODEL -> s.copy(
                        props = s.props.map {
                            if (it.id == selId) it.copy(rotationEuler = it.rotationEuler + rotDelta) else it
                        }
                    ).withHistoryMeta()
                    SelectedPart.SKEL_MODEL -> s.copy(
                        characters = s.characters.map {
                            if (it.id == selId) it.copy(rotationEuler = it.rotationEuler + rotDelta) else it
                        }
                    ).withHistoryMeta()
                    SelectedPart.CONTROL, SelectedPart.HAND, SelectedPart.HEAD, SelectedPart.HAIR -> {
                        val jId = s.selectedJoint ?: JointId.HEAD
                        s.copy(
                            activePoseId = null,
                            characters = s.characters.map { ch ->
                                if (ch.id == selId && jId !in ch.lockedJoints) {
                                    val prev = ch.jointRotations[jId] ?: Vec3()
                                    val resolved = JointConstraints.applyConstraintsAndLocks(
                                        jointId = jId,
                                        previousEulerDeg = prev,
                                        candidateEulerDeg = prev + rotDelta,
                                        enforce = s.enforceJointConstraints,
                                        lockedJoints = ch.lockedJoints,
                                        axisLocks = ch.jointAxisLocks,
                                        customLimits = ch.customJointLimits
                                    )
                                    val updated = ch.jointRotations.toMutableMap().apply {
                                        put(jId, resolved)
                                    }
                                    ch.copy(jointRotations = updated)
                                } else ch
                            }
                        ).withHistoryMeta()
                    }
                    else -> s
                }
            }
        }
    }

    fun onSkeletonDragStart(entityId: String, jointId: JointId) {
        gizmoHistoryCaptured = false
        prevSkeletonTargetWorld = null
        val part = when (jointId) {
            JointId.PELVIS -> SelectedPart.SKEL_MODEL
            JointId.HEAD -> SelectedPart.HEAD
            JointId.L_HAND, JointId.R_HAND -> SelectedPart.HAND
            else -> SelectedPart.CONTROL
        }
        _uiState.update { cur ->
            cur.copy(
                selectedEntityId = entityId,
                selectedJoint = jointId,
                selectedPart = part,
                activeSkeletonJoint = jointId,
                sideMenu = SideMenu.NONE,
                handLeftSelected = when (jointId) {
                    JointId.L_HAND -> true
                    JointId.R_HAND -> false
                    else -> cur.handLeftSelected
                }
            )
        }
    }

    fun onSkeletonDrag(entityId: String, jointId: JointId, targetWorldPos: Vec3) {
        val cur = _uiState.value
        val ch = cur.characters.firstOrNull { it.id == entityId } ?: return
        if (ch.locked || jointId in ch.lockedJoints) return

        val customAsset = ch.customMeshId?.let { cur.importedMeshes[it] }
        val built = if (customAsset != null) {
            SkeletonBuilder.buildRiggedAssetScene(
                ch = ch,
                asset = customAsset,
                selectedEntityId = cur.selectedEntityId,
                selectedJoint = cur.selectedJoint,
                selectedPart = cur.selectedPart
            )
        } else {
            SkeletonBuilder.buildCharacter(
                ch = ch,
                showSportswear = cur.showSportswear,
                selectedEntityId = cur.selectedEntityId,
                selectedJoint = cur.selectedJoint,
                selectedPart = cur.selectedPart
            )
        }

        if (!gizmoHistoryCaptured) {
            pushHistory(cur, "IK Drag: ${jointId.label}")
            gizmoHistoryCaptured = true
        }

        val prevPos = prevSkeletonTargetWorld
            ?: built.skeletonHandles.firstOrNull { it.jointId == jointId }?.worldPos
            ?: targetWorldPos

        val solved = SkeletonIKSolver.solveDrag(
            ch = ch,
            built = built,
            draggedJoint = jointId,
            targetWorldPos = targetWorldPos,
            prevWorldPos = prevPos,
            enforceConstraints = cur.enforceJointConstraints
        )
        prevSkeletonTargetWorld = targetWorldPos

        _uiState.update { s ->
            s.copy(
                activePoseId = null,
                characters = s.characters.map { if (it.id == entityId) solved else it }
            ).withHistoryMeta()
        }
    }

    fun onSkeletonDragEnd() {
        gizmoHistoryCaptured = false
        prevSkeletonTargetWorld = null
        _uiState.update { it.copy(activeSkeletonJoint = null) }
    }
}
