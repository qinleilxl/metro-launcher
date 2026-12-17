#!/bin/bash
# USB-only rescue, optional authorization and revocation for Metro on Xiaomi.
set -u -o pipefail
finish() {
    if [[ -t 0 ]]; then read -r -p '按回车关闭窗口。' ignored || :; fi
}
trap finish EXIT
fail() { echo "$1" >&2; exit 1; }
adb="$HOME/Library/Android/sdk/platform-tools/adb"
if [[ ! -x "$adb" ]]; then adb=$(command -v adb || :); fi
[[ -x "$adb" ]] || fail '请安装 Android SDK Platform-Tools 中的 adb。'
echo 'Metro  |  小米三键导航工具'
serial=$("$adb" -d get-serialno 2>/dev/null) || fail '请只连接一台 USB 手机，解锁并允许这台 Mac 进行 USB 调试。'
[[ -n "$serial" && "$serial" != unknown ]] || fail '没有找到已授权的 USB 设备。'
phone() { "$adb" -s "$serial" shell "$@" </dev/null | tr -d '\r'; }
brand=$(phone getprop ro.product.brand | tr '[:upper:]' '[:lower:]') || fail '无法读取设备品牌。'
maker=$(phone getprop ro.product.manufacturer | tr '[:upper:]' '[:lower:]') || fail '无法读取设备厂商。'
case "$brand:$maker" in
    xiaomi:*|redmi:*|poco:*|*:xiaomi) ;;
    *) fail '仅支持小米、Redmi、POCO，未执行操作。' ;;
esac
uid=$(phone am get-current-user) || fail '无法读取当前用户。'
[[ "$uid" =~ ^[0-9]+$ ]] || fail '无法确认当前用户。'
echo "当前设备 $(phone getprop ro.product.model)  ·  用户 $uid"
echo '1  紧急恢复三键导航（无需 Metro 正在运行）'
echo '2  授予 Metro 修改系统安全设置权限（可选，不会立即隐藏按键）'
echo '3  先恢复三键，再撤销这项权限'
echo '其他输入退出。此工具不会开启无障碍或修改默认桌面。'
read -r -p '请输入操作编号 ' choice || exit 1
pkg=com.metrostart.launcher
permission=android.permission.WRITE_SECURE_SETTINGS
restore() {
    phone settings put global force_fsg_nav_bar 0 || :
    phone settings --user "$uid" put secure navigation_mode 0 || :
    if [[ "$(phone settings get global force_fsg_nav_bar)" == 0 &&
          "$(phone settings --user "$uid" get secure navigation_mode)" == 0 ]]; then
        echo '两项设置已切回三键。请在手机上确认按键可见。'
    else
        fail '未完全恢复。请下拉控制中心，点设置，搜索「系统导航方式」，选择经典导航键。'
    fi
}
case "$choice" in
    1) restore ;;
    2|3)
        phone pm path --user "$uid" "$pkg" | grep -q '^package:' || fail '未找到 Metro Launcher。可重新打开工具，选 1 单独恢复三键。'
        if [[ "$choice" == 2 ]]; then
            echo '这是一项范围较大的系统权限，仅在你信任已安装的 Metro 且需要隐藏三键时授权。'
            read -r -p '确认授予请键入 YES ' ok || exit 1
            [[ "$ok" == YES ]] || exit 0
            phone pm grant --user "$uid" "$pkg" "$permission" || fail '手机未允许授权。基础手势仍可使用，请保留三键。'
            echo '授权命令已完成。请回到 Metro 手势兼容模式，点「隐藏三键导航栏」确认。'
        else
            restore
            phone pm revoke --user "$uid" "$pkg" "$permission" || fail '已恢复三键，但撤销命令未成功。'
            echo '已执行撤销授权。'
        fi ;;
    *) echo '已退出，未修改设置。' ;;
esac
