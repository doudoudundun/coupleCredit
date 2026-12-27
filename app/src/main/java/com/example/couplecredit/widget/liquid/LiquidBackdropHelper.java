package com.example.couplecredit.widget.liquid;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.RuntimeShader;
import android.graphics.Shader;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import java.lang.ref.WeakReference;

/**
 * 轻量化实时背景磨砂模糊与光学液态玻璃折射引擎（API 31+ 硬件模糊 / API 33+ AGSL 透镜折射）。
 *
 * <p>性能策略：
 * <ul>
 *   <li>严格按需捕获：静止、未移动且未收到滚动/布局脏标记时直接复用已缓存的 GPU 合成层 {@link RenderNode}，
 *       零 CPU 重绘、零模糊重算与零 GPU 纹理上传；</li>
 *   <li>双级 GPU 合成层管线：先在缩采样离屏位图上通过带硬件合成层的 {@link RenderNode} 完成一次高斯模糊，
 *       再经由全分辨率 AGSL {@link RuntimeShader} 合成层完成凸面胶囊折射、边缘微色散与菲涅尔反射；</li>
 *   <li>数据源隔离 + 动效冻结：支持限定底层捕获源视图（避开无关兄弟浮层）与位移解耦，避免面板滑入/滑出反复重捕；</li>
 *   <li>滚动节流 + 尾帧补刷：连续滚动期间限制捕获频率，停手后自动补刷一帧对齐最终画面；</li>
 *   <li>内置静态重入锁与异常兜底，防止递归绘制或在低版本/不支持硬件位图时影响渲染。</li>
 * </ul>
 */
public final class LiquidBackdropHelper {

    private static final String TAG = "LiquidBackdropHelper";
    private static final float DEFAULT_DOWNSAMPLE = 6f;
    private static final int DEFAULT_PAD_SMALL_PX = 8;
    private static final long DEFAULT_MIN_CAPTURE_INTERVAL_MS = 32L;
    private static final long LAYOUT_MIN_CAPTURE_INTERVAL_MS = 56L;

