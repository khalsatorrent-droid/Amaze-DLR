# Keep kotlinx.serialization generated serializers for app models.
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.khalsatorrent.amazedlr.**$$serializer { *; }
-keepclassmembers class com.khalsatorrent.amazedlr.** {
    *** Companion;
}
-keepclasseswithmembers class com.khalsatorrent.amazedlr.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# The torrent library calls back from native code.
-keep class org.libtorrent4j.swig.libtorrent_jni { *; }

# OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
