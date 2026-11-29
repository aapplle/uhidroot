package com.uhidroot.app.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KernelFamilyTest {

    @Test
    fun `parses major minor from release`() {
        assertEquals("6.6", KernelFamily.of("6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k"))
        assertEquals("6.1", KernelFamily.of("6.1.157-android14-11-o-gbb683b321e0c"))
        assertEquals("6.12", KernelFamily.of("6.12.69-android16-6-g5fd39602326e-ab16372235-4k"))
    }

    @Test
    fun `rejects malformed or empty releases`() {
        assertNull(KernelFamily.of(""))
        assertNull(KernelFamily.of("unknown"))
        assertNull(KernelFamily.of("6-x"))
    }

    @Test
    fun `only 6_6 is treated as validated`() {
        assertTrue(KernelFamily.isValidated("6.6.30-android15-8-gc6f5283046c6-ab12364222-4k"))
        assertFalse(KernelFamily.isValidated("6.1.157-android14-11-o-gbb683b321e0c"))
        assertFalse(KernelFamily.isValidated("6.12.69-android16-6-g5fd39602326e-ab16372235-4k"))
        assertFalse(KernelFamily.isValidated(""))
    }

    @Test
    fun `template asset follows the family`() {
        assertEquals("templates/6.1.json", KernelFamily.templateAsset("6.1.157-android14-11-o-gbb683b321e0c"))
        assertEquals("templates/6.6.json", KernelFamily.templateAsset("6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k"))
        assertEquals("templates/6.12.json", KernelFamily.templateAsset("6.12.69-android16-6-g5fd39602326e-ab16372235-4k"))
        assertEquals("templates/6.18.json", KernelFamily.templateAsset("6.18.21-android17-5-g7fcbffcad3e1-ab16353812-4k"))
        assertNull(KernelFamily.templateAsset(""))
    }
}
