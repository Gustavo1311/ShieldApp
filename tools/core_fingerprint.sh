#!/usr/bin/env bash
# Fingerprint of everything that goes into the APK (the core): the Java of the app, its resources, the loader
# (JNI bridge and HAL, os/loader), the contract between the loader and the kernel (kernel_abi.h and its lists),
# the cryptography the loader checks signatures with, and the base system the APK pins by SHA-256.
# The CI compares it with the one of the last Release: when it is the same, only the packages are published
# and the people get the news through "spi upgrade", without a new app.
# Not part of it: the kernel and the userland (the package shield-kernel; the APK keeps an older copy only for
# when the package cannot be used), the other packages (os/packages), the programs delivered as libraries
# (os/programs, browser.cpp, gl_cmds.cpp, sgl.cpp, web/, python/), tests and documents.
set -euo pipefail
cd "$(dirname "${BASH_SOURCE[0]}")/.."
{
  git ls-files -s -- app/src/main/java app/src/main/res app/src/main/assets app/src/main/AndroidManifest.xml app/build.gradle build.gradle settings.gradle \
    app/src/main/cpp
  git -C os ls-files -s -- loader kernel/crypto kernel/include/shield/kernel_abi.h kernel/include/shield/kernel_hal.inc \
    kernel/include/shield/kernel_fns.inc rootfs tools/mkrootfs.cpp tools/build_rootfs.sh tools/hostfs.h tools/zipfile.cpp tools/zipfile.h
} | sha256sum | cut -c1-64
