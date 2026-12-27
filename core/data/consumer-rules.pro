# Keep Room database, entities, converters, and serialization models for :core:data
-keep class ru.chezok.catchess.core.data.db.** { *; }
-keepattributes *Annotation*
-keepclassmembers class ru.chezok.catchess.core.data.** {
    *** Companion;
}
-keepclasseswithmembers class ru.chezok.catchess.core.data.** {
    kotlinx.serialization.KSerializer serializer(...);
}
