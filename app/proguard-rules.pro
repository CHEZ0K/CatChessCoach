# Keep kotlinx.serialization generated serializers
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class ru.chezok.catchess.**$$serializer { *; }
-keepclassmembers class ru.chezok.catchess.** {
    *** Companion;
}

# Keep Room entities & database constructors
-keep class ru.chezok.catchess.core.data.db.** { *; }

# Keep JNI entrypoints for CpuFeaturesNative
-keepclasseswithmembernames class * {
    native <methods>;
}

# Keep Tink protobuf classes
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
}

# Keep AndroidSVG
-keep class com.caverock.androidsvg.** { *; }
