# Coda 安卓版 R8 keep 规则
# 插件/自定义源的 Host 接口由 QuickJS 反射调用，方法名不能改
-keep class com.kan.coda.** { *; }
# QuickJS 原生桥（JNI）
-keep class app.cash.quickjs.** { *; }
-dontwarn app.cash.quickjs.**
# Media3
-keep class androidx.media3.** { *; }
-dontwarn androidx.media3.**
-keepattributes Signature,InnerClasses,EnclosingMethod,*Annotation*
