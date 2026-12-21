# Paliwalls (Stable — HWUI / Canvas / AGSL)
# R8 release optimization & keep rules

# -------------------------------------------------------------------------
# 1. Android Entry Points & WorkManager Reflection Safety
# -------------------------------------------------------------------------
-keep public class com.example.smarttransitions.MainActivity
-keep public class com.example.smarttransitions.SuperWallpaperService
-keep public class com.example.smarttransitions.MusicListenerService

# WorkManager instantiates WeatherUpdateWorker via reflection (WorkerFactory).
-keep public class com.example.smarttransitions.WeatherUpdateWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}
-keep public class * extends androidx.work.ListenableWorker {
    public <init>(android.content.Context, androidx.work.WorkerParameters);
}

# -------------------------------------------------------------------------
# 2. Release Log Stripping (Keep Log.w and Log.e for Shader/Render Errors)
# -------------------------------------------------------------------------
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}

# -------------------------------------------------------------------------
# 3. Clean Crash Diagnostics (De-obfuscatable via mapping.txt)
# -------------------------------------------------------------------------
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
