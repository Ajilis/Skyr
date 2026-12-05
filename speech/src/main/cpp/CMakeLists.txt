# Skyr's speech engines: whisper.cpp (Whisper and Parakeet), built from the pinned submodule in third_party/ and
# linked statically into one JNI library. Nothing is downloaded at build time (F-Droid builds from source with no
# network).
#
# Built twice, by two Gradle modules, because the instructions that make the maths fast don't exist on every phone:
#  - :speech          libskyr_speech.so          any ARMv8 phone
#  - :speech-armv82   libskyr_speech_armv82.so   ARMv8.2 with dotprod and fp16 (Cortex-A55/A75 and later, 2018 on)
# NativeSpeech.kt loads the second where /proc/cpuinfo shows those instructions, the first otherwise: an older phone
# would crash on them.
cmake_minimum_required(VERSION 3.22.1)
project(skyr_speech C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

set(WHISPER_DIR ${CMAKE_CURRENT_SOURCE_DIR}/../../../../third_party/whisper.cpp)
if (NOT EXISTS ${WHISPER_DIR}/CMakeLists.txt)
    message(FATAL_ERROR "whisper.cpp is missing: run `git submodule update --init` at the root of the repository")
endif()

# A debug APK (what the CI builds and what Android Studio runs) would otherwise get unoptimised maths, and a speech
# model running at -O0 is tens of times slower: the native code is always optimised.
if (CMAKE_BUILD_TYPE STREQUAL "Debug")
    add_compile_options(-O3)
    add_compile_definitions(NDEBUG)
endif()

set(SKYR_LIB      skyr_speech CACHE STRING "name of the JNI library")
set(SKYR_ARM_ARCH ""          CACHE STRING "-march for this build, for example armv8.2-a+dotprod+fp16; empty for any ARMv8 phone")
if (SKYR_ARM_ARCH)
    # ggml's matrix code (ggml-cpu) and whisper.cpp's own audio code (the mel spectrogram)
    set(GGML_CPU_ARM_ARCH ${SKYR_ARM_ARCH} CACHE STRING "" FORCE)
    add_compile_options(-march=${SKYR_ARM_ARCH})
    message(STATUS "Skyr: building lib${SKYR_LIB}.so for ${SKYR_ARM_ARCH}")
else()
    message(STATUS "Skyr: building lib${SKYR_LIB}.so for any ARMv8 processor")
endif()

# static libraries linked into a shared one: position-independent code throughout
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(BUILD_SHARED_LIBS      OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_TESTS    OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(WHISPER_BUILD_SERVER   OFF CACHE BOOL "" FORCE)
set(WHISPER_ALL_WARNINGS   OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE            OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP            OFF CACHE BOOL "" FORCE)

add_subdirectory(${WHISPER_DIR} whisper.cpp EXCLUDE_FROM_ALL)

add_library(${SKYR_LIB} SHARED speech.cpp)
target_link_libraries(${SKYR_LIB} PRIVATE whisper parakeet ggml log)
target_compile_options(${SKYR_LIB} PRIVATE -fvisibility=hidden -Wall)
# keep the whisper.cpp and ggml symbols inside this library; 16 KB pages for Android 15+
target_link_options(${SKYR_LIB} PRIVATE -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
