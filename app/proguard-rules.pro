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
