# Aggressive R8 obfuscation & anti-reverse-engineering hardening
-repackageclasses 'o'
-allowaccessmodification
-optimizationpasses 5
-overloadaggressively
-renamesourcefileattribute SourceFile
-keepattributes !LocalVariableTable,!LocalVariableTypeTable,!LineNumberTable

# Strip all Log.* calls completely from release bytecode
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
    public static int w(...);
    public static int e(...);
    public static int wtf(...);
}

# Minimal ML Kit keep rules (consumer rules inside AARs handle internal reflection)
-keep class com.google.mlkit.nl.translate.** { *; }
-keep class com.google.mlkit.nl.languageid.** { *; }
-keep class com.google.mlkit.vision.text.** { *; }
-keep class com.google.mlkit.vision.common.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn androidx.work.**

-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep interface kotlin.jvm.functions.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
-dontwarn org.apache.commons.compress.**
-keep class com.googlecode.tesseract.android.** { *; }
-keep class com.googlecode.leptonica.android.** { *; }
-dontwarn com.googlecode.tesseract.**
-dontwarn com.googlecode.leptonica.**

# Required Android manifest entrypoints only (internal guard/backend/prefs get obfuscated!)
-keep class ayx.translate.MainActivity { *; }
-keep class ayx.translate.AyXlateAccessibilityService { *; }
-keep class ayx.translate.ReleaseCheckWorker { *; }
