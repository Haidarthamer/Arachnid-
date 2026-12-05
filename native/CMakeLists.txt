# PROJECT ARACHNID - native build.
#
# Two targets:
#   arachnid_core   portable C++20 (PE, archive, JSON, SHA-256, process, integrity)
#   arachnid_native the JNI shared library loaded by the Android app
cmake_minimum_required(VERSION 3.22.1)
project(arachnid_native LANGUAGES CXX)

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

set(ARCHNID_CORE_SOURCES
    src/common/status.cpp
    src/crypto/sha256.cpp
    src/json/json.cpp
    src/pe/pe_image.cpp
    src/archive/deflate.cpp
    src/archive/zip_archive.cpp
    src/archive/safe_extract.cpp
    src/archive/tar_gz.cpp
    src/elf/elf_image.cpp
    src/pe/pe_loader.cpp
    src/process/process_manager.cpp
    src/device/proc_parsing.cpp
    src/device/device_info.cpp
    src/gpu/vulkan_probe.cpp
    src/runtime/integrity.cpp
)

add_library(arachnid_core STATIC ${ARCHNID_CORE_SOURCES})
target_include_directories(arachnid_core PUBLIC ${CMAKE_CURRENT_SOURCE_DIR}/include)
target_compile_options(arachnid_core PRIVATE -Wall -Wextra -Wpedantic)

if(ANDROID)
    # 16 KB page size support: Google Play requires it for new app releases and
    # Android 16 devices may run with 16 KB pages.
    target_compile_options(arachnid_core PUBLIC -O2)
    target_link_options(arachnid_core PUBLIC "-Wl,-z,max-page-size=16384")
endif()

add_library(arachnid_native SHARED
    src/jni/jni_bridge.cpp
)

target_include_directories(arachnid_native PRIVATE
    ${CMAKE_CURRENT_SOURCE_DIR}/include
    src/jni
)

target_link_libraries(arachnid_native PRIVATE arachnid_core)

if(ANDROID)
    set_target_properties(arachnid_native PROPERTIES
        PREFIX "lib"
        OUTPUT_NAME "arachnid_native"
    )
    target_compile_options(arachnid_native PRIVATE -Wall -Wextra -Wno-unused-parameter)
    target_link_options(arachnid_native PRIVATE "-Wl,-z,max-page-size=16384")
    find_library(log-lib log)
    find_library(android-lib android)
    target_link_libraries(arachnid_native PRIVATE ${log-lib} ${android-lib})
    # Vulkan: the NDK ships a loader stub. Linking against it is optional at
    # runtime because vkCreateInstance fails gracefully on devices without it.
    find_library(vulkan-lib vulkan)
    if(vulkan-lib)
        target_link_libraries(arachnid_native PRIVATE ${vulkan-lib})
    endif()
endif()