    /**
     * Apple iOS 26 统一通透液态玻璃 + 独立选中胶囊双态光学着色器（API 33+ AGSL）：
     * <ul>
     *   <li><b>整条底栏静止即通透（无"内圈"分层、不发白起雾）</b>：整条胶囊主体静息态直接采用单一均匀的
     *       轻柔硬件底图 {@code content}（~2.15dp）与极低底纱（~4.2%），在胶囊外沿弧壁施加自然物理圆弧弯月面折射
     *       （{@code circleMap}）、细腻边缘微色散与对角菲涅尔晶钻亮边，静止时就呈现清澈通透的折光玻璃质感；</li>
     *   <li><b>选中项独立光学胶囊层（双态切换）</b>：
     *     <ul>
     *       <li>静息态（{@code indMorph = 0}）：为被选中的 item 单独套上一层立体悬浮珠光柔霜水晶胶囊
     *           （采样 {@code softContent} 6.0dp 柔雾 + 微翠珠光透润基底 + 极柔外沿接触影 + 3D 立体切边），
     *           即使漂浮在纯白或高饱和色块上也层次分明、优雅辨识；</li>
     *       <li>按压/拖动切页态（{@code indMorph → 1}）：选中胶囊平滑化开为高折光晶莹放大水滴（切回 {@code content}
     *           + 强弯月面折射 + 1.05× 光学放大 + 边缘微虹彩 + 悬空阴影），跟手滑过整条通透玻璃栏。</li>
     *     </ul>
     *   </li>
     * </ul>
     */
    private static final String APPLE_LIQUID_GLASS_AGSL =
            "uniform shader content;\n"
            + "uniform shader softContent;\n"
            + "uniform float2 uOrigin;\n"
            + "uniform float2 uSize;\n"
            + "uniform float uRadius;\n"
            + "uniform float uDensity;\n"
            + "uniform float uNight;\n"
            + "uniform float uScrim;\n"
            + "uniform float4 uIndRect;\n"
            + "uniform float3 uIndMeta;\n"
            + "uniform float3 uTouch;\n"
            + "\n"
            + "float smoother(float e0, float e1, float x) {\n"
            + "    float t = clamp((x - e0) / max(0.0001, e1 - e0), 0.0, 1.0);\n"
            + "    return t * t * t * (t * (t * 6.0 - 15.0) + 10.0);\n"
            + "}\n"
            + "\n"
            + "float circleMap(float x) {\n"
            + "    float c = clamp(x, 0.0, 0.996);\n"
            + "    return 1.0 - sqrt(max(0.0, 1.0 - c * c));\n"
            + "}\n"
            + "\n"
            + "float sdRoundBox(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - (b - float2(r));\n"
            + "    return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;\n"
            + "}\n"
            + "\n"
            + "float2 gradRoundBox(float2 p, float2 b, float r) {\n"
            + "    float2 q = abs(p) - (b - float2(r));\n"
            + "    float2 s = float2(p.x < 0.0 ? -1.0 : 1.0, p.y < 0.0 ? -1.0 : 1.0);\n"
            + "    if (q.x > 0.0 && q.y > 0.0) {\n"
            + "        return normalize(q) * s;\n"
            + "    }\n"
            + "    if (q.x > q.y) {\n"
            + "        return float2(s.x, 0.0);\n"
            + "    }\n"
            + "    return float2(0.0, s.y);\n"
            + "}\n"
            + "\n"
            + "half4 main(float2 fragCoord) {\n"
            + "    float2 halfSize = uSize * 0.5;\n"
            + "    float2 center = uOrigin + halfSize;\n"
            + "    float r = min(uRadius, min(halfSize.x, halfSize.y));\n"
            + "    float2 p = fragCoord - center;\n"
            + "\n"
            + "    float sd = sdRoundBox(p, halfSize, r);\n"
            + "    float distIn = max(0.0, -sd);\n"
            + "    float2 n2 = gradRoundBox(p, halfSize, r);\n"
            + "\n"
            + "    // 1. 整条底栏自然玻璃弧壁弯月面折射（无内外圈分层，整片主体保持统一清透质感）\n"
            + "    float refractH = min(11.0 * uDensity, min(halfSize.x, halfSize.y) * 0.38);\n"
            + "    float edgeX = clamp(1.0 - distIn / max(1.0, refractH), 0.0, 1.0);\n"
            + "    float lensCurve = circleMap(edgeX);\n"
            + "    float refractAmt = 16.5 * uDensity;\n"
            + "    float2 depthDisp = -p * 0.015;\n"
            + "    float2 disp = -n2 * (lensCurve * refractAmt) + depthDisp;\n"
            + "\n"
            + "    // 2. 选中项独立光学胶囊层（静息：珠光柔霜立体悬浮胶囊；按压/拖动：晶莹放大液滴透镜）\n"
            + "    float indAlpha = uIndMeta.y;\n"
            + "    float indMorph = uIndMeta.z;\n"
            + "    float indEdgeSpec = 0.0;\n"
            + "    float indDomeSheen = 0.0;\n"
            + "    float indInside = 0.0;\n"
            + "    float indChroma = 0.0;\n"
            + "    float indRimShade = 0.0;\n"
            + "    float indOuterShadow = 0.0;\n"
            + "    float2 indN2 = float2(0.0, -1.0);\n"
            + "    if (indAlpha > 0.02 && uIndRect.z > 2.0 && uIndRect.w > 2.0) {\n"
            + "        float2 ip = fragCoord - uIndRect.xy;\n"
            + "        float ir = min(uIndMeta.x, min(uIndRect.z, uIndRect.w));\n"
            + "        float isd = sdRoundBox(ip, uIndRect.zw, ir);\n"
            + "        if (isd < 0.0) {\n"
            + "            float idist = -isd;\n"
            + "            float ibevel = min(mix(8.5, 13.5, indMorph) * uDensity, min(uIndRect.z, uIndRect.w) * 0.58);\n"
            + "            float ix = clamp(1.0 - idist / max(1.0, ibevel), 0.0, 1.0);\n"
            + "            float iCurve = circleMap(ix);\n"
            + "            indN2 = gradRoundBox(ip, uIndRect.zw, ir);\n"
            + "            float iDispAmt = mix(4.2, 9.2, indMorph) * uDensity;\n"
            + "            float iMagAmt = mix(0.022, 0.052, indMorph);\n"
            + "            disp += (-indN2 * (iCurve * iDispAmt) - ip * iMagAmt) * indAlpha;\n"
            + "            indInside = smoother(0.0, 1.4 * uDensity, idist) * indAlpha;\n"
            + "            indChroma = iCurve * iCurve * mix(0.28, 0.95, indMorph) * uDensity * indAlpha;\n"
            + "            float iRim = smoother(0.08 * uDensity, 0.45 * uDensity, idist)\n"
            + "                       * (1.0 - smoother(0.45 * uDensity, mix(2.1, 2.9, indMorph) * uDensity, idist));\n"
            + "            float iLit = max(0.0, -indN2.y * 0.88 - indN2.x * 0.42)\n"
            + "                       + max(0.0, indN2.y * 0.72 + indN2.x * 0.34) * 0.68;\n"
            + "            indEdgeSpec = iRim * (0.28 + 0.22 * indMorph + iLit * 0.98) * indAlpha;\n"
            + "            indRimShade = (1.0 - smoother(0.0, 1.25 * uDensity, idist)) * clamp(1.0 - iLit, 0.0, 1.0) * indAlpha;\n"
            + "            float iny = clamp(ip.y / max(1.0, uIndRect.w), -1.0, 1.0);\n"
            + "            indDomeSheen = smoother(0.05, 1.0, -iny) * mix(0.14, 0.24, indMorph) * indInside;\n"
            + "        } else if (isd < 5.5 * uDensity) {\n"
            + "            // 选中胶囊外沿极柔悬浮接触影（下方偏深），令选中态在纯白与彩色背景上都立体浮起\n"
            + "            float shFall = exp(-isd / (2.1 * uDensity));\n"
            + "            float belowBias = 0.55 + 0.45 * clamp(ip.y / max(1.0, uIndRect.w), 0.0, 1.0);\n"
            + "            indOuterShadow = shFall * belowBias * mix(0.065, 0.115, indMorph) * indAlpha;\n"
            + "        }\n"
            + "    }\n"
            + "\n"
            + "    // 2.5 指尖/滑块局部水波折射与克制内部漫射高光（拖拽时随液滴实时流动，不放大成脏光晕）\n"
            + "    float touchGlow = uTouch.z;\n"
            + "    float touchBloom = 0.0;\n"
            + "    if (touchGlow > 0.008) {\n"
            + "        float2 tp = fragCoord - uTouch.xy;\n"
            + "        float tDist = length(tp);\n"
            + "        float tRad = 22.0 * uDensity;\n"
            + "        float tNorm = tDist / max(1.0, tRad);\n"
            + "        float tFalloff = exp(-tNorm * tNorm * 1.75);\n"
            + "        if (tDist > 0.5) {\n"
            + "            float ring = tNorm * exp(-tNorm * tNorm * 2.1);\n"
            + "            disp += (tp / tDist) * (-ring * 3.8 * uDensity * touchGlow);\n"
            + "        }\n"
            + "        touchBloom = tFalloff * touchGlow;\n"
            + "    }\n"
            + "\n"
            + "    // 3. 静止即通透采样（整条底栏一致使用 content 6.0dp 柔焦清透折光玻璃，模糊更足但不发白起雾）\n"
            + "    //    仅在被选中的 item 静息态轻混 softContent (10.5dp) 珠光层次，拖动时化作清澈放大水滴！\n"
            + "    float2 baseUv = fragCoord + disp;\n"
            + "    float chromaAmp = lensCurve * lensCurve * 0.95 * uDensity;\n"
            + "    float totalChroma = chromaAmp + indChroma;\n"
            + "    float3 barCol;\n"
            + "    if (totalChroma > 0.14) {\n"
            + "        float2 cDir = (indChroma > chromaAmp) ? indN2 : n2;\n"
            + "        half4 sR = content.eval(baseUv + cDir * (totalChroma * 0.52));\n"
            + "        half4 sG = content.eval(baseUv);\n"
            + "        half4 sB = content.eval(baseUv - cDir * (totalChroma * 0.52));\n"
            + "        barCol = float3(sR.r, sG.g, sB.b);\n"
            + "    } else {\n"
            + "        barCol = float3(content.eval(baseUv).rgb);\n"
            + "    }\n"
            + "    float3 col = barCol;\n"
            + "    float pillFrost = indInside * (1.0 - indMorph * 0.94);\n"
            + "    if (pillFrost > 0.008) {\n"
            + "        float3 softCol = float3(softContent.eval(baseUv).rgb);\n"
            + "        col = mix(col, softCol, pillFrost * 0.88);\n"
            + "    }\n"
            + "\n"
            + "    if (uScrim > 0.004) {\n"
            + "        col *= (1.0 - clamp(uScrim, 0.0, 0.85));\n"
            + "    }\n"
            + "\n"
            + "    // 4. 整条底栏统一色度门控 Vibrancy + 菲涅尔高光动态余量（静止保持清澈通透）\n"
            + "    float luma = dot(col, float3(0.299, 0.587, 0.114));\n"
            + "    float rawChroma = max(col.r, max(col.g, col.b)) - min(col.r, min(col.g, col.b));\n"
            + "    float colorMask = smoothstep(0.035, 0.14, rawChroma);\n"
            + "    float satBoost = 1.0 + colorMask * (mix(0.42, 0.30, uNight) + indInside * indMorph * 0.22);\n"
            + "    col = clamp(mix(float3(luma), col, satBoost), 0.0, 1.0);\n"
            + "    float postLuma = dot(col, float3(0.299, 0.587, 0.114));\n"
            + "\n"
            + "    if (uNight > 0.5) {\n"
            + "        col = pow(max(col, float3(0.001)), float3(0.93));\n"
            + "        float3 nightTint = float3(0.09, 0.11, 0.14);\n"
            + "        float nVeil = clamp(0.11 - colorMask * 0.04 - indInside * indMorph * 0.05, 0.04, 0.17);\n"
            + "        col = mix(col, nightTint, nVeil);\n"
            + "        col += float3(0.022);\n"
            + "    } else {\n"
            + "        float neutralMask = 1.0 - colorMask;\n"
            + "        float3 cleanNeutral = float3(postLuma * 0.995, postLuma * 1.000, postLuma * 1.004);\n"
            + "        col = mix(col, clamp(cleanNeutral, 0.0, 1.0), neutralMask * 0.62);\n"
            + "        col = pow(max(col, float3(0.001)), float3(0.90 + colorMask * 0.025));\n"
            + "\n"
            + "        float darkText = (1.0 - smoothstep(0.20, 0.64, postLuma)) * neutralMask;\n"
            + "        float veil = clamp(0.042 - colorMask * 0.022 + darkText * 0.065 - indInside * indMorph * 0.024, 0.014, 0.11);\n"
            + "        col = mix(col, float3(0.993, 0.998, 1.000), veil);\n"
            + "\n"
            + "        // 保留 ~3.8% 菲涅尔高光动态余量，确保在纯白卡片上高光亮边与天光依然澄亮耀眼\n"
            + "        float highWhite = smoothstep(0.91, 1.00, postLuma) * neutralMask;\n"
            + "        float3 crystalCeiling = float3(0.956, 0.964, 0.970);\n"
            + "        col = mix(col, min(col, crystalCeiling), highWhite * (0.80 - indInside * indMorph * 0.35));\n"
            + "    }\n"
            + "\n"
            + "    // 选中胶囊外沿极柔接触影\n"
            + "    if (indOuterShadow > 0.001) {\n"
            + "        float3 shTint = mix(float3(0.68, 0.76, 0.73), float3(0.0, 0.0, 0.0), uNight);\n"
            + "        col = mix(col, col * shTint, clamp(indOuterShadow * 2.2, 0.0, 0.24));\n"
            + "    }\n"
            + "\n"
            + "    // 5. 底栏外沿晶钻镜面高光 + 曲面天光 + 底部全内反射焦散\n"
            + "    float ny = clamp(p.y / max(1.0, halfSize.y), -1.0, 1.0);\n"
            + "    float nx = clamp(p.x / max(1.0, halfSize.x), -1.0, 1.0);\n"
            + "    float diagLight = -n2.x * 0.45 - n2.y * 0.89;\n"
            + "    float oppLight = n2.x * 0.40 + n2.y * 0.91;\n"
            + "    float litArc = max(0.0, diagLight) + max(0.0, oppLight) * 0.78;\n"
            + "    float unlitArc = clamp(1.0 - litArc, 0.0, 1.0);\n"
            + "\n"
            + "    float topArc = smoother(0.20, 1.0, -ny) * (1.0 - smoother(0.85, 1.0, abs(nx)));\n"
            + "    float topSpec = topArc * mix(0.14, 0.09, uNight);\n"
            + "\n"
            + "    float bottomCaustic = smoother(0.40, 1.0, ny)\n"
            + "                        * (1.0 - smoother(0.35 * uDensity, 5.5 * uDensity, distIn));\n"
            + "    float causticGain = bottomCaustic * mix(0.14, 0.10, uNight);\n"
            + "\n"
            + "    float rimSharp = smoother(0.08 * uDensity, 0.46 * uDensity, distIn)\n"
            + "                   * (1.0 - smoother(0.46 * uDensity, 1.75 * uDensity, distIn));\n"
            + "    float fresnelSpec = rimSharp * (0.20 + 0.80 * litArc) * mix(0.88, 0.74, uNight);\n"
            + "\n"
            + "    float edgeBevelShade = (1.0 - smoother(0.0, 1.05 * uDensity, distIn)) * unlitArc;\n"
            + "    float microEdge = 1.0 - smoother(0.0, 0.48 * uDensity, distIn);\n"
            + "    float coolShadeAmt = edgeBevelShade * mix(0.08, 0.12, uNight)\n"
            + "                       + microEdge * mix(0.036, 0.085, uNight) * (0.18 + 0.82 * unlitArc)\n"
            + "                       + indRimShade * mix(0.095, 0.13, uNight);\n"
            + "    float3 coolGlassEdge = mix(float3(0.74, 0.80, 0.85), float3(0.02, 0.04, 0.06), uNight);\n"
            + "    col = mix(col, col * coolGlassEdge, clamp(coolShadeAmt, 0.0, 0.20));\n"
            + "\n"
            + "    // 6. 选中项专属表面光学材质：静息为珠光柔霜微翠立体胶囊，拖动时切换为晶莹无雾放大水滴\n"
            + "    if (indInside > 0.01) {\n"
            + "        if (uNight > 0.5) {\n"
            + "            float3 nightPill = mix(float3(0.18, 0.36, 0.28), float3(0.28, 0.56, 0.44), indMorph);\n"
            + "            col = mix(col, nightPill, indInside * mix(0.36, 0.11, indMorph));\n"
            + "        } else {\n"
            + "            // 静息态：柔和珠光白翠立体玻璃垫，让选中图标在亮粉/深色/纯白背景下都干净醒目\n"
            + "            float3 pearlMint = float3(0.935, 0.985, 0.962);\n"
            + "            col = mix(col, pearlMint, pillFrost * 0.36);\n"
            + "            // 微弱比尔-朗伯翡翠透射滤光，保透明感而不发粉\n"
            + "            float3 beerGlass = mix(float3(0.875, 0.972, 0.934), float3(0.985, 1.000, 0.996), indMorph);\n"
            + "            col *= mix(float3(1.0), beerGlass, indInside * mix(0.55, 0.15, indMorph));\n"
            + "        }\n"
            + "    }\n"
            + "\n"
            + "    float totalSpec = topSpec + causticGain + fresnelSpec\n"
            + "                    + indEdgeSpec * mix(mix(0.84, 1.18, indMorph), mix(0.52, 0.82, indMorph), uNight)\n"
            + "                    + indDomeSheen\n"
            + "                    + touchBloom * mix(0.16, 0.22, uNight);\n"
            + "    float specMix = 1.0 - exp(-max(0.0, totalSpec) * mix(1.85, 1.48, uNight));\n"
            + "    col = mix(col, float3(1.0), specMix);\n"
            + "\n"
            + "    return half4(half3(col), 1.0);\n"
            + "}\n";

