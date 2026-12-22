cmake_minimum_required(VERSION 3.25)
project(examplemod LANGUAGES CXX)

set(CMAKE_EXPORT_COMPILE_COMMANDS ON)
include(build/generated/nativebridge/cmake/NativeBridgeGenerated.cmake)

nativebridge_add_library(examplemod src/main/cpp/main.cpp src/main/cpp/Natives.cpp)
if(NOT MSVC)
    target_compile_options(examplemod PRIVATE -Wall -Wextra -Werror)
endif()

# Jenny's proxies, if they are enabled: ./gradlew -p integration-test check -Pjenny=true
if(TARGET nativebridge::jenny)
    target_sources(examplemod PRIVATE src/main/cpp/jenny.cpp)
    target_link_libraries(examplemod PRIVATE nativebridge::jenny)
    target_compile_definitions(examplemod PRIVATE WITH_JENNY)
    # Jenny writes u8 literals into const char*, which C++20 only accepts without char8_t.
    set_source_files_properties(src/main/cpp/jenny.cpp PROPERTIES COMPILE_OPTIONS
        "$<IF:$<CXX_COMPILER_ID:MSVC>,/Zc:char8_t-,-fno-char8_t;-w>")
endif()
