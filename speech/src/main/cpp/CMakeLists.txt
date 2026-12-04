# Skyr's speech engines: whisper.cpp (Whisper and Parakeet), built from the pinned submodule in third_party/ and
# linked statically into one JNI library, libskyr_speech.so. Nothing is downloaded at build time (F-Droid builds from
# source with no network).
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

# Baseline ARMv8 for every phone. TODO(M2 measurements): a second build with dotprod/fp16 (ARMv8.2), picked at run
# time, if transcription is too slow; an ARMv8.0 phone would crash on those instructions.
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

add_library(skyr_speech SHARED speech.cpp)
target_link_libraries(skyr_speech PRIVATE whisper parakeet ggml log)
target_compile_options(skyr_speech PRIVATE -fvisibility=hidden -Wall)
# keep the whisper.cpp and ggml symbols inside this library; 16 KB pages for Android 15+
target_link_options(skyr_speech PRIVATE -Wl,--exclude-libs,ALL -Wl,-z,max-page-size=16384)