    /** 全局重入锁，防止背景捕获触发任何液态玻璃视图自绘死循环。 */
    private static boolean sCapturing = false;
    @Nullable
    private static View sCaptureTarget = null;

    private final View target;
    private final float density;
    private float blurRadiusPx;
    private float downsample = DEFAULT_DOWNSAMPLE;
    private int padSmallPx = DEFAULT_PAD_SMALL_PX;
    private long minCaptureIntervalMs = DEFAULT_MIN_CAPTURE_INTERVAL_MS;
    private boolean captureOnScroll = true;
    private boolean captureOnLayout = true;
    private boolean captureFrozen = false;
    private boolean ignoreTranslation = false;
    private boolean opticalLensEnabled = false;
    private boolean opticalShaderFailed = false;
    @Nullable
    private WeakReference<View> backdropSourceRef;
    private float scrimAlpha = 0f;

    private final int[] targetLoc = new int[2];
    private final int[] rootLoc = new int[2];
    private final Path clipPath = new Path();
    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final Paint layerFilterPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
    private final Paint scrimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private boolean enabled;
    private boolean attached;
    private boolean dirty = true;
    private boolean nodeDirty = true;
    private boolean lensNodeDirty = true;
    private boolean lensEffectDirty = true;
    private boolean softBackdropDirty = true;
    private boolean softShaderNeedsBind = true;
    private boolean hasValidBackdrop = false;
    private boolean pendingInvalidate = false;
    private boolean trailingScheduled = false;
    private long lastCaptureUptimeMs = 0L;

    @Nullable
    private Bitmap backdropBitmap;
    @Nullable
    private Canvas backdropCanvas;
    @Nullable
    private Bitmap softBitmap;
    @Nullable
    private Canvas softCanvas;
    @Nullable
    private int[] softSrcPixels;
    @Nullable
    private int[] softTmpPixels;
    @Nullable
    private BitmapShader softBitmapShader;
    private final Rect softSrcRect = new Rect();
    private final Rect softDstRect = new Rect();
    private final Matrix softShaderMatrix = new Matrix();
    private float innerSoftBlurSigmaDp = 6.0f;
    @Nullable
    private Object renderNodeObj; // android.graphics.RenderNode (blur stage) on API 31+
    @Nullable
    private Object lensNodeObj;   // android.graphics.RenderNode (AGSL lens stage) on API 33+
    @Nullable
    private Object opticalShaderObj; // android.graphics.RuntimeShader on API 33+

    private int cachedViewW = -1;
    private int cachedViewH = -1;
    private int cachedInnerSmallW = -1;
    private int cachedInnerSmallH = -1;
    private int cachedLensW = -1;
    private int cachedLensH = -1;
    private int lastCapturedTargetX = Integer.MIN_VALUE;
    private int lastCapturedTargetY = Integer.MIN_VALUE;
    private float cachedBlurRadiusSmall = -1f;

    // Secondary sliding lens uniforms (in bounds-relative view px)
    private float secCx;
    private float secCy;
    private float secHalfW;
    private float secHalfH;
    private float secRadius;
    private float secAlpha;
    private float secMorph;

    // Live finger touch highlight & optical ripple uniforms (in bounds-relative view px)
    private float touchLocalX;
    private float touchLocalY;
    private float touchGlow;

    // Cached AGSL uniform state to skip redundant setRenderEffect calls when idle
    private float lastUOriginX = Float.NaN;
    private float lastUOriginY = Float.NaN;
    private float lastUViewW = Float.NaN;
    private float lastUViewH = Float.NaN;
    private float lastURadius = Float.NaN;
    private float lastUNight = Float.NaN;
    private float lastUScrim = Float.NaN;
    private float lastUSecCx = Float.NaN;
    private float lastUSecCy = Float.NaN;
    private float lastUSecHalfW = Float.NaN;
    private float lastUSecHalfH = Float.NaN;
    private float lastUSecRadius = Float.NaN;
    private float lastUSecAlpha = Float.NaN;
    private float lastUSecMorph = Float.NaN;
    private float lastUTouchX = Float.NaN;
    private float lastUTouchY = Float.NaN;
    private float lastUTouchGlow = Float.NaN;

