package com.uhidroot.app.data

import com.uhidroot.app.domain.model.ManagerCandidate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ManagerScannerTest {
    private fun candidate(
        pkg: String,
        hasKsud: Boolean = true,
        builtin: Boolean = pkg in ManagerScanner.BUILTIN,
        label: String = pkg,
    ) = ManagerCandidate(pkg, label, hasKsud, builtin)

    @Test
    fun `builtin list covers SukiSU Ultra, its PR build, and APatch`() {
        assertTrue("com.sukisu.ultra" in ManagerScanner.BUILTIN)
        assertTrue("com.sukisu.ultra.pr" in ManagerScanner.BUILTIN)
        assertTrue("me.bmax.apatch" in ManagerScanner.BUILTIN)
    }

    @Test
    fun `sort puts compatible builtins first then compatible then label order`() {
        val sorted = listOf(
            candidate("z.app", hasKsud = false, label = "Zeta"),
            candidate("me.weishu.kernelsu"),
            candidate("a.app", hasKsud = false, label = "Alpha"),
            candidate("m.app", hasKsud = true, label = "Mid"),
        ).sortedWith(ManagerScanner.sortComparator())
        assertEquals(
            listOf("me.weishu.kernelsu", "m.app", "a.app", "z.app"),
            sorted.map { it.packageName },
        )
    }
}
