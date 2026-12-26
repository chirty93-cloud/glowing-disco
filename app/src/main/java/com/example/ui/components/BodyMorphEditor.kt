package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.i18n.StudioStrings
import com.example.model.BodyPart
import com.example.ui.theme.StudioBorder
import com.example.ui.theme.StudioCyan
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.viewmodel.PoserUiState
import kotlin.math.roundToInt

@Composable
internal fun BodyMorphEditor(
    state: PoserUiState,
    strings: StudioStrings,
    onEdit: (String, BodyPart?, Int, String) -> Unit,
    onEnd: () -> Unit
) {
    val text = strings.morph
    val selected = state.selectedCharacter?.takeUnless { it.locked || it.isCustomMainModel }
    var targetId by rememberSaveable { mutableStateOf(selected?.id) }
    val target = state.characters.find { it.id == targetId && !it.locked && !it.isCustomMainModel }
    var editing by rememberSaveable(targetId) { mutableStateOf<BodyPart?>(null) }
    DisposableEffect(target?.id) { onDispose { onEnd() } }

    Text(
        if (target == null) text.unavailable else
            "${text.lockedTo} ${target.displayName(strings)} #${state.characters.indexOf(target) + 1}",
        color = StudioCyan, style = MaterialTheme.typography.labelMedium
    )
    if (selected != null && selected.id != targetId) {
        OutlinedButton(
            onClick = {
                onEnd()
                targetId = selected.id
            },
            modifier = Modifier.fillMaxWidth().testTag("morph_lock_selected")
        ) { Text(text.lockSelected) }
    }
    if (target == null) return

    Column(
        Modifier.fillMaxWidth().heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(text.help, color = TextSecondary, style = MaterialTheme.typography.bodySmall)
        for (part in BodyPart.entries) {
            val label = text.labels.getValue(part)
            val value = target.bodyMorphs[part]
            val amount = if (value > 0) "+$value%" else "$value%"
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), color = TextPrimary, style = MaterialTheme.typography.labelLarge)
                TextButton(
                    onClick = {
                        onEnd()
                        editing = part
                    },
                    modifier = Modifier.testTag("morph_value_${part.key}")
                ) { Text(amount, color = StudioCyan) }
            }
            Slider(
                value = value.toFloat(),
                valueRange = -100f..100f,
                onValueChange = { onEdit(target.id, part, it.roundToInt(), label) },
                onValueChangeFinished = onEnd,
                colors = SliderDefaults.colors(
                    thumbColor = StudioCyan, activeTrackColor = StudioCyan, inactiveTrackColor = StudioBorder
                ),
                modifier = Modifier.testTag("slider_morph_${part.key}").semantics {
                    contentDescription = label
                    stateDescription = amount
                }
            )
        }
        OutlinedButton(
            onClick = {
                onEdit(target.id, null, 0, text.reset)
                onEnd()
            },
            enabled = target.bodyMorphs.parts.isNotEmpty(),
            modifier = Modifier.fillMaxWidth().testTag("morph_reset")
        ) { Text(text.reset) }
    }

    val part = editing ?: return
    val label = text.labels.getValue(part)
    var input by rememberSaveable(target.id, part) { mutableStateOf(target.bodyMorphs[part].toString()) }
    val percent = input.toIntOrNull()?.takeIf { it in -100..100 }
    AlertDialog(
        onDismissRequest = { editing = null },
        title = { Text(label) },
        text = {
            OutlinedTextField(
                value = input,
                onValueChange = { if (it.matches(Regex("[+-]?[0-9]{0,3}"))) input = it },
                label = { Text("−100% … +100%") },
                isError = input.toIntOrNull() != null && percent == null,
                leadingIcon = {
                    // Some Android numeric keyboards omit the minus key.
                    TextButton(onClick = {
                        input = if (input.startsWith("-")) input.drop(1) else "-" + input.removePrefix("+")
                    }) { Text("±") }
                },
                suffix = { Text("%") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.testTag("morph_percent_input")
            )
        },
        confirmButton = {
            TextButton(
                enabled = percent != null,
                onClick = {
                    onEdit(target.id, part, percent ?: return@TextButton, label)
                    onEnd()
                    editing = null
                }
            ) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = {
            TextButton(onClick = { editing = null }) { Text(stringResource(android.R.string.cancel)) }
        }
    )
}
