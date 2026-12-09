cmake_minimum_required(VERSION 3.22.1)
project(ora_camera_native)

add_library(oracamera SHARED
    native-lib.cpp
)

find_library(log-lib log)
target_link_libraries(oracamera ${log-lib})
