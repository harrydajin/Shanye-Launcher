cmake_minimum_required(VERSION 3.22)
project(speexaec C CXX)

set(SPEEXDSP ${CMAKE_CURRENT_SOURCE_DIR}/speexdsp)

# SpeexDSP（xiph.org，BSD-3）的 AEC：多延迟自适应滤波（MDF）+ 自带 kissfft + 残余回声抑制。
# 只取必需的最小子集，直接编进 libspeexaec.so，不引第三方构建系统。
add_library(speexaec SHARED
        speex_aec_jni.cpp
        ${SPEEXDSP}/libspeexdsp/mdf.c
        ${SPEEXDSP}/libspeexdsp/fftwrap.c
        ${SPEEXDSP}/libspeexdsp/filterbank.c
        ${SPEEXDSP}/libspeexdsp/preprocess.c
        ${SPEEXDSP}/libspeexdsp/kiss_fft.c
        ${SPEEXDSP}/libspeexdsp/kiss_fftr.c
        ${SPEEXDSP}/libspeexdsp/buffer.c
        ${SPEEXDSP}/libspeexdsp/scal.c)

target_compile_definitions(speexaec PRIVATE
        FLOATING_POINT
        USE_KISS_FFT
        EXPORT=)

target_include_directories(speexaec PRIVATE
        ${SPEEXDSP}/include
        ${SPEEXDSP}/libspeexdsp)

target_compile_options(speexaec PRIVATE -O3 -ffast-math)
# Allow loading our AEC bridge on 16 KiB-page devices with older NDKs.
target_link_options(speexaec PRIVATE "-Wl,-z,max-page-size=16384")
target_link_libraries(speexaec log)
