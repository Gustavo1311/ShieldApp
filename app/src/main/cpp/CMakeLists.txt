cmake_minimum_required(VERSION 3.22.1)
project(shieldos C CXX)

set(CMAKE_C_STANDARD 11)
set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

file(GLOB KERNEL_SRC ${CMAKE_CURRENT_SOURCE_DIR}/kernel/*.c ${CMAKE_CURRENT_SOURCE_DIR}/kernel/crypto/*.c)
file(GLOB USER_SRC ${CMAKE_CURRENT_SOURCE_DIR}/userland/*.cpp)
# programs delivered in packages as libraries (programs/CMakeLists.txt): never inside the APK
list(REMOVE_ITEM USER_SRC ${CMAKE_CURRENT_SOURCE_DIR}/userland/browser.cpp ${CMAKE_CURRENT_SOURCE_DIR}/userland/gl_cmds.cpp ${CMAKE_CURRENT_SOURCE_DIR}/userland/sgl.cpp)

add_library(shieldos SHARED ${KERNEL_SRC} ${USER_SRC} ${CMAKE_CURRENT_SOURCE_DIR}/jni/shield_jni.cpp)

target_include_directories(shieldos PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/kernel/include
    ${CMAKE_CURRENT_SOURCE_DIR}/kernel
    ${CMAKE_CURRENT_SOURCE_DIR}/userland)

# hardening: stack canary, FORTIFY, full RELRO and 16 KB pages (Android 15+)
target_compile_options(shieldos PRIVATE -Wall -Wno-unused-parameter -Wno-format-truncation
    -fstack-protector-strong -D_FORTIFY_SOURCE=2 -fvisibility=hidden)
target_link_options(shieldos PRIVATE -Wl,-z,relro -Wl,-z,now -Wl,-z,noexecstack -Wl,-z,max-page-size=16384)

find_library(log-lib log)
target_link_libraries(shieldos ${log-lib} z dl)
