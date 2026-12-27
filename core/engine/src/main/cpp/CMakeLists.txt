cmake_minimum_required(VERSION 3.22.1)
project(cpudetect LANGUAGES CXX)

add_library(cpudetect SHARED cpudetect.cpp)

target_compile_features(cpudetect PRIVATE cxx_std_17)

target_link_options(
    cpudetect
    PRIVATE
    "-Wl,-z,max-page-size=16384"
    "-Wl,-z,common-page-size=16384"
)
