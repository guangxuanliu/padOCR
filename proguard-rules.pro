# Preserve readable stack traces for CrashReporter
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile

# Framework / bootclasspath warnings
-dontwarn org.json.**
-dontwarn android.window.**
