# uhidroot native payload (tool)

本目录是 App 内置可执行文件 `app/src/main/assets/tool` 的**完整源码**。
APK 分发的二进制与本目录源码一一对应（GPL-2.0，见仓库根 LICENSE）。
工具仅支持 `real_cred` 模式（默认且唯一的模式）。

## 构建

需要 Android NDK（已在 NDK r29 验证）与 GNU make。NDK 路径可用
`ANDROID_NDK_HOME` 环境变量提供，或通过 `NDK=` 显式指定：

```sh
make tool NDK=/path/to/android-ndk
make clean && make tool
cp build/tool ../../app/src/main/assets/tool
chmod 755 ../../app/src/main/assets/tool
```

产物为 **动态链接 PIE 可执行文件**：aarch64、bionic libc，动态链接器为
`/system/bin/linker64`（不是静态二进制）。`make probe` 可单独构建诊断
probe，`make clean` 清理 `build/`。

## 重建验证与发布检查

- 构建不写入 `__DATE__` / `__TIME__`，同环境（同源码、同 NDK、同参数）
  重复执行 `make clean && make tool` 应得到相同的 `sha256sum build/tool`；
- 默认不带 `-g`，并使用 `-ffile-prefix-map` / `-fmacro-prefix-map` 重写
  构建路径，二进制中不得出现构建机绝对路径。构建后在仓库根执行
  `sh scripts/check-asset-paths.sh app/src/main/assets/tool`，或用
  `strings` 检查构建机主目录前缀；
- 交叉校验：从本目录重新构建的 `build/tool` 应与 `app/src/main/assets/tool`
  逐字节相同（`sha256sum` 一致）。
