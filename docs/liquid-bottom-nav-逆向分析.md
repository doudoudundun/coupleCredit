# 液态底部导航栏逆向分析（Transsion HiOS Liquid）与 coupleCredit 移植

> 样本：此前分析的 `base.apk` = `com.transsion.widgetdemo` v1.0（76 MB，minSdk 31 / targetSdk 35）。当前续作环境保留了 `/tmp/rea-base-apk` 下的 JADX/apktool 导出，但原 APK 已不在记录路径，无法重新计算 SHA-256 绑定；下文代码路径结论限于这些既存导出。
> 工具链：apktool 3.0.3 全量反编译 + jadx 0.7.1 逐类还原
> 本文所有色值/尺寸/参数均来自反编译产物，不是目测估计。每一项都标了原始资源名或类名，便于复核。

---

## 0. 一句话结论

所谓"液态"，视觉上由 3 层叠出来，**没有一层是真模糊**（真模糊是系统级 backdrop，第三方 app 拿不到）：

| 层 | 作用 | 关键实现 |
|---|---|---|
| ① 阴影 | 把胶囊从页面"抬起来" | dy 8dp / blur 16dp / `#14000000` |
| ② **底衬 BC** | 半透明实色，把后面内容压成一层雾面 | `os_liquid_*_bc_*_color`，按 `mixLevel` 分 4 档 |
| ③ **超流体描边** | 四角高光 + 四边暗口，唯一的"液态"来源 | 20 段 `SweepGradient`；混色由渲染分支决定 |

**"BC" 在这个代码库里 = Base Color（底衬色）**，不是别的缩写。证据：
`setBCDefaultColor()`、`drawBCPlatFormBg()`、`setForceBCEffect()`、`os_liquid_cus_force_bc` 属性、
`mShadowRadiusBC`、`os_liquid_midle_bc_light_color` 这一整套命名。

于是这套设计天然存在**两条渲染路径**：

```
                    ┌─ OS_LIQUID_SUPPORT && !forceBC ─→ 液体路径：只画描边，底衬交给系统真模糊
onDraw(canvas) ─────┤
                    └─ 否则 ────────────────────────→ BC 路径：画实色底衬 + 描边
```

`OSLiquidDrawable.drawOpenGlassEffect()` / `drawBCPlatFormBg()` 就是这两条分支。
描边、阴影和动效参数大体共用，但描边混色会因渲染分支和平台策略变化，不能只看扫光参数。

第三方 App 可以复刻 BC 路径的填充与描边；观感一致程度仍需画面核验。
**coupleCredit 的正式底栏按 BC 路径绘制**。

---

## 1. 组件地图

```
OsLiqBottomToolBar (RelativeLayout)          ← 业务真正用的底部栏，菜单驱动，≤6 tab + "更多"弹窗
 └─ OSLiquidContainerRootLayout (FrameLayout) ← 液态容器（阴影 + VFX 光效 + 弹性拖拽）
     ├─ OSLiquidContainer #1                  ← 液态表面②：RenderEffect 染色 + 模糊
     ├─ OSLiquidContainer #2 (可选)            ← 深色模式转场用
     └─ LinearLayout os_foot_opt_bar_container ← 真正的 tab 容器（布局里只有一个空 LinearLayout）
```

旁路还有一套更花哨的：

```
OSLiquidFootOperationBar extends OSLiquidContainerRootLayout   ← 整体就是液态容器
 └─ OSLiquidFobItemContainer                                   ← 支持左右滑动切 tab + 滑动指示器
```

两套共用同一套底层：`OSLiquidContainer` → `OSLiquidDrawable`（负责所有 canvas 绘制）、
`OSLiquidSystemShadow`（阴影）、`VFXTouchLightHelper` / `VFXElasticDragHelper`（光效与形变）。

底部栏的构造参数（`OsLiqBottomToolBar` 构造函数）：

```java
mRoot.setShadowCorner(dp2px(R.dimen.os_radius_xxl));     // 24dp
mRoot.setElasticTypeConfig(ElasticTypeConfig.BOTTOM_TOOLBAR);
mRoot.initLightTypeConfig(LightTypeConfig.BOTTOM_TOOLBAR_AUTO);
mRoot.setMixLevel(3);                                     // ← 关键：MIDDLE
addView(mRoot);
inflate(R.layout.os_liquid_foot_opt_bar_root, mRoot);     // 只有一个空 LinearLayout
```

