package com.example.ui.components

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import android.net.Uri
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.example.model.JointId
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.engine.ImportedMeshAsset
import com.example.engine.ModelFormat
import com.example.engine.SkeletonSource
import com.example.i18n.StudioStrings
import com.example.ui.theme.StudioAmber
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCoral
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.StudioCyanContainer
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.StudioSurfaceSolid
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.PoserUiState
import java.util.Locale

@Composable
fun ImportModelPanel(
    uiState: PoserUiState,
    strings: StudioStrings,
    onImport: (List<Uri>) -> Unit,
    onExport: (Uri, Boolean) -> Unit,
    onMapBones: (String, Map<Int, JointId>) -> Unit,
    onSetAsMainModel: (String) -> Unit,
    onAddImportedProp: (String) -> Unit,
    onRemoveImportedAsset: (String) -> Unit,
    onClearError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val filePickerLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), onImport)
    val exportScene = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) onExport(it, false)
    }
    val exportPose = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) {
        if (it != null) onExport(it, true)
    }
    var mappingAsset by remember { mutableStateOf<ImportedMeshAsset?>(null) }
    mappingAsset?.let { asset ->
        BoneMappingDialog(asset, strings, { mappingAsset = null }) {
            onMapBones(asset.id, it)
            mappingAsset = null
        }
    }

    val assets = uiState.importedMeshes.values
        .sortedWith(compareByDescending<ImportedMeshAsset> { it.isBundled }.thenBy { it.name.lowercase() })
    val activeMainMeshId = (uiState.selectedCharacter ?: uiState.characters.firstOrNull())?.customMeshId

    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = modifier.testTag("import_model_panel").verticalScroll(rememberScrollState())
    ) {
        SideMenuHeader(title = strings.importFbxGlb)

        Text("GLB · glTF · FBX · OBJ · STL · 3MF · USD · USDA · USDC · USDZ · ZIP · JSON",
            style = MaterialTheme.typography.labelSmall, color = StudioCyan)
        Text(
            text = strings.supportedFormatsHint,
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary
        )

        // Primary file picker CTA
        OutlinedButton(
            onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
            enabled = !uiState.isImportingModel,
            shape = RoundedCornerShape(10.dp),
            border = BorderStroke(1.dp, StudioCyan),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = StudioCyanContainer,
                contentColor = StudioCyan
            ),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
            modifier = Modifier
                .fillMaxWidth()
                .minimumInteractiveComponentSize()
                .testTag("browse_model_file_button")
        ) {
            if (uiState.isImportingModel) {
                CircularProgressIndicator(
                    color = StudioCyan,
                    strokeWidth = 2.dp,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = strings.importingModel,
                    style = MaterialTheme.typography.labelMedium,
                    color = StudioCyan
                )
            } else {
                Icon(
                    imageVector = Icons.Filled.UploadFile,
                    contentDescription = stringResource(R.string.cd_import_model),
                    tint = StudioCyan,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = strings.browseModelFile,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = StudioCyan
                )
            }
        }

        Text(strings.exportJson, color = TextSecondary, style = MaterialTheme.typography.labelSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(onClick = { exportScene.launch("scene.json") }, modifier = Modifier.weight(1f),
                contentPadding = PaddingValues(4.dp)) { Text(strings.scenes) }
            OutlinedButton(onClick = { exportPose.launch("pose.json") }, modifier = Modifier.weight(1f),
                enabled = uiState.selectedCharacter != null, contentPadding = PaddingValues(4.dp)) { Text(strings.preset) }
        }

        // Error feedback banner
        val err = uiState.importError
        if (!err.isNullOrBlank()) {
            Surface(
                color = StudioSurfaceSolid,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, StudioCoral),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("import_error_banner")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 10.dp, top = 6.dp, bottom = 6.dp, end = 2.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ErrorOutline,
                        contentDescription = null,
                        tint = StudioCoral,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = err,
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioCoral,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(
                        onClick = onClearError,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("dismiss_import_error_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = strings.remove,
                            tint = TextSecondary,
                            modifier = Modifier.size(15.dp)
                        )
                    }
                }
            }
        }

        // Imported models list
        Text(
            text = "${strings.importedLibrary} (${assets.size})",
            style = MaterialTheme.typography.labelSmall,
            color = TextSecondary,
            modifier = Modifier.padding(top = 2.dp)
        )

        if (assets.isEmpty()) {
            Surface(
                color = StudioSurfaceSolid,
                shape = RoundedCornerShape(10.dp),
                border = BorderStroke(1.dp, StudioBorder),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("imported_models_empty")
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(14.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.ViewInAr,
                        contentDescription = null,
                        tint = TextMuted,
                        modifier = Modifier.size(26.dp)
                    )
                    Text(
                        text = strings.noImportedModels,
                        style = MaterialTheme.typography.bodySmall,
                        color = TextSecondary
                    )
                }
            }
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 260.dp)
                    .testTag("imported_models_list")
            ) {
                items(assets, key = { it.id }) { asset ->
                    ImportedAssetCard(
                        asset = asset,
                        isActiveMain = activeMainMeshId == asset.id,
                        strings = strings,
                        onMapBones = { mappingAsset = asset },
                        onSetAsMain = { onSetAsMainModel(asset.id) },
                        onPlaceProp = { onAddImportedProp(asset.id) },
                        onDelete = { onRemoveImportedAsset(asset.id) }
                    )
                }
            }
        }
    }
}

