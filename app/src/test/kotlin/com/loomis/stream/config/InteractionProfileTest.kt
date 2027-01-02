package com.loomis.stream.config

import com.loomis.stream.input.ControllerButton
import com.loomis.stream.input.CustomGestureTemplate
import com.loomis.stream.input.GestureType
import com.loomis.stream.input.VrInputAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class InteractionProfileTest {
    @Test fun builtInsIncludeAllStandardKinds() {
        val list = ProfileStore.builtIns()
        assertEquals(5, list.size)
        val kinds = list.map { it.kind }.toSet()
        assertTrue(ProfileKind.GAMING in kinds)
        assertTrue(ProfileKind.PRODUCTIVITY in kinds)
        assertTrue(ProfileKind.MOVIES in kinds)
        assertTrue(ProfileKind.READING in kinds)
        assertTrue(ProfileKind.ACCESSIBILITY in kinds)
    }

    @Test fun jsonRoundTripPreservesTemplatesAndControllerMappings() {
        val base = ProfileStore.builtIns().first().copy(
            gestureTemplates = listOf(
                CustomGestureTemplate(GestureType.CUSTOM_1, "Snap Pose", floatArrayOf(0.9f, 0.8f, 0.1f, 0.1f, 0.9f), requirePalmUp = true, maxDistance = 0.25f),
            ),
        )
        val json = ProfileStore.exportJson(listOf(base), base.id)
        val res = ProfileStore.importJson(json)
        assertTrue("Expected valid round-trip, got ${res.exceptionOrNull()}", res.isSuccess)
        val bundle = res.getOrThrow()
        assertEquals(ProfileStore.SCHEMA_VERSION, bundle.schemaVersion)
        assertEquals("gaming", bundle.activeId)
        val loaded = bundle.profiles.single()
        assertEquals(UiThemePreset.CRIMSON, loaded.theme.preset)
        assertEquals(ReticleShape.CROSSHAIR, loaded.pointer.reticle)
        assertEquals(VrInputAction.TAKE_SCREENSHOT, loaded.controllerProfile.actionFor(ControllerButton.SELECT))
        assertEquals(1, loaded.gestureTemplates.size)
        assertEquals("Snap Pose", loaded.gestureTemplates[0].name)
        assertTrue(loaded.gestureTemplates[0].requirePalmUp)
    }

    @Test fun migratesV1SchemaAndRejectsCorruptJson() {
        val v1 = """{"schemaVersion":1,"activeId":"old","profiles":[{"id":"old","name":"Legacy","kind":"CUSTOM","accent":"SOLAR_AMBER","border":"GLOW"}]}"""
        val res = ProfileStore.importJson(v1)
        assertTrue(res.isSuccess)
        val bundle = res.getOrThrow()
        assertEquals(1, bundle.migratedFrom)
        assertEquals(ProfileStore.SCHEMA_VERSION, bundle.schemaVersion)
        assertEquals(UiThemePreset.SOLAR_AMBER, bundle.profiles[0].theme.preset)
        assertEquals(BorderStyle.GLOW, bundle.profiles[0].theme.borderStyle)

        val badVersion = ProfileStore.importJson("""{"schemaVersion":99,"profiles":[]}""")
        assertTrue(badVersion.isFailure)
        val badSyntax = ProfileStore.importJson("""{"schemaVersion":2,""")
        assertTrue(badSyntax.isFailure)
        val rec = ProfileStore.recommendForContext(1, pcActive = false, controllerConnected = true, avgLuma = 120f)
        assertNotNull(rec.first)
        assertEquals(ProfileKind.GAMING, rec.first)
    }
}
