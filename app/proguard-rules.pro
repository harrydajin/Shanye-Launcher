# 打开 R8 之后必须留的几样东西
-keepattributes SourceFile,LineNumberTable
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod

# 协程：R8 会把状态机里"没人读"的 volatile 字段删掉，
# 结果就是挂起函数永远不恢复。官方也是这么保的。
-keepclassmembers class kotlinx.coroutines.** {
    volatile <fields>;
}

# 通知使用权服务由系统按 action 绑定，类名必须是原样
-keep class com.example.carlauncher.service.NavNotificationListener { *; }

# 常驻注入器由 root 的 app_process 按**字符串**启动：
#   CLASSPATH=<apk> app_process /system/bin com.example.carlauncher.util.Injector
# 代码里从来没有直接引用过这个类名，R8 既看不到入口、也不会知道这串字符串
# 就是类名 —— 于是把它混淆改名，app_process 按原名找不到类，进程秒退。
# 上层只看到"注入器起不来"，触摸就一直退到最慢的 input 命令那条路。
# 必须整类保下来，名字和方法都不能动。
-keep class com.example.carlauncher.util.Injector { *; }
-keepclassmembers class com.example.carlauncher.util.Injector {
    public static void main(java.lang.String[]);
}

# DockTab / Page 这些枚举在 when 里用，values()/valueOf() 不能被裁剪
-keepclassmembers enum * {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

-dontwarn org.jetbrains.annotations.**
-dontwarn kotlinx.coroutines.**

# HanLP portable：词典随包内置，内部按类名/资源名加载，不能混淆裁剪
-keep class com.hankcs.** { *; }
-dontwarn com.hankcs.**
