cmake_minimum_required(VERSION 3.22.1)
project(ds_bridge C)

include(FetchContent)
set(LIBUSB_BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LIBUSB_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LIBUSB_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LIBUSB_INSTALL OFF CACHE BOOL "" FORCE)
FetchContent_Declare(libusb
    GIT_REPOSITORY https://github.com/libusb/libusb.git
    GIT_TAG v1.0.27
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(libusb)

find_package(Threads REQUIRED)
add_library(ds_bridge SHARED ds_bridge.c)
target_include_directories(ds_bridge PRIVATE ${libusb_SOURCE_DIR}/libusb)
target_link_libraries(ds_bridge PRIVATE usb-1.0 log Threads::Threads)
target_compile_options(ds_bridge PRIVATE -Wall -Wextra)
