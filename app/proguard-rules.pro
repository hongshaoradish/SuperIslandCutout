# 保持 LSPosed 入口类不被改名/裁掉（即使某天打开 minify 也安全）
-keep class com.example.superislandcutout.** { *; }
-keep class de.robv.android.xposed.** { *; }
-dontwarn de.robv.android.xposed.**
