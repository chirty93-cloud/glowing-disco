package com.example

import com.example.data.SceneRepository
import com.example.engine.MorphClearance
import com.example.engine.MorphObstacle
import com.example.engine.RenderItem
import com.example.engine.RenderMeshKey
import com.example.engine.SegmentMorph
import com.example.i18n.AppLanguage
import com.example.i18n.Localization
import com.example.model.BodyMorphs
import com.example.model.BodyPart
import com.example.model.BodyPartMorphs
import com.example.model.CharacterEntity
import com.example.model.RgbColor
import com.example.model.RendererMode
import com.example.viewmodel.PoserViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class BodyMorphTest {
    @Test fun allPartsAreLocalizedAndPersistWithLegacySliders() {
        val parts = BodyPart.entries.associateWith { it.ordinal * 23 - 100 }
        val original = BodyMorphs(.37f, .22f, .04f, parts)
        val character = CharacterEntity("test", bodyMorphs = original)
        val json = JSONObject(SceneRepository.encodeCharacter(character).toString())
        assertEquals(original, SceneRepository.decodeCharacter(json).bodyMorphs)
        val data = json.getJSONObject("morphs")
        data.put("calves", -999).put("chest", 350)
        val restored = SceneRepository.decodeCharacter(json).bodyMorphs
        assertEquals(100, restored[BodyPart.CHEST])
        assertEquals(-100, restored[BodyPart.CALVES])
        parts.keys.forEach { data.remove(it.key) }
        assertEquals(original.copy(parts = emptyMap()), SceneRepository.decodeCharacter(json).bodyMorphs)
        for (language in AppLanguage.entries) {
            assertEquals(parts.keys, Localization.forLanguage(language).morph.labels.keys)
        }
    }

    @Test fun oldRegionalSlidersShareOneDisplayedValue() {
        val ch = CharacterEntity("saved", bodyMorphs = BodyMorphs().withPart(BodyPart.CHEST, 25),
            bodyPartMorphs = BodyPartMorphs(chest = .5f, hips = -.3f))
        assertEquals(75, ch.regionalPercent(BodyPart.CHEST))
        val edited = ch.copy(bodyPartMorphs = ch.bodyPartMorphs.without(BodyPart.CHEST))
        assertEquals(25, edited.regionalPercent(BodyPart.CHEST))
        assertEquals(-30, edited.regionalPercent(BodyPart.HIPS))
    }

    @Test fun meshViewCombinesRegionalEditsWithSculptAndClampsOnlyTheResult() {
        val parts = listOf(BodyPart.CHEST, BodyPart.BREASTS, BodyPart.SHOULDERS,
            BodyPart.WAIST, BodyPart.HIPS, BodyPart.BUTTOCKS, BodyPart.THIGHS,
            BodyPart.UPPER_ARMS, BodyPart.CALVES)
        for ((channel, part) in parts.withIndex()) {
            val regional = BodyMorphs().withPart(part, -75)
            val character = CharacterEntity("test", bodyMorphs = regional)
            val expected = FloatArray(9).apply { this[channel] = -.75f }
            assertArrayEquals(expected, character.effectiveWasmBodyPartMorphs(), .0001f)
        }

        val character = CharacterEntity(
            "test",
            bodyMorphs = BodyMorphs(muscle = 1f).withPart(BodyPart.CHEST, -75)
                .withPart(BodyPart.HIPS, 100).withPart(BodyPart.WAIST, -100),
            bodyPartMorphs = BodyPartMorphs(chest = .8f)
        )
        val saved = SceneRepository.decodeCharacter(SceneRepository.encodeCharacter(character))
        val values = saved.effectiveWasmBodyPartMorphs()
        assertEquals(.6f, values[0], .0001f)
        assertEquals(1f, values[4], .0001f)
        assertEquals(-1f, values[3], .0001f)
    }

    @Test fun regionalEditsPreserveProportionsAndNeutralIsExact() {
        val character = CharacterEntity("a", bodyMorphs = BodyMorphs(muscle = .4f))
        for (part in BodyPart.entries) {
            val changed = character.bodyMorphs.withPart(part, -188)
            assertEquals(-100, changed[part])
            assertEquals(character.bodyMorphs, changed.withPart(part, 0))
            assertEquals(character.effectiveProportions, character.copy(bodyMorphs = changed).effectiveProportions)
        }
    }

    @Test fun controlsAffectOnlyTheirSegmentsAndKeepNormalsFinite() {
        val regions = mapOf(
            BodyPart.CHEST to setOf(BodyPart.CHEST, BodyPart.BREASTS, BodyPart.SHOULDERS),
            BodyPart.HIPS to setOf(BodyPart.HIPS, BodyPart.BUTTOCKS),
            BodyPart.WAIST to setOf(BodyPart.WAIST),
            BodyPart.UPPER_ARMS to setOf(BodyPart.UPPER_ARMS, BodyPart.SHOULDERS),
            BodyPart.THIGHS to setOf(BodyPart.THIGHS),
            BodyPart.CALVES to setOf(BodyPart.CALVES)
        )
        for ((region, parts) in regions) {
            assertNull(SegmentMorph.from(BodyMorphs(), region))
            for (part in BodyPart.entries) {
                fun mesh(value: Int) = SegmentMorph.from(BodyMorphs().withPart(part, value), region, 1f)?.mesh()
                if (part !in parts) {
                    assertNull(mesh(100))
                    continue
                }
                val small = mesh(-100)!!.vertices
                val large = mesh(100)!!.vertices
                assertTrue("$region/$part", small.indices.step(6).any { i ->
                    abs(small[i] - large[i]) + abs(small[i + 2] - large[i + 2]) > .01f
                })
                for (i in small.indices step 6) {
                    assertEquals(small[i + 1], large[i + 1], 0f)
                    for (v in listOf(small, large)) {
                        val normalLengthSquared = (3..5).sumOf { (v[i + it] * v[i + it]).toDouble() }
                        assertEquals(1.0, normalLengthSquared, .001)
                    }
                }
            }
        }
    }

    @Test fun projectionEditsPreserveOppositeSurfaceAndLimbEditsTaper() {
        val all = BodyMorphs(parts = BodyPart.entries.associateWith { 100 })
        val chest = SegmentMorph.from(BodyMorphs().withPart(BodyPart.BREASTS, 100), BodyPart.CHEST)!!
        assertEquals(-.45f, chest.deform(.22f, .04f, -.45f).z, 0f)
        assertTrue(chest.deform(.22f, .04f, .45f).z > .55f)
        val hips = SegmentMorph.from(all, BodyPart.HIPS)!!
        assertEquals(.45f, hips.deform(.22f, -.1f, .45f).z, 0f)
        assertTrue(hips.deform(.22f, -.1f, -.45f).z < -.55f)
        val calf = SegmentMorph.from(all, BodyPart.CALVES)!!
        assertEquals(.3f, calf.deform(.3f, -.45f, 0f).x, 0f)
        val thigh = SegmentMorph.from(all, BodyPart.THIGHS, 1f)!!
        assertTrue(thigh.deform(.4f, 0f, 0f).x > -thigh.deform(-.4f, 0f, 0f).x)
    }

    @Test fun handContactLimitsExpansionAndReleasesWhenTheHandMovesAway() {
        fun obstacle(scale: Float, z: Float, width: Float) = MorphObstacle(
            RenderItem(
                meshKey = RenderMeshKey.SCULPTED_HAND,
                modelMatrix = floatArrayOf(
                    width * scale, 0f, 0f, 0f,
                    0f, .20f * scale, 0f, 0f,
                    0f, 0f, width * scale, 0f,
                    0f, 0f, z * scale, 1f
                ),
                color = RgbColor()
            )
        )
        for (scale in listOf(.3f, 1f, 3f)) {
            val torso = obstacle(scale, 0f, .20f)
            fun contact(z: Float) = MorphClearance.forSegment(torso, listOf(torso, obstacle(scale, z, .05f)))
            val touching = contact(.12f)!!
            assertEquals(0f, touching.limit(0f, 0f, .5f, 0f, .15f), 0f)
            assertEquals(1f, touching.limit(0f, 0f, .5f, 0f, -.15f), 0f)
            assertEquals(1f, contact(.23f)!!.limit(0f, 0f, .5f, 0f, .15f), 0f)
            assertNull(contact(1f))
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun dragUndoRedoResetAndLockAreScopedToOneCharacter() {
        Dispatchers.setMain(StandardTestDispatcher())
        try {
            val vm = PoserViewModel()
            val id = vm.uiState.value.selectedCharacter!!.id
            fun original() = vm.uiState.value.characters.first { it.id == id }.bodyMorphs
            vm.setBodyMorphs(BodyMorphs(weight = .5f))
            vm.duplicateSelected()
            val duplicate = vm.uiState.value.selectedCharacter!!.id
            vm.editBodyPart(id, BodyPart.WAIST, 88, "Waist")
            assertEquals(0, original()[BodyPart.WAIST])
            vm.setRendererMode(RendererMode.WASM_MESH)
            vm.selectMeshCharacter(id)
            assertEquals(id, vm.uiState.value.selectedCharacter!!.id)
            val before = vm.uiState.value.undoCount
            for (percent in 1..70) vm.editBodyPart(id, BodyPart.WAIST, percent, "Waist")
            vm.endHistoryBatch()
            assertEquals(before + 1, vm.uiState.value.undoCount)
            assertEquals(70, original()[BodyPart.WAIST])
            assertEquals(0, vm.uiState.value.characters.first { it.id == duplicate }.bodyMorphs[BodyPart.WAIST])
            vm.undo()
            assertEquals(0, original()[BodyPart.WAIST])
            vm.redo()
            assertEquals(70, original()[BodyPart.WAIST])
            vm.editBodyPart(id, null, 0, "Reset")
            vm.endHistoryBatch()
            assertEquals(BodyMorphs(weight = .5f), original())
            vm.toggleLockSelected()
            val locked = vm.uiState.value.selectedCharacter!!
            vm.editBodyPart(locked.id, BodyPart.WAIST, 100, "Waist")
            assertEquals(locked, vm.uiState.value.selectedCharacter)
        } finally {
            Dispatchers.resetMain()
        }
    }
}
