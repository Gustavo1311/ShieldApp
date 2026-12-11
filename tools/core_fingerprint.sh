#!/usr/bin/env bash
# Fingerprint of everything that goes into the APK (the core): the Java of the app, its resources, the JNI
# bridge, and from Shield OS (the os/ submodule) the kernel, the userland built into libshieldos.so and the
# base system the APK pins by SHA-256.
# The CI compares it with the one of the last Release: when it is the same, only the packages are published
# and the people get the news through "spi upgrade", without a new app.
# Not part of it: the packages (os/packages), the programs delivered as libraries (os/programs, browser.cpp,
# gl_cmds.cpp, sgl.cpp, web/, python/), the translations of the commands (i18n_en.inc, also built into those
# libraries), tests and documents.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
{
  git ls-files -s -- app/src/main/java app/src/main/res app/src/main/assets app/src/main/AndroidManifest.xml app/build.gradle build.gradle settings.gradle \
    app/src/main/cpp
  git -C os ls-files -s -- kernel hal rootfs tools/mkrootfs.cpp tools/build_rootfs.sh tools/hostfs.h tools/zipfile.cpp tools/zipfile.h
  git -C os ls-files -s -- userland | grep -v -E "	userland/(browser\.cpp|gl_cmds\.cpp|sgl\.cpp|i18n_en\.inc|web/|python/)"
} | sha256sum | cut -c1-64
