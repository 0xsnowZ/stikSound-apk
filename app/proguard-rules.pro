# UniFFI & JNA native bridge
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-keep class app.stiksound.core.rustbridge.uniffi.** { *; }

# WhatsApp Sticker ContentProvider
-keep class app.stiksound.feature.whatsapp.StickerContentProvider { *; }

# kotlinx.serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keepclasseswithmembers class kotlinx.serialization.json.** { kotlinx.serialization.KSerializer serializer(...); }
-keep,includedescriptorclasses class app.stiksound.**$$serializer { *; }
-keepclassmembers class app.stiksound.** { *** Companion; }
-keepclasseswithmembers class app.stiksound.** { kotlinx.serialization.KSerializer serializer(...); }

# Media3 / OkHttp
-dontwarn okhttp3.**
-dontwarn okio.**
-dontwarn javax.annotation.**

# Firebase Components / ML Kit ComponentRegistrar (R8 Full Mode strips constructors without members block)
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
    java.util.List getComponents();
}
-keepclassmembers class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
    java.util.List getComponents();
}
-keepattributes Signature,InnerClasses,EnclosingMethod

# ML Kit, MediaPipe, and Xeno JNI classes invoked by libxeno_native.so and reflection
-keep class com.google.mlkit.** { *; }
-keep class com.google.mediapipe.** { *; }
-keep class com.google.research.xeno.** { *; }
-keep class com.google.android.gms.internal.mlkit_vision_mediapipe.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.mediapipe.**
-dontwarn com.google.research.xeno.**
