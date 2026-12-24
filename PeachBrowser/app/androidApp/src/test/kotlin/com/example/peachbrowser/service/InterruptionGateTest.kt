package com.example.peachbrowser.service

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class InterruptionGateTest {
    private val gate = InterruptionGate()

    @Test fun overlappingStatusAndCallResumeOnceAfterBothStop() {
        assertEquals("interrupt", gate.observe("music", true, true, false, true, 2))
        assertNull(gate.observe("music", false, true, true, false, 1))
        assertNull(gate.finish("music", busy = true))
        assertEquals("resume", gate.finish("music", busy = false))
        assertNull(gate.finish("music", busy = false))
    }

    @Test fun callCanInterruptInForegroundButOwnerChangeCancels() {
        assertEquals("interrupt", gate.observe("music", true, false, true, false, 1))
        assertEquals("cancel", gate.finish("other", busy = false))
        assertNull(gate.finish("music", busy = false))
    }

    @Test fun idleAndUnchangedStreamsNeverArmResume() {
        assertNull(gate.observe("music", false, true, true, true, 2))
        assertNull(gate.observe("music", true, true, false, false, 1))
        assertNull(gate.observe(null, true, true, true, true, 2))
        assertNull(gate.finish("music", busy = false))
    }

    @Test fun singleReplacementTrackRequiresEvidenceOfAPagePause() {
        assertEquals("interruptIfPaused", gate.observe("music", true, true, false, true, 1))
        assertEquals("cancel", gate.finish(null, busy = false))
        assertNull(gate.finish("music", busy = false))
    }
}
