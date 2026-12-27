
cmake_minimum_required(VERSION 3.22.1)

project(SPPL1)

include(FetchContent)

FetchContent_Declare(
    libretro_headers
    GIT_REPOSITORY https://github.com/libretro/libretro-common.git
    GIT_TAG master
    GIT_SHALLOW TRUE
)

FetchContent_MakeAvailable(libretro_headers)

add_library(
    sppl1
    SHARED
    native-lib.cpp
)

target_include_directories(
    sppl1
    PRIVATE
    ${libretro_headers_SOURCE_DIR}/include
)

find_library(
    log-lib
    log
)

find_library(
    android-lib
    android
)

find_library(
    opensles-lib
    OpenSLES
)

target_link_libraries(
    sppl1
    ${log-lib}
    ${android-lib}
    ${opensles-lib}
)
