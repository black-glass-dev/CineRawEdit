cmake_minimum_required(VERSION 3.22.1)
project(cinerawedit LANGUAGES CXX)
include(FetchContent)

# Pin LibRaw and verify the source archive, so Android builds are repeatable.
FetchContent_Declare(libraw
    URL https://github.com/LibRaw/LibRaw/archive/refs/tags/0.22.3.tar.gz
    URL_HASH SHA256=7edf96c5b70cff88980a02ab0fc8af125cb6a4a377985573c654439d9d02355c
    DOWNLOAD_EXTRACT_TIMESTAMP TRUE)
FetchContent_GetProperties(libraw)
if(NOT libraw_POPULATED)
    FetchContent_Populate(libraw)
endif()
file(GLOB_RECURSE LIBRAW_SOURCES CONFIGURE_DEPENDS "${libraw_SOURCE_DIR}/src/*.cpp")
add_library(libraw_static STATIC ${LIBRAW_SOURCES})
target_include_directories(libraw_static PUBLIC "${libraw_SOURCE_DIR}" "${libraw_SOURCE_DIR}/libraw")
target_compile_definitions(libraw_static PRIVATE LIBRAW_NOTHREADS LIBRAW_NODLL NO_LCMS)
target_compile_options(libraw_static PRIVATE -O2 -w)
set_target_properties(libraw_static PROPERTIES POSITION_INDEPENDENT_CODE ON CXX_STANDARD 17 CXX_STANDARD_REQUIRED ON)

add_library(cinerawedit SHARED native-lib.cpp)
target_include_directories(cinerawedit PRIVATE "${libraw_SOURCE_DIR}")
find_library(log-lib log)
find_library(jnigraphics-lib jnigraphics)
find_library(z-lib z)
target_link_libraries(cinerawedit PRIVATE libraw_static ${log-lib} ${jnigraphics-lib} ${z-lib})
target_compile_options(cinerawedit PRIVATE -O3 -Wall -Wextra -Wpedantic)
