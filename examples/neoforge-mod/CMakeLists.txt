cmake_minimum_required(VERSION 3.25)
project(nbexample LANGUAGES CXX)

set(CMAKE_EXPORT_COMPILE_COMMANDS ON)
include(build/generated/nativebridge/cmake/NativeBridgeGenerated.cmake)

nativebridge_add_library(nbexample src/main/cpp/main.cpp)
