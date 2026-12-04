package com.uhidroot.app.backend

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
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
        /* 6.12（10 个 build）与 6.18（2 个 build）都有独立模板与实测档，但
         * **利用链未在本仓的 tool 上真机跑通**（6.18 由 Yunnijian 用他们自己的
         * exp 二进制跑通；6.12 的 issue 报告未回应具体设备与 build），所以都不进
         * VALIDATED。标定正确 ≠ 利用链成立。 */
        assertFalse(KernelFamily.isValidated("6.12.69-android16-6-g5fd39602326e-ab16372235-4k"))
        assertFalse(KernelFamily.isValidated("6.18.21-android17-5-g7fcbffcad3e1-ab16353812-4k"))
        assertFalse(KernelFamily.isValidated(""))
    }

    @Test
    fun `template asset follows the family`() {
        assertEquals("templates/6.1.json", KernelFamily.templateAsset("6.1.157-android14-11-o-gbb683b321e0c"))
        assertEquals("templates/6.6.json", KernelFamily.templateAsset("6.6.118-android15-8-g9bc34d5b0c79-abogki537459655-4k"))
        /* 6.12（10 个 build，四个 minor）与 6.18（PYB110 2 个 build）都已用各自
         * 的 boot.img 独立标定出模板，不再是 6.6 的克隆。 */
        assertEquals("templates/6.12.json", KernelFamily.templateAsset("6.12.69-android16-6-g5fd39602326e-ab16372235-4k"))
        assertEquals("templates/6.18.json", KernelFamily.templateAsset("6.18.21-android17-5-g7fcbffcad3e1-ab16353812-4k"))
        assertNull(KernelFamily.templateAsset(""))
    }

    @Test
    fun `templates must not be clones of each other`() {
        /* 每个内核家族的模板必须自包含。历史上 templates/6.12.json 与 6.18.json
         * 与 6.6 逐字相同，选中即等于把 6.6 的偏移当新内核的用。 */
        fun dir(name: String) = listOf(java.io.File("src/main/assets/" + name), java.io.File("app/src/main/assets/" + name))
            .firstOrNull { it.isDirectory } ?: error("找不到 " + name)
        val files = dir("templates").listFiles { f -> f.name.endsWith(".json") }!!.sortedBy { it.name }
        assertTrue("模板文件过少: " + files.map { it.name }, files.size >= 2)
        val texts = files.associate { it.name to it.readText() }
        for (a in texts.keys) for (b in texts.keys) {
            if (a >= b) continue
            assertNotEquals("模板 $a 与 $b 完全相同（疑似复制冒充）", texts[a], texts[b])
        }
        val families = files.map { it.name.removeSuffix(".json") }.toSet()
        assertEquals("资产里的模板应与 TEMPLATE_FAMILIES 一致", KernelFamily.TEMPLATE_FAMILIES, families)
    }
}
