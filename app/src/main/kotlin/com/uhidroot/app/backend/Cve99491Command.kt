package com.uhidroot.app.backend

import com.uhidroot.app.domain.model.ToolSettings

/**
 * 纯函数命令拼装：不碰 Android，可脱离设备做单元测试。
 *
 * 纪律：
 *  - 所有路径与包名都过单引号转义（[quote]），包名另有白名单校验；
 *  - 前置拷贝全部用 &&，失败即中止，绝不带着旧 tool 继续跑；
 *  - 保留 ./tool 的真实退出码并原样向上传递，不再被末尾 echo 覆盖为 0；
 *  - 安全模式在 ./tool 结束后直接退出，不拉起管理器、不等 su、不软重启。
 */
object Cve99491Command {

    const val WORK_DIR = "/data/local/tmp/cve99491"
    const val DEFAULT_MANAGER = "me.weishu.kernelsu"

    private val PACKAGE_NAME = Regex("^[A-Za-z0-9._]+$")
    private val MODES = listOf("real_cred", "tracefs", "no-tracefs")

    fun quote(value: String): String = "'" + value.replace("'", "'\\''") + "'"

    fun validPackage(value: String): Boolean = PACKAGE_NAME.matches(value)

    fun build(
        stageDir: String,
        settings: ToolSettings,
        workDir: String = WORK_DIR,
    ): String {
        val manager = settings.managerPackage?.takeIf { it.isNotBlank() } ?: DEFAULT_MANAGER
        require(validPackage(manager)) { "非法管理器包名：" + manager }
        val mode = settings.mode.takeIf { it in MODES } ?: MODES.first()
        val spray = settings.spray.coerceIn(256, 65_536)
        val spread = settings.spreadCount.coerceIn(32, 65_536)
        val window = settings.spreadWindowMs.coerceIn(8, 4_096)
        val w = quote(workDir)
        val b = quote(stageDir)

        val sb = StringBuilder(1_024)
        sb.append("mkdir -p ").append(w).append(" || { echo \"[fail] mkdir\"; exit 1; }")
        /* 上一次失败可能留下"驻留 holder"进程（abort_armed_and_park 故意让它活着占住槽位）。
         * 它映射着 <workDir>/tool，直接 cp 会得到 Text file busy (ETXTBSY)。
         * 只做 unlink（rm -f）：路径消失后 cp 会创建新 inode，驻留进程继续用旧 inode。
         * 千万不要 kill 那个驻留进程——它占着内核侧仍被引用的槽位，杀掉会踩到悬空指针（实测导致内核 panic）。 */
        sb.append("; rm -f ").append(w).append("/tool ").append(w).append("/profile.json ").append(w).append("/late-load.sh")
        /* late-load.sh 会把管理器的 libksud.so 拷成 /data/local/tmp/ksud.<pid>（5.2 MB/次）。
         * 它的 EXIT trap 理论上会删，但实测有漏（多次运行攒了 12 个 60 MB）——每次运行前兜底清一次。 */
        sb.append("; rm -f /data/local/tmp/ksud.* 2>/dev/null")
        sb.append(" && cp ").append(b).append("/tool ").append(w).append("/tool")
        sb.append(" && cp ").append(b).append("/profile.json ").append(w).append("/profile.json")
        sb.append(" && cp ").append(b).append("/late-load.sh ").append(w).append("/late-load.sh")
        sb.append(" && chmod 755 ").append(w).append("/tool ").append(w).append("/late-load.sh")
        sb.append(" && cd ").append(w).append(" && CVE99491_SPRAY_UDP=1 CVE99491_KEEP_PERMISSIVE=1")
        sb.append(" MGR_PKG=").append(quote(manager))
        if (settings.safeMode) {
            sb.append(" CVE99491_SHELL_CMD=").append(quote("id; getenforce"))
        } else {
            sb.append(" CVE99491_SHELL_CMD=").append(quote("sh " + workDir + "/late-load.sh"))
        }
        sb.append(" ./tool --mode=").append(mode).append(" --force-fire")
        sb.append(" --spray ").append(spray)
        sb.append(" --spread ").append(spread).append(' ').append(window)
        /* 绑核：默认落在最高频簇的大核（见 CpuTopology），可被参数覆盖。 */
        if (settings.cpu >= 0) sb.append(" --cpu ").append(settings.cpu.coerceIn(0, 15))
        sb.append(" --profile ./profile.json")
        sb.append("; rc=\$?; echo \"[done] tool rc=\$rc\"; ")
        /* 失败时可能留下"驻留 holder"（故意占住槽位）。它不该被杀（会踩悬空指针），
         * 但也意味着这颗 boot 不能再跑：提示用户重启。 */
        sb.append("h=''; for p in \$(pidof tool 2>/dev/null); do ")
        sb.append("[ \"\$(readlink /proc/\$p/exe 2>/dev/null)\" = \"").append(workDir).append("/tool\" ] && h=\"\$h \$p\"; done; ")
        sb.append("if [ -n \"\$h\" ]; then echo \"[warn] 驻留进程仍在(\$h)：请重启手机后再试，不要直接重试\"; fi; ")

        sb.append("if [ \"\$rc\" -ne 0 ]; then echo \"[fail] exploit exited rc=\$rc\"; exit \"\$rc\"; fi; ")
        /* 已上锁设备：guard 若没被 late-load.sh 卸掉，后续 ksud/管理器进程可能被杀。
         * 这里把它变成可见的未达成项（退出码 4），而不是安静地"完成"。 */
        sb.append("warn=0; ")
        sb.append("if [ -d /sys/module/oplus_secure_guard_new ] || [ -d /sys/module/oplus_secure_guard ]; then ")
        sb.append("echo \"[warn] oplus_secure_guard 仍在（已上锁设备上可能杀掉后续进程）\"; warn=1; ")
        sb.append("else echo \"[done] guard 已卸载\"; fi; ")

        if (settings.safeMode) {
            /* 安全模式同样可能遇到 guard 未卸掉：先把 warn 反映到退出码，再退出。 */
            sb.append("if [ \"\$warn\" -ne 0 ]; then echo \"[warn] safe mode: 完成但存在未达成项\"; exit 4; fi; ")
            sb.append("echo \"[done] safe mode: manager handover skipped\"; exit 0")
            return sb.toString()
        }

        sb.append("monkey -p ").append(quote(manager))
        sb.append(" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1")
        sb.append(" || am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p ")
        sb.append(quote(manager)).append(" >/dev/null 2>&1; ")
        sb.append("k=\$(grep -c ^kernelsu /proc/modules); ")
        sb.append("if [ \"\$k\" -eq 0 ]; then echo \"[warn] kernelsu module not loaded\"; warn=1; ")
        sb.append("else echo \"[done] kernelsu=\$k\"; fi; ")
        sb.append("n=0; while [ \$n -lt 25 ] && [ ! -x /system/bin/su ]; do sleep 1; n=\$((n+1)); done; ")
        sb.append("if [ -x /system/bin/su ]; then echo \"[done] su ready\"; ")
        sb.append("else echo \"[warn] su 未就绪：若管理器里开启了「限制 shell」(shell_su_adb_only)，可能是误报\"; warn=1; fi; ")
        if (settings.softReboot) {
            /* 软重启：ksud 路径随管理器/注入方式不同（实测 rc=126 曾被当成功打印）。
             * 顺序：动态解析 ksud → 失败回退 ctl.restart zygote → 都失败明确 [warn]。
             * 检查与调用都走 PATH 里的 su，避免"检查 /system/bin/su、调用 su"的不一致。 */
            sb.append("if command -v su >/dev/null 2>&1; then ")
            sb.append("K=''; for c in /data/adb/ksu/bin/ksud /data/adb/ksud /data/adb/ksu/ksud; do ")
            sb.append("[ -x \"\$c\" ] && { K=\"\$c\"; break; }; done; ")
            sb.append("if [ -z \"\$K\" ]; then K=\$(su -c 'command -v ksud' 2>/dev/null); fi; ")
            sb.append("sbrc=127; if [ -n \"\$K\" ]; then su -c \"\$K soft-reboot\"; sbrc=\$?; fi; ")
            sb.append("if [ \"\$sbrc\" -eq 0 ]; then echo \"[done] soft-reboot rc=0 via \$K\"; ")
            sb.append("else echo \"[warn] ksud soft-reboot failed rc=\$sbrc; fallback ctl.restart zygote\"; ")
            /* zygote 重启会带走部分服务，echo 可能来不及输出：先落"已请求"，失败再补 warn */
            sb.append("echo \"[done] soft-reboot requested via ctl.restart zygote\"; ")
            sb.append("su -c 'setprop ctl.restart zygote'; zrc=\$?; ")
            sb.append("if [ \"\$zrc\" -ne 0 ]; then echo \"[warn] ctl.restart zygote rc=\$zrc\"; warn=1; fi; fi; ")
            sb.append("else echo \"[warn] su 未就绪：若管理器里开启了「限制 shell」(shell_su_adb_only)，可能是误报\"; warn=1; fi; ")
        }
        sb.append("echo \"[done] soft-reboot requested=").append(settings.softReboot).append("\"; ")
        /* 退出码不再无条件 0：任一可达性目标未达成（模块未加载 / su 未就绪 / 软重启全失败）
         * 都以 4 退出，避免 App 显示"完成"而实际没达到效果。 */
        sb.append("if [ \"\$warn\" -ne 0 ]; then echo \"[warn] 完成但仍有未达成项（退出码=4）\"; exit 4; fi; ")
        sb.append("exit 0")
        return sb.toString()
    }
}
