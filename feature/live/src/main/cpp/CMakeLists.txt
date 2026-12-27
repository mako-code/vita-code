cmake_minimum_required(VERSION 3.22.1)
project(vita-live LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

add_library(ghostty-vt SHARED IMPORTED)
set_target_properties(ghostty-vt PROPERTIES
    IMPORTED_LOCATION "${CMAKE_CURRENT_SOURCE_DIR}/ghostty/lib/${ANDROID_ABI}/libghostty-vt.so"
    INTERFACE_INCLUDE_DIRECTORIES "${CMAKE_CURRENT_SOURCE_DIR}/ghostty/include")

add_library(vita-live SHARED terminal.cpp loopback.cpp)
target_compile_options(vita-live PRIVATE -Wall -Wextra -Werror -fno-exceptions -fno-rtti -fvisibility=hidden)
target_link_libraries(vita-live PRIVATE ghostty-vt)
target_link_options(vita-live PRIVATE -Wl,-z,max-page-size=16384 -Wl,-z,common-page-size=16384 -Wl,--gc-sections)
# Only JNI entry points need to be visible outside the bridge. Let the linker drop unused static C++ code.
target_link_options(vita-live PRIVATE -Wl,--exclude-libs,ALL)
