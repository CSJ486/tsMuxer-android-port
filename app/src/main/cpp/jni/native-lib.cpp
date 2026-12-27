#include <android/log.h>
#include <jni.h>

#include <atomic>
#include <chrono>
#include <cmath>
#include <iomanip>
#include <mutex>
#include <sstream>
#include <string>
#include <vector>

#include "android_engine_bridge.h"

#include <fs/directory.h>
#include <fs/systemlog.h>
#include <fs/textfile.h>

#include "blank_patterns.h"
#include "blurayHelper.h"
#include "iso_writer.h"
#include "metaDemuxer.h"
#include "mpegStreamReader.h"
#include "muxerManager.h"
#include "singleFileMuxer.h"
#include "tsMuxer.h"
#include "vodCoreException.h"
#include "vod_common.h"

namespace
{
constexpr const char* LOG_TAG = "TsMuxerNative";

// Return codes shared with Kotlin TsMuxerNative
constexpr jint RESULT_OK = 0;
constexpr jint RESULT_ERR_RUNTIME = -1;
constexpr jint RESULT_ERR_VOD_CORE = -2;
constexpr jint RESULT_ERR_BITSTREAM = -3;
constexpr jint RESULT_ERR_UNKNOWN = -4;
constexpr jint RESULT_ERR_BUSY = -5;
constexpr jint RESULT_ERR_CANCELLED = -6;
constexpr jint RESULT_ERR_INVALID_ARGS = -7;

JavaVM* gJvm = nullptr;
std::mutex gCallbackMutex;
jobject gCallbackObj = nullptr;
jmethodID gOnLogMethod = nullptr;
jmethodID gOnProgressMethod = nullptr;

std::mutex gEngineMutex;
std::atomic<bool> gIsRunning{false};
std::atomic<bool> gCancelRequested{false};

class ScopedJniEnv
{
   public:
    ScopedJniEnv() : m_env(nullptr), m_attached(false)
    {
        if (!gJvm)
            return;
        jint status = gJvm->GetEnv(reinterpret_cast<void**>(&m_env), JNI_VERSION_1_6);
        if (status == JNI_EDETACHED)
        {
            if (gJvm->AttachCurrentThread(&m_env, nullptr) == JNI_OK)
                m_attached = true;
            else
                m_env = nullptr;
        }
    }
    ~ScopedJniEnv()
    {
        if (m_attached && gJvm)
            gJvm->DetachCurrentThread();
    }
    JNIEnv* get() const { return m_env; }