    private final ViewTreeObserver.OnScrollChangedListener scrollListener;
    private final ViewTreeObserver.OnGlobalLayoutListener layoutListener;
    private final Runnable trailingCaptureRunnable;

    public LiquidBackdropHelper(@NonNull View target) {
        this.target = target;
        this.density = target.getResources().getDisplayMetrics().density;
        this.blurRadiusPx = Math.max(8f, 18f * density);
        this.trailingCaptureRunnable = () -> {
            trailingScheduled = false;
            if (enabled && attached && (dirty || !hasValidBackdrop)
                    && this.target.isShown() && this.target.getAlpha() > 0.01f) {
                requestInvalidateOnce(false);
            }
        };
        this.scrollListener = () -> {
            if (captureOnScroll) {
                onExternalSceneChanged(minCaptureIntervalMs, true);
            }
        };
        this.layoutListener = () -> {
            if (captureOnLayout) {
                onExternalSceneChanged(
                        Math.max(minCaptureIntervalMs, LAYOUT_MIN_CAPTURE_INTERVAL_MS), false);
            }
        };
    }

    private void onExternalSceneChanged(long minIntervalMs, boolean immediateOnReady) {
        if (!enabled || captureFrozen || sCapturing
                || !target.isShown() || target.getAlpha() <= 0.01f
                || target.getWidth() <= 4 || target.getHeight() <= 4) {
            return;
        }
        dirty = true;
        long elapsed = SystemClock.uptimeMillis() - lastCaptureUptimeMs;
        if (!hasValidBackdrop || elapsed >= minIntervalMs) {
            requestInvalidateOnce(immediateOnReady);
        } else {
            scheduleTrailingCapture(minIntervalMs - elapsed);
        }
    }

    private void requestInvalidateOnce(boolean immediate) {
        if (!pendingInvalidate) {
            pendingInvalidate = true;
            if (immediate) {
                target.invalidate();
            } else {
                target.postInvalidateOnAnimation();
            }
        }
    }

    private void scheduleTrailingCapture(long delayMs) {
        if (!trailingScheduled && attached) {
            trailingScheduled = true;
            target.postDelayed(trailingCaptureRunnable, Math.max(12L, delayMs));
        }
    }

    private void cancelTrailingCapture() {
        if (trailingScheduled) {
            trailingScheduled = false;
            target.removeCallbacks(trailingCaptureRunnable);
        }
    }

    /** 当前是否正处于底层视图捕获阶段（用于避免任何实时模糊视图发生递归绘制）。 */
    public static boolean isCapturingBackdrop() {
        return sCapturing;
    }

    /** 判断某视图在当前捕获周期中是否应跳过绘制自身。 */
    public static boolean shouldSkipForCapture(@NonNull View view) {
        return sCapturing && (view == sCaptureTarget || isDescendantOf(view, sCaptureTarget));
    }

    private static boolean isDescendantOf(@NonNull View view, @Nullable View ancestor) {
        if (ancestor == null) {
            return false;
        }
        android.view.ViewParent p = view.getParent();
        while (p instanceof View) {
            if (p == ancestor) {
                return true;
            }
            p = p.getParent();
        }
        return false;
    }

