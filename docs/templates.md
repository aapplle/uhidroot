# 标定模板与内核家族

模板按**内核家族**（`major.minor`）选择：`assets/templates/<family>.json`；
解析镜像时若命中同 build 内置档（L0）则优先用内置档，否则退到家族模板（L1）。

## 三个家族的实测结果

| 家族 | 模板 | 镜像数 | 唯一 build | 出档结果 | 关键差异 |
|---|---|---|---|---|---|
| 6.6（8 Elite / SM8750） | 内置 23 档 + `templates/6.6.json` | 213 | 23 | 213/213 | 基准；一加 13 真机跑通 |
| 6.1（8 Gen 3 / SM8650） | `templates/6.1.json` | 185 | 108 | **185/185** | `cred_req` 176、`spray_len` 1664、`selinux_initialized_off` 2 |
| 6.12（8 Elite Gen 5） | `templates/6.12.json` | 111 | 30 | **111/111** | `input_dev` 1592；`cred` 仍 184；`handle_events` 走别名 |
| 6.18（8 Elite Gen 5 后期 / 一加 16） | `templates/6.18.json` | 4 | 2 | **4/4** | 标定器自动重算 uhid 偏移（waitq 4464 / outq 4488 / worker 9200） |

镜像总数 513 / 唯一 release 143（`research/rom-coverage/release-index.tsv`）。

## 执行闸门

`KernelFamily.VALIDATED` 目前只有 `6.6`：

- 6.1 / 6.12 能出档，但**利用链未在真机验证**，默认拒绝执行（退出码 5）；
- 主界面有「允许在未验证内核上执行（测试用）」开关，打开后继续并在日志标注高风险。

真机验证通过后，把家族加进 `VALIDATED` 即可放开。

## 6.1 模板的来历

见 `docs/template-6.1.md`：用 6 个 minor 的样本做差分，确认 11 个键随 build 变（必须派生）、
94 个键不随 build 变（其中 payload 几何 `c_off_*` 与 `spray_*` 与内核无关）。