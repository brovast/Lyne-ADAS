cmake_minimum_required(VERSION 3.22.1)
project(v4l2probe C)

add_library(v4l2probe SHARED v4l2_probe.c)
find_library(log-lib log)
target_link_libraries(v4l2probe ${log-lib})