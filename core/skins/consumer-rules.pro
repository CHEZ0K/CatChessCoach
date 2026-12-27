# Keep serialization models for :core:skins
-keepattributes *Annotation*
-keepclassmembers class ru.chezok.catchess.core.skins.** {
    *** Companion;
}
-keepclasseswithmembers class ru.chezok.catchess.core.skins.** {
    kotlinx.serialization.KSerializer serializer(...);
}
