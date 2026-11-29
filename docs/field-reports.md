# 真机现场记录

## 2026-11-29 · OnePlus 13（PJZ110，6.6.118-android15-8-g9bc34d5b0c79，已验证）

几何常量 A/B（同一 build、同一 tool、干净重启 + 沉降 ≥130 s）：

| 组 | c_off_d / c_off_fake / ih_events | 结果 |
|---|---|---|
| A（我方值） | 768 / 3002 / 0 | **成功**：`oracle hit (depth 64)` → `cred == real_cred` → `uid=0`，rc=0 |
| B（荣耀参考值） | 800 / 3000 / 40 | 两次均在 `swap 1: uid=0 gid=0` 后掉线重启 |

B 组伪造的 cred 地址以 `0x0e` 结尾（未对齐），A 组是 `0x10`（16 字节对齐）。
结论：**几何常量跨品牌不通用**，荣耀 profile 不能直接搬到 OPLUS；
`c_off_fake` 必须 2 mod 8（我们模板 3002 正是这条规则的结果，规则要保留）。

顺带更正：本机 `slide=0x1cfea00000`（≈115 GiB）属正常值，6.1 机上的 `0x2a3fe00000` 同样正常，
不是故障信号。

## 2026-11-30 · OPPO Pad 3 Pro（6.1.157-android14-11-o-gbb683b321e0c，未验证）

| 参数 | 结果 |
|---|---|
| spray 4096 / spread 300（默认） | **安全失败**：`oracle miss: target slot not our skb` → `rc=1`，不重启 |
| spray 8192 / spread 600（人工放大） | **卡死 + 自动重启** |

解读：

- 该机上静态标定正确（生成的配置档 3203 字节与本地同 build 完全一致）；
- 失败点在回收阶段（目标槽未被 skb 占住），不是偏移错；
- 放大喷射不会提高命中率，只会让失败从"安全退出"变成"内核崩溃"。

因此 1.3.5 起：未验证内核上 spray/spread/window 被硬性收敛到 4096 / 4096 / 300，
并在日志里说明（`ExecutionSafety`）。