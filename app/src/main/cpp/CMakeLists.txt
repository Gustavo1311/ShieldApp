cmake_minimum_required(VERSION 3.22.1)
project(shieldos C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Shield OS itself (kernel and userland) comes from the ShieldOS repository, a submodule in os/
set(OS ${CMAKE_CURRENT_SOURCE_DIR}/../../../../os)
find_library(log-lib log)

# hardening: stack canary, FORTIFY, full RELRO and 16 KB pages (Android 15+)
set(HARDEN_C -Wall -Wno-unused-parameter -Wno-format-truncation -fstack-protector-strong -D_FORTIFY_SOURCE=2 -fvisibility=hidden)
set(HARDEN_LD -Wl,-z,relro -Wl,-z,now -Wl,-z,noexecstack -Wl,-z,max-page-size=16384)

# The loader (os/loader, kernel_abi.h): JNI and HAL. It is all the APK keeps of the native part; the kernel
# comes in the package shield-kernel and is checked with the key of the APK before it runs.
add_library(shieldloader SHARED ${CMAKE_CURRENT_SOURCE_DIR}/jni/shield_jni.cpp ${OS}/loader/kernel_loader.c
    ${OS}/kernel/crypto/sha.c ${OS}/kernel/crypto/ed25519.c)
target_include_directories(shieldloader PRIVATE ${OS}/kernel/include ${OS}/loader)
target_compile_options(shieldloader PRIVATE ${HARDEN_C})
target_link_options(shieldloader PRIVATE ${HARDEN_LD})
target_link_libraries(shieldloader ${log-lib} z dl)

# The copy of the kernel inside the APK: used only when the one of the package cannot be (the same build as
# os/programs/CMakeLists.txt makes for the package). Loaded by the loader, never by Java.
include(${OS}/kernel/entry/kernel_lib.cmake)
shield_kernel_library(shieldkernel ${OS})
target_compile_options(shieldkernel PRIVATE ${HARDEN_C})
target_link_options(shieldkernel PRIVATE ${HARDEN_LD})
target_link_libraries(shieldkernel ${log-lib} z dl)
