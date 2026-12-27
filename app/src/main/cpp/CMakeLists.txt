cmake_minimum_required(VERSION 3.10.2)
project(tsmuxer_android LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_CXX_EXTENSIONS OFF)

# Real upstream version string from root CMakeLists.txt
set(TSMUXER_VERSION "2.6.16-android")
option(TSMUXER_WITH_FREETYPE "Enable FreeType2 SRT text-to-PGS subtitle rendering" OFF)

set(TSMUXER_ROOT "${CMAKE_CURRENT_SOURCE_DIR}/tsmuxer")
set(LIBMEDIATION_DIR "${TSMUXER_ROOT}/libmediation")
set(TSMUXER_DIR "${TSMUXER_ROOT}/tsMuxer")

# ----------------------------------------------------------------------------
# libmediation (static) - original upstream sources
# ----------------------------------------------------------------------------
add_library(mediation STATIC
    ${LIBMEDIATION_DIR}/types/types.cpp
    ${LIBMEDIATION_DIR}/system/terminatablethread.cpp
    ${LIBMEDIATION_DIR}/fs/osdep/file_unix.cpp
    ${LIBMEDIATION_DIR}/fs/osdep/directory_unix.cpp
)
target_include_directories(mediation PUBLIC ${LIBMEDIATION_DIR})
target_compile_definitions(mediation PRIVATE
    -D_FILE_OFFSET_BITS=64
    -DTSMUXER_ANDROID=1
)

# ----------------------------------------------------------------------------
# tsMuxer core engine (static) - original upstream sources (excluding CLI main.cpp)
# ----------------------------------------------------------------------------
set(TSMUXER_CORE_SOURCES
    ${TSMUXER_DIR}/aac.cpp
    ${TSMUXER_DIR}/aacStreamReader.cpp
    ${TSMUXER_DIR}/abstractDemuxer.cpp
    ${TSMUXER_DIR}/abstractMuxer.cpp
    ${TSMUXER_DIR}/ac3Codec.cpp
    ${TSMUXER_DIR}/ac3StreamReader.cpp
    ${TSMUXER_DIR}/avCodecs.cpp
    ${TSMUXER_DIR}/bitStream.cpp
    ${TSMUXER_DIR}/blurayHelper.cpp
    ${TSMUXER_DIR}/bufferedFileReader.cpp
    ${TSMUXER_DIR}/bufferedFileWriter.cpp
    ${TSMUXER_DIR}/bufferedReader.cpp
    ${TSMUXER_DIR}/bufferedReaderManager.cpp
    ${TSMUXER_DIR}/combinedH264Demuxer.cpp
    ${TSMUXER_DIR}/convertUTF.cpp
    ${TSMUXER_DIR}/dtsStreamReader.cpp
    ${TSMUXER_DIR}/dvbSubStreamReader.cpp
    ${TSMUXER_DIR}/h264StreamReader.cpp
    ${TSMUXER_DIR}/hevc.cpp
    ${TSMUXER_DIR}/hevcStreamReader.cpp
    ${TSMUXER_DIR}/ioContextDemuxer.cpp
    ${TSMUXER_DIR}/iso_writer.cpp
    ${TSMUXER_DIR}/lpcmStreamReader.cpp
    ${TSMUXER_DIR}/matroskaDemuxer.cpp
    ${TSMUXER_DIR}/matroskaParser.cpp
    ${TSMUXER_DIR}/metaDemuxer.cpp
    ${TSMUXER_DIR}/mlpCodec.cpp
    ${TSMUXER_DIR}/mlpStreamReader.cpp
    ${TSMUXER_DIR}/movDemuxer.cpp
    ${TSMUXER_DIR}/mp3Codec.cpp
    ${TSMUXER_DIR}/mpeg2StreamReader.cpp
    ${TSMUXER_DIR}/mpegAudioStreamReader.cpp
    ${TSMUXER_DIR}/mpegStreamReader.cpp
    ${TSMUXER_DIR}/mpegVideo.cpp
    ${TSMUXER_DIR}/muxerManager.cpp
    ${TSMUXER_DIR}/nalUnits.cpp
    ${TSMUXER_DIR}/pesPacket.cpp
    ${TSMUXER_DIR}/programStreamDemuxer.cpp
    ${TSMUXER_DIR}/pgsStreamReader.cpp
    ${TSMUXER_DIR}/simplePacketizerReader.cpp
    ${TSMUXER_DIR}/singleFileMuxer.cpp
    ${TSMUXER_DIR}/srtStreamReader.cpp
    ${TSMUXER_DIR}/textSubtitles.cpp
    ${TSMUXER_DIR}/textSubtitlesRender.cpp
    ${TSMUXER_DIR}/tsDemuxer.cpp
    ${TSMUXER_DIR}/tsMuxer.cpp
    ${TSMUXER_DIR}/tsPacket.cpp
    ${TSMUXER_DIR}/utf8Converter.cpp
    ${TSMUXER_DIR}/vc1Parser.cpp
    ${TSMUXER_DIR}/vc1StreamReader.cpp
    ${TSMUXER_DIR}/vod_common.cpp
    ${TSMUXER_DIR}/vvc.cpp
    ${TSMUXER_DIR}/vvcStreamReader.cpp
    ${TSMUXER_DIR}/wave.cpp
)

if(TSMUXER_WITH_FREETYPE)
    find_package(Freetype REQUIRED)
    list(APPEND TSMUXER_CORE_SOURCES ${TSMUXER_DIR}/osdep/textSubtitlesRenderFT.cpp)
endif()

add_library(tsmuxer_core STATIC ${TSMUXER_CORE_SOURCES})
target_include_directories(tsmuxer_core PUBLIC
    ${TSMUXER_DIR}
    ${LIBMEDIATION_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/jni
)
target_compile_definitions(tsmuxer_core PUBLIC
    -DTSMUXER_VERSION="${TSMUXER_VERSION}"
    -DTSMUXER_ANDROID=1
    -D_FILE_OFFSET_BITS=64
)
if(TSMUXER_WITH_FREETYPE)
    target_compile_definitions(tsmuxer_core PUBLIC -DTSMUXER_WITH_FREETYPE=1)
    target_include_directories(tsmuxer_core PRIVATE ${FREETYPE_INCLUDE_DIRS})
    target_link_libraries(tsmuxer_core ${FREETYPE_LIBRARIES})
endif()

# Android NDK provides real system zlib (libz.so + zlib.h)
target_link_libraries(tsmuxer_core mediation z log)

# ----------------------------------------------------------------------------
# JNI shared library exposing real tsMuxer engine to Kotlin
# ----------------------------------------------------------------------------
add_library(tsmuxer_jni SHARED
    ${CMAKE_CURRENT_SOURCE_DIR}/jni/native-lib.cpp
)
target_include_directories(tsmuxer_jni PRIVATE
    ${TSMUXER_DIR}
    ${LIBMEDIATION_DIR}
    ${CMAKE_CURRENT_SOURCE_DIR}/jni
)
target_compile_definitions(tsmuxer_jni PRIVATE
    -DTSMUXER_VERSION="${TSMUXER_VERSION}"
    -DTSMUXER_ANDROID=1
    -D_FILE_OFFSET_BITS=64
)
target_link_libraries(tsmuxer_jni
    tsmuxer_core
    mediation
    z
    log
    android
)
