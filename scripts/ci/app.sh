#!/usr/bin/env bash
# The signed release APK. Gradle builds the engine with it.
set -euo pipefail
cd "$(dirname "$0")/../.."
sudo rm -rf /usr/share/dotnet /opt/ghc /usr/local/.ghcup /usr/share/swift
sudo apt-get update -q
sudo apt-get install -y -q --no-install-recommends ninja-build ccache
(yes || true) | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install "ndk;$NDK_VERSION" > /dev/null
export ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/$NDK_VERSION"
export CMAKE_C_COMPILER_LAUNCHER=ccache CMAKE_CXX_COMPILER_LAUNCHER=ccache
export CCACHE_DIR="$HOME/.cache/ccache" CCACHE_MAXSIZE=2G CCACHE_SLOPPINESS=pch_defines,time_macros
# The preset compiles 16 files at a time, more than a runner has memory for.
sed -i 's/"jobs": 16/"jobs": 4/' engine/CMakePresets.json
if [ -n "${KEYSTORE_B64:-}" ]; then
  export ORCINUS_KEYSTORE_FILE="$RUNNER_TEMP/release.p12"
  base64 -d <<< "$KEYSTORE_B64" > "$ORCINUS_KEYSTORE_FILE"
fi
./gradlew :app:assembleRelease \
  -Porcinus.sourceUrl="https://github.com/$GITHUB_REPOSITORY" \
  -Porcinus.versionCode="$((1000 + GITHUB_RUN_NUMBER))"
ccache -s
ls -la app/build/outputs/apk/release