`res/layout/os_liquid_foot_opt_bar_root.xml` 全文就一个 `LinearLayout`，所有 tab 都是代码 addView 的。

---

## 2. 底衬 BC（重点）

### 2.1 四档 mixLevel 的底衬色

`OSLiquidContainer.setBCDefaultColor(mixLevel, nightMode)` 原文映射：

| mixLevel | 常量 | 日间资源 | 日间色值 | 夜间资源 | 夜间色值 |
|---|---|---|---|---|---|
| 0 | `CLEAR1` | `os_liquid_clear1_bc_color` | `#14FFFFFF` | 同 | `#14FFFFFF` |
| 1 | `CLEAR2` | `os_liquid_clear2_bc_light_color` | `#14FFFFFF` | `os_liquid_clear2_bc_night_color` | `#4C666666` |
| 2 | `SMALL` | `os_liquid_small_bc_light_color` | `#E6FFFFFF` | `os_liquid_small_bc_night_color` | `#D8252525` |
| **3** | **`MIDDLE`** | `os_liquid_midle_bc_light_color` | **`#F2FFFFFF`** | `os_liquid_midle_bc_night_color` | **`#F2252525`** |
| 4 | `BIG` | `os_liquid_big_bc_light_color` | `#FFFFFFFF` | `os_liquid_big_bc_night_color` | `#FF252525` |
| 5 | `BRAND` | 品牌色 + `mBrandAlpha` | — | — | — |
| 6 | `TOOLBAR` | 同 SMALL | `#E6FFFFFF` | 同 SMALL | `#D8252525` |

> 注意：**底部导航栏用的是 `mixLevel = 3`**，也就是日间 95% 白 `#F2FFFFFF`。
> BC 路径直接用该色填充面板，不依赖 backdrop 模糊。液体路径的背景模糊与染色是另一分支，不能把 CLEAR2 的低不透明度底衬当作 MIDDLE 的 BC 填充。

`CLEAR1` 那档 `#14FFFFFF`（8% 白）几乎全透，只在纯色背景上成立。

### 2.2 模糊半径

`res/values/dimens.xml`：

| 资源 | 值 | 对应档位 |
|---|---|---|
| `os_liquid_blur_small_radius` | 6.659973dp | SMALL |
| `os_liquid_blur_middle_radius` | 10.659973dp | MIDDLE ← 底部栏 |
| `os_liquid_blur_big_radius` | 12dp | BIG |
| `os_liquid_blur_brand_radius` | 10dp | BRAND |
| `os_liquid_blur_radius` | 8dp | 默认 |

`OSLiquidDrawable.MAX_BLUR_RADIUS = 50f` 是硬上限（`RenderEffect` 的安全值）。

### 2.3 液体路径的染色链（进阶参考）

真模糊分支不是简单 `blur()`，而是**一条 RenderEffect 链**。以 MIDDLE 档、非 A 平台为例
（`OSLiquidContainer.setBackDropInner` / `mixLightColor` / `mixNightColor`）：

**日间**（`mixLightColor`）：

```
blur(10.66dp)
  → BlendModeColorFilter(SRC_OVER,   #BFFFFFFF)   // 压一层 75% 白
  → BlendModeColorFilter(COLOR_DODGE,#7F262626)   // 颜色减淡，把高光提亮
```

**夜间**（`mixNightColor`）：

```
blur(10.66dp)
  → BlendModeColorFilter(SRC_OVER,   #FFDEDEDE)
  → BlendModeColorFilter(LUMINOSITY, #99595959)
  → BlendModeColorFilter(COLOR_BURN, #664D4D4D)
```

对应资源表（`res/values/colors.xml`）：

| 档位 | 日间 color1 / color2 | 夜间 color1 / color2 / color3 |
|---|---|---|
| CLEAR2 / 1 | `#4C262626` / `#33FFFFFF` | `#594D4D4D`（单层 LUMINOSITY） |
| SMALL / 2 | `#66262626` / `#B2FFFFFF` | `#3F262626` / `#99595959` / `#FFDEDEDE` |
| **MIDDLE / 3** | `#7F262626` / `#BFFFFFFF` | `#664D4D4D` / `#99595959` / `#FFDEDEDE` |
| BIG / 4 | `#7F262626` / `#D8FFFFFF` | `#7F262626` / `#99595959` / `#FFDEDEDE` |

