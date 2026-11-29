package com.uhidroot.app.backend

import com.uhidroot.app.domain.model.ToolSettings

/**
 * 未验证内核上的参数收敛。
 *
 * 现场证据（OPPO Pad 3 Pro，6.1.157-android14-11-o-…）：
 *  - 默认 4096 / 300 失败方式是**安全退出**（rc=1，"oracle miss: target slot not our skb"）；
 *  - 把 spray 提到 8192、spread 提到 600 后，设备**卡死后自动重启**。
 *
 * 也就是说：在未经真机验证的内核上，放大喷射不会更容易成功，只会把"安全失败"变成"内核崩溃"。
 * 因此这里做硬性收敛，并把收敛项回报给日志，让测试者知道参数没按他填的跑。
 */
object ExecutionSafety {

    const val UNVALIDATED_SPRAY_MAX = 4_096
    const val UNVALIDATED_SPREAD_MAX = 4_096
    const val UNVALIDATED_WINDOW_MAX = 300

    /** 返回收敛后的设置 + 被收敛的字段名（空 = 未改动）。 */
    fun clamp(settings: ToolSettings, unvalidated: Boolean): Pair<ToolSettings, List<String>> {
        if (!unvalidated) return settings to emptyList()
        val clamped = ArrayList<String>(3)
        var spray = settings.spray
        var spread = settings.spreadCount
        var window = settings.spreadWindowMs
        if (spray > UNVALIDATED_SPRAY_MAX) {
            spray = UNVALIDATED_SPRAY_MAX
            clamped.add("spray " + settings.spray + "→" + spray)
        }
        if (spread > UNVALIDATED_SPREAD_MAX) {
            spread = UNVALIDATED_SPREAD_MAX
            clamped.add("spread " + settings.spreadCount + "→" + spread)
        }
        if (window > UNVALIDATED_WINDOW_MAX) {
            window = UNVALIDATED_WINDOW_MAX
            clamped.add("window " + settings.spreadWindowMs + "→" + window)
        }
        if (clamped.isEmpty()) return settings to emptyList()
        return settings.copy(spray = spray, spreadCount = spread, spreadWindowMs = window) to clamped
    }
}
