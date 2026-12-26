# Metro Launcher 0.3.75

受 Windows Phone 8.1 和 Windows 10 Mobile 启发的 Android 桌面。把常用应用、通知和小组件排在一张可滚动的磁贴网格上。支持 Android 8.0 及以上，无需 Root 或刷机。

[**下载 0.3.75 APK**](https://github.com/qinleilxl/metro-launcher/releases/download/v0.3.75/Metro-Launcher-0.3.75.apk) · [SHA-256](https://github.com/qinleilxl/metro-launcher/releases/download/v0.3.75/Metro-Launcher-0.3.75.apk.sha256) · [本次更新](https://github.com/qinleilxl/metro-launcher/releases/tag/v0.3.75) · [全部版本](https://github.com/qinleilxl/metro-launcher/releases) · [厂商设置与使用指南](docs/guide.md)

## 0.3.75 · 多选时保留「最近添加」

- **[应用列表](docs/guide.md#应用列表)**　长按「最近添加」里的应用，点「选择」后，分组、顺序和展开状态都会保留。可以接着勾选旁边的应用。
- **跨分组选择**　同一应用在「最近添加」和「所有应用」中同步勾选，只计一次。多选时输入关键词可以继续查找，清空后回到原分组，已选应用仍会保留。

## 0.3.73 · 自动布局与壁纸取景

- **[自动布局](docs/guide.md#自动布局)**　长按桌面磁贴，点「自动布局」预览全部已固定的磁贴。点「换一换」试试其他排列，或从六套模板里自己选。点「应用布局」后可以一键撤销。
- **[壁纸取景](docs/guide.md#壁纸取景)**　选图后直接在桌面上拖动、缩放，随时开关磁贴预览。已设置的壁纸也可以重新取景。
- **[语言包 v5](https://github.com/qinleilxl/metro-launcher/releases/tag/languages-v5)**　桌面设置里的「使用指南」新增这两项操作说明。内置英语和六种可下载语言同步更新。

## 0.3.69 · 改善应用启动时的壁纸显示

- **从磁贴打开应用**　修复磁贴退场时自选壁纸跟着消失、短暂露出黑色或白色底色的问题。独立文件夹仍使用纯色背景。
- **[上滑回桌面时看到原壁纸](docs/guide.md#上滑回桌面时短暂看到原壁纸)**　部分设备在系统手势动画中仍会显示系统主屏幕壁纸。使用指南补充了三星 Galaxy 的排查步骤和减小切换色差的方法。Metro 不会更改系统或锁屏壁纸。

## 0.3.68 · Shizuku 一键设为默认桌面

- **[努比亚、中兴和红魔](docs/guide.md#用-shizuku-设置默认桌面)**　若默认应用列表只有系统桌面，打开「桌面设置 → 默认桌面」，点「Shizuku 一键设为默认桌面」。其他品牌在尝试系统选择后仍未设为默认，或已连接 Shizuku 时，也可使用这个入口。
- **只更改当前用户的桌面**　保留系统桌面，不更改导航方式。操作后会核对系统的默认桌面和主页键目标。部分系统可能拒绝或重置选择，请再按主页键或上滑验证。
- **语言包**　新增引导已翻译为全部支持的语言。已安装的旧语言包仍可使用，也可更新到 [v4](https://github.com/qinleilxl/metro-launcher/releases/tag/languages-v4)。

## 0.3.67 · 通知与播放控制、折叠屏和手势

- **[通知与播放控制](docs/guide.md#恢复与权限)**　通知使用权已开启但服务断连时，桌面会分阶段重连，锁屏或离开桌面时暂停。部分播放器只在通知中提供媒体会话，现在对应磁贴也能显示播放控制。
- **[折叠屏](docs/guide.md#平板布局)**　从外屏切到内屏时，桌面会按内屏可用空间重新排布，修复展开后磁贴放大、需要重启桌面的问题。
- **兼容手势与三键导航**　修复解锁后边缘手势偶尔失效的问题。改进小米设备上的 Shizuku 授权流程，试用隐藏三键时，返回桌面或折叠屏幕会保留原来的确认倒计时。其他应用中的三键显示仍取决于系统。

## 0.3.63 · 文件夹、图标包和多语言

- **文件夹**　默认在独立页面打开，长按成员可编辑和拖动排序。想在桌面直接展开 1×1 小磁贴，可开启「桌面设置 → 固定与整理 → 在桌面展开文件夹」。
- **[第三方图标包](docs/guide.md#第三方图标包)**　在「桌面设置 → Metro 图标库 → 图标包」预览和应用，也能单独换图标。应用列表可同步磁贴的分层图标背景、自选颜色和图片。
- **编辑和滚动**　编辑时滑过其他磁贴可滚动桌面。按住约 0.22 秒切换选中项，手指接着移动就能拖动。隐藏状态栏后，首排磁贴会向上利用这部分空间。
- **按压反馈**　磁贴和 Android 小组件会向触点倾斜。编辑时其他磁贴轻轻漂浮，退出时平滑归位。应用列表的长按菜单会随深浅主题切换黑白配色。
- **语言 / Language**　简体中文和英语内置。繁体中文、意大利语、法语、德语、巴西葡萄牙语和俄语可在桌面设置中[按需下载](https://github.com/qinleilxl/metro-launcher/releases/tag/languages-v5)。默认只自动更新正在使用的语言包，失败时继续使用旧版。

## 0.3.42 · 平板布局与磁贴定制

- **[平板横竖屏布局](docs/guide.md#平板布局)**　大屏可容纳更多磁贴。竖屏上下滚动，横屏左右滚动。两个方向分别记住磁贴位置、尺寸和滚动进度。
- **隐藏状态栏**　在「桌面设置 → 颜色与壁纸」开启。从屏幕顶端下滑可临时查看状态栏，其他应用不受影响。
- **[自定义图标和磁贴背景](docs/guide.md#自定义图标和磁贴背景)**　可导入图片、使用分层图标的前景，也能为聚合磁贴的每一面分别设置背景。
- **应用入口修复**　修复了多邻国等应用切换启动图标后，原有磁贴可能失效的问题。

## 0.3.40 · 聚合磁贴

<img align="right" src="docs/images/stack-0.3.40.gif" width="148" alt="聚合磁贴实录，按住后横滑、竖滑，再横滑回到电话" />

一块磁贴最多放六个应用。按住约 0.15 秒，等磁贴轻轻下沉，手指就能沿着不同方向连续翻面。例如先右滑切到浏览器，再向下滑到日历，全程不用抬手。直接滑动仍可滚动桌面或打开应用列表。

长按聚合磁贴，进入「设置 → 设置应用与位置」。

- **单独设置**　点某一面右下角的齿轮，调整应用的图标、名称、背景和通知预览。六面共用磁贴尺寸。
- **拖动换位**　按住图标拖到另一面松手，两个应用会互换位置。拖到空位可以直接移动，设置跟着应用走。
- **移除与撤销**　点右上角 × 移除该应用。布局改错了可以撤销，点「完成」保存。

<br clear="both" />

## 桌面预览

[![Metro Launcher 0.3.36 宣传片预览，从字母索引找到应用，固定到桌面并拖动磁贴调整大小。点击下载 40 秒完整版](docs/images/metro-0.3.36.webp)](https://github.com/qinleilxl/metro-launcher/releases/download/v0.3.36/Metro-Launcher-0.3.36-Landscape.mp4)

[下载完整宣传片「你的桌面，听你的。」](https://github.com/qinleilxl/metro-launcher/releases/download/v0.3.36/Metro-Launcher-0.3.36-Landscape.mp4) · 40 秒 · 1080p · 60 fps

<p align="center">
  <img src="docs/images/home.png" width="31%" alt="开始屏幕和磁贴" />
  <img src="docs/images/colors.png" width="31%" alt="预设主题色和最近使用的自定义颜色" />
  <img src="docs/images/custom.png" width="31%" alt="自定义颜色与磁贴预览" />
</p>

顶部的聚合磁贴动图录自 0.3.40。完整宣传片保留了 0.3.36 的动画，第 20 至 28 秒的应用列表和磁贴编辑画面来自 Android 14 模拟器，触控提示、手机外观和镜头运动为后期制作。动图和截图也来自模拟器，实际效果会随设备与设置变化。

## 开始使用

1. 下载 Releases 中的 APK 安装。升级时直接覆盖安装即可。使用兼容手势隐藏过三键的设备，建议先恢复三键。
2. 先体验磁贴桌面。滑到底部点齿轮，进入「桌面设置 → 默认桌面」选择 Metro Launcher。点设置项旁的 **？** 可以查看对应机型的教程。
3. 左滑打开应用列表，长按应用或点「••• → 选择多个应用」固定到桌面。长按磁贴可移动、调节大小或创建文件夹。从应用返回会保留原来的滚动位置。

## 磁贴与个性化

- **设置和应用列表** 设置内可搜索、跳转分类和切换列表布局。应用列表支持首字母、类别或无分组，可调整搜索位置与板块顺序。
- **自动布局** 长按桌面磁贴，点编辑栏的「自动布局」即可预览推荐排列。可以换一换或指定模板，点「应用布局」返回桌面，可直接撤销。
- **壁纸取景** 在「颜色与壁纸」选图后，直接在桌面上拖动、缩放，满意后再保存。已设置的图片可以随时重新取景。
- **单块定制** 从编辑工具栏或「桌面设置 → 磁贴」打开相同的定制页。外观和通知可以按应用配置，人脉支持四种网格布局，优先显示联系人照片，可以开启「用名字首字补齐空位」和局部轮换。
- **动画** 在「桌面设置 → 动画」预览应用启动、回到桌面和页面切换，调整速度。动态磁贴支持翻转、四向探出、淡变、缩放、卡片滑动和无动画。
- **聚合磁贴** 可连续横竖翻面、单独设置每个应用、拖动换位。[查看操作说明](docs/guide.md#整理磁贴)。
- **照片磁贴** 长图从上往下展示，全景从左往右展示。手动选图和自动相册都支持。只有一张照片时，画面会在两端停留，再沿原路返回。
- **动态磁贴** 支持通知计数、2×2 及以上磁贴的通知轮播、音乐控制、照片、日历、联系人头像和天气。通知正文可逐个应用关闭。
- **外观** 支持黑白背景、跟随系统深色模式、46 个预设主题色、HSV 与 HEX 自定义选色、磁贴透景和 3D 翻转。可为单块磁贴配色，调整人脉网格的磨砂强度。应用可以单独选择原图标或 Metro 图标。
- **Android 小组件** 按应用分组，支持搜索应用名或小组件名，添加前可以查看建议尺寸。部分组件由应用自行绘制，外观可能无法完全跟随主题。应用分身取决于系统向第三方桌面开放的范围。

## 导航与隐私

日常使用建议保留系统导航。部分系统会限制第三方桌面或全面屏手势，请先查看 [vivo、小米、OPPO 等设备指南](docs/guide.md)。

- 手势兼容模式默认关闭。可选的「Metro 手势」无障碍服务用于边缘滑动，调用系统的返回、主页和最近任务。服务未申请读取界面、截屏或模拟触摸的能力。
- 小米设备可先尝试系统手势。仅在需要由 Metro 隐藏三键时才涉及额外的系统设置授权。请先验证兼容手势并添加「恢复导航栏」开关。若遇到问题，按住底部中央 3 秒或使用控制中心的恢复开关。详细步骤见[恢复与权限](docs/guide.md#恢复与权限)。
- 应用列表的联系人搜索和最近使用记录默认关闭。前者按需授权，后者只记录通过 Metro 启动的应用。卸载通过系统确认页完成。
- 通知、日历、通讯录和照片按功能授权，在本机用于显示。授予通知使用权后，磁贴可能展示通知正文，敏感应用可在「磁贴通知预览」中关闭。
- 天气可只打开本机天气应用。联网显示天气需要自行填写和风天气的 API Host 和 API Key。密钥在本机加密保存，开启自动定位后会在前台获取大致位置并向和风天气查询。

## 从源码构建

项目使用 Kotlin、Android 原生 View 和 Canvas。构建脚本直接调用 Android SDK 和 Kotlin CLI。仓库包含[离线依赖和校验值](libs/README.md)。

在 macOS 上准备 JDK 21、Kotlin CLI 2.x（发布构建使用 2.4.0）、Android SDK Platform 35、Build Tools 35.0.0，以及 Python 3、Bash、OpenSSL、zip、unzip 和 shasum。按本机安装位置调整环境变量。

```bash
export JAVA_HOME="$(/usr/libexec/java_home -v 21)"
export PATH="$JAVA_HOME/bin:$PATH"
export ANDROID_HOME="$HOME/Library/Android/sdk"
export KOTLIN_HOME="/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc"

./test.sh
./build.sh
```

输出为 `build/Metro-Launcher.apk`，包名为 `com.metrostart.launcher`。首次构建会在 `.local-signing/` 创建本地签名。请保管好该目录，不要提交到版本库。自签名 APK 无法直接覆盖安装本仓库的发布版，建议使用独立模拟器测试。

维护者构建覆盖安装测试包时，使用 `./build.sh --test 0.3.54 59`，后两个参数分别是测试版本号和 Android versionCode。每次发包请递增版本号和 versionCode。脚本从 `SIGN_DIR` 指定的目录（默认 `../signing`）读取现有签名，打包前后校验正式版证书指纹。密钥缺失或证书不符时会停止。输出为 `build/Metro-Launcher-0.3.54-test.apk` 和相同内容的 `build/Metro-Launcher.apk`，不修改源码中的正式版本号。后续正式版如需覆盖测试版，versionCode 也要高于测试版。

校验下载的发布版时，把 APK 和同名的 `.sha256` 文件放在一起，在该目录运行 `shasum -a 256 -c Metro-Launcher-0.3.75.apk.sha256`。

## 维护语言包

简体中文使用源码中的文案，英语随 APK 打包在 [metro-en.json](app/src/main/assets/metro-en.json)。其他六种语言放在 [language-packs](language-packs/) 目录，按需下载。默认只自动更新正在使用的已安装语言包。新增文案请使用 `tr("中文模板 {0}", value)`，在各语言包补齐对应条目并保留参数编号。`./test.sh` 会离线核对覆盖范围、参数、文件摘要和下载处理。

发布过的文件需保留原始字节。更新外部语言包时，把上一版摘要保存在 `PackSource.kt`，让 `version` 继续识别旧包，再递增 `LATEST`。运行 `python3 tools/language_packs.py --write` 更新摘要并重新测试。确认功能可用后，只将六个外部 JSON 文件作为 `languages-vN` 的 GitHub 预发布附件上传，保留现有 APK 的 Latest 标记。内置英语无需上传。

## 许可与致谢

**源码公开，商用需授权。** 原创部分可自由用于非商业用途，包括修改和再分发。商业使用请事先联系 [qinleilxl](https://github.com/qinleilxl) 取得授权。详见 [LICENSE](LICENSE)。

第三方组件、图标和数据适用各自的许可。感谢 [WP TV](app/src/main/assets/WP-TV-LICENSE.txt)、[Shizuku](app/src/main/assets/Shizuku-LICENSE.txt)、[AndroidX](app/src/main/assets/AndroidX-LICENSE.txt)、[JetBrains](app/src/main/assets/JetBrains-NOTICE.txt)、[GeoNames](app/src/main/assets/GEONAMES-NOTICE.txt) 和 [图标资源贡献者](app/src/main/assets/ICON-NOTICES.txt)。项目独立开发，与微软及所展示品牌无隶属关系。
