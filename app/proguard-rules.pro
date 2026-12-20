-keep class com.github.junrar.** { *; }
-dontwarn com.github.junrar.**

# Strip debug and verbose logs in release builds
-assumenosideeffects class android.util.Log {
    public static int d(...);
    public static int v(...);
}
