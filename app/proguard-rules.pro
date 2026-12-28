# ML Kit & AndroidX keep rules
-keep class com.google.mlkit.** { *; }
-keep class com.google.android.gms.** { *; }
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn androidx.work.**

# Accessibility & overlay services
-keep class ayx.translate.AyXlateAccessibilityService { *; }
-keep class ayx.translate.ReleaseCheckWorker { *; }
