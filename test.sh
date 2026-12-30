#!/bin/bash
# Offline language-pack and JVM checks, no emulator or Android SDK required.
set -euo pipefail
cd "$(dirname "$0")"
python3 tools/language_packs.py
: "${KOTLIN_HOME:=/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc}"
src=app/src/main/java/com/metrostart/launcher
mkdir -p build
"$KOTLIN_HOME/bin/kotlinc" \
    "$src"/{I18n,LanguageIndex,PackSource,TileTilt,EditMotion,EdgeSwipe,BarTransaction,NavigationOption,DeviceGuide,HomeStatus,BackgroundMode,AccentColors}.kt \
    "$src"/{AppInstance,ImageCrop,WallpaperPosition,IconLibrary,IconPackIndex,GlyphData,TileGrid,AutoLayout,FolderLayout,PeopleGrid,FrostBlur,GridMetrics,TileRules,StackCube}.kt \
    "$src"/{Badges,ListenerRetry,MusicRow,PlaybackRouting,StagePlayback,TileWave,PhotoPan,WeatherData,WeatherCities,SamsungWeather,WidgetIndex}.kt \
    "$src"/{BoardRebound,TileWindowRing,ShortcutContrast,SplitGeometry,WindowSizing,WindowResize,WindowTaskPolicy,WindowHandleGesture,ActivationPolicy,StagePreset,StageFaceLayout,StageStripLayout,StageTurn}.kt \
    "$src"/{FooterPull,WindowVisibility}.kt tests/*.kt -include-runtime -d build/tests.jar
for test in tests/*.kt; do
    java -cp build/tests.jar "com.metrostart.launcher.$(basename "$test" .kt)Kt"
done
