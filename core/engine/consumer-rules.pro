# Keep JNI entry points for native ARM64 CPU feature detection
-keepclasseswithmembernames class ru.chezok.catchess.core.engine.CpuFeaturesNative {
    native <methods>;
}

# Keep kotlinx.serialization models for :core:engine
-keepattributes *Annotation*
-keepclassmembers class ru.chezok.catchess.core.engine.** {
    *** Companion;
}
-keepclasseswithmembers class ru.chezok.catchess.core.engine.** {
    kotlinx.serialization.KSerializer serializer(...);
}
