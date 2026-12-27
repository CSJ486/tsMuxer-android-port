#ifndef TSMUXER_ANDROID_ENGINE_BRIDGE_H_
#define TSMUXER_ANDROID_ENGINE_BRIDGE_H_

#include <cstdint>
#include <stdexcept>
#include <string>

/**
 * Bridge hooks connecting the upstream tsMuxer C++ engine to the Android JNI layer.
 * All callbacks are implemented in app/src/main/cpp/jni/native-lib.cpp.
 *
 * Original tsMuxer copyright notices are preserved in all upstream source files.
 */
class TsMuxerCancelledException final : public std::runtime_error
{
   public:
    TsMuxerCancelledException() : std::runtime_error("Muxing cancelled by user.") {}
};

void tsmuxer_android_log(unsigned level, const std::string& message);
void tsmuxer_android_report_progress(double percent, int64_t processedBytes, int64_t totalBytes);
bool tsmuxer_android_is_cancelled();

#endif  // TSMUXER_ANDROID_ENGINE_BRIDGE_H_
