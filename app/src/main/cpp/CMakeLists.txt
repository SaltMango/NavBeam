cmake_minimum_required(VERSION 3.24)
project(NavBeamHeadless LANGUAGES C CXX)

# Build the Android SDK and the owner-thread adapter in one shared object.
# The Maven AAR hides core symbols and exposes no snapshotter destructor.
include(FetchContent)
set(MLN_WITH_OPENGL ON)
set(MLN_DRAWABLE_RENDERER ON CACHE BOOL "")
set(MLN_LEGACY_RENDERER OFF CACHE BOOL "")
set(MLN_WITH_WERROR ON CACHE BOOL "" FORCE)
set(CMAKE_POLICY_VERSION_MINIMUM 3.10)
set(pin 57f42d92302963e21c37601bc6f0e5bf4a4d48df)
if(NAVBEAM_MAPLIBRE_SOURCE)
    set(FETCHCONTENT_SOURCE_DIR_MAPLIBRE_NATIVE "${NAVBEAM_MAPLIBRE_SOURCE}")
endif()
FetchContent_Declare(maplibre_native
    GIT_REPOSITORY https://github.com/maplibre/maplibre-native.git
    GIT_TAG android-v11.8.0
    GIT_SHALLOW TRUE
    GIT_SUBMODULES vendor/earcut.hpp vendor/polylabel vendor/protozero vendor/vector-tile
        vendor/wagyu vendor/unique_resource vendor/benchmark vendor/eternal vendor/mapbox-base
        vendor/googletest vendor/cpp-httplib vendor/boost vendor/unordered_dense vendor/PMTiles
    SOURCE_SUBDIR platform/android/MapLibreAndroid/src/cpp)
FetchContent_MakeAvailable(maplibre_native)
execute_process(COMMAND git rev-parse HEAD WORKING_DIRECTORY "${maplibre_native_SOURCE_DIR}"
    OUTPUT_VARIABLE revision OUTPUT_STRIP_TRAILING_WHITESPACE COMMAND_ERROR_IS_FATAL ANY)
if(NOT revision STREQUAL pin)
    message(FATAL_ERROR "MapLibre source must match android-v11.8.0 (${pin})")
endif()
target_sources(maplibre PRIVATE "${CMAKE_CURRENT_SOURCE_DIR}/headless.cpp")
set_target_properties(maplibre PROPERTIES OUTPUT_NAME navbeam_maplibre CXX_STANDARD 20)
target_link_options(maplibre PRIVATE -Wl,-z,max-page-size=16384)
