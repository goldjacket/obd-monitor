# Keep the app's own classes readable in crash reports
-keepattributes SourceFile,LineNumberTable
-keep class com.obdmonitor.** { *; }
-dontwarn org.jetbrains.annotations.**
