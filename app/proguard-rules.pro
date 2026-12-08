# libVLC calls back into Java from native code by name.
-keep class org.videolan.** { *; }
-dontwarn org.videolan.**
# Keep line numbers so crash reports stay readable.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
