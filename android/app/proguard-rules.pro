-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.**

# kotlinx.serialization models
-keepclassmembers class dev.world.miniaimp.model.** {
    *** Companion;
    <fields>;
}
-keep,includedescriptorclasses class dev.world.miniaimp.model.**$$serializer { *; }
-keepclasseswithmembers class dev.world.miniaimp.model.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Media3 / ExoPlayer classes referenced via reflection
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
