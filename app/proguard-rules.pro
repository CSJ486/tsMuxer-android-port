# Preserve JNI callback entry points and native bridge classes
-keep class com.example.tsmuxerandroid.engine.TsMuxerNative { *; }
-keep interface com.example.tsmuxerandroid.engine.TsMuxerNative$NativeCallback { *; }
