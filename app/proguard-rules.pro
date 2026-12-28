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

# ML Kit & AndroidX keep rules
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn androidx.work.**

# Required Android manifest entrypoints only (internal guard/backend/prefs get obfuscated!)
-keep class ayx.translate.MainActivity { *; }
-keep class ayx.translate.AyXlateAccessibilityService { *; }
-keep class ayx.translate.ReleaseCheckWorker { *; }
