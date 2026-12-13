cmake_minimum_required(VERSION 3.22.1)
project(tea_bench_llm LANGUAGES C CXX)

include(FetchContent)
set(LLAMA_TAG b13171)
set(LLAMA_SHA 87436fb8d5c089eb4949cb6cc5374108dfb30617b9f57cf4f886295cc4133499)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(LLAMA_BUILD_COMMON ON CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_IS_DEV OFF CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(FETCHCONTENT_BASE_DIR "${CMAKE_CURRENT_LIST_DIR}/../../../build/llama-source" CACHE PATH "" FORCE)

FetchContent_Declare(llama
    URL "https://codeload.github.com/ggml-org/llama.cpp/tar.gz/refs/tags/${LLAMA_TAG}"
    URL_HASH "SHA256=${LLAMA_SHA}"
    TLS_VERIFY ON)
FetchContent_MakeAvailable(llama)

add_library(tea-llm SHARED bridge.cpp)
file(SHA256 "${CMAKE_CURRENT_LIST_DIR}/bridge.cpp" BRIDGE_SHA)
set_property(DIRECTORY APPEND PROPERTY CMAKE_CONFIGURE_DEPENDS bridge.cpp)
target_compile_features(tea-llm PRIVATE cxx_std_17)
target_compile_definitions(tea-llm PRIVATE
    TEA_LLAMA_BUILD="${LLAMA_TAG}/${LLAMA_SHA}/${BRIDGE_SHA}/${CMAKE_CXX_COMPILER_VERSION}/${ANDROID_ABI}/${CMAKE_BUILD_TYPE}")
target_link_libraries(tea-llm PRIVATE llama-common log)
target_link_options(tea-llm PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,--exclude-libs,ALL")