   private:
    JNIEnv* m_env;
    bool m_attached;
};

int toAndroidLogPriority(unsigned level)
{
    if (level <= LT_FATAL_ERROR)
        return ANDROID_LOG_FATAL;
    if (level == LT_ERROR)
        return ANDROID_LOG_ERROR;
    if (level == LT_WARN)
        return ANDROID_LOG_WARN;
    if (level == LT_INFO)
        return ANDROID_LOG_INFO;
    return ANDROID_LOG_DEBUG;
}

std::string jsonEscape(const std::string& input)
{
    std::ostringstream oss;
    for (unsigned char c : input)
    {
        switch (c)
        {
        case '"':
            oss << "\\\"";
            break;
        case '\\':
            oss << "\\\\";
            break;
        case '\b':
            oss << "\\b";
            break;
        case '\f':
            oss << "\\f";
            break;
        case '\n':
            oss << "\\n";
            break;
        case '\r':
            oss << "\\r";
            break;
        case '\t':
            oss << "\\t";
            break;
        default:
            if (c < 0x20)
            {
                oss << "\\u" << std::hex << std::setw(4) << std::setfill('0') << static_cast<int>(c) << std::dec;
            }
            else
            {
                oss << static_cast<char>(c);
            }
            break;
        }
    }
    return oss.str();
}

std::string jstringToStd(JNIEnv* env, jstring jstr)
{
    if (!jstr)
        return "";
    const char* chars = env->GetStringUTFChars(jstr, nullptr);
    if (!chars)
        return "";
    std::string result(chars);
    env->ReleaseStringUTFChars(jstr, chars);
    return result;
}

void clearCallbackLocked(JNIEnv* env)
{
    if (gCallbackObj && env)
    {
        env->DeleteGlobalRef(gCallbackObj);
    }
    gCallbackObj = nullptr;
    gOnLogMethod = nullptr;
    gOnProgressMethod = nullptr;
}

void setCallback(JNIEnv* env, jobject callback)
{
    std::lock_guard<std::mutex> lock(gCallbackMutex);
    clearCallbackLocked(env);
    if (!callback)
        return;
    jclass cls = env->GetObjectClass(callback);
    if (!cls)
        return;
    jmethodID onLog = env->GetMethodID(cls, "onLog", "(ILjava/lang/String;)V");
    jmethodID onProgress = env->GetMethodID(cls, "onProgress", "(DJJ)V");
    env->DeleteLocalRef(cls);
    if (env->ExceptionCheck())
    {
        env->ExceptionClear();
        return;
    }
    if (onLog && onProgress)
    {
        gCallbackObj = env->NewGlobalRef(callback);
        gOnLogMethod = onLog;
        gOnProgressMethod = onProgress;
    }
}

void clearCallbackSafe(JNIEnv* env)
{
    std::lock_guard<std::mutex> lock(gCallbackMutex);
    clearCallbackLocked(env);
}

// Mirror of upstream tsMuxer/main.cpp checkBluRayMux()
DiskType checkBluRayMuxMeta(const char* metaFileName, int& autoChapterLen, std::vector<double>& customChaptersList,
                            int& firstMplsOffset, int& firstM2tsOffset, bool& insertBlankPL, int& blankNum,
                            bool& stereoMode, std::string& isoDiskLabel)
{
    autoChapterLen = 0;
    stereoMode = false;
    TextFile file(metaFileName, File::ofRead);
    std::string str;
    file.readLine(str);
    DiskType result = DiskType::NONE;
    while (!str.empty())
    {
        if (strStartWith(str, "MUXOPT"))
        {
            std::vector<std::string> params = splitQuotedStr(str.c_str(), ' ');
            for (const auto& param : params)
            {
                std::vector<std::string> paramPair = splitStr(trimStr(param).c_str(), '=');
                if (paramPair.empty())
                    continue;
                if (paramPair[0] == "--auto-chapters" && paramPair.size() > 1)
                    autoChapterLen = strToInt32(paramPair[1].c_str()) * 60;
                else if (paramPair[0] == "--custom-chapters" && paramPair.size() > 1)
                {
                    std::vector<std::string> chapList = splitStr(paramPair[1].c_str(), ';');
                    for (const std::string& chap : chapList) customChaptersList.push_back(timeToFloat(chap));
                }
                else if (paramPair[0] == "--mplsOffset" && paramPair.size() > 1)
                {
                    firstMplsOffset = strToInt32(paramPair[1].c_str());
                    if (firstMplsOffset < 0 || firstMplsOffset > 1999)
                        THROW(ERR_COMMON, "Invalid mpls offset " << firstMplsOffset)
                }
                else if (paramPair[0] == "--blankOffset" && paramPair.size() > 1)
                {
                    blankNum = strToInt32(paramPair[1].c_str());
                    if (blankNum < 0 || blankNum > 1999)
                        THROW(ERR_COMMON, "Invalid blank playlist offset " << blankNum)
                }
                else if (paramPair[0] == "--m2tsOffset" && paramPair.size() > 1)
                {
                    firstM2tsOffset = strToInt32(paramPair[1].c_str());
                    if (firstM2tsOffset < 0 || firstM2tsOffset > 99999)
                        THROW(ERR_COMMON, "Invalid m2ts offset " << firstM2tsOffset)
                }
                else if (paramPair[0] == "--insertBlankPL")
                    insertBlankPL = true;
                else if (paramPair[0] == "--label" && paramPair.size() > 1)
                    isoDiskLabel = unquoteStr(paramPair[1]);
            }

            if (str.find("--blu-ray-v3") != std::string::npos)
                V3_flags |= HDMV_V3;

            if (str.find("--blu-ray") != std::string::npos)
                result = DiskType::BLURAY;
            else if (str.find("--avchd") != std::string::npos)
                result = DiskType::AVCHD;
            else
                result = DiskType::NONE;
        }
        else if (strStartWith(str, "V_MPEG4/ISO/MVC"))
        {
            stereoMode = true;
        }
        file.readLine(str);
    }
    return result;
}

std::string getBlurayStreamDirAndroid(const std::string& mplsName)
{
    std::string dirName = extractFileDir(mplsName);
    dirName = toNativeSeparators(dirName);
    if (dirName.empty())
        return "";
    size_t tmp = dirName.substr(0, dirName.size() - 1).find_last_of(getDirSeparator());
    if (tmp != std::string::npos)
    {
        dirName = dirName.substr(0, tmp + 1);
        if (strEndWith(dirName, std::string("BACKUP") + getDirSeparator()))
        {
            if (dirName.empty())
                return "";
            tmp = dirName.substr(0, dirName.size() - 1).find_last_of(getDirSeparator());
            if (tmp == std::string::npos)
                return "";
            dirName = dirName.substr(0, tmp + 1);
        }
        return dirName + std::string("STREAM") + getDirSeparator();
    }
    return "";
}

void muxBlankPLAndroid(BufferedReaderManager& readManager, TSMuxerFactory& tsMuxerFactory, const std::string& tempDir,
                       BlurayHelper& blurayHelper, const PIDListMap& pidList, DiskType dt, int blankNum)
{
    unsigned videoWidth = 1920;
    unsigned videoHeight = 1080;
    double fps = 23.976;
    for (const auto& entry : pidList)
    {
        const PMTStreamInfo& streamInfo = entry.second;
        const auto streamReader = dynamic_cast<const MPEGStreamReader*>(streamInfo.m_codecReader);
        if (streamReader)
        {
            videoWidth = streamReader->getStreamWidth();
            videoHeight = streamReader->getStreamHeight();
            fps = streamReader->getFPS();
            break;
        }
    }
    uint8_t* pattern;
    int patternSize;
    bool isNtsc = videoWidth <= 854 && videoHeight <= 480 && (std::fabs(25 - fps) >= 0.5 && std::fabs(50 - fps) >= 0.5);
    bool isPal = videoWidth <= 1024 && videoHeight <= 576 && (std::fabs(25 - fps) < 0.5 || std::fabs(50 - fps) < 0.5);
    if (isNtsc)
    {
        pattern = pattern_ntsc;
        patternSize = sizeof(pattern_ntsc);
    }
    else if (isPal)
    {
        pattern = pattern_pal;
        patternSize = sizeof(pattern_pal);
    }
    else if (videoWidth >= 1300)
    {
        pattern = pattern_1920;
        patternSize = sizeof(pattern_1920);
    }
    else
    {
        pattern = pattern_1280;
        patternSize = sizeof(pattern_1280);
    }
    auto fnameTime = std::chrono::duration_cast<std::chrono::microseconds>(
                         std::chrono::high_resolution_clock::now().time_since_epoch())
                         .count();
    std::string dirPrefix = closeDirPath(tempDir, '/');
    std::string tmpFileName = dirPrefix + "blank_" + std::to_string(fnameTime) + ".264";
    File file;
    if (!file.open(tmpFileName.c_str(), File::ofWrite))
        THROW(ERR_COMMON, "can't create blank temp file " << tmpFileName)
    for (int i = 0; i < 3; ++i)
    {
        if (file.write(pattern, patternSize) != patternSize)
        {
            deleteFile(tmpFileName);
            THROW(ERR_COMMON, "can't write data to blank temp file " << tmpFileName)
        }
    }
    file.close();
    std::map<std::string, std::string> videoParams;
    videoParams["insertSEI"];
    videoParams["fps"] = "23.976";
    {
        MuxerManager muxerManager(readManager, tsMuxerFactory);
        muxerManager.parseMuxOpt("MUXOPT --no-pcr-on-video-pid --vbr --avchd --vbv-len=500");
        muxerManager.addStream("V_MPEG4/ISO/AVC", tmpFileName, videoParams);
        std::string dstFile = blurayHelper.m2tsFileName(blankNum);
        muxerManager.doMux(dstFile, &blurayHelper);

        auto tsMuxer = dynamic_cast<TSMuxer*>(muxerManager.getMainMuxer());
        blurayHelper.createMPLSFile(tsMuxer, nullptr, 0, std::vector<double>(), dt, blankNum, false);
        blurayHelper.createCLPIFile(tsMuxer, blankNum, true);
    }
    deleteFile(tmpFileName);
}

std::string buildInspectJson(const DetectStreamRez& streamInfo, MPLSParser* mplsParser, bool isSubMode,
                             const std::string& sourcePath)
{
    std::ostringstream out;
    out << "{\"ok\":true";
    out << ",\"source\":\"" << jsonEscape(sourcePath) << "\"";
    out << ",\"durationNano\":" << streamInfo.fileDurationNano;
    out << ",\"durationFormatted\":\""
        << jsonEscape(streamInfo.fileDurationNano > 0 ? floatToTime(static_cast<double>(streamInfo.fileDurationNano) / 1e9)
                                                      : "")
        << "\"";

    out << ",\"tracks\":[";
    bool firstTrack = true;
    for (size_t i = 0; i < streamInfo.streams.size(); ++i)
    {
        CheckStreamRez s = streamInfo.streams[i];
        if (!firstTrack)
            out << ",";
        firstTrack = false;

        if (mplsParser && s.codecInfo.codecID)
        {
            MPLSStreamInfo mplsStreamInfo = mplsParser->getStreamByPID(s.trackID);
            if (mplsStreamInfo.streamPID)
            {
                if (mplsStreamInfo.isSecondary)
                    s.isSecondary = true;
            }
            else if (!(s.codecInfo.codecID == CODEC_V_MPEG4_H264_DEP && mplsParser->isDependStreamExist))
            {
                s.unused = true;
            }
        }

        std::string descr = s.streamDescr;
        std::string displayName = s.codecInfo.codecID ? s.codecInfo.displayName : "";
        if (s.codecInfo.codecID && isSubMode && s.codecInfo.codecID == CODEC_S_PGS)
            displayName += " (depended view)";

        int subTrack = 0;
        if (s.multiSubStream)
            subTrack = (s.codecInfo.codecID == CODEC_V_MPEG4_H264_DEP ? 1 : 2);

        out << "{";
        out << "\"trackId\":" << s.trackID;
        out << ",\"detected\":" << (s.codecInfo.codecID ? "true" : "false");
        out << ",\"codecId\":\"" << jsonEscape(s.codecInfo.codecID ? s.codecInfo.programName : "") << "\"";
        out << ",\"displayName\":\"" << jsonEscape(displayName) << "\"";
        out << ",\"description\":\"" << jsonEscape(descr) << "\"";
        out << ",\"lang\":\"" << jsonEscape(s.lang) << "\"";
        out << ",\"delay\":" << s.delay;
        out << ",\"secondary\":" << (s.isSecondary ? "true" : "false");
        out << ",\"unused\":" << (s.unused ? "true" : "false");
        out << ",\"subTrack\":" << subTrack;
        out << "}";
    }
    out << "]";

    out << ",\"chapters\":[";
    for (size_t j = 0; j < streamInfo.chapters.size(); ++j)
    {
        if (j > 0)
            out << ",";
        out << "\"" << jsonEscape(floatToTime(static_cast<double>(streamInfo.chapters[j].start) / 1e9)) << "\"";
    }
    out << "]";
    out << "}";
    return out.str();
}

std::string buildErrorJson(const std::string& message, int code)
{
    std::ostringstream out;
    out << "{\"ok\":false,\"errorCode\":" << code << ",\"error\":\"" << jsonEscape(message) << "\"}";
    return out.str();
}

}  // namespace