**A 平台**（`Utils.OS_LIQUID_A_MIX_SUPPORT` = true）会退化成一刀切的单层 `SRC_OVER`：
MIDDLE 日间 `os_liquid_a_middle_light_color` = `#BFFFFFFF`，夜间 `#BF333333`。

### 2.4 为什么第三方 App 做不到真模糊

`OSLiquidContainer.setBackdropRenderEffect()` 干的是这件事：

```java
View.class.getDeclaredMethod("setBackdropRenderEffectWrapper", RenderEffect.class).invoke(view, effect);
```

这是 **framework 内部方法**（`View.mBackdropRenderEffect`），第三方反射不到（hidden API 名单）。
`Build.VERSION` 从 31 起 `View#setRenderEffect` 只能作用于**自己**的内容，不能采样下层兄弟视图。

所以第三方可选方案只有：

| 方案 | 可行性 | 说明 |
|---|---|---|
| `Window#setBackgroundBlurRadius` (API 31+) | Dialog / 独立窗口可用 | 全窗口统一模糊，Activity 内做不了 |
| 抓 `RootView` 截图 → 降采样 → `RenderEffect` 模糊 → 裁剪成胶囊 | 可行但掉帧 | 滚动时需要每帧重抓，得不偿失 |
| **BC 路径：半透明底衬 + 描边** | ✅ 推荐 | 原厂自己的降级路径，零成本、零掉帧 |

---

## 3. 超流体描边（"液态"的真正来源）

### 3.1 参数

`OSLiquidSuperfluidOutlineFactory.configForScene()` + `res/values/integers.xml`：

| 资源 | 值 | 含义 |
|---|---|---|
| `os_liquid_outline_curve_power` | 7 | 峰值衰减曲线幂次（1~7） |
| `os_liquid_outline_peak_brightness` | 20 → 0.20 | 主峰亮度（会被 mixLevel 覆盖） |
| `os_liquid_outline_secondary_ratio` | 70 → 0.70 | 次峰 / 主峰 |
| `os_liquid_outline_gap_brightness` | 5 → 0.05 | 边中段（暗口）亮度 |
| `os_liquid_outline_gap_brightness_circle` | 1 → 0.01 | 圆形专属 |
| `os_liquid_outline_gap_rotation_capsule_h` | **12°** | 胶囊横版扫光起始旋转 ← 底部栏用这个 |
| `os_liquid_outline_gap_rotation_capsule_v` | 35° | 胶囊竖版 |
| `os_liquid_outline_gap_rotation_circle` | 15° | 圆形 |
| `os_liquid_outline_gap_rotation_square` | 45°→40° | 方形 |
| `os_liquid_outline_gap_size_capsule_h` | **0** | 胶囊横版不留暗口 |
| `os_liquid_outline_gap_size_capsule_v` | 50 | 竖版 50% |
| `os_liquid_outline_gap_size_circle` | 45 | 圆形 45% |

**场景判定**（`resolveScene(w, h, r)`）：`w/h > 1.5` → 胶囊横版（底部栏 320×60 必然命中）。

**mixLevel 的峰值覆盖**（`OSLiquidOutlineMixLevelPeaks.resolve()`，仅日间且 A/B/C 平台策略生效）：

| mixLevel | 主峰 | 次峰比 | 暗口 |
|---|---|---|---|
| 1 / 6 | 1.00（A 平台）/ 0.80 | 0.40（A 平台）/ 0.70 | 0.25 |
| **3 / 4** | **1.00** | **0.75** | **0.35** |
| 2 | 0.80 | 0.70 | 0.25 |
| 7 | 0.30 | 0.67 | 0.10 |

底部工具栏设 `mixLevel=3`。在启用上述平台差异的日间路径中，主峰会覆盖成 1.0、次峰比 0.75、暗口 0.35；夜间或未启用平台差异时则沿用 `configForScene()` 的默认资源，主峰 0.20、次峰比 0.70、暗口 0.05。因此不能把 `1.0` 或 `0.20` 单独说成所有设备的固定值。

