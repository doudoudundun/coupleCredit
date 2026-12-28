# CoupleCredit Release R8 / ProGuard Rules

# 保留源码行号，便于崩溃堆栈排查
-keepattributes SourceFile,LineNumberTable

# Gson 泛型签名、匿名 TypeToken 与反射字段映射保护
-keepattributes Signature
-keepattributes *Annotation*
-keepattributes EnclosingMethod
-keepattributes InnerClasses

-keep class com.google.gson.reflect.TypeToken { *; }
-keep class * extends com.google.gson.reflect.TypeToken

# 保留所有通过 Gson 按字段名序列化的 API DTO、业务模型与本地持久化结构
-keep class com.example.couplecredit.api.** { *; }
-keep class com.example.couplecredit.model.** { *; }
-keep class com.example.couplecredit.autobill.** { *; }
-keep class com.example.couplecredit.recipes.** { *; }
-keep class com.example.couplecredit.featurehub.** { *; }
-keep class com.example.couplecredit.diary.** { *; }
-keep class com.example.couplecredit.database.** { *; }

# 保留通过主题 viewInflaterClass 与 XML 反射加载的自定义 View / Inflater（含 Activity/Fragment 内部 View 如 FoodAiActivity$ExpandedFoodList）
-keep class com.example.couplecredit.widget.liquid.LiquidViewInflater { *; }
-keep public class com.example.couplecredit.** extends android.view.View {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
-keep class com.example.couplecredit.widget.** {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}
-keep class com.example.couplecredit.view.** {
    public <init>(android.content.Context);
    public <init>(android.content.Context, android.util.AttributeSet);
    public <init>(android.content.Context, android.util.AttributeSet, int);
}

# MPAndroidChart（避免 R8 裁剪动画反射属性）
-keep class com.github.mikephil.charting.** { *; }
-dontwarn com.github.mikephil.charting.**

# Release 构建中剥离调试级日志（Log.v / Log.d），避免敏感信息与冗余输出进入生产包
-assumenosideeffects class android.util.Log {
    public static int v(...);
    public static int d(...);
}
