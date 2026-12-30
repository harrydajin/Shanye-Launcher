-keep class org.vosk.** { *; }
-keep class com.sun.jna.** { *; }
-dontwarn com.sun.jna.**
-dontwarn java.awt.**

# 讯飞 AIKit：native 层按类名/JNI 签名回调，混淆后整个唤醒能力会直接失效
-keep class com.iflytek.** { *; }
-dontwarn com.iflytek.**

# 云知声 AEC：libaec.so 按 Java_com_unisound_jni_AEC_* 导出 JNI 符号，
# 类名、包名、字段（handle 存 f 里）和方法名都不能被 R8 改掉
-keep class com.unisound.jni.** { *; }

# sherpa-onnx：JNI 类和 native 方法按名称绑定，R8 改名会导致开源离线唤醒失效
-keep class com.k2fsa.sherpa.onnx.** { *; }
-dontwarn com.k2fsa.sherpa.onnx.**
