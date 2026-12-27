package com.example.tsmuxerandroid.engine

/**
 * Direct JNI binding to the real upstream tsMuxer C++ engine compiled into libtsmuxer_jni.so.
 *
 * Every method maps to native C++ functions in app/src/main/cpp/jni/native-lib.cpp.
 */
object TsMuxerNative {

    const val RESULT_OK = 0
    const val RESULT_ERR_RUNTIME = -1
    const val RESULT_ERR_VOD_CORE = -2
    const val RESULT_ERR_BITSTREAM = -3
    const val RESULT_ERR_UNKNOWN = -4
    const val RESULT_ERR_BUSY = -5
    const val RESULT_ERR_CANCELLED = -6
    const val RESULT_ERR_INVALID_ARGS = -7

    // Log levels matching upstream libmediation/fs/systemlog.h
    const val LT_FATAL_ERROR = 0
    const val LT_ERROR = 1
    const val LT_WARN = 2
    const val LT_INFO = 3
    const val LT_DEBUG = 4

    interface NativeCallback {
        fun onLog(level: Int, message: String)
        fun onProgress(percent: Double, processedBytes: Long, totalBytes: Long)
    }

    @Volatile
    private var loadError: Throwable? = null

    val isLibraryLoaded: Boolean
        get() = loadError == null

    val libraryLoadError: Throwable?
        get() = loadError

    init {
        try {
            System.loadLibrary("c++_shared")
        } catch (_: UnsatisfiedLinkError) {
            // Optional preload; some devices resolve c++_shared transitively
        }
        try {
            System.loadLibrary("tsmuxer_jni")
        } catch (t: Throwable) {
            loadError = t
        }
    }

    external fun nativeInit(): Boolean
    external fun nativeGetVersion(): String
    external fun nativeSupportsSrtRendering(): Boolean
    external fun nativeInspectMedia(path: String): String
    external fun nativeStartMux(
        metaPath: String,
        outputPath: String,
        tempDir: String,
        callback: NativeCallback
    ): Int
    external fun nativeCancelMux()
    external fun nativeRelease()

    fun describeResultCode(code: Int): String = when (code) {
        RESULT_OK -> "Completed successfully"
        RESULT_ERR_RUNTIME -> "Runtime error from tsMuxer engine"
        RESULT_ERR_VOD_CORE -> "Core muxer/demuxer error (VodCoreException)"
        RESULT_ERR_BITSTREAM -> "Bitstream parsing error"
        RESULT_ERR_UNKNOWN -> "Unknown native engine exception"
        RESULT_ERR_BUSY -> "Engine is busy running another job"
        RESULT_ERR_CANCELLED -> "Cancelled by user"
        RESULT_ERR_INVALID_ARGS -> "Invalid arguments passed to native engine"
        else -> "Native error code $code"
    }
}
