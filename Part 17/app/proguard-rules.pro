# Proguard Rules for JARVIS Assistant

# Keep ONNX Runtime Java/JNI bindings
-keep class ai.onnxruntime.** { *; }

# Keep Gson model classes
-keep class com.jarvis.assistant.data.model.** { *; }
-keepattributes Signature
-keepattributes *Annotation*

# Keep JavascriptInterfaces for WebViews (HUD, Settings, & Floating Orbs)
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# Keep Vosk offline wake word and JNA native libraries
-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.** { *; }
-keep class net.java.dev.jna.** { *; }

# Keep Room database entities & DAOs
-keep class androidx.room.** { *; }
-keep class * extends androidx.room.RoomDatabase
-keep class com.jarvis.assistant.data.memory.** { *; }

# Preserve generic type information for persisted chat and command preferences.
-keep,allowobfuscation class com.google.gson.reflect.TypeToken
-keep,allowobfuscation class * extends com.google.gson.reflect.TypeToken
-keepattributes InnerClasses,EnclosingMethod
-keep class com.jarvis.assistant.ai.GoalWorker { *; }
-keep class com.jarvis.assistant.audio.** { *; }
-keep class com.jarvis.assistant.network.** { *; }
-keep class com.jarvis.assistant.background.JarvisConversationService { *; }
-keep class com.jarvis.assistant.automation.accessibility.JarvisAccessibilityService { *; }
-keep class * implements com.sun.jna.Library { *; }
# JNA desktop-only APIs are unavailable on Android.
-dontwarn java.awt.**
-dontwarn javax.swing.**
-dontwarn java.beans.**
-dontwarn javax.sound.sampled.**
-dontwarn java.lang.management.**
