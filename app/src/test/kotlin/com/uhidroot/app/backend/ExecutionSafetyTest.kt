package com.uhidroot.app.backend

import com.uhidroot.app.domain.model.ToolSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExecutionSafetyTest {

    @Test
    fun `validated kernel keeps user settings`() {
        val s = ToolSettings(spray = 8192, spreadCount = 8192, spreadWindowMs = 600)
        val (out, clamped) = ExecutionSafety.clamp(s, unvalidated = false)
        assertEquals(s, out)
        assertTrue(clamped.isEmpty())
    }

    @Test
    fun `unvalidated kernel clamps oversized spray`() {
        val s = ToolSettings(spray = 8192, spreadCount = 8192, spreadWindowMs = 600)
        val (out, clamped) = ExecutionSafety.clamp(s, unvalidated = true)
        assertEquals(4096, out.spray)
        assertEquals(4096, out.spreadCount)
        assertEquals(300, out.spreadWindowMs)
        assertEquals(3, clamped.size)
    }

    @Test
    fun `defaults pass through untouched on unvalidated kernel`() {
        val s = ToolSettings()
        val (out, clamped) = ExecutionSafety.clamp(s, unvalidated = true)
        assertEquals(s, out)
        assertTrue(clamped.isEmpty())
    }

    @Test
    fun `smaller values are never raised`() {
        val s = ToolSettings(spray = 1024, spreadCount = 512, spreadWindowMs = 100)
        val (out, clamped) = ExecutionSafety.clamp(s, unvalidated = true)
        assertEquals(s, out)
        assertTrue(clamped.isEmpty())
    }
}
