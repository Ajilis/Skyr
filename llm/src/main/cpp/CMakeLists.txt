# Skyr's notes engine: llama.cpp, built from the pinned submodule in third_party/ and linked statically into one JNI
# library, libskyr_llm.so. Nothing is downloaded at build time (F-Droid builds from source with no network).
#
# Built for ARMv8.2 with dotprod and fp16 only (Cortex-A55/A75 and later, 2018 on): a notes model on an older
# processor would take the better part of an hour, so such a phone gets the transcript without notes. NativeLlm.kt
# checks /proc/cpuinfo before loading it.
cmake_minimum_required(VERSION 3.22.1)
project(skyr_llm C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(LLAMA_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/llama.cpp)
if (NOT EXISTS ${LLAMA_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "llama.cpp is missing: run `git submodule update --init` at the root of the repository")
endif()

# A debug APK would otherwise get unoptimised maths, tens of times slower: the native code is always optimised.
if (CMAKE_BUILD_TYPE STREQUAL "Debug")
    add_compile_options(-O3)
    add_compile_definitions(NDEBUG)
endif()

set(SKYR_ARM_ARCH "armv8.2-a+dotprod+fp16" CACHE STRING "-march for this build; empty for the host (tests)")
if (SKYR_ARM_ARCH)
    set(GGML_CPU_ARM_ARCH ${SKYR_ARM_ARCH} CACHE STRING "" FORCE)
endif()

# static libraries linked into a shared one: position-independent code throughout
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS     OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES  OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER    OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP       OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL         OFF CACHE BOOL "" FORCE)
set(LLAMA_ALL_WARNINGS    OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE           OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP           OFF CACHE BOOL "" FORCE)
set(GGML_CCACHE           OFF CACHE BOOL "" FORCE)

add_subdirectory(${LLAMA_DIR} llama.cpp EXCLUDE_FROM_ALL)

add_library(skyr_llm SHARED llm.cpp)
target_link_libraries(skyr_llm PRIVATE llama ggml)
if (ANDROID)
    target_link_libraries(skyr_llm PRIVATE log)
endif()
target_compile_options(skyr_llm PRIVATE -fvisibility=hidden -Wall)
# keep the llama.cpp and ggml symbols inside this library (whisper.cpp brings its own ggml); 16 KB pages for Android 15+
target_link_options(skyr_llm PRIVATE -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
