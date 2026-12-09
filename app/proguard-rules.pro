# Room 生成的实现类由 KSP 产出，需保留其构造入口
-keep class * extends androidx.room.RoomDatabase { <init>(); }
-dontwarn androidx.room.paging.**

# Hilt / Dagger 生成的组件
-keep,allowobfuscation @interface dagger.hilt.**

# Glance AppWidget 通过反射实例化，必须保留
-keep class * extends androidx.glance.appwidget.GlanceAppWidget { <init>(); }
-keep class * extends androidx.glance.appwidget.GlanceAppWidgetReceiver { <init>(); }

# ---------- 语音识别：Whisper（whisper.cpp） ----------
#
# 通过 JNI 调原生库，类是按名字从 native 侧回调的。
# R8 静态分析看不见这些引用，会把它们裁掉或改名，运行时才炸。
-keep class dev.ffmpegkit.whisper.** { *; }

# native 方法的名字不能被改 —— JNI 是按符号名去找的
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}
