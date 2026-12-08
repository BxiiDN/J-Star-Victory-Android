# libjsxhost.so: the launcher's native library (game process host, driver probe and benchmark), plus the
# libadrenotools hook libraries (libmain_hook.so, libhook_impl.so, libfile_redirect_hook.so, libgsl_alloc_hook.so)
# that must sit in the APK's nativeLibraryDir for custom drivers. Built by Gradle (externalNativeBuild) for arm64-v8a.
cmake_minimum_required(VERSION 3.22)
project(jsxhost C CXX)

if(NOT ANDROID OR NOT CMAKE_ANDROID_ARCH_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "libjsxhost is arm64-v8a Android only")
endif()

get_filename_component(JSX_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/../.." ABSOLUTE)
set(BUILD_SHARED_LIBS OFF)
add_subdirectory("${JSX_ROOT}/third_party/libadrenotools" adrenotools)

add_library(jsxhost SHARED jsx_host.c jsx_driver.c jsx_vkprobe.c)
target_include_directories(jsxhost PRIVATE "${JSX_ROOT}/native/include" "${CMAKE_CURRENT_SOURCE_DIR}")
target_compile_options(jsxhost PRIVATE -Wall -Wextra -Wno-unused-parameter -Wno-missing-field-initializers)
target_link_libraries(jsxhost PRIVATE adrenotools android log dl)
target_link_options(jsxhost PRIVATE "-Wl,--no-undefined" "-Wl,-z,max-page-size=16384")
