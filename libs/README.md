# 离线依赖

- [Shizuku API](https://github.com/RikkaApps/Shizuku-API) 13.1.5，Maven Central 上的 `dev.rikka.shizuku` 模块 api、provider、aidl、shared。使用原始 AAR 的 classes.jar，清单中显式合并 provider 模块所需的权限和元数据。MIT 许可见 APK 内 Shizuku-LICENSE.txt。
- AndroidX Annotation 1.3.0，`androidx.annotation:annotation:1.3.0`，来自 Google Maven 的阿里云镜像。Apache 2.0 许可见 APK 内 AndroidX-LICENSE.txt。

- [LibADB Android BC](https://github.com/osservatorionessuno/libadb-android-bc/tree/b6c301dab4b83ae5892a7e68fdb96b6554e046a8) 的 GitHub 源码压缩包，选择 Apache-2.0，保留 BSD 和 MIT 声明。仅编译 libadb 主库，构建时应用 libadb-metro.patch，要求 TLS、限制套接字超时、移除对端日志、避免复用旧密钥。许可见 APK 内 LibADB-LICENSE.txt。
- [Bouncy Castle](https://www.bouncycastle.org/) 1.84，取自 Maven Central 的 org.bouncycastle 发行包 bcprov、bcpkix、bctls 和 bcutil（jdk15to18），已核对上游 SHA-256。许可见 APK 内 BouncyCastle-LICENSE.txt。

构建时用 SHA256SUMS 校验原始文件。内置无线调试无需安装其他应用，备用 Shizuku 管理器需用户自行安装。
