cmake_minimum_required(VERSION 3.22.1)

project(SPPL1)

add_library(
    sppl1
    SHARED
    native-lib.cpp
)

find_library(log-lib log)
find_library(dl-lib dl)

target_link_libraries(
    sppl1
    ${log-lib}
    ${dl-lib}
)
