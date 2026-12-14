# Keep kotlinx.serialization models
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt

-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.household.alert.protocol.**$$serializer { *; }
-keepclassmembers class com.household.alert.protocol.** {
    *** Companion;
}
-keepclasseswithmembers class com.household.alert.protocol.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Ktor CIO / OkHttp
-dontwarn io.ktor.**
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.slf4j.**