描边自身参数：宽度 2dp（`LIQUID_STROKE_WIDTH = 2`），基色 `os_liquid_outline_base_color` = `#FFFFFFFF`。`OSLiquidDrawable` 初始化时把描边 Paint 设为 `PLUS`，但实际绘制时：`drawBCPlatFormBg()` 显式 `setBlendMode(null)`，回到默认 `SRC_OVER`；`drawOpenGlassEffect()` 则按 `strokePlatformDecision().applyPlusBlend` 选择 `PLUS` 或默认覆盖。底部栏并不保证在所有系统上使用同一个混色模式。

**coupleCredit 当前使用 BC 式绘制，所以固定 `SRC_OVER`。** `PLUS` 会把白色描边加到近白底衬上，也会叠亮抗锯齿覆盖像素；在这条自绘路径里会让亮边显得发硬、颗粒不匀。应用端常态 MIDDLE/BIG 峰值按较淡的默认资源 `0.20 / 0.70 / 0.05` 绘制，这是针对普通 Android View 与本项目浅色页面作的亮度选择，不宣称复现 A/B/C 平台差异覆盖后的满亮边。

### 3.2 算法（`buildSweepStops`，20 个色标）

```
输入：w, h, mainPeak, secondaryRatio, gapSizeRatio, gapBrightness, curvePower

# 四个圆角在 0~1 圆周上的位置（屏幕坐标系，0=正右，顺时针）
a0 = atan2( h/2,  w/2) / 2π        # 右下
a1 = atan2( h/2, -w/2) / 2π        # 左下
a2 = (atan2(-h/2, -w/2) + 2π) / 2π # 左上
a3 = (atan2(-h/2,  w/2) + 2π) / 2π # 右上

# 暗口半宽：取四条边里最短的那条 × 0.98 × gapSizeRatio
g = max(1e-4, min(min(1-a3, a3-a2), min(a2-a1, a1-a0)) * 0.98 * gapSizeRatio)

A  = round(mainPeak * 255)
B2 = round(secondaryRatio * A)
G  = clamp(min(round(255*gapBrightness), B2), 0, 255)   # 暗口 alpha（不会比次峰亮）
midA = round(A  * 0.75)                                  # gapHardness=0 → 0.75
midB = round(B2 * 0.75)

# 每个角前后各一个"肩"，让峰值是梯形而不是尖峰
e0 = a0 - ((1-a3 + a0) * 0.25)
e1 = a1 - g
e2 = a0 + ((e1 - a0) * 0.25)
e3 = a1 + g
e4 = a2 - ((a2 - e3) * 0.25)
e5 = a3 - g
e6 = a2 + ((e5 - a2) * 0.25)

# 幂次决定峰值两侧的衰减陡缓
powA = 1 - (1/3)^curvePower
powB = 1 - (2/3)^curvePower

positions = [0, e0, a0, e2, …, e1, a1, e3, …, e4, a2, e6, …, e5, a3, a3+g, 1]
alphas    = [尾部, midB, B2, midB, midB*powA, G, G, G, G, midA*powB, midA*powA, midA, A,
             midA, midA*powB, midA*powA, G, G, G, 尾部]
```

**读法**：走完一圈会经过 4 次 `G → 爬坡 → 峰值 A → 下坡 → G`。
四条边中段是暗口 `G`，四个圆角是主峰 `A`。所以视觉上就是
**"四角发亮、四边发灰"的玻璃反光**——不是均匀描边，这是整套效果里最容易被抄错的一点。

> 实现细节：`gapSizeRatio=0` 时 `e1 ≈ a1 ≈ e3`，会产生重复位置。
> Android 的 `SweepGradient` 要求位置单调不减且首尾为 0/1，重复值在部分机型上会整条消失。
> 移植时需要做一次"强制严格递增"的修正（本项目 `LiquidGlassBar.sanitizePositions()` 干的这事）。

---

## 4. 尺寸与排版规格

