package com.uhidroot.app.calib

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CalibPipelineTest {

    private fun le32(value: Int): ByteArray = byteArrayOf(
        (value and 0xFF).toByte(),
        ((value ushr 8) and 0xFF).toByte(),
        ((value ushr 16) and 0xFF).toByte(),
        ((value ushr 24) and 0xFF).toByte(),
    )

    private fun literalBlock(text: String): ByteArray {
        val body = text.toByteArray()
        require(body.size < 15)
        return byteArrayOf((body.size shl 4).toByte()) + body
    }

    @Test
    fun `bare arm64 image uses the real file length`() {
        val head = ByteArray(4096)
        head[0x38] = 'A'.code.toByte()
        head[0x39] = 'R'.code.toByte()
        head[0x3A] = 'M'.code.toByte()
        head[0x3B] = 0x64
        val info = BootImage.parseHeader(head, 8L * 1024 * 1024)
        assertNotNull(info)
        assertEquals(-1, info!!.headerVersion)
        assertEquals(8 * 1024 * 1024, info.kernelSize)
        assertEquals(0L, info.kernelOffset)
    }

    @Test
    fun `init_boot header keeps zero kernel size for the friendly error`() {
        val head = ByteArray(4096)
        "ANDROID!".toByteArray().copyInto(head, 0)
        ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).putInt(8, 0)
        ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).putInt(40, 4)
        val info = BootImage.parseHeader(head, 4096)
        assertNotNull(info)
        assertEquals(0, info!!.kernelSize)
        assertEquals(4096L, info.kernelOffset)
    }

    @Test
    fun `boot v3 header points at page 4096`() {
        val head = ByteArray(4096)
        "ANDROID!".toByteArray().copyInto(head, 0)
        ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).putInt(8, 1234)
        ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN).putInt(40, 3)
        val info = BootImage.parseHeader(head, 200_000)
        assertEquals(1234, info!!.kernelSize)
        assertEquals(4096L, info.kernelOffset)
    }

    @Test
    fun `container sniffing distinguishes gzip zip and zstd`() {
        assertEquals("gzip", BootImage.containerOf(byteArrayOf(0x1F, 0x8B.toByte(), 0x08, 0, 0, 0)))
        assertEquals("zip", BootImage.containerOf(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0, 0)))
        assertEquals("zstd", BootImage.containerOf(byteArrayOf(0x28, 0xB5.toByte(), 0x2F, 0xFD.toByte(), 0, 0)))
    }

    @Test
    fun `lz4 legacy block decodes literals`() {
        val block = literalBlock("abc")
        val raw = byteArrayOf(0x02, 0x21, 0x4C, 0x18) + le32(block.size) + block + le32(0)
        assertEquals("abc", String(Lz4.legacy(raw)))
    }

    @Test
    fun `lz4 frame skips block checksums`() {
        val a = literalBlock("abc")
        val b = literalBlock("def")
        val raw = byteArrayOf(0x04, 0x22, 0x4D, 0x18, 0x70, 0x40, 0x00) +
            le32(a.size) + a + ByteArray(4) +
            le32(b.size) + b + ByteArray(4) +
            le32(0)
        assertEquals("abcdef", String(Lz4.frame(raw)))
    }

    @Test
    fun `lz4 linked block can reference the previous block`() {
        val first = literalBlock("abcd")
        val second = byteArrayOf(0x00, 0x04, 0x00)
        val raw = byteArrayOf(0x04, 0x22, 0x4D, 0x18, 0x40, 0x40, 0x00) +
            le32(first.size) + first + le32(second.size) + second + le32(0)
        assertEquals("abcdabcd", String(Lz4.frame(raw)))
    }

    @Test
    fun `independent lz4 blocks reject cross-block references`() {
        val first = literalBlock("abcd")
        val second = byteArrayOf(0x00, 0x04, 0x00)
        val raw = byteArrayOf(0x04, 0x22, 0x4D, 0x18, 0x60, 0x40, 0x00) +
            le32(first.size) + first + le32(second.size) + second + le32(0)
        val error = runCatching { Lz4.frame(raw) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `truncated lz4 blocks fail instead of returning a prefix`() {
        val truncated = byteArrayOf(0x02, 0x21, 0x4C, 0x18) + le32(1) + byteArrayOf(0xF0.toByte()) + le32(0)
        val error = runCatching { Lz4.legacy(truncated) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `lz4 frame without end mark fails`() {
        val first = literalBlock("abc")
        val raw = byteArrayOf(0x04, 0x22, 0x4D, 0x18, 0x60, 0x40, 0x00) +
            le32(first.size) + first
        val error = runCatching { Lz4.frame(raw) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `legacy lz4 rejects trailing partial block length`() {
        val block = literalBlock("abc")
        val raw = byteArrayOf(0x02, 0x21, 0x4C, 0x18) + le32(block.size) + block + le32(0) +
            byteArrayOf(1, 2)
        val error = runCatching { Lz4.legacy(raw) }.exceptionOrNull()
        assertTrue(error is IllegalArgumentException)
    }

    @Test
    fun `builtin profile passes the full payload validator with eight symbols`() {
        val builtin = File("src/main/assets/profile.json").readText()
        val json = JSONObject(builtin)
        assertEquals(8, json.keys().asSequence().count { it.startsWith("sym_") })
        assertTrue(WacomCalib.validate(builtin, udpSpray = true).isEmpty())
    }

    @Test
    fun `validator catches the missing sym_ihe_default`() {
        val json = JSONObject(File("src/main/assets/profile.json").readText())
        json.remove("sym_ihe_default")
        val problems = WacomCalib.validate(json.toString(), udpSpray = true)
        assertTrue(problems.any { it.contains("sym_ihe_default") })
    }

    @Test
    fun `validator enforces the udp spray geometry`() {
        val json = JSONObject(File("src/main/assets/profile.json").readText())
        json.put("spray_len", 1500)
        val problems = WacomCalib.validate(json.toString(), udpSpray = true)
        assertTrue(problems.any { it.contains("spray_len + 48") })
    }

    @Test
    fun `every family template passes the full payload validator`() {
        val templates = File("src/main/assets/templates")
            .listFiles { f -> f.name.endsWith(".json") }!!
            .sortedBy { it.name }
        assertTrue("模板过少: " + templates.map { it.name }, templates.size >= 2)
        for (tf in templates) {
            val problems = WacomCalib.validate(tf.readText(), udpSpray = true)
            assertTrue(tf.name + " 未通过校验: " + problems, problems.isEmpty())
        }
    }

    @Test
    fun `validator catches missing required keys`() {
        val base = JSONObject(File("src/main/assets/profile.json").readText())
        val required = listOf(
            "verified", "label", "cred_site_low21", "cred_req",
            "rq_off_curr", "rq_off_idle", "ts_off_cred", "ts_off_real_cred", "ts_off_comm",
            "uhid_input_buf_data_off", "absinfo_size", "input_handler_event_off",
            "spray_count", "spray_spread_ms", "uhid_rd_data_off",
        )
        for (key in required) {
            val json = JSONObject(base.toString()).apply { remove(key) }
            val problems = WacomCalib.validate(json.toString(), udpSpray = true)
            assertTrue("missing " + key + " not caught: " + problems, problems.any { it.contains(key) })
        }
    }

    @Test
    fun `validator rejects duplicate profile keys`() {
        val dup = "{\"format\":1,\"format\":2}"
        val problems = WacomCalib.validate(dup, udpSpray = true)
        assertTrue(problems.any { it.contains("duplicate profile key") && it.contains("format") })
    }

    @Test
    fun `build rejects duplicate template keys`() {
        val built = WacomCalib.build(
            template = "{\"format\":1,\"format\":2}",
            release = "6.6.118-test",
            pageSize = 4096,
            image = ByteArray(0),
            relativeBase = 0,
            symbols = emptyMap(),
            btf = null,
        )
        assertFalse(built.ok)
        assertTrue(built.problems.any { it.contains("duplicate key") && it.contains("format") })
    }

    @Test
    fun `validator rejects overflowing fits arithmetic`() {
        val json = JSONObject(File("src/main/assets/profile.json").readText())
        json.put("cred_uid_off", Long.MAX_VALUE)
        val problems = WacomCalib.validate(json.toString(), udpSpray = true)
        assertTrue(problems.any { it.contains("cred_uid_off") && it.contains("does not fit") })
    }

    @Test
    fun `validator bounds anchor and uhid offsets`() {
        val base = JSONObject(File("src/main/assets/profile.json").readText())
        val cOff = JSONObject(base.toString()).apply { put("c_off_fake", Long.MAX_VALUE) }
        assertTrue(WacomCalib.validate(cOff.toString(), udpSpray = true).any { it.contains("c_off_fake") })
        val uhid = JSONObject(base.toString()).apply { put("uhid_worker_off", Long.MAX_VALUE) }
        assertTrue(WacomCalib.validate(uhid.toString(), udpSpray = true).any { it.contains("uhid_worker_off") })
    }

    @Test
    fun `build fails closed when btf is missing`() {
        val template = File("src/main/assets/profile.json").readText()
        val release = JSONObject(template).getString("release")
        val built = WacomCalib.build(
            template = template,
            release = release,
            pageSize = 4096,
            image = ByteArray(0),
            relativeBase = 0,
            symbols = emptyMap(),
            btf = null,
        )
        assertFalse(built.ok)
        assertTrue(built.problems.any { it.contains("no BTF") })
    }
}
