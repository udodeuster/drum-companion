package com.udodeuster.drumcompanion.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioSessionStateTest {
    @Test
    fun previewAndLiveSessionCannotStartOverEachOther() {
        assertTrue(AudioSessionState().canStartPreview)
        assertFalse(AudioSessionState(isRunning = true).canStartPreview)
        assertFalse(AudioSessionState(isPaused = true).canStartPreview)
        val preview = AudioSessionState(isPreviewing = true)
        assertFalse(preview.canStartPreview)
        assertFalse(preview.canStartLive)
        assertTrue(AudioSessionState().canStartLive)
    }
}
