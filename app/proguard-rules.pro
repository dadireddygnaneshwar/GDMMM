# Keep only JNI bridge class and native entry points for VibraScope DSP core
-keep class com.vibrascope.nativebridge.NativeDspBridge {
    native <methods>;
    public static *;
}

# Remove debug logging in release builds
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
