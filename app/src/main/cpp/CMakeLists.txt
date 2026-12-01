cmake_minimum_required(VERSION 3.22.1)
project(audioenc C)

# LAME 3.100 (LGPL) — 공식 소스 그대로, 별도 공유 라이브러리로 빌드 (교체 가능하도록)
file(GLOB LAME_SOURCES ${CMAKE_CURRENT_SOURCE_DIR}/lame/libmp3lame/*.c)
add_library(mp3lame SHARED ${LAME_SOURCES})
target_include_directories(mp3lame PUBLIC lame/include PRIVATE lame/libmp3lame)
target_compile_definitions(mp3lame PRIVATE STDC_HEADERS HAVE_LIMITS_H HAVE_STDINT_H HAVE_ERRNO_H ieee754_float32_t=float)
target_compile_options(mp3lame PRIVATE -O2 -w)
target_link_libraries(mp3lame m)
target_link_options(mp3lame PRIVATE "-Wl,-z,max-page-size=16384")

# JNI 브리지
add_library(mp3encoder SHARED mp3encoder.c)
target_link_libraries(mp3encoder mp3lame log)
target_link_options(mp3encoder PRIVATE "-Wl,-z,max-page-size=16384")