// ----------------------------------------------------------------------------
// Bridge hooks called from patched upstream tsMuxer code
// ----------------------------------------------------------------------------
void tsmuxer_android_log(unsigned level, const std::string& message)
{
    __android_log_write(toAndroidLogPriority(level), LOG_TAG, message.c_str());

    std::lock_guard<std::mutex> lock(gCallbackMutex);
    if (!gCallbackObj || !gOnLogMethod)
        return;
    ScopedJniEnv scoped;
    JNIEnv* env = scoped.get();
    if (!env)
        return;
    jstring jmsg = env->NewStringUTF(message.c_str());
    if (jmsg)
    {
        env->CallVoidMethod(gCallbackObj, gOnLogMethod, static_cast<jint>(level), jmsg);
        env->DeleteLocalRef(jmsg);
        if (env->ExceptionCheck())
            env->ExceptionClear();
    }
}

void tsmuxer_android_report_progress(double percent, int64_t processedBytes, int64_t totalBytes)
{
    std::lock_guard<std::mutex> lock(gCallbackMutex);
    if (!gCallbackObj || !gOnProgressMethod)
        return;
    ScopedJniEnv scoped;
    JNIEnv* env = scoped.get();
    if (!env)
        return;
    env->CallVoidMethod(gCallbackObj, gOnProgressMethod, static_cast<jdouble>(percent),
                        static_cast<jlong>(processedBytes), static_cast<jlong>(totalBytes));
    if (env->ExceptionCheck())
        env->ExceptionClear();
}

