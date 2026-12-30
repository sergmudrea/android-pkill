# Shizuku: newProcess is called by reflection.
-keep class rikka.shizuku.** { *; }
-keep class moe.shizuku.** { *; }
-dontwarn rikka.**
-dontwarn moe.shizuku.**

# Built-in adb client and its TLS provider
-keep class io.github.muntashirakon.adb.** { *; }
-keep class org.conscrypt.** { *; }
-dontwarn org.conscrypt.**
-dontwarn io.github.muntashirakon.**
-dontwarn sun.security.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# Xposed module entry (named in assets/xposed_init) and the status method the module hooks.
-keep class io.github.sergmudrea.pkill.xposed.** { *; }
-dontwarn de.robv.android.xposed.**
