# JNI entry points are resolved by name from Kotlin, so they must be kept.
-keepclasseswithmembernames,includedescriptorclasses class com.arachnid.runtime.nativebridge.NativeBridge {
    native <methods>;
}
-keep class com.arachnid.runtime.nativebridge.** { *; }

# kotlinx.serialization keeps generated serializers via the plugin; keep the
# model classes that are deserialised from native JSON.
-keepclassmembers class com.arachnid.core.** {
    *** Companion;
}
-keepclasseswithmembers class com.arachnid.core.** {
    kotlinx.serialization.KSerializer serializer(...);
}
