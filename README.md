# 小李管理器

中文 Android 双栏文件与 APK 管理工具，包名 `com.xiaoli.manager`。开发版支持 Android 8.0 及以上，无登录、广告或付费墙。应用不申请联网权限，不上传用户文件或密钥。

## 使用

1. 点「左栏」「右栏」分别授权目录。点文件夹进入，长按文件夹管理，点文件选择操作。「更多」可新建文件、建目录、搜索当前目录和刷新。
2. 两栏都授权后，可复制文件或目录、压缩为 ZIP、解压 ZIP 或 APK 至对栏的新目录。备份恢复仅针对所选文件，不包含应用私有数据、权限或系统状态。云盘和网络目录依赖已安装且支持目录授权的系统文档提供方。向云盘复制文件时，提供方可能同步内容。
3. 文本按 UTF-8 编辑，保存 XML 时检查语法。文本上限 512 KiB，HEX 上限 64 KiB。编辑另存副本。支持 SHA-256 校验。删除经确认后直接执行，没有回收站。
4. 对有权修改的 APK 解包后，可在二进制 XML 和 ARSC 全局字符串池中检索和等长替换。替换会影响共享该字符串的所有引用。资源文件上限 16 MiB。
5. 选择 DEX，按类名筛选并导出 1 至 100 个 Smali 文件。长按源码目录可将第一层的 Smali 编译成独立 DEX。仅编译选中的类，不能用部分导出的结果直接替代原始完整 DEX。
6. 长按含 AndroidManifest.xml 的目录，重打包至对栏。点击生成的 APK，选择本机签名并验签。使用 Android Keystore 中的本机 RSA 密钥和 APK v2 签名，卸载管理器会丢失密钥。签名上限 512 MiB。重打包会改变 ZIP 布局，验签通过也不保证可安装或运行。请保留原件。

解压限制为 1 GiB、10000 条目、48 层路径，拒绝绝对路径、目录穿越及重复条目。操作出错时会尝试删除本次新建的目标。部分文档提供方可能限制重命名、删除和持久授权。

## 构建和测试

使用 JDK 17、Gradle 8.9、Android SDK 35、Build Tools 35.0.0。

```sh
gradle clean :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。测试覆盖 HEX、摘要、ZIP 路径和大小限制，及构建出的 APK 的资源解析、Smali 往返编译和临时密钥签名验签。测试密钥按次生成并删除。禁止提交签名密钥。

## 边界

当前为开发版。尚未内置 Root、Shizuku、独立网络协议客户端或可选 AI。设备端文件提供方、Android Keystore、Android 17 真机兼容性及完整安装流程仍需实测。自动化构建和测试通过后才可发布。

独立开发。使用 AOSP apksig 8.7.3（Apache 2.0）、smali / baksmali / dexlib2 2.5.2（BSD 3-Clause 等）和 ANTLR 运行库（BSD）。许可文本随包放在 `assets/licenses`。
