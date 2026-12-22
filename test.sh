#!/bin/bash
# Pure JVM checks, no emulator or Android SDK required.
set -euo pipefail
cd "$(dirname "$0")"
: "${KOTLIN_HOME:=/Applications/Android Studio.app/Contents/plugins/Kotlin/kotlinc}"
src=app/src/main/java/com/metrostart/launcher
mkdir -p build
"$KOTLIN_HOME/bin/kotlinc" \
    "$src"/{EdgeSwipe,BarTransaction,NavigationOption,DeviceGuide,HomeStatus,BackgroundMode,AccentColors}.kt \
    "$src"/{AppInstance,ImageCrop,IconLibrary,GlyphData,TileGrid,PeopleGrid,FrostBlur,GridMetrics,TileRules,StackCube}.kt \
    "$src"/{Badges,MusicRow,PlaybackRouting,TileWave,PhotoPan,WeatherData,WeatherCities,WidgetIndex}.kt \
    tests/*.kt -include-runtime -d build/tests.jar
for test in tests/*.kt; do
    java -cp build/tests.jar "com.metrostart.launcher.$(basename "$test" .kt)Kt"
done
