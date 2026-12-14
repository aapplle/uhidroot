# 标定模板与内核家族

模板按**内核家族**（`major.minor`）选择：`assets/templates/<family>.json`。
解析镜像时命中同 build 内置档（L0）优先用内置档，否则退到同家族模板（L1）。
每个配置档与模板都是 **106 个顶层键**的扁平 JSON。

## 现有模板

| 家族 | 模板 | 内置档 | SoC | 验证状态 |
|---|---|---|---|---|
| 6.6 | `templates/6.6.json` | 23 份 | SM8750（骁龙 8 Elite） | `VALIDATED`；一加 13（PJZ110）真机跑通 |
| 6.12 | `templates/6.12.json` | 10 份 | SM8850（骁龙 8 Elite Gen 5） | `VALIDATED`；有独立真机成功记录 |
| 6.18 | `templates/6.18.json` | 2 份 | 骁龙 8 Elite Gen 6（8ee6） | `VALIDATED`；有外部真机成功记录 |

合计：3 份模板、35 份内置档（23 + 10 + 2）。

`KernelFamily.VALIDATED = {6.6, 6.12, 6.18}`。执行闸门只放行这些已验证家族，
**没有「允许在未验证内核上执行」开关或任何绕过入口**。

## 没有独立模板的家族：fail-closed

`KernelFamily.TEMPLATE_FAMILIES` 只包含 `6.6` / `6.12` / `6.18`。
其他家族调用 `KernelFamily.templateAsset()` 返回 `null`；`CalibRunner` 拿到目标镜像的
release 后必须为它取到同家族独立模板，**取不到时直接失败**，不会退回 6.6 兜底模板，
也不会借用其他家族模板继续生成配置档。没有模板的家族因此不能出档，也不会被静默放行。

## 三条硬性规则（缺一不可）

1. **家族断言**：`kver < 6.4 ⇔ selinux_initialized_off == 2`（v6.4 移除 `checkreqprot`，
   `initialized` 从 +2 前移到 +1）。不满足直接判为问题档。
2. **内核相关键必须派生**：标定结束时，模板里凡未被本内核派生、又不在
   `WacomCalib.KERNEL_INDEPENDENT` 白名单里的键，一律**硬失败**并列出键名。
3. **模板与同家族内置档全键一致**：每个模板与同家族全部内置档在 106 个键上比对，
   除逐 build 字段外必须逐键一致（94 个家族键，含全部结构体偏移）；模板本身还要通过
   `WacomCalib.validate`，KCFI 值与 `KCFI_BY_FAMILY` 一致。`TemplateMatchesProfilesTest` 锁定这些约束。

逐 build 字段（不要求模板与内置档相同，由每个 build 的镜像/标定派生）：
`release`、`label`、`cred_site_low21`、`sym_*`（8 个符号地址）、`verified`。

这些规则来自真实事故：历史上曾出现模板从其他家族复制、只改了少数键，导致其余结构体偏移
仍是旧家族值；任何退回该模板的设备都会拿错偏移去写 cred。现在模板必须按家族独立标定，
并由测试锁定。
