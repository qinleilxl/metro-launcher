# 从源码构建

项目使用 Kotlin、Android 原生 View 和 Canvas。构建脚本直接调用 Android SDK 和 Kotlin CLI。仓库包含[离线依赖和校验值](../libs/README.md)。

在 macOS 上准备 JDK 21、Kotlin CLI 2.x（发布构建使用 2.4.0）、Android SDK Platform 35、Build Tools 35.0.0，以及 Python 3、Bash、OpenSSL、zip、unzip、patch 和 shasum。按本机安装位置调整环境变量。

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export KOTLIN_HOME="/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc"

./test.sh
./build.sh
```

输出为 `build/Metro-Launcher.apk`，包名为 `com.metrostart.launcher`。首次构建会在 `.local-signing/` 创建本地签名。请保管好该目录，不要提交到版本库。自签名 APK 无法直接覆盖安装本仓库的发布版，建议使用独立模拟器测试。

维护者构建覆盖安装测试包时，使用 `./build.sh --test 0.3.170 177`，后两个参数分别是测试版本号和 Android versionCode。每次发包请递增版本号和 versionCode。脚本从 `SIGN_DIR` 指定的目录（默认 `../signing`）读取现有签名，打包前后校验正式版证书指纹。密钥缺失或证书不符时会停止。输出为 `build/Metro-Launcher-0.3.170-test.apk` 和相同内容的 `build/Metro-Launcher.apk`，不修改源码中的正式版本号。后续正式版如需覆盖测试版，versionCode 也要高于测试版。

校验下载的发布版时，把 APK 和同名的 `.sha256` 文件放在一起，在该目录运行 `shasum -a 256 -c Metro-Launcher-0.3.171.apk.sha256`。

## 维护语言包

简体中文使用源码中的文案，英语随 APK 打包在 [metro-en.json](../app/src/main/assets/metro-en.json)。其他六种语言放在 [language-packs](../language-packs/) 目录，按需下载。默认只自动更新正在使用的已安装语言包。新增文案请使用 `tr("中文模板 {0}", value)`，在各语言包补齐对应条目并保留参数编号。`./test.sh` 会离线核对覆盖范围、参数、文件摘要和下载处理。

发布过的文件需保留原始字节。更新外部语言包时，把上一版摘要保存在 `PackSource.kt`，让 `version` 继续识别旧包，再递增 `LATEST`。运行 `python3 tools/language_packs.py --write` 更新摘要并重新测试。确认功能可用后，只将六个外部 JSON 文件作为 `languages-vN` 的 GitHub 预发布附件上传，保留现有 APK 的 Latest 标记。内置英语无需上传。