| 项 | 值 | 资源名 |
|---|---|---|
| 栏高 | 60dp | `os_liquid_fob_default_height` / `os_foot_bar_min_height` |
| 圆角 | 30dp（= 高度一半，纯胶囊） | `os_liquid_radius`、`os_liquid_fob_default_height / 2` |
| 阴影圆角 | 24dp | `os_radius_xxl` |
| 最大宽度 | 320dp | `os_liquid_toolbar_maxwidth`、`os_liquid_fob_five_item_total_width` |
| 容器左右内边距 | 4dp（Pad 上 `os_pad_space050`） | `os_space050` |
| 距屏幕左边距 | 20dp | `os_space250` |
| 距底部 | 7dp（悬浮） | 布局里写死 |

**宽度按 tab 数量**（官方 demo 直接写死宽度）：

| tab 数 | 总宽 |
|---|---|
| 2 | 176dp |
| 3 | 256dp |
| 4 | 320dp |
| 5 | 320dp |

**单个 tab**：

| 项 | 值 |
|---|---|
| 图标 | 24dp（`os_foot_bar_item_icon_size`） |
| 文字 | 10sp（竖屏）/ 11sp（`os_foot_bar_item_text_size`） |
| 文字行高 | 13dp |
| 文字上间距 | 1dp |
| 图标上间距 | 10dp（`os_foot_bar_item_paddingTop`） |
| 文字左右内边距 | 6dp |

---

## 5. 动效

### 5.1 按压弹簧（`OsLiqBottomToolBar.init()`）

```java
startSpring.setDampingRatio(0.99f);   // 按下：近临界阻尼，几乎不过冲
startSpring.setStiffness(250f);
startSpring.setFinalPosition(UtilsFuncKt.getLiquidScaleFactorBySize(view));  // 容器 = 1.05

stopSpring.setDampingRatio(0.4f);     // 松开：欠阻尼，回弹一次
stopSpring.setStiffness(250f);
stopSpring.setFinalPosition(1.0f);
```

配合 `PRESS_RESPONSE_TIME = 100ms`、`PRESS_ANIMATION_DURATION = 100ms`、`PRESS_ICON_ALPHA = 0.2f`
（按下时图标 alpha 打到 0.2，松开恢复）。

常量：`LIQUID_SCALE_RATIO_CONTAINER = 1.05`、`LIQUID_SCALE_RATIO_BUTTON = 1.25`。

**"液态感"的一半来自这个不对称弹簧**：按下去很"硬"（1.05 精确到点），松手会"晃"（0.4 过冲回弹）。

### 5.2 选中指示器

`OSLiquidFootOperationBar.createSelectedBackground()`：

```java
GradientDrawable bg = new GradientDrawable();
bg.setShape(RECTANGLE);
bg.setColor(mSelectedBackgroundColor);   // os_liquid_fob_indicator_color
bg.setAlpha(51);                         // 0x33 = 20%
bg.setCornerRadius(dp2px(30));
```

色值：日间 `#1A4D4D4D`，夜间 `#1EFFFFFF`。
位移用弹簧动画跟着选中项走（`OSLiquidFobItemContainer.setSelectedPosition(pos, animate)`）。

### 5.3 其它时长

| 常量 | 值 | 用途 |
|---|---|---|
| `ANIM_TIME` | 150ms | 通用过渡 |
| `LIQUID_TRANSITION_VIEW_DURATION` | 300ms | 日/夜间底衬转场（两段各 200ms） |
| 按压色 | `#14000000` 日 / `#1EFFFFFF` 夜 | `os_liquid_bottomtoolbar_press_color` |

---

## 6. coupleCredit 已落地实现

| 文件 | 作用 |
|---|---|
| `res/values/liquid_glass.xml` | BC 色板、尺寸、`LiquidGlassBar` 自定义属性 |
| `widget/liquid/LiquidGlassBar.java` | 液态胶囊栏：底衬 + 20 段超流体描边 + 弹簧按压 + 滑动指示器 |
| `layout/activity_liquid_glass_demo.xml` | 预览页布局（可滚动假账单 + 悬浮栏） |
| `activity/LiquidGlassDemoActivity.java` | 预览页：切 4 档底衬 / 描边 / 阴影 / 夜间 |

### 6.1 与原厂的对应关系

