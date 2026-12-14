package com.uhidroot.app.calib

import com.uhidroot.app.backend.KernelFamily
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 内置档的「内核家族断言」必须成立：v6.4 起 checkreqprot 被移除、initialized 从 +2
 * 移到 +1，档里的 selinux_initialized_off 必须与 release 的家族一致。
 *
 * 内置档只覆盖受支持的 6.6 / 6.12 / 6.18 三个家族（共 35 档）。旧内核（< 6.4）规则
 * 保留用于导入档校验，这里用合成的 5.15 release 验证跨家族档会被拒绝。
 */
class BuiltinProfileFamilyTest {

    private fun assetsDir(): File =
        listOf(File("src/main/assets"), File("app/src/main/assets")).firstOrNull { it.isDirectory }
            ?: error("找不到 assets 目录")

    private fun profiles(): List<File> =
        File(assetsDir(), "profiles").listFiles { f ->
            f.name.endsWith(".json") && f.name != "index.json"
        }!!.sortedBy { it.name }

    @Test
    fun `no builtin profile violates the kernel family rule`() {
        val files = profiles()
        assertEquals("内置档应为受支持家族的 35 档", 35, files.size)
        val bad = ArrayList<String>()
        for (f in files) {
            val release = Regex("\"release\"\\s*:\\s*\"([^\"]+)\"").find(f.readText())
                ?.groupValues?.get(1) ?: ""
            val fam = KernelFamily.of(release)
            if (fam !in KernelFamily.TEMPLATE_FAMILIES) {
                bad.add(f.name + ": unsupported family " + fam + " (" + release + ")")
            }
            val problems = WacomCalib.validate(f.readText(), udpSpray = true)
                .filter { it.contains("selinux_initialized_off must be") }
            if (problems.isNotEmpty()) bad.add(f.name + ": " + problems.joinToString("; "))
        }
        assertEquals("家族规则被违反：\n" + bad.joinToString("\n"), 0, bad.size)
    }

    @Test
    fun `family assertion rejects a cross-family profile`() {
        val src = File(assetsDir(), "profiles/g9bc34d5b0c79.json")
        assertTrue("缺少 6.6 内置档", src.isFile)
        /* 旧内核（< 6.4）要求 initialized_off=2；把 6.6 档改成 5.15 release 应被拒绝。 */
        val json = src.readText().replace("\"release\": \"6.6", "\"release\": \"5.15")
        val problems = WacomCalib.validate(json, udpSpray = true)
        assertTrue("跨家族档未被拒绝: " + problems, problems.any { it.contains("selinux_initialized_off must be") })
    }

    @Test
    fun `every builtin profile passes validation under the UDP spray`() {
        /* 内置档是按 UDP 喷射标定的（payload 固定带 CVE99491_SPRAY_UDP=1，
         * 要求 spray_len + 48 >= input_dev_size），所以判据必须用 udpSpray=true。
         * 用默认的 false 会得到一批"假失败"。 */
        val bad = ArrayList<String>()
        for (f in profiles()) {
            val problems = WacomCalib.validate(f.readText(), udpSpray = true)
            if (problems.isNotEmpty()) bad.add(f.name + ": " + problems.joinToString("; "))
        }
        assertEquals("以下内置档在 UDP 口径下仍未通过：\n" + bad.joinToString("\n"), 0, bad.size)
    }
}
