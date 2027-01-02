package com.loomis.stream.ai

import com.loomis.stream.Environment
import com.loomis.stream.RoomVisualizerMode
import com.loomis.stream.SnapFormation
import com.loomis.stream.input.GestureType
import com.loomis.stream.input.VrInputAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCommandParserTest {
    @Test fun parsesDirectVrVoiceCommands() {
        assertEquals(VrCommand.OpenApp("YouTube"), AiCommandParser.parse("Open YouTube"))
        assertEquals(VrCommand.CloseAll, AiCommandParser.parse("close all windows"))
        assertEquals(VrCommand.CloseFocused, AiCommandParser.parse("close window"))
        assertEquals(VrCommand.MoveWindow("left"), AiCommandParser.parse("move window left"))
        assertEquals(VrCommand.SetCurve(60), AiCommandParser.parse("curve 60%"))
        assertEquals(VrCommand.SetOpacity(80), AiCommandParser.parse("opacity 80%"))
        assertEquals(VrCommand.SwitchEnvironment(Environment.PHOTO_BASE + 1, "Meadow"), AiCommandParser.parse("switch environment to meadow"))
        assertEquals(VrCommand.ArrangeWindows(SnapFormation.ARC), AiCommandParser.parse("smart organize windows"))
        assertEquals(VrCommand.SaveWorkspace("Coding"), AiCommandParser.parse("save workspace Coding"))
        assertEquals(VrCommand.LoadWorkspace("Coding"), AiCommandParser.parse("load workspace Coding"))
        assertEquals(VrCommand.SetVisualizer(RoomVisualizerMode.WIREFRAME), AiCommandParser.parse("show wireframe"))
        assertEquals(VrCommand.OpenPcScreen, AiCommandParser.parse("open pc screen"))
        assertEquals(VrCommand.SwitchPcMonitor(255), AiCommandParser.parse("switch monitor"))
        assertEquals(VrCommand.ScanTextOcr, AiCommandParser.parse("read text"))
        assertEquals(VrCommand.DescribeScene, AiCommandParser.parse("what do you see"))
        assertEquals(VrCommand.Translate("hello world", "Spanish"), AiCommandParser.parse("translate hello world to Spanish"))
        assertEquals(VrCommand.SetPrivateMode(true), AiCommandParser.parse("private mode on"))
        assertEquals(VrCommand.SetAiMode(AiMode.OFFLINE), AiCommandParser.parse("offline mode"))
        assertNull(AiCommandParser.parse("Tell me a short fact about Saturn"))
    }

    @Test fun extractsActionDirectiveFromLlmReply() {
        val raw = "Switching to the forest panorama now.\nACTION: env forest"
        val (reply, cmd) = AiCommandParser.extractAction(raw)
        assertEquals("Switching to the forest panorama now.", reply)
        assertTrue(cmd is VrCommand.SwitchEnvironment)
        assertEquals(Environment.PHOTO_BASE, (cmd as VrCommand.SwitchEnvironment).kind)
    }

    @Test fun parsesInteractionAndConfirmationCommands() {
        assertEquals(VrCommand.TakeScreenshot, AiCommandParser.parse("take screenshot"))
        assertEquals(VrCommand.ToggleGameMode, AiCommandParser.parse("activate game mode"))
        assertEquals(VrCommand.SwitchProfile("gaming"), AiCommandParser.parse("switch to gaming profile"))
        assertEquals(VrCommand.MediaAction(VrInputAction.MEDIA_NEXT), AiCommandParser.parse("next track"))
        assertEquals(VrCommand.SetControllerProfile("gaming"), AiCommandParser.parse("controller profile gaming"))
        assertEquals(VrCommand.RecommendSetup, AiCommandParser.parse("recommend setup"))
        assertEquals(
            VrCommand.SetGestureAction(GestureType.FIST, VrInputAction.HOME),
            AiCommandParser.parse("gesture fist home"),
        )
        assertTrue(VrCommand.CloseAll.requiresConfirmation)
        assertTrue(VrCommand.ResetProfiles.requiresConfirmation)
        assertTrue(VrCommand.SetPrivateMode(false).requiresConfirmation)
        assertFalse(VrCommand.SetPrivateMode(true).requiresConfirmation)
        assertFalse(VrCommand.TakeScreenshot.requiresConfirmation)
    }
}