| 原厂 | 本项目 | 说明 |
|---|---|---|
| `OSLiquidContainerRootLayout` | `LiquidGlassBar`（FrameLayout） | 合一，去掉 VFX 光效与拖拽形变 |
| `OSLiquidDrawable.drawBCPlatFormBg` | `LiquidGlassBar.onDraw` 前半段 | 实色底衬 |
| `buildSweepStops` | `LiquidGlassBar.buildSweepShader` | 完整移植，含 20 段位置/alpha |
| `OSLiquidOutlineMixLevelPeaks` | `buildSweepShader` 开头的 if-else | 峰值覆盖 |
| 系统阴影 / `OSLiquidSystemShadow` | `setElevation(8dp)` + `ViewOutlineProvider` | 走 `useSystemShadow` 同一条思路 |
| `SpringAnimation` | `LiquidGlassBar.Spring`（自研，零依赖） | 同样 k=250 / ζ=0.99→0.4 |
| `OsPressSmoothCornerDrawable` | 选中指示器 `GradientDrawable` | 30dp 圆角 + 20% alpha |

### 6.2 接入步骤（替换首页底部导航）

1. `activity_main.xml`：把 `FeatureBottomNavigationView` 换成悬浮胶囊
   ```xml
   <com.example.couplecredit.widget.liquid.LiquidGlassBar
       android:id="@+id/bottom_nav"
       android:layout_width="wrap_content"
       android:layout_height="60dp"
       android:layout_gravity="bottom|center_horizontal"
       android:layout_marginBottom="24dp"
       android:layout_marginStart="20dp"
       app:lgMixLevel="middle" />
   ```
   注意外层容器要 `android:clipChildren="false"`（阴影会画出边界）。
   原来的 `feature_space_entry`（悬浮 + 号）可以保留在胶囊右侧，或去掉中栏后合并进胶囊。

2. `MainActivity`：
   - `mBottomNav.getMenu()` / `setOnItemSelectedListener` 这两处 API 不再可用。
     项目里引用点集中在 `MainActivity:204`、`MainActivity:212`、`MainActivity:675`，
     改成 `setItems(list)` + `setOnTabSelectedListener(index -> openFeature(...))`。
   - `ViewCompat.setOnApplyWindowInsetsListener(mBottomNav, …)`（`MainActivity:242`）保留，
     改成给胶囊加 `bottom` padding = 导航栏高度 + 24dp。
   - `menu/bottom_nav_menu.xml` 里的 5 项 → 4 项（去掉中间的占位项）。

3. 深色模式：`LiquidGlassBar` 内部读 `uiMode`，`values-night` 无需额外配置；
   `refreshPalette()` 在 `onConfigurationChanged` 时调用即可。

### 6.3 调参建议

| 想要的效果 | 怎么改 |
|---|---|
| 更透（更像玻璃） | `lgMixLevel` 降到 `small`，或直接 `setBcColorOverride(#CCFFFFFF)` |
| 更实（文字更清晰） | `lgMixLevel` 用 `big`（纯白底） |
| 描边太抢眼 | 先确认 `SRC_OVER`，再把 `buildSweepShader` 对应档位的 `mainPeak` 降到默认基线 0.20；不要用 `PLUS` 叠加 |
| 只想要"毛玻璃色块"不要白边 | `setShowOutline(false)` —— 这就是最朴素的 BC 形态 |
| 按压回弹太夸张 | `Spring` 里松手阻尼从 0.4 提到 0.6~0.7 |

---

## 7. 证据索引

| 结论 | 出处 |
|---|---|
| 底衬四档色值 | `OSLiquidContainer.setBCDefaultColor()`；`res/values/colors.xml` 的 `os_liquid_*_bc_*` |
| 两条渲染分支 | `OSLiquidDrawable.drawOpenGlassEffect()` / `drawBCPlatFormBg()` |
| 模糊半径 | `res/values/dimens.xml` 的 `os_liquid_blur_*_radius` |
| 染色链 | `OSLiquidContainer.mixLightColor()` / `mixNightColor()` / `setBackDropInner()` |
| 隐藏 API | `OSLiquidContainer.setBackdropRenderEffect()` 反射 `setBackdropRenderEffectWrapper` |
| 20 段描边 | `OSLiquidSuperfluidOutlineFactory.buildSweepStops()` |
| 峰值覆盖 | `OSLiquidOutlineMixLevelPeaks.Companion.resolve()` |
| 弹簧参数 | `OsLiqBottomToolBar.init()` / `startPressAnimation()` / `stopPressAnimation()` |
| 指示器 | `OSLiquidFootOperationBar.createSelectedBackground()` |
| 尺寸 | `res/values/dimens.xml` 的 `os_foot_bar_*` / `os_liquid_fob_*` / `os_liquid_toolbar_*` |
| 官方用法示例 | `res/layout/activity_os_liquid_foot_operation_bar.xml` |

