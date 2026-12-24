cmake_minimum_required(VERSION 3.22.1)
project(vibrascope_dsp LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

add_library(vibrascope_dsp SHARED
    fft_engine.cpp
    sensor_dsp.cpp
    audio_engine.cpp
    jni_bridge.cpp
)

target_include_directories(vibrascope_dsp PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}
)

target_compile_options(vibrascope_dsp PRIVATE
    -O3
    -Wall
    -Wextra
    -Werror
    -fvisibility=hidden
    -ffunction-sections
    -fdata-sections
    -fno-exceptions
    -fno-rtti
)

target_link_options(vibrascope_dsp PRIVATE
    -Wl,--gc-sections
    -Wl,--as-needed
)

find_library(aaudio-lib aaudio REQUIRED)
find_library(log-lib log REQUIRED)

target_link_libraries(vibrascope_dsp
    ${aaudio-lib}
    ${log-lib}
)
