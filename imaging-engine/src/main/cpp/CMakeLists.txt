cmake_minimum_required(VERSION 3.22.1)
project(ora_imaging_engine)

add_library(oraimaging SHARED
    ora_imaging.cpp
    ora_hdr.cpp
    ora_night.cpp
)

find_library(log-lib log)
find_library(jnigraphics-lib jnigraphics)

target_link_libraries(oraimaging
    ${log-lib}
    ${jnigraphics-lib}
)
