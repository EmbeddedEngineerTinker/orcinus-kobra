#!/usr/bin/env bash
# The "deps" stage of scripts/engine.ps1 on Linux, where bash, make and m4 come from the system instead of MSYS2.
set -euo pipefail
cd "$(dirname "$0")/../.."
sudo rm -rf /usr/share/dotnet /opt/ghc /usr/local/.ghcup /usr/share/swift
sudo apt-get update -q
sudo apt-get install -y -q --no-install-recommends ninja-build m4 autoconf automake libtool texinfo
(yes || true) | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --install "ndk;$NDK_VERSION" > /dev/null
export ANDROID_NDK_ROOT="$ANDROID_HOME/ndk/$NDK_VERSION"
cmake --version | head -1
cmake -S engine/deps -B engine/build/deps-arm64 -G Ninja -DCMAKE_TOOLCHAIN_FILE="$PWD/engine/cmake/android-arm64.toolchain.cmake" -DENGINE_POSIX_SHELL=/bin/bash
# Every library already builds in parallel.
cmake --build engine/build/deps-arm64 -- -j1
test -d engine/build/deps-arm64/prefix/lib/cmake
