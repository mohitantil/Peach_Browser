-keepattributes *Annotation*,Signature,InnerClasses,EnclosingMethod,JavascriptInterface

# WebKit JavaScript bridge
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keepclasseswithmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Kotlinx Serialization
-keepattributes *Annotation*,InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** { *; }
-keepclasseswithmembers class **$$serializer {
    *;
}
-keep @kotlinx.serialization.Serializable class com.example.peachbrowser.** { *; }

# Compose generated resources
-keep class peachbrowser.app.shared.generated.resources.** { *; }

# SQLDelight
-keep class com.example.peachbrowser.db.** { *; }
-keep class app.cash.sqldelight.** { *; }

# Koin
-keep class io.insert-koin.** { *; }
-keep class org.koin.** { *; }

# AndroidX WebKit
-keep class androidx.webkit.** { *; }
