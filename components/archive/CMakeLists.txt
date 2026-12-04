set(sdk ${CMAKE_CURRENT_LIST_DIR}/../../third_party/lzma-sdk/C)

add_library(lzma_dec STATIC
    ${sdk}/7zAlloc.c ${sdk}/7zArcIn.c ${sdk}/7zBuf.c ${sdk}/7zCrc.c ${sdk}/7zCrcOpt.c ${sdk}/7zDec.c
    ${sdk}/7zFile.c ${sdk}/7zStream.c ${sdk}/Bcj2.c ${sdk}/Bra.c ${sdk}/Bra86.c ${sdk}/BraIA64.c
    ${sdk}/CpuArch.c ${sdk}/Delta.c ${sdk}/Lzma2Dec.c ${sdk}/LzmaDec.c)
target_include_directories(lzma_dec PUBLIC ${sdk})
target_compile_definitions(lzma_dec PUBLIC Z7_EXTRACT_ONLY Z7_ST)
set_target_properties(lzma_dec PROPERTIES POSITION_INDEPENDENT_CODE ON C_VISIBILITY_PRESET hidden)

add_library(lunaris_archive SHARED src/sevenzip.c src/jni.c)
set_target_properties(lunaris_archive PROPERTIES C_STANDARD 23 C_STANDARD_REQUIRED ON C_VISIBILITY_PRESET hidden)
target_compile_options(lunaris_archive PRIVATE -Wall -Wextra -Wno-unused-parameter)
target_link_libraries(lunaris_archive PRIVATE lzma_dec)
target_link_options(lunaris_archive PRIVATE -Wl,--no-undefined)
