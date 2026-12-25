#!/usr/bin/env bash
# A more robust script to set up the Android NDK and CMake development environment.

set -e
set -u
set -o pipefail

echo "--- Android NDK and CMake Setup Script ---"

if [ -z "${ANDROID_HOME-}" ]; then
  echo "Error: ANDROID_HOME environment variable is not set." >&2
  exit 1
fi

echo "ANDROID_HOME is set to: $ANDROID_HOME"
if [ ! -d "$ANDROID_HOME" ]; then
    echo "Error: ANDROID_HOME directory does not exist at '$ANDROID_HOME'" >&2
    exit 1
fi

SDKMANAGER=""
SDKMANAGER_PATH_1="$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager"
SDKMANAGER_PATH_2="$ANDROID_HOME/tools/bin/sdkmanager"

if [ -f "$SDKMANAGER_PATH_1" ]; then
  SDKMANAGER="$SDKMANAGER_PATH_1"
elif [ -f "$SDKMANAGER_PATH_2" ]; then
  SDKMANAGER="$SDKMANAGER_PATH_2"
else
  echo "Error: sdkmanager not found." >&2
  exit 1
fi

if [ ! -x "$SDKMANAGER" ]; then
    chmod +x "$SDKMANAGER"
fi

# The NDK releases are built with (AGP's default; no module sets ndkVersion). Keep .agents/environment.json in step.
NDK_VERSION="28.2.13676358"
CMAKE_VERSION="3.22.1"

echo "Checking for NDK..."
# Feed sdkmanager's prompts from a process substitution, not `yes |`: when sdkmanager stops reading,
# `yes` dies of SIGPIPE and pipefail would report 141 for an install that succeeded.
if [ -f "$ANDROID_HOME/ndk/$NDK_VERSION/source.properties" ]; then
    echo "NDK $NDK_VERSION already installed."
else
    echo "Installing NDK (version $NDK_VERSION)..."
    "$SDKMANAGER" --sdk_root="$ANDROID_HOME" --install "ndk;$NDK_VERSION" < <(yes)
fi

# CMake is an independent concern from the NDK: install it regardless of whether an NDK was
# already present, since CMakeLists.txt requires it either way.
echo "Installing CMake (version $CMAKE_VERSION)..."
"$SDKMANAGER" --sdk_root="$ANDROID_HOME" --install "cmake;$CMAKE_VERSION" < <(yes)

exit 0