@Composable
private fun FormatPill(
    text: String,
    accent: androidx.compose.ui.graphics.Color
) {
    Box(
        modifier = Modifier
            .background(StudioSurfaceElevated, RoundedCornerShape(6.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
            color = accent
        )
    }
}

@Composable
private fun ImportedAssetCard(
    asset: ImportedMeshAsset,
    isActiveMain: Boolean,
    strings: StudioStrings,
    onMapBones: () -> Unit,
    onSetAsMain: () -> Unit,
    onPlaceProp: () -> Unit,
    onDelete: () -> Unit
) {
    val badgeColor = if (asset.format == ModelFormat.GLB) StudioCyan else StudioAmber
    Surface(
        color = if (isActiveMain) StudioCyanContainer else StudioSurfaceSolid,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (isActiveMain) StudioCyan else StudioBorder),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("imported_asset_card_${asset.id}")
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                FormatPill(text = asset.format.badge, accent = badgeColor)
                val isEmbeddedRig = asset.skeletonSource == SkeletonSource.EMBEDDED
                FormatPill(
                    text = if (isEmbeddedRig) strings.embeddedRigBadge else strings.autoRigBadge,
                    accent = if (isEmbeddedRig) StudioCyan else StudioAmber
                )
                if (asset.isBundled) {
                    FormatPill(text = strings.preparedBadge, accent = StudioCyan)
                }
                if (isActiveMain) {
                    FormatPill(text = strings.activeMainBadge, accent = StudioAmber)
                }
                Text(
                    text = asset.name,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }

            Text(
                text = "${asset.vertexCount} ${strings.verticesShort} • ${asset.triangleCount} ${strings.trisShort} • ${formatByteSize(asset.sourceSizeBytes)}",
                style = MaterialTheme.typography.labelSmall,
                color = TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )

            if (asset.sourceBones.isNotEmpty()) {
                TextButton(onClick = onMapBones, modifier = Modifier.testTag("map_bones_${asset.id}")) {
                    Text("${strings.mapBones} · ${asset.riggedSkeleton.mapping.values.distinct().size}/${JointId.entries.size}")
                }
            }

            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedButton(
                    onClick = onSetAsMain,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StudioCyan),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = StudioCyanContainer,
                        contentColor = StudioCyan
                    ),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(1.25f)
                        .height(36.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("set_main_${asset.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Person,
                        contentDescription = strings.setAsMainModel,
                        tint = StudioCyan,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = strings.setAsMainModel,
                        style = MaterialTheme.typography.labelSmall,
                        color = StudioCyan,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                OutlinedButton(
                    onClick = onPlaceProp,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, StudioBorder),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    modifier = Modifier
                        .weight(0.85f)
                        .height(36.dp)
                        .minimumInteractiveComponentSize()
                        .testTag("place_imported_${asset.id}")
                ) {
                    Icon(
                        imageVector = Icons.Filled.AddCircleOutline,
                        contentDescription = strings.placeAsProp,
                        tint = TextPrimary,
                        modifier = Modifier.size(14.dp)
                    )
                    Spacer(modifier = Modifier.width(3.dp))
                    Text(
                        text = strings.placeAsProp,
                        style = MaterialTheme.typography.labelSmall,
                        color = TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (!asset.isBundled) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("delete_imported_${asset.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.DeleteOutline,
                            contentDescription = strings.remove,
                            tint = TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun formatByteSize(bytes: Long): String {
    if (bytes < 1024L) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return String.format(Locale.US, "%.0f KB", kb)
    return String.format(Locale.US, "%.1f MB", kb / 1024.0)
}

@Composable
private fun BoneMappingDialog(
    asset: ImportedMeshAsset,
    strings: StudioStrings,
    onDismiss: () -> Unit,
    onApply: (Map<Int, JointId>) -> Unit
) {
    var mapping by remember(asset) { mutableStateOf(asset.riggedSkeleton.mapping) }
    var choosing by remember { mutableStateOf<JointId?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(choosing?.label ?: strings.mapBones) },
        text = {
            val joint = choosing
            if (joint == null) {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    items(JointId.entries) { target ->
                        val matches = mapping.filterValues { it == target }.keys
                        TextButton(onClick = { choosing = target }, modifier = Modifier.fillMaxWidth()) {
                            Text(target.label, Modifier.weight(1f))
                            Text(matches.joinToString { asset.sourceBones[it].name }.ifEmpty { "—" },
                                Modifier.weight(1f), color = TextSecondary)
                        }
                    }
                }
            } else {
                fun assign(index: Int?) {
                    val next = mapping.filterValues { it != joint }
                    mapping = if (index == null) next else next + (index to joint)
                    choosing = null
                }
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    item { TextButton(onClick = { assign(null) }) { Text("—") } }
                    items(asset.sourceBones.size) { i ->
                        TextButton(onClick = { assign(i) }) {
                            Text("#$i  ${asset.sourceBones[i].name}  ${mapping[i]?.label.orEmpty()}")
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (choosing == null) TextButton(onClick = { onApply(mapping) }) {
                Text(stringResource(android.R.string.ok))
            }
        },
        dismissButton = {
            TextButton(onClick = { if (choosing == null) onDismiss() else choosing = null }) {
                Text(stringResource(android.R.string.cancel))
            }
        }
    )
}
