package com.muphem.prostudyo

import com.muphem.prostudyo.ai.StudioAiEngine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StudioAiEngineTest {

    @Test
    fun defaultModelIsGemini35FlashLite() {
        assertEquals("gemini-3.5-flash-lite", StudioAiEngine.fallbackModels.first())
    }

    @Test
    fun localAiWorksOffline() {
        val lyrics = StudioAiEngine.runLocalAi("SOZ_20", "Test Parça", 92, "Cm")
        assertTrue(lyrics.contains("[00:00.00]"))
        assertTrue(lyrics.contains("92 BPM"))
    }
}