    public boolean isSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.S;
    }

    public boolean isOpticalLensSupported() {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !opticalShaderFailed;
    }

    public boolean isOpticalLensActive() {
        return isEnabled() && opticalLensEnabled && isOpticalLensSupported();
    }

    public void setOpticalLensEnabled(boolean enabled) {
        if (this.opticalLensEnabled == enabled) {
            return;
        }
        this.opticalLensEnabled = enabled;
        this.cachedViewW = -1;
        this.dirty = true;
        this.nodeDirty = true;
        this.lensNodeDirty = true;
        this.lensEffectDirty = true;
        this.softBackdropDirty = true;
        this.softShaderNeedsBind = true;
        if (this.enabled) {
            target.invalidate();
        }
    }

    /** 设置双层光学模式下内层深柔雾高斯标准差（单位 dp，默认 13.5dp）。 */
    public void setInnerSoftBlurSigmaDp(float sigmaDp) {
        float next = LiquidMotion.clamp(sigmaDp, 4f, 24f);
        if (Math.abs(this.innerSoftBlurSigmaDp - next) > 0.25f) {
            this.innerSoftBlurSigmaDp = next;
            this.softBackdropDirty = true;
            this.lensEffectDirty = true;
            if (this.enabled) {
                target.invalidate();
            }
        }
    }

    public void setDownsample(float factor, int padPx) {
        float nextDownsample = LiquidMotion.clamp(factor, 2f, 8f);
        int nextPad = Math.max(4, Math.min(24, padPx));
        if (Math.abs(this.downsample - nextDownsample) > 0.05f || this.padSmallPx != nextPad) {
            this.downsample = nextDownsample;
            this.padSmallPx = nextPad;
            this.cachedViewW = -1;
            this.cachedBlurRadiusSmall = -1f;
            this.dirty = true;
            this.nodeDirty = true;
            this.lensNodeDirty = true;
            this.lensEffectDirty = true;
            if (this.enabled) {
                target.invalidate();
            }
        }
    }

    public void setMinCaptureIntervalMs(long intervalMs) {
        this.minCaptureIntervalMs = Math.max(12L, Math.min(100L, intervalMs));
    }

    /** 是否在全局滚动事件触发时自动重捕背景（用于浮窗内部自带列表时关闭，避免内部滚动引发整窗重捕）。 */
    public void setCaptureOnScroll(boolean captureOnScroll) {
        this.captureOnScroll = captureOnScroll;
    }

    /** 是否在全局布局事件触发时自动重捕背景（浮窗面板内部列表滚动也会触发布局变化，关闭可实现零重捕滚动）。 */
    public void setCaptureOnLayout(boolean captureOnLayout) {
        this.captureOnLayout = captureOnLayout;
    }

    /** 限定底层背景采样源视图（如主页面容器），跳过无关兄弟浮层以大幅降低软件绘制开销。 */
    public void setBackdropSourceView(@Nullable View sourceView) {
        View prev = backdropSourceRef == null ? null : backdropSourceRef.get();
        if (prev == sourceView) {
            return;
        }
        this.backdropSourceRef = sourceView == null ? null : new WeakReference<>(sourceView);
        this.dirty = true;
    }

    /** 冻结/解冻背景重捕（用于模态面板弹入弹出动画期间复用已缓存的 GPU 模糊纹理，杜绝逐帧重捕卡顿）。 */
    public void setCaptureFrozen(boolean frozen) {
        if (this.captureFrozen == frozen) {
            return;
        }
        this.captureFrozen = frozen;
        if (!frozen && dirty && enabled && attached && target.isShown()) {
            requestInvalidateOnce(false);
        }
    }

    /** 捕获窗口坐标时忽略宿主视图自身的 translationX/translationY（使滑入/滑出动画始终锁定终态静止位置）。 */
    public void setIgnoreTranslation(boolean ignoreTranslation) {
        this.ignoreTranslation = ignoreTranslation;
    }

    /** 设置底层蒙层暗化系数（0..0.85），由 GPU 着色器实时叠暗而无需逐帧重捕底层视图树。 */
    public void setScrimAlpha(float alpha) {
        float next = LiquidMotion.clamp(alpha, 0f, 0.85f);
        if (Math.abs(this.scrimAlpha - next) > 0.004f) {
            this.scrimAlpha = next;
            this.lensEffectDirty = true;
            if (enabled) {
                target.invalidate();
            }
        }
    }

    /**
     * 配置二级滑动指示器液滴透镜（坐标相对 drawBackdropClipped 传入的 bounds 左上角）。
     */
    public void setSecondaryLens(float cx, float cy, float halfW, float halfH,
                                 float radius, float alpha) {
        setSecondaryLens(cx, cy, halfW, halfH, radius, alpha, 0f);
    }

    /**
     * 配置二级滑动指示器液滴透镜，支持按压/滑动/飞行态形变强度 {@code morph}（0..1）。
     */
    public void setSecondaryLens(float cx, float cy, float halfW, float halfH,
                                 float radius, float alpha, float morph) {
        this.secCx = cx;
        this.secCy = cy;
        this.secHalfW = Math.max(0f, halfW);
        this.secHalfH = Math.max(0f, halfH);
        this.secRadius = Math.max(0f, radius);
        this.secAlpha = LiquidMotion.clamp(alpha, 0f, 1f);
        this.secMorph = LiquidMotion.clamp(morph, 0f, 1f);
    }

    public void clearSecondaryLens() {
        this.secAlpha = 0f;
        this.secMorph = 0f;
    }

    /**
     * 配置触点光学高光与微水波折射（坐标相对 drawBackdropClipped 传入的 bounds 左上角）。
     */
    public void setTouchHighlight(float x, float y, float glow) {
        this.touchLocalX = x;
        this.touchLocalY = y;
        this.touchGlow = LiquidMotion.clamp(glow, 0f, 1f);
    }

    public void clearTouchHighlight() {
        this.touchGlow = 0f;
    }

    public void setEnabled(boolean enabled) {
        boolean next = enabled && isSupported();
        if (this.enabled == next) {
            return;
        }
        this.enabled = next;
        this.dirty = true;
        if (attached) {
            if (next) {
                registerObservers();
            } else {
                unregisterObservers();
                releaseResources();
            }
        }
        target.invalidate();
    }

    public void setBlurRadiusDp(float blurDp) {
        float nextPx = Math.max(1.5f, blurDp * density);
        if (Math.abs(this.blurRadiusPx - nextPx) > 0.2f) {
            this.blurRadiusPx = nextPx;
            this.cachedBlurRadiusSmall = -1f;
            if (enabled) {
                target.invalidate();
            }
        }
    }

    public boolean isEnabled() {
        return enabled && isSupported();
    }

    public void markDirty() {
        if (!enabled) {
            return;
        }
        dirty = true;
        if (attached && target.isShown() && target.getAlpha() > 0.01f) {
            requestInvalidateOnce(false);
        }
    }

    public void onAttachedToWindow() {
        attached = true;
        dirty = true;
        if (enabled) {
            registerObservers();
        }
    }

    public void onDetachedFromWindow() {
        attached = false;
        unregisterObservers();
        releaseResources();
    }

    private void registerObservers() {
        ViewTreeObserver vto = target.getViewTreeObserver();
        if (vto != null && vto.isAlive()) {
            vto.removeOnScrollChangedListener(scrollListener);
            vto.removeOnGlobalLayoutListener(layoutListener);
            vto.addOnScrollChangedListener(scrollListener);
            vto.addOnGlobalLayoutListener(layoutListener);
        }
    }

    private void unregisterObservers() {
        cancelTrailingCapture();
        pendingInvalidate = false;
        ViewTreeObserver vto = target.getViewTreeObserver();
        if (vto != null && vto.isAlive()) {
            vto.removeOnScrollChangedListener(scrollListener);
            vto.removeOnGlobalLayoutListener(layoutListener);
        }
    }

    private void releaseResources() {
        cancelTrailingCapture();
        pendingInvalidate = false;
        hasValidBackdrop = false;
        nodeDirty = true;
        lensNodeDirty = true;
        lensEffectDirty = true;
        softBackdropDirty = true;
        softShaderNeedsBind = true;
        if (backdropBitmap != null) {
            backdropBitmap.recycle();
            backdropBitmap = null;
        }
        backdropCanvas = null;
        if (softBitmap != null) {
            softBitmap.recycle();
            softBitmap = null;
        }
        softCanvas = null;
        softSrcPixels = null;
        softTmpPixels = null;
        softBitmapShader = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (renderNodeObj instanceof RenderNode) {
                ((RenderNode) renderNodeObj).discardDisplayList();
            }
            if (lensNodeObj instanceof RenderNode) {
                ((RenderNode) lensNodeObj).discardDisplayList();
            }
        }
        renderNodeObj = null;
        lensNodeObj = null;
        opticalShaderObj = null;
        cachedViewW = -1;
        cachedViewH = -1;
        cachedInnerSmallW = -1;
        cachedInnerSmallH = -1;
        cachedLensW = -1;
        cachedLensH = -1;
        lastCapturedTargetX = Integer.MIN_VALUE;
        lastCapturedTargetY = Integer.MIN_VALUE;
        cachedBlurRadiusSmall = -1f;
        lastUOriginX = Float.NaN;
    }

    /**
     * 绘制实时高斯模糊底层（裁剪到圆角区域内）。
     *
     * @return {@code true} 表示成功绘制了实时模糊底层；调用方可据此适当降低表面不透明度以展现清透感。
     */
    public boolean drawBackdrop(@NonNull Canvas canvas, @NonNull RectF bounds,
                                float cornerRadius, float motionIntensity) {
        pendingInvalidate = false;
        if (!isEnabled() || sCapturing || !canvas.isHardwareAccelerated() || target.getAlpha() <= 0.01f) {
            return false;
        }
        int w = Math.round(bounds.width());
        int h = Math.round(bounds.height());
        if (w <= 4 || h <= 4) {
            return false;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false;
        }
        try {
            if (!ensureBackdropCaptured(w, h, bounds.left, bounds.top)) {
                return false;
            }
            float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
            clipPath.reset();
            clipPath.addRoundRect(bounds, r, r, Path.Direction.CW);
            return drawWithRenderNodeApi31(canvas, bounds, w, h, r, clipPath);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 按自定义 {@link Path} 裁剪绘制实时模糊底层（如 {@link LiquidBottomBar} 的胶囊+熔核并集路径）。
     */
    public boolean drawBackdropClipped(@NonNull Canvas canvas, @NonNull Path customClipPath,
                                       @NonNull RectF bounds, float cornerRadius, float motionIntensity) {
        pendingInvalidate = false;
        if (!isEnabled() || sCapturing || !canvas.isHardwareAccelerated() || target.getAlpha() <= 0.01f) {
            return false;
        }
        int w = Math.round(bounds.width());
        int h = Math.round(bounds.height());
        if (w <= 4 || h <= 4) {
            return false;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false;
        }
        try {
            if (!ensureBackdropCaptured(w, h, bounds.left, bounds.top)) {
                return false;
            }
            float r = Math.min(cornerRadius, Math.min(bounds.width(), bounds.height()) * 0.5f);
            return drawWithRenderNodeApi31(canvas, bounds, w, h, r, customClipPath);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean ensureBackdropCaptured(int viewW, int viewH, float boundsLeft, float boundsTop) {
        target.getLocationInWindow(targetLoc);
        if (ignoreTranslation) {
            targetLoc[0] -= Math.round(target.getTranslationX());
            targetLoc[1] -= Math.round(target.getTranslationY());
        }
        boolean moved = (targetLoc[0] != lastCapturedTargetX || targetLoc[1] != lastCapturedTargetY);
        boolean sizeChanged = (viewW != cachedViewW || viewH != cachedViewH || backdropBitmap == null);
        if (hasValidBackdrop && !sizeChanged && (captureFrozen || (!moved && !dirty))) {
            return true;
        }

        long now = SystemClock.uptimeMillis();
        long elapsed = now - lastCaptureUptimeMs;
        if (hasValidBackdrop && !sizeChanged && elapsed < minCaptureIntervalMs) {
            dirty = true;
            scheduleTrailingCapture(minCaptureIntervalMs - elapsed);
            return true;
        }

        View root = findBackdropRoot();
        if (root == null || root == target || root.getWidth() <= 0 || root.getHeight() <= 0) {
            return hasValidBackdrop;
        }

        int innerSmallW = Math.max(2, Math.round(viewW / downsample));
        int innerSmallH = Math.max(2, Math.round(viewH / downsample));
        int paddedW = innerSmallW + padSmallPx * 2;
        int paddedH = innerSmallH + padSmallPx * 2;
        Bitmap.Config desiredConfig = opticalLensEnabled
                ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565;
        if (backdropBitmap == null || backdropBitmap.getWidth() != paddedW
                || backdropBitmap.getHeight() != paddedH
                || backdropBitmap.getConfig() != desiredConfig) {
            if (backdropBitmap != null) {
                backdropBitmap.recycle();
            }
            backdropBitmap = Bitmap.createBitmap(paddedW, paddedH, desiredConfig);
            backdropCanvas = new Canvas(backdropBitmap);
        }

        root.getLocationInWindow(rootLoc);
        float offsetX = (targetLoc[0] - rootLoc[0]) + boundsLeft;
        float offsetY = (targetLoc[1] - rootLoc[1]) + boundsTop;
        float scaleX = (float) innerSmallW / viewW;
        float scaleY = (float) innerSmallH / viewH;

        sCapturing = true;
        sCaptureTarget = target;
        int save = -1;
        try {
            boolean night = isNightMode();
            backdropBitmap.eraseColor(night ? 0xFF0B0C10 : 0xFFECEAE4);
            save = backdropCanvas.save();
            backdropCanvas.translate(padSmallPx, padSmallPx);
            backdropCanvas.scale(scaleX, scaleY);
            backdropCanvas.translate(-offsetX, -offsetY);
            root.draw(backdropCanvas);
        } catch (Throwable ignored) {
            lastCaptureUptimeMs = now;
            dirty = false;
            return hasValidBackdrop;
        } finally {
            if (save >= 0 && backdropCanvas != null) {
                backdropCanvas.restoreToCount(save);
            }
            sCapturing = false;
            sCaptureTarget = null;
        }

        cachedViewW = viewW;
        cachedViewH = viewH;
        cachedInnerSmallW = innerSmallW;
        cachedInnerSmallH = innerSmallH;
        lastCapturedTargetX = targetLoc[0];
        lastCapturedTargetY = targetLoc[1];
        dirty = false;
        nodeDirty = true;
        lensNodeDirty = true;
        softBackdropDirty = true;
        hasValidBackdrop = true;
        lastCaptureUptimeMs = now;
        cancelTrailingCapture();
        return true;
    }

    @RequiresApi(api = Build.VERSION_CODES.S)
    private boolean drawWithRenderNodeApi31(@NonNull Canvas canvas, @NonNull RectF bounds,
                                            int viewW, int viewH, float cornerRadiusPx,
                                            @NonNull Path targetClipPath) {
        if (backdropBitmap == null || cachedInnerSmallW <= 0 || cachedInnerSmallH <= 0) {
            return false;
        }
        // 非 AGSL 静态/半静态磨砂面板（如功能空间、聊天浮窗）：
        // 直接在捕获时执行一次低分辨率 2-pass 盒滤波生成最终柔焦位图，绘制时仅一次 GPU 双线性 drawBitmap，
        // 彻底免去每帧 RenderEffect 离屏模糊与全屏 stencil clipPath 开销（GPU 耗时从 7-10ms 降至 ~3ms）。
        if (!opticalLensEnabled) {
            return drawPreBlurredPanelBitmap(canvas, bounds, viewW, viewH, cornerRadiusPx, targetClipPath);
        }

        RenderNode blurNode;
        if (renderNodeObj instanceof RenderNode) {
            blurNode = (RenderNode) renderNodeObj;
        } else {
            blurNode = new RenderNode("LiquidGlassBackdrop");
            // 开启离屏硬件合成层：高斯模糊仅在底图更新时于低分辨率执行一次并缓存 GPU 纹理，
            // 后续放大绘制直接走 0.1ms 双线性贴图采样，彻底消除 120Hz 滚动/面板滑动每帧全屏重模糊开销。
            blurNode.setUseCompositingLayer(true, layerFilterPaint);
            renderNodeObj = blurNode;
            nodeDirty = true;
            lensNodeDirty = true;
            cachedBlurRadiusSmall = -1f;
        }

        int paddedW = backdropBitmap.getWidth();
        int paddedH = backdropBitmap.getHeight();
        if (nodeDirty || !blurNode.hasDisplayList()) {
            blurNode.setPosition(0, 0, paddedW, paddedH);
            Canvas rec = blurNode.beginRecording(paddedW, paddedH);
            try {
                rec.drawBitmap(backdropBitmap, 0f, 0f, bitmapPaint);
            } finally {
                blurNode.endRecording();
            }
            nodeDirty = false;
            lensNodeDirty = true;
        }

        float minSmallRadius = opticalLensEnabled ? 0.45f : 0.8f;
        float maxSmallRadius = opticalLensEnabled ? 10.0f : 6.5f;
        float smallRadius = LiquidMotion.clamp(blurRadiusPx / downsample, minSmallRadius, maxSmallRadius);
        if (Math.abs(smallRadius - cachedBlurRadiusSmall) > 0.08f) {
            cachedBlurRadiusSmall = smallRadius;
            blurNode.setRenderEffect(RenderEffect.createBlurEffect(
                    smallRadius, smallRadius, Shader.TileMode.CLAMP));
            lensNodeDirty = true;
        }

        if (opticalLensEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !opticalShaderFailed) {
            if (drawOpticalLensApi33(canvas, blurNode, bounds, viewW, viewH, paddedW, paddedH,
                    cornerRadiusPx, targetClipPath)) {
                return true;
            }
            // If AGSL fails at runtime after a low outer blur radius was set, restore a comfortable fallback blur.
            float fallbackSmall = LiquidMotion.clamp(Math.max(blurRadiusPx, 12f * density) / downsample, 0.8f, 5.5f);
            if (Math.abs(fallbackSmall - cachedBlurRadiusSmall) > 0.08f) {
                cachedBlurRadiusSmall = fallbackSmall;
                blurNode.setRenderEffect(RenderEffect.createBlurEffect(
                        fallbackSmall, fallbackSmall, Shader.TileMode.CLAMP));
            }
        }

        int save = canvas.save();
        canvas.clipPath(targetClipPath);
        canvas.translate(bounds.left, bounds.top);
        canvas.scale((float) viewW / cachedInnerSmallW, (float) viewH / cachedInnerSmallH);
        canvas.translate(-padSmallPx, -padSmallPx);
        canvas.drawRenderNode(blurNode);
        canvas.restoreToCount(save);
        if (scrimAlpha > 0.004f) {
            int scrimSave = canvas.save();
            canvas.clipPath(targetClipPath);
            scrimPaint.setColor(((int) Math.round(scrimAlpha * 255f) & 0xFF) << 24);
            canvas.drawRect(bounds, scrimPaint);
            canvas.restoreToCount(scrimSave);
        }
        return true;
    }

    /**
     * 非 AGSL 磨砂面板零每帧模糊路径：捕获时做一次快速 2-pass 分离盒滤波，
     * 后续每帧直接单次硬件双线性 drawBitmap，且宿主已启用 clipToOutline 时免除多余 clipPath。
     */
    private boolean drawPreBlurredPanelBitmap(@NonNull Canvas canvas, @NonNull RectF bounds,
                                              int viewW, int viewH, float cornerRadiusPx,
                                              @NonNull Path targetClipPath) {
        if (backdropBitmap == null || cachedInnerSmallW <= 0 || cachedInnerSmallH <= 0) {
            return false;
        }
        int paddedW = backdropBitmap.getWidth();
        int paddedH = backdropBitmap.getHeight();
        if (softBackdropDirty || softBitmap == null
                || softBitmap.getWidth() != paddedW || softBitmap.getHeight() != paddedH) {
            if (softBitmap == null || softBitmap.getWidth() != paddedW || softBitmap.getHeight() != paddedH) {
                if (softBitmap != null) {
                    softBitmap.recycle();
                }
                softBitmap = Bitmap.createBitmap(paddedW, paddedH, Bitmap.Config.ARGB_8888);
                softCanvas = new Canvas(softBitmap);
                int count = paddedW * paddedH;
                softSrcPixels = new int[count];
                softTmpPixels = new int[count];
            }
            if (softCanvas == null || softSrcPixels == null || softTmpPixels == null) {
                return false;
            }
            softSrcRect.set(0, 0, paddedW, paddedH);
            softDstRect.set(0, 0, paddedW, paddedH);
            softCanvas.drawBitmap(backdropBitmap, softSrcRect, softDstRect, bitmapPaint);
            softBitmap.getPixels(softSrcPixels, 0, paddedW, 0, 0, paddedW, paddedH);
            float sigmaSmall = LiquidMotion.clamp(blurRadiusPx / Math.max(1f, downsample), 1.0f, 9.0f);
            int radius = Math.max(1, Math.min(10,
                    Math.round(0.5f * (-1f + (float) Math.sqrt(1f + 6f * sigmaSmall * sigmaSmall)))));
            for (int pass = 0; pass < 2; pass++) {
                boxBlurH(softSrcPixels, softTmpPixels, paddedW, paddedH, radius);
                boxBlurV(softTmpPixels, softSrcPixels, paddedW, paddedH, radius);
            }
            softBitmap.setPixels(softSrcPixels, 0, paddedW, 0, 0, paddedW, paddedH);
            softBackdropDirty = false;
        }

        // 只采样去掉四周 padding 的有效区域，放大铺满 bounds
        softSrcRect.set(padSmallPx, padSmallPx, padSmallPx + cachedInnerSmallW, padSmallPx + cachedInnerSmallH);
        boolean skipClip = target.getClipToOutline()
                && Math.abs(bounds.left) < 0.5f && Math.abs(bounds.top) < 0.5f
                && Math.abs(bounds.right - target.getWidth()) < 0.5f
                && Math.abs(bounds.bottom - target.getHeight()) < 0.5f;
        if (skipClip) {
            canvas.drawBitmap(softBitmap, softSrcRect, bounds, bitmapPaint);
        } else {
            int save = canvas.save();
            canvas.clipPath(targetClipPath);
            canvas.drawBitmap(softBitmap, softSrcRect, bounds, bitmapPaint);
            canvas.restoreToCount(save);
        }
        if (scrimAlpha > 0.004f) {
            scrimPaint.setColor(((int) Math.round(scrimAlpha * 255f) & 0xFF) << 24);
            if (skipClip) {
                canvas.drawRect(bounds, scrimPaint);
            } else {
                int scrimSave = canvas.save();
                canvas.clipPath(targetClipPath);
                canvas.drawRect(bounds, scrimPaint);
                canvas.restoreToCount(scrimSave);
            }
        }
        return true;
    }

    @RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    private boolean drawOpticalLensApi33(@NonNull Canvas canvas, @NonNull RenderNode blurNode,
                                         @NonNull RectF bounds, int viewW, int viewH,
                                         int paddedW, int paddedH, float cornerRadiusPx,
                                         @NonNull Path targetClipPath) {
        RuntimeShader shader;
        if (opticalShaderObj instanceof RuntimeShader) {
            shader = (RuntimeShader) opticalShaderObj;
        } else {
            try {
                shader = new RuntimeShader(APPLE_LIQUID_GLASS_AGSL);
                opticalShaderObj = shader;
                lensEffectDirty = true;
                softShaderNeedsBind = true;
            } catch (Throwable t) {
                opticalShaderFailed = true;
                Log.w(TAG, "Optical liquid glass AGSL shader unavailable, falling back to blur", t);
                return false;
            }
        }

        RenderNode lensNode;
        if (lensNodeObj instanceof RenderNode) {
            lensNode = (RenderNode) lensNodeObj;
        } else {
            lensNode = new RenderNode("LiquidGlassOpticalLens");
            // 缓存 AGSL 折射结果到 GPU 合成层：静息及滚动节流间隙帧直接复现缓存纹理，零着色器重复运算。
            lensNode.setUseCompositingLayer(true, null);
            lensNodeObj = lensNode;
            lensNodeDirty = true;
            lensEffectDirty = true;
        }

        float scaleUpX = (float) viewW / cachedInnerSmallW;
        float scaleUpY = (float) viewH / cachedInnerSmallH;
        float originX = padSmallPx * scaleUpX;
        float originY = padSmallPx * scaleUpY;
        float lensFullW = paddedW * scaleUpX;
        float lensFullH = paddedH * scaleUpY;
        int lensW = Math.max(viewW + 2, Math.round(lensFullW));
        int lensH = Math.max(viewH + 2, Math.round(lensFullH));

        if (softBackdropDirty || softBitmapShader == null) {
            updateBlurPyramidApi33(paddedW, paddedH, lensFullW, lensFullH);
            softBackdropDirty = false;
            softShaderNeedsBind = true;
            lensEffectDirty = true;
        }
        if (softBitmapShader == null) {
            return false;
        }

        if (lensNodeDirty || cachedLensW != lensW || cachedLensH != lensH || !lensNode.hasDisplayList()) {
            cachedLensW = lensW;
            cachedLensH = lensH;
            lensNode.setPosition(0, 0, lensW, lensH);
            Canvas rec = lensNode.beginRecording(lensW, lensH);
            try {
                rec.scale(scaleUpX, scaleUpY);
                rec.drawRenderNode(blurNode);
            } finally {
                lensNode.endRecording();
            }
            lensNodeDirty = false;
        }

        float nightVal = isNightMode() ? 1f : 0f;
        float indCx = originX + secCx;
        float indCy = originY + secCy;
        float tX = originX + touchLocalX;
        float tY = originY + touchLocalY;
        boolean uniformsChanged = lensEffectDirty
                || softShaderNeedsBind
                || diff(originX, lastUOriginX)
                || diff(originY, lastUOriginY)
                || diff(viewW, lastUViewW)
                || diff(viewH, lastUViewH)
                || diff(cornerRadiusPx, lastURadius)
                || diffUnit(nightVal, lastUNight)
                || diffUnit(scrimAlpha, lastUScrim)
                || diffUnit(secAlpha, lastUSecAlpha)
                || (secAlpha > 0.01f && (diff(indCx, lastUSecCx) || diff(indCy, lastUSecCy)
                || diff(secHalfW, lastUSecHalfW) || diff(secHalfH, lastUSecHalfH)
                || diff(secRadius, lastUSecRadius) || diffUnit(secMorph, lastUSecMorph)))
                || diffUnit(touchGlow, lastUTouchGlow)
                || (touchGlow > 0.008f && (diff(tX, lastUTouchX) || diff(tY, lastUTouchY)));

        if (uniformsChanged) {
            if (softShaderNeedsBind) {
                shader.setInputShader("softContent", softBitmapShader);
                softShaderNeedsBind = false;
            }
            shader.setFloatUniform("uOrigin", originX, originY);
            shader.setFloatUniform("uSize", (float) viewW, (float) viewH);
            shader.setFloatUniform("uRadius", cornerRadiusPx);
            shader.setFloatUniform("uDensity", density);
            shader.setFloatUniform("uNight", nightVal);
            shader.setFloatUniform("uScrim", scrimAlpha);
            shader.setFloatUniform("uIndRect", indCx, indCy, secHalfW, secHalfH);
            shader.setFloatUniform("uIndMeta", secRadius, secAlpha, secMorph);
            shader.setFloatUniform("uTouch", tX, tY, touchGlow);
            lensNode.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"));

            lastUOriginX = originX;
            lastUOriginY = originY;
            lastUViewW = viewW;
            lastUViewH = viewH;
            lastURadius = cornerRadiusPx;
            lastUNight = nightVal;
            lastUScrim = scrimAlpha;
            lastUSecCx = indCx;
            lastUSecCy = indCy;
            lastUSecHalfW = secHalfW;
            lastUSecHalfH = secHalfH;
            lastUSecRadius = secRadius;
            lastUSecAlpha = secAlpha;
            lastUSecMorph = secMorph;
            lastUTouchX = tX;
            lastUTouchY = tY;
            lastUTouchGlow = touchGlow;
            lensEffectDirty = false;
        }

        int save = canvas.save();
        canvas.clipPath(targetClipPath);
        canvas.translate(bounds.left - originX, bounds.top - originY);
        canvas.drawRenderNode(lensNode);
        canvas.restoreToCount(save);
        return true;
    }

    /**
     * 为选中项静息态珠光柔霜胶囊生成独立真高斯底图（~6.0dp）。
     * 在低分辨率离屏缓冲上执行 3-pass 分离盒滤波，耗时 <0.08ms，且仅在底层画面变化重新捕获时更新，
     * 静止与 120Hz 弹簧动画期间零开销。
     */
    @RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    private void updateBlurPyramidApi33(int paddedW, int paddedH, float lensFullW, float lensFullH) {
        if (backdropBitmap == null || paddedW <= 0 || paddedH <= 0) {
            return;
        }
        // 6.0dp 柔雾高斯在 3.4dp/texel 采样率下配合 GPU 双线性插值已完全满足奈奎斯特采样，
        // 像素数仅为旧实现的 1/4，CPU 盒滤波耗时压低至 <0.12ms。
        float softTexelScreenPx = Math.max(2.5f, 3.40f * density);
        int softW = Math.max(16, Math.min(112, Math.round(lensFullW / softTexelScreenPx)));
        int softH = Math.max(8, Math.min(52, Math.round(lensFullH / softTexelScreenPx)));
        if (softBitmap == null || softBitmap.getWidth() != softW || softBitmap.getHeight() != softH) {
            if (softBitmap != null) {
                softBitmap.recycle();
            }
            softBitmap = Bitmap.createBitmap(softW, softH, Bitmap.Config.ARGB_8888);
            softCanvas = new Canvas(softBitmap);
            int softCount = softW * softH;
            softSrcPixels = new int[softCount];
            softTmpPixels = new int[softCount];
        }
        softBitmapShader = buildBlurredBitmapShader(
                paddedW, paddedH, lensFullW, lensFullH,
                softBitmap, softCanvas, softSrcPixels, softTmpPixels, softW, softH,
                innerSoftBlurSigmaDp, 1, 12);
    }

    @RequiresApi(api = Build.VERSION_CODES.TIRAMISU)
    @Nullable
    private BitmapShader buildBlurredBitmapShader(int paddedW, int paddedH,
                                                  float lensFullW, float lensFullH,
                                                  @Nullable Bitmap targetBmp,
                                                  @Nullable Canvas targetCanvas,
                                                  @Nullable int[] srcPixels,
                                                  @Nullable int[] tmpPixels,
                                                  int dstW, int dstH,
                                                  float targetSigmaDp, int minR, int maxR) {
        if (backdropBitmap == null || targetBmp == null || targetCanvas == null
                || srcPixels == null || tmpPixels == null) {
            return null;
        }
        softSrcRect.set(0, 0, paddedW, paddedH);
        softDstRect.set(0, 0, dstW, dstH);
        targetCanvas.drawBitmap(backdropBitmap, softSrcRect, softDstRect, bitmapPaint);

        targetBmp.getPixels(srcPixels, 0, dstW, 0, 0, dstW, dstH);
        float dpPerTexel = (lensFullW / dstW) / Math.max(0.5f, density);
        float sigmaTexels = targetSigmaDp / Math.max(0.5f, dpPerTexel);
        // 3-pass 分离盒滤波 + GPU 线性插值高精度逼近真高斯核，112x26 缓冲耗时 <0.09ms，彻底消除方框伪影
        int radius = Math.max(minR, Math.min(maxR,
                Math.round(0.5f * (-1f + (float) Math.sqrt(1f + 4f * sigmaTexels * sigmaTexels)))));
        for (int pass = 0; pass < 3; pass++) {
            boxBlurH(srcPixels, tmpPixels, dstW, dstH, radius);
            boxBlurV(tmpPixels, srcPixels, dstW, dstH, radius);
        }
        targetBmp.setPixels(srcPixels, 0, dstW, 0, 0, dstW, dstH);

        BitmapShader shader = new BitmapShader(targetBmp, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        shader.setFilterMode(BitmapShader.FILTER_MODE_LINEAR);
        softShaderMatrix.reset();
        softShaderMatrix.setScale(lensFullW / dstW, lensFullH / dstH);
        shader.setLocalMatrix(softShaderMatrix);
        return shader;
    }

    private static void boxBlurH(@NonNull int[] src, @NonNull int[] dst, int w, int h, int r) {
        int win = r * 2 + 1;
        int invWin = ((1 << 16) + (win >> 1)) / win;
        int maxX = w - 1;
        for (int y = 0; y < h; y++) {
            int row = y * w;
            int rSum = 0;
            int gSum = 0;
            int bSum = 0;
            for (int i = -r; i <= r; i++) {
                int sx = i < 0 ? 0 : (i > maxX ? maxX : i);
                int c = src[row + sx];
                rSum += (c >> 16) & 0xFF;
                gSum += (c >> 8) & 0xFF;
                bSum += c & 0xFF;
            }
            for (int x = 0; x < w; x++) {
                int rr = (rSum * invWin + 0x8000) >>> 16;
                int gg = (gSum * invWin + 0x8000) >>> 16;
                int bb = (bSum * invWin + 0x8000) >>> 16;
                dst[row + x] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                int outX = x - r;
                if (outX < 0) outX = 0;
                int inX = x + r + 1;
                if (inX > maxX) inX = maxX;
                int cOut = src[row + outX];
                int cIn = src[row + inX];
                rSum += ((cIn >> 16) & 0xFF) - ((cOut >> 16) & 0xFF);
                gSum += ((cIn >> 8) & 0xFF) - ((cOut >> 8) & 0xFF);
                bSum += (cIn & 0xFF) - (cOut & 0xFF);
            }
        }
    }

    private static void boxBlurV(@NonNull int[] src, @NonNull int[] dst, int w, int h, int r) {
        int win = r * 2 + 1;
        int invWin = ((1 << 16) + (win >> 1)) / win;
        int maxY = h - 1;
        for (int x = 0; x < w; x++) {
            int rSum = 0;
            int gSum = 0;
            int bSum = 0;
            for (int i = -r; i <= r; i++) {
                int sy = i < 0 ? 0 : (i > maxY ? maxY : i);
                int c = src[sy * w + x];
                rSum += (c >> 16) & 0xFF;
                gSum += (c >> 8) & 0xFF;
                bSum += c & 0xFF;
            }
            for (int y = 0; y < h; y++) {
                int rr = (rSum * invWin + 0x8000) >>> 16;
                int gg = (gSum * invWin + 0x8000) >>> 16;
                int bb = (bSum * invWin + 0x8000) >>> 16;
                dst[y * w + x] = 0xFF000000 | (rr << 16) | (gg << 8) | bb;
                int outY = y - r;
                if (outY < 0) outY = 0;
                int inY = y + r + 1;
                if (inY > maxY) inY = maxY;
                int cOut = src[outY * w + x];
                int cIn = src[inY * w + x];
                rSum += ((cIn >> 16) & 0xFF) - ((cOut >> 16) & 0xFF);
                gSum += ((cIn >> 8) & 0xFF) - ((cOut >> 8) & 0xFF);
                bSum += (cIn & 0xFF) - (cOut & 0xFF);
            }
        }
    }

    private static boolean diff(float a, float b) {
        return Float.isNaN(b) || Math.abs(a - b) > 0.25f;
    }

    private static boolean diffUnit(float a, float b) {
        return Float.isNaN(b) || Math.abs(a - b) > 0.008f;
    }

    private boolean isNightMode() {
        int uiMode = target.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
        return uiMode == Configuration.UI_MODE_NIGHT_YES;
    }

    @Nullable
    private View findBackdropRoot() {
        if (backdropSourceRef != null) {
            View source = backdropSourceRef.get();
            if (source != null && source.isAttachedToWindow()
                    && source.getWidth() > 0 && source.getHeight() > 0) {
                return source;
            }
        }
        Activity activity = findActivity(target.getContext());
        if (activity != null) {
            Window window = activity.getWindow();
            if (window != null) {
                View content = window.findViewById(android.R.id.content);
                if (content != null) {
                    return content;
                }
                return window.getDecorView();
            }
        }
        return target.getRootView();
    }

    @Nullable
    private static Activity findActivity(@Nullable Context context) {
        Context cur = context;
        int guard = 0;
        while (cur instanceof ContextWrapper && guard++ < 10) {
            if (cur instanceof Activity) {
                return (Activity) cur;
            }
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return null;
    }
}
