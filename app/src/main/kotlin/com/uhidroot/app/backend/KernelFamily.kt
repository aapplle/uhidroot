package com.uhidroot.app.backend

/**
 * 内核家族（major.minor）与"已验证"范围。
 *
 * 配置档里的 45 个继承键里，有 4 个随内核家族变（selinux_* ×2、kcfi ×2）、
 * 19 个几何键的约束随 input_dev/cred 大小变，所以模板必须按家族选，不能一律用 6.6。
 */
object KernelFamily {

    /** "6.1.157-android14-…" → "6.1"；无法解析时返回 null。 */
    fun of(release: String): String? {
        if (release.isBlank()) return null
        val ver = release.substringBefore('-')
        val parts = ver.split('.')
        if (parts.size < 2) return null
        if (parts[0].toIntOrNull() == null || parts[1].toIntOrNull() == null) return null
        return parts[0] + "." + parts[1]
    }

    /** 模板资产名：templates/<family>.json */
    fun templateAsset(release: String): String? = of(release)?.let { "templates/" + it + ".json" }

    /**
     * 已在真机上跑通的内核家族。
     *
     * 6.1（8 Gen 3）与 6.12（8 Elite Gen 5）都已经做到"能出档"
     * （185/185、111/111 ok=true），但利用链未在对应真机上验证，因此不在此集合 —— 执行会被拒绝，
     * 测试者可用「允许在未验证内核上执行」开关显式放行。
     */
    val VALIDATED: Set<String> = setOf("6.6")

    fun isValidated(release: String): Boolean = of(release)?.let { it in VALIDATED } ?: false
}
