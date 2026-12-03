#!/bin/bash
set -e
B="${BUILD_DIR:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/../pocket-ai-build}"
NDK=$B/android-ndk-r27c
SRC="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)/src/cpp"
cd $B
cmake -S "$SRC" -B $B/native-arm64 -G Ninja \
  -DCMAKE_TOOLCHAIN_FILE=$NDK/build/cmake/android.toolchain.cmake \
  -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 -DANDROID_STL=c++_static \
  -DCMAKE_BUILD_TYPE=Release -DLLAMA_SRC=$B/llama.cpp \
  -DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+i8mm+fp16 -DGGML_CPU_KLEIDIAI=ON \
  -DCMAKE_MAKE_PROGRAM="${NINJA:-ninja}"
cmake --build $B/native-arm64 -j 8
ls -la $B/native-arm64/libpocketai.so