bool tsmuxer_android_is_cancelled() { return gCancelRequested.load(std::memory_order_acquire); }

// ----------------------------------------------------------------------------
// JNI entry points
// ----------------------------------------------------------------------------
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void* /*reserved*/)
{
    gJvm = vm;
    return JNI_VERSION_1_6;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_tsmuxerandroid_engine_TsMuxerNative_nativeInit(JNIEnv* /*env*/, jobject /*thiz*/)
{
    tsmuxer_android_log(LT_INFO, std::string("tsMuxeR native engine initialized. Version: ") + TSMUXER_VERSION);
    return JNI_TRUE;
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_tsmuxerandroid_engine_TsMuxerNative_nativeGetVersion(JNIEnv* env, jobject /*thiz*/)
{
    return env->NewStringUTF(TSMUXER_VERSION);
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_example_tsmuxerandroid_engine_TsMuxerNative_nativeSupportsSrtRendering(JNIEnv* /*env*/, jobject /*thiz*/)
{
#ifdef TSMUXER_WITH_FREETYPE
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_example_tsmuxerandroid_engine_TsMuxerNative_nativeInspectMedia(JNIEnv* env, jobject /*thiz*/, jstring jPath)
{
    const std::string path = jstringToStd(env, jPath);
    if (path.empty())
        return env->NewStringUTF(buildErrorJson("Empty media path.", RESULT_ERR_INVALID_ARGS).c_str());

    if (!gEngineMutex.try_lock())
        return env->NewStringUTF(buildErrorJson("Engine is currently busy with another operation.", RESULT_ERR_BUSY).c_str());

    struct UnlockGuard
    {
        std::mutex& m;
        ~UnlockGuard() { m.unlock(); }
    } guard{gEngineMutex};

    try
    {
        BufferedReaderManager readManager(2, DEFAULT_FILE_BLOCK_SIZE, DEFAULT_FILE_BLOCK_SIZE + MAX_AV_PACKET_SIZE,
                                          DEFAULT_FILE_BLOCK_SIZE / 2);
        std::string fileExt = strToLowerCase(extractFileExt(path));
        if (fileExt == "mpls" || fileExt == "mpl")
        {
            if (path.rfind("androidfd://", 0) == 0)
            {
                return env->NewStringUTF(
                    buildErrorJson(
                        "MPLS/MPL playlists reference sibling STREAM/*.m2ts files and cannot be inspected from an "
                        "isolated single-file descriptor. Select the .m2ts/.mts stream file directly.",
                        RESULT_ERR_INVALID_ARGS)
                        .c_str());
            }
            bool shortExt = (fileExt == "mpl");
            MPLSParser mplsParser;
            mplsParser.parse(path.c_str());
            std::string streamDir = getBlurayStreamDirAndroid(path);
            std::string mediaExt = shortExt ? ".MTS" : ".m2ts";
            std::string ssifExt = shortExt ? ".SIF" : ".ssif";
            bool mode3D = mplsParser.isDependStreamExist;
            bool switchToSsif = false;
            if (mplsParser.m_playItems.empty())
                return env->NewStringUTF(buildErrorJson("MPLS playlist contains no play items.", RESULT_ERR_RUNTIME).c_str());

            MPLSPlayItem& item = mplsParser.m_playItems[0];
            std::string itemName = streamDir + item.fileName + mediaExt;
            if (!fileExists(itemName))
                switchToSsif = true;
            if (switchToSsif)
            {
                std::string ssifName = streamDir + std::string("SSIF") + getDirSeparator() + item.fileName + ssifExt;
                if (fileExists(ssifName))
                    itemName = ssifName;
            }
            DetectStreamRez rez = METADemuxer::DetectStreamReader(readManager, itemName, false);
            std::string json = buildInspectJson(rez, &mplsParser, mode3D, itemName);
            return env->NewStringUTF(json.c_str());
        }
        else
        {
            DetectStreamRez rez = METADemuxer::DetectStreamReader(readManager, path, true);
            std::string json = buildInspectJson(rez, nullptr, false, path);
            return env->NewStringUTF(json.c_str());
        }
    }
    catch (const std::runtime_error& e)
    {
        tsmuxer_android_log(LT_ERROR, std::string("Inspection error: ") + e.what());
        return env->NewStringUTF(buildErrorJson(e.what(), RESULT_ERR_RUNTIME).c_str());
    }
    catch (const VodCoreException& e)
    {
        tsmuxer_android_log(LT_ERROR, std::string("Inspection VodCoreException: ") + e.m_errStr);
        return env->NewStringUTF(buildErrorJson(e.m_errStr, RESULT_ERR_VOD_CORE).c_str());
    }
    catch (const BitStreamException& e)
    {
        std::string msg = std::string("Bitstream exception: ") + e.what();
        tsmuxer_android_log(LT_ERROR, msg);
        return env->NewStringUTF(buildErrorJson(msg, RESULT_ERR_BITSTREAM).c_str());
    }
    catch (...)
    {
        tsmuxer_android_log(LT_ERROR, "Unknown native exception during media inspection.");
        return env->NewStringUTF(buildErrorJson("Unknown native exception during media inspection.", RESULT_ERR_UNKNOWN).c_str());
    }
}

extern "C" JNIEXPORT jint JNICALL
Java_com_example_tsmuxerandroid_engine_TsMuxerNative_nativeStartMux(JNIEnv* env, jobject /*thiz*/, jstring jMetaPath,
                                                                    jstring jOutputPath, jstring jTempDir,
                                                                    jobject callback)
{
    const std::string metaPath = jstringToStd(env, jMetaPath);
    const std::string outputPathRaw = jstringToStd(env, jOutputPath);
    const std::string tempDir = jstringToStd(env, jTempDir);

    if (metaPath.empty() || outputPathRaw.empty())
        return RESULT_ERR_INVALID_ARGS;

    if (!gEngineMutex.try_lock())
    {
        return RESULT_ERR_BUSY;
    }

    struct SessionGuard
    {
        JNIEnv* env;
        std::mutex& m;
        ~SessionGuard()
        {
            gIsRunning.store(false, std::memory_order_release);
            gCancelRequested.store(false, std::memory_order_release);
            clearCallbackSafe(env);
            m.unlock();
        }
    } guard{env, gEngineMutex};

    gIsRunning.store(true, std::memory_order_release);
    gCancelRequested.store(false, std::memory_order_release);
    setCallback(env, callback);

    // Reset upstream global V3 flag between runs to avoid state leakage across jobs
    V3_flags = 0;

    tsmuxer_android_log(LT_INFO, std::string("tsMuxeR version ") + TSMUXER_VERSION + ". github.com/justdan96/tsMuxer");

    try
    {
        BufferedReaderManager readManager(2, DEFAULT_FILE_BLOCK_SIZE, DEFAULT_FILE_BLOCK_SIZE + MAX_AV_PACKET_SIZE,
                                          DEFAULT_FILE_BLOCK_SIZE / 2);
        TSMuxerFactory tsMuxerFactory;
        SingleFileMuxerFactory singleFileMuxerFactory;

        int firstMplsOffset = 0;
        int firstM2tsOffset = 0;
        int blankNum = 1900;
        bool insertBlankPL = false;
        int autoChapterLen = 0;
        std::vector<double> customChapterList;
        bool stereoMode = false;
        std::string isoDiskLabel;

        auto startTime = std::chrono::steady_clock::now();

        DiskType dt = checkBluRayMuxMeta(metaPath.c_str(), autoChapterLen, customChapterList, firstMplsOffset,
                                         firstM2tsOffset, insertBlankPL, blankNum, stereoMode, isoDiskLabel);

        std::string fileExt = strToUpperCase(unquoteStr(extractFileExt(outputPathRaw)));
        bool muxMode = (fileExt == "M2TS" || fileExt == "TS" || fileExt == "SSIF" || fileExt == "ISO" || dt != DiskType::NONE);

        if (muxMode)
        {
            BlurayHelper blurayHelper;
            MuxerManager muxerManager(readManager, tsMuxerFactory);
            muxerManager.setAllowStereoMux(fileExt == "SSIF" || dt != DiskType::NONE);
            muxerManager.openMetaFile(metaPath);

            if (!isV3() && dt == DiskType::BLURAY && muxerManager.getHevcFound())
            {
                tsmuxer_android_log(LT_INFO, "HEVC stream detected: changing Blu-Ray version to V3.");
                V3_flags |= HDMV_V3;
            }

            std::string dstFile = unquoteStr(outputPathRaw);
            if (!isValidFileName(dstFile))
                throw std::runtime_error(std::string("Output filename is invalid: ") + dstFile);

            if (dt != DiskType::NONE)
            {
                if (!blurayHelper.open(dstFile, dt, muxerManager.totalSize(), muxerManager.getExtraISOBlocks(),
                                       muxerManager.useReproducibleIsoHeader()))
                    throw std::runtime_error(std::string("Can't create output file/folder: ") + dstFile);
                blurayHelper.setVolumeLabel(isoDiskLabel);
                blurayHelper.createBluRayDirs();
                dstFile = blurayHelper.m2tsFileName(firstM2tsOffset);
            }

            if (muxerManager.getTrackCnt() == 0)
                THROW(ERR_COMMON, "No tracks selected")

            muxerManager.doMux(dstFile, dt != DiskType::NONE ? &blurayHelper : nullptr);

            if (dt != DiskType::NONE)
            {
                blurayHelper.writeBluRayFiles(muxerManager, insertBlankPL, firstMplsOffset, blankNum, stereoMode);
                auto mainMuxer = dynamic_cast<TSMuxer*>(muxerManager.getMainMuxer());
                auto subMuxer = dynamic_cast<TSMuxer*>(muxerManager.getSubMuxer());

                if (mainMuxer)
                    blurayHelper.createCLPIFile(mainMuxer, mainMuxer->getFirstFileNum(), true);
                if (subMuxer)
                {
                    blurayHelper.createCLPIFile(subMuxer, subMuxer->getFirstFileNum(), false);
                    IsoWriter* isoWriter = blurayHelper.isoWriter();
                    if (isoWriter)
                    {
                        for (size_t i = 0; i < mainMuxer->splitFileCnt(); ++i)
                        {
                            std::string file1 = mainMuxer->getFileNameByIdx(i);
                            std::string file2 = subMuxer->getFileNameByIdx(i);
                            int ssifNum = strToInt32(extractFileName(file1));
                            if (!file1.empty() && !file2.empty())
                                isoWriter->createInterleavedFile(file1, file2, blurayHelper.ssifFileName(ssifNum));
                        }
                    }
                }

                for (auto& ch : customChapterList)
                    ch -= static_cast<double>(muxerManager.getCutStart()) / INTERNAL_PTS_FREQ;

                if (subMuxer && mainMuxer)
                    mainMuxer->alignPTS(subMuxer);

                blurayHelper.createMPLSFile(mainMuxer, subMuxer, autoChapterLen, customChapterList, dt, firstMplsOffset,
                                            muxerManager.isMvcBaseViewR());

                if (insertBlankPL && mainMuxer && !subMuxer)
                {
                    tsmuxer_android_log(LT_INFO, "Adding blank play list");
                    muxBlankPLAndroid(readManager, tsMuxerFactory, tempDir, blurayHelper, mainMuxer->getPidList(), dt,
                                      blankNum);
                }
            }

            tsmuxer_android_log(LT_INFO, "Mux successful complete");
        }
        else
        {
            MuxerManager sMuxer(readManager, singleFileMuxerFactory);
            sMuxer.openMetaFile(metaPath);
            if (sMuxer.getTrackCnt() == 0)
                THROW(ERR_COMMON, "No tracks selected")

            std::string dstFile = unquoteStr(outputPathRaw);
            if (!isValidFileName(dstFile))
                throw std::runtime_error(std::string("Output filename is invalid: ") + dstFile);

            createDir(dstFile, true);
            sMuxer.doMux(dstFile, nullptr);
            tsmuxer_android_log(LT_INFO, "Demux complete.");
        }

        auto totalTime = std::chrono::steady_clock::now() - startTime;
        auto seconds = std::chrono::duration_cast<std::chrono::seconds>(totalTime);
        auto minutes = std::chrono::duration_cast<std::chrono::minutes>(totalTime);
        std::ostringstream timeMsg;
        timeMsg << (muxMode ? "Muxing time: " : "Demuxing time: ");
        if (minutes.count() > 0)
        {
            timeMsg << minutes.count() << " min ";
            seconds -= minutes;
        }
        timeMsg << seconds.count() << " sec";
        tsmuxer_android_log(LT_INFO, timeMsg.str());
        tsmuxer_android_report_progress(100.0, 0, 0);
        return RESULT_OK;
    }
    catch (const TsMuxerCancelledException& e)
    {
        tsmuxer_android_log(LT_WARN, e.what());
        return RESULT_ERR_CANCELLED;
    }
    catch (const std::runtime_error& e)
    {
        tsmuxer_android_log(LT_ERROR, std::string("Error: ") + e.what());
        return RESULT_ERR_RUNTIME;
    }
    catch (const VodCoreException& e)
    {
        tsmuxer_android_log(LT_ERROR, std::string("Error: ") + e.m_errStr);
        return RESULT_ERR_VOD_CORE;
    }
    catch (const BitStreamException& e)
    {
        tsmuxer_android_log(LT_ERROR, std::string("Bitstream exception: ") + e.what());
        return RESULT_ERR_BITSTREAM;
    }
    catch (...)
    {
        tsmuxer_android_log(LT_ERROR, "Unknown native exception during muxing.");
        return RESULT_ERR_UNKNOWN;
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_tsmuxerandroid_engine_TsMuxerNative_nativeCancelMux(JNIEnv* /*env*/, jobject /*thiz*/)
{
    if (gIsRunning.load(std::memory_order_acquire))
    {
        gCancelRequested.store(true, std::memory_order_release);
    }
}

extern "C" JNIEXPORT void JNICALL
Java_com_example_tsmuxerandroid_engine_TsMuxerNative_nativeRelease(JNIEnv* env, jobject /*thiz*/)
{
    gCancelRequested.store(true, std::memory_order_release);
    clearCallbackSafe(env);
}