### 2026-10-29：正式底栏 BC 填充复核

本次复核使用既存 `/private/tmp/rea-base-apk/decoded` 导出；没有原 APK 的新哈希绑定，也没有观察传音原厂运行时。

- `smali_classes3/com/transsion/widgetsliquid/view/OsLiqBottomToolBar.smali:453–455`：构造时调用 `setMixLevel(3)`。
- `smali_classes4/com/transsion/widgetslib/view/liquid/effect/OSLiquidContainer.smali:3835–3863`：MIDDLE 映射到 `os_liquid_midle_bc_*`；`res/values/colors.xml:662,863–864` 确认日间 `#F2FFFFFF`、夜间 `#F2252525`。
- `OSLiquidDrawable.smali:632–714`：BC 分支先绘制可选阴影，再以 `mDefaultBgColor` 和资源 alpha × 控件 alpha 填充圆角矩形，最后以默认覆盖模式画描边。BC 填充不需要 backdrop API。
- `OSLiquidDrawable.smali:897–953`：软件阴影在独立 layer 内绘制，再用 clear paint 清除面板内部；`OSLiquidSystemShadow.smali:1384–1396` 的 fallback RenderNode 分支以 `clipOutPath` 排除内部。系统 force-clip 分支依赖隐藏方法检测，未做运行时分支确认。

正式页面使用的是 `LiquidBottomBar`。其 `drawBackdrop()` 已有 FILL + SRC_OVER 绘制；偏差是 `activity_main.xml` 显式把默认 MIDDLE 覆盖成 CLEAR2（约 8% 白），导致面板几乎全透。本次恢复 `lbMixLevel="middle"`，沿用已有日夜 BC 色值，不用额外背景模糊来代替填充。当前 Android View 的 elevation 阴影是应用端实现，并非逐行移植原厂 RenderNode 阴影。

验证：`:app:assembleDebug` 与 `git diff --check` 通过；以 `adb install -r` 更新连接的 PKB110 真机并通过 REA `start_adb_app` 启动。修复前截图 `/tmp/couplecredit-nav-before-20261029.png` 为家庭物资页，更新后 `output/bc-nav-20261029/screen.png` 为记账首页，页面不同，不能当作同背景严格对照。更新后画面中面板呈近白色、未见原来的明显灰色横带；账目仍可微弱透出，符合 MIDDLE 的 95% 白填充。四个入口和中央加号可见；本次未执行入口点击、功能面板开关、深色模式或传音原厂运行时验收。

### 同日配置回退复核

用户再次报告底栏透明时，`activity_main.xml` 的 `lbMixLevel` 已回到 `clear2`。先从手机备份旧包，再用 AAPT 检查编译后的布局：旧安装包确认为值 1（CLEAR2），此前保存的面板动画验收包则为值 3（MIDDLE）；不能把这次现象归为 MIDDLE 剩余的 5% 透出。现有证据不能确定是哪一次源码修改把档位改回。

本次恢复 `middle` 并加布局注释说明 BC 档位；完整 `:app:assembleDebug` 构建通过，之前并发物资改动造成的编译阻塞已不再出现。新 APK 的编译布局经 AAPT 断言为值 3，然后保留数据更新真机，设备 base.apk 的 SHA-256 与交付包完全一致：

- 旧包：`output/bc-nav-regression-20261029/before-installed.apk`，SHA-256 `0231928b77632deb52fbfcce7c5db1c1002c0404ec5a563b6fd5653d8be7c4ab`。
- 新包：`output/bc-nav-regression-20261029/couplecredit-bc-middle-debug.apk`，SHA-256 `b8ef42dfe777ae11d7df4da443278aebceb824d72309abc0a155b73720922be1`。
- 截图：同目录 `before.png` 为家庭物资页，`after.png` 为报表页，背景不同，不能逐像素对比。更新后底栏近白、未见明显灰色横带；仍有 MIDDLE 允许的轻微图表透出。本次未重复动画设备测试。
