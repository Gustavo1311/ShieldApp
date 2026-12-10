#!/usr/bin/env bash
# Fingerprint of everything that goes into the APK (the core): the Java of the app, its resources, the
# kernel, the HAL and the userland built into libshieldos.so, and the base system the APK pins by SHA-256.
# The CI compares it with the one of the last Release: when it is the same, only the packages are published
# and the people get the news through "spi upgrade", without a new app.
# Not part of it: the packages (packages/), the programs delivered as libraries (programs/, browser.cpp,
# gl_cmds.cpp, sgl.cpp, web/), the translations of the commands (i18n_en.inc, also built into those
# libraries), tests and documents.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
C=app/src/main/cpp
{
  git ls-files -s -- app/src/main/java app/src/main/res app/src/main/assets app/src/main/AndroidManifest.xml app/build.gradle build.gradle settings.gradle \
    "$C/CMakeLists.txt" "$C/kernel" "$C/hal" "$C/jni" rootfs tools/mkrootfs.cpp tools/build_rootfs.sh tools/hostfs.h tools/zipfile.cpp tools/zipfile.h
  git ls-files -s -- "$C/userland" | grep -v -E "	$C/userland/(browser\.cpp|gl_cmds\.cpp|sgl\.cpp|i18n_en\.inc|web/)"
} | sha256sum | cut -c1-64
