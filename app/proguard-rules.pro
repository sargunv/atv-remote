-keep class uniffi.** { *; }
-keep class com.sun.jna.** { *; }
-keep class * implements com.sun.jna.** { *; }
-keepclassmembers class * extends com.sun.jna.Structure { public <fields>; }
# JNA includes desktop AWT helpers (Native$AWT) that aren't present on Android.
-dontwarn java.awt.**
