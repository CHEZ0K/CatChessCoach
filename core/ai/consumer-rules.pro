# Keep kotlinx.serialization models for :core:ai
-keepattributes *Annotation*
-keepclassmembers class ru.chezok.catchess.core.ai.** {
    *** Companion;
}
-keepclasseswithmembers class ru.chezok.catchess.core.ai.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Tink AEAD / Keyset serialization
-keepclassmembers class * extends com.google.crypto.tink.shaded.protobuf.GeneratedMessageLite {
    <fields>;
}
