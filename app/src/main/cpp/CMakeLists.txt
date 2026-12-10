cmake_minimum_required(VERSION 3.22.1)
project(shieldos C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

# Shield OS itself (kernel and userland) comes from the ShieldOS repository, a submodule in os/
set(OS ${CMAKE_CURRENT_SOURCE_DIR}/../../../../os)
file(GLOB KERNEL_SRC ${OS}/kernel/*.c ${OS}/kernel/crypto/*.c)
file(GLOB USER_SRC ${OS}/userland/*.cpp)
# programs delivered in packages as libraries (os/programs/CMakeLists.txt): never inside the APK
list(REMOVE_ITEM USER_SRC ${OS}/userland/browser.cpp ${OS}/userland/gl_cmds.cpp ${OS}/userland/sgl.cpp)

add_library(shieldos SHARED ${KERNEL_SRC} ${USER_SRC} ${CMAKE_CURRENT_SOURCE_DIR}/jni/shield_jni.cpp)

target_include_directories(shieldos PRIVATE
    ${OS}/kernel/include
    ${OS}/kernel
    ${OS}/userland)

# hardening: stack canary, FORTIFY, full RELRO and 16 KB pages (Android 15+)
target_compile_options(shieldos PRIVATE -Wall -Wno-unused-parameter -Wno-format-truncation
    -fstack-protector-strong -D_FORTIFY_SOURCE=2 -fvisibility=hidden)
target_link_options(shieldos PRIVATE -Wl,-z,relro -Wl,-z,now -Wl,-z,noexecstack -Wl,-z,max-page-size=16384)

find_library(log-lib log)
target_link_libraries(shieldos ${log-lib} z dl)
