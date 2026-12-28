# ===== WebView JS 桥接保留 =====
# 保留注解信息
-keepattributes *Annotation*,JavascriptInterface,Signature,Exceptions

# 所有 @JavascriptInterface 方法名/签名不可被混淆改名（JS 按名调用）
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}

# 桥接委托类：JsBridge（暴露为全局 Android）与 ExtBridge 保持公开成员
-keep class com.xiaofanqie.obfuscator.MainActivity$JsBridge {
    public <methods>;
    public <fields>;
}
-keep class com.xiaofanqie.obfuscator.ExtBridge {
    public <methods>;
    public <fields>;
}

# ===== 保留四大组件与 Application 入口（Android 框架反射实例化）=====
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Application
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider
-keep public class * extends android.app.Service

# ===== org.json 与 androidx 依赖由默认 proguard-android 规则覆盖；此处按需补充 =====
# 保留模型类（若后续有序列化/JSON 映射，按需放开）
# -keep class com.xiaofanqie.obfuscator.model.** { *; }

# 去掉日志（release 减小体积；如需要保留错误日志可删除该行）
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
    public static int i(...);
}
