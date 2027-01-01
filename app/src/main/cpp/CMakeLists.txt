cmake_minimum_required(VERSION 3.22.1)
project(loomis_llama LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

include(FetchContent)

# Fetch upstream llama.cpp v1.3.0 (verified API signatures in loomis_llama.cpp).
# Keep the build minimal: static llama library only, no tests/tools/server/curl/openssl/llamafile.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_UI OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_CURL OFF CACHE BOOL "" FORCE)
set(LLAMA_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE OFF CACHE BOOL "" FORCE)
set(GGML_RPC OFF CACHE BOOL "" FORCE)

# Optional Vulkan GPU offload when glslc is available in the build environment.
find_program(GLSLC_EXEC glslc)
if(GLSLC_EXEC AND DEFINED ENV{LOOMIS_ENABLE_VULKAN} AND "$ENV{LOOMIS_ENABLE_VULKAN}" STREQUAL "1")
    message(STATUS "Loomis AI: Enabling GGML_VULKAN with ${GLSLC_EXEC}")
    set(GGML_VULKAN ON CACHE BOOL "" FORCE)
else()
    message(STATUS "Loomis AI: Building llama.cpp CPU backend (NEON on arm64-v8a)")
    set(GGML_VULKAN OFF CACHE BOOL "" FORCE)
endif()

FetchContent_Declare(
    llama_cpp
    GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
    GIT_TAG v1.3.0
    GIT_SHALLOW TRUE
)
FetchContent_MakeAvailable(llama_cpp)

add_library(loomis_llama SHARED loomis_llama.cpp)

target_include_directories(loomis_llama PRIVATE
    ${llama_cpp_SOURCE_DIR}/include
    ${llama_cpp_SOURCE_DIR}/ggml/include
)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    target_compile_options(loomis_llama PRIVATE -O3 -fvisibility=hidden)
else()
    target_compile_options(loomis_llama PRIVATE -O3 -fvisibility=hidden)
endif()

find_library(log-lib log)
find_library(android-lib android)

target_link_libraries(loomis_llama
    PRIVATE
    llama
    ${log-lib}
    ${android-lib}
)
