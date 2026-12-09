cmake_minimum_required(VERSION 3.22.1)
project(lyne_v4l2 C)

add_library(v4l2probe SHARED v4l2_probe.c)
add_library(v4l2capture SHARED v4l2_capture.c)
find_library(log-lib log)
target_link_libraries(v4l2probe ${log-lib})
target_link_libraries(v4l2capture ${log-lib})