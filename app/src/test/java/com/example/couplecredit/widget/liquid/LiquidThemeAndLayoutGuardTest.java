package com.example.couplecredit.widget.liquid;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public class LiquidThemeAndLayoutGuardTest {

    @Test
    public void themesWireLiquidViewInflaterAndPreserveBrandGreen() throws Exception {
        for (String path : new String[]{
                "src/main/res/values/themes.xml",
                "src/main/res/values-night/themes.xml"
        }) {
            String xml = read(path);
            assertTrue(path + " must wire LiquidViewInflater",
                    xml.contains("com.example.couplecredit.widget.liquid.LiquidViewInflater"));
            assertTrue(path + " must preserve brand_green primary color",
                    xml.contains("@color/brand_green"));
            assertTrue(path + " must wire global LiquidButton style",
                    xml.contains("@style/Widget.Couplecredit.LiquidButton"));
            assertTrue(path + " must wire global LiquidFab style",
                    xml.contains("@style/Widget.Couplecredit.LiquidFab"));
            assertTrue(path + " must wire global LiquidTabLayout style",
                    xml.contains("@style/Widget.Couplecredit.LiquidTabLayout"));
        }
    }

    @Test
    public void liquidGlassTokensMatchSpecGeometryAndBrandAccent() throws Exception {
        String tokens = read("src/main/res/values/liquid_glass.xml");
        assertTrue(tokens.contains("<color name=\"lg_accent\">@color/brand_green</color>"));
        assertTrue(tokens.contains("<dimen name=\"lg_height_compact\">32dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"lg_height_regular\">40dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"lg_height_prominent\">48dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"lg_min_gap\">8dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"lg_radius_pill\">9999dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"lg_radius_card\">24dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"lg_toggle_width\">64dp</dimen>"));
        assertTrue(tokens.contains("<dimen name=\"lg_toggle_height\">38dp</dimen>"));
    }

    @Test
    public void keyPagesUseLiquidSegmentedToggleAndButtonsWithoutBreakingTabLayoutTests() throws Exception {
        String head = read("src/main/res/layout/fragment_head.xml");
        assertTrue(head.contains("com.example.couplecredit.widget.liquid.LiquidSegmentedControl"));
        assertTrue(head.contains("@+id/segmented_tab"));

        String addBill = read("src/main/res/layout/fragment_add_bill.xml");
        assertTrue(addBill.contains("com.example.couplecredit.widget.liquid.LiquidSegmentedControl"));
        assertTrue(addBill.contains("@+id/slide_tab"));

        String todoDialog = read("src/main/res/layout/dialog_todo.xml");
        assertTrue(todoDialog.contains("com.example.couplecredit.widget.liquid.LiquidToggle"));
        assertTrue(todoDialog.contains("@+id/switch_repeatable"));

        String login = read("src/main/res/layout/activity_login.xml");
        assertTrue(login.contains("com.example.couplecredit.widget.liquid.LiquidButton"));
        assertTrue(login.contains("@dimen/lg_height_prominent"));

        String register = read("src/main/res/layout/activity_register.xml");
        assertTrue(register.contains("com.example.couplecredit.widget.liquid.LiquidButton"));
        assertTrue(register.contains("@dimen/lg_height_prominent"));

        // feature_tabs 保持 TabLayout 标签，由 LiquidViewInflater 自动升级为 LiquidTabLayout（兼容既有测试强转）
        String featureSpace = read("src/main/res/layout/dialog_feature_space.xml");
        assertTrue(featureSpace.contains("com.google.android.material.tabs.TabLayout"));
        assertTrue(featureSpace.contains("@+id/feature_tabs"));
    }

    @Test
    public void fullAppLiquidGlassV2CoverageAndWindowBlurGuards() throws Exception {
        // 全局视图充气器全面覆盖按钮、图标按钮、输入框、开关、滑块、卡片与 TabLayout
        String inflater = read("src/main/java/com/example/couplecredit/widget/liquid/LiquidViewInflater.java");
        for (String widget : new String[]{
                "LiquidButton", "LiquidImageButton", "LiquidEditText",
                "LiquidSwitch", "LiquidSeekBar", "LiquidFloatingActionButton",
                "LiquidExtendedFab", "LiquidTabLayout", "LiquidCardView", "LiquidMaterialCardView"
        }) {
            assertTrue("LiquidViewInflater must wire " + widget, inflater.contains(widget));
        }

        // API 31+ 全局弹窗窗口级实时背景高斯模糊
        String v31Styles = read("src/main/res/values-v31/styles.xml");
        assertTrue(v31Styles.contains("android:windowBlurBehindEnabled"));
        assertTrue(v31Styles.contains("android:windowBlurBehindRadius"));

        // 全局弹窗与状态栏样式器在 Application 中安装
        String appJava = read("src/main/java/com/example/couplecredit/MyApplication.java");
        assertTrue(appJava.contains("LiquidWindowStyler.install(this)"));

        // 实时模糊折射引擎已接入底栏、功能空间与聊天悬浮输入栏
        assertTrue(read("src/main/res/layout/activity_main.xml").contains("LiquidGlassFrameLayout"));
        assertTrue(read("src/main/res/layout/fragment_chat_model.xml").contains("app:lgLiveBlur=\"true\""));
        assertTrue(read("src/main/res/layout/fragment_my.xml").contains("LiquidGlassLinearLayout"));
        assertTrue(read("src/main/res/layout/activity_user_settings.xml").contains("LiquidGlassLinearLayout"));
        assertTrue(read("src/main/res/layout/activity_liquid_glass_demo.xml").contains("LiquidSeekBar"));
        assertTrue(read("src/main/res/layout/activity_liquid_glass_demo.xml").contains("LiquidSearchBar"));
        assertTrue(read("src/main/res/layout/custom_toast_layout.xml").contains("LiquidGlassLinearLayout"));
    }

    @Test
    public void bottomBarScrubTracksDirectlyAndFeatureScrimCoversFullScreenBehindBar() throws Exception {
        String spring = read("src/main/java/com/example/couplecredit/widget/liquid/SpringValue.java");
        int animateIdx = spring.indexOf("public void animateTo(");
        int setVelIdx = spring.indexOf("public void setVelocity(");
        assertTrue(animateIdx > 0 && setVelIdx > animateIdx);
        String animateBody = spring.substring(animateIdx, setVelIdx);
        assertTrue("SpringValue.animateTo must update in place while running without calling stop()",
                !animateBody.contains("stop();"));

        String bar = read("src/main/java/com/example/couplecredit/widget/liquid/LiquidBottomBar.java");
        assertTrue("LiquidBottomBar must track finger directly during horizontal scrub",
                bar.contains("applyLiquidScrubPosition()") && bar.contains("scrubOffset"));
        assertTrue("Outer bottom bar must stay stationary during touch/drag without scaling",
                !bar.contains("barScaleX.animateTo(") && !bar.contains("barScaleY.animateTo("));

        String mainXml = read("src/main/res/layout/activity_main.xml");
        int scrimPos = mainXml.indexOf("@+id/feature_space_scrim");
        int navPos = mainXml.indexOf("@+id/bottom_nav");
        int layerPos = mainXml.indexOf("@+id/feature_space_layer");
        assertTrue("feature_space_scrim must span full screen behind bottom_nav and feature_space_layer",
                scrimPos > 0 && navPos > scrimPos && layerPos > navPos);

        String homeXml = read("src/main/res/layout/classic_model_fragment.xml");
        assertTrue("Home hero card should display cute couple IP banner",
                homeXml.contains("@drawable/home_couple_ip"));

        String featureDialogXml = read("src/main/res/layout/dialog_feature_space.xml");
        assertTrue("Feature space should expose quick group filter strip",
                featureDialogXml.contains("@+id/hs_feature_group_filters"));
        String featureCardXml = read("src/main/res/layout/item_feature_card.xml");
        assertTrue("Feature cards should top-align icons so rows align cleanly regardless of badges",
                featureCardXml.contains("android:gravity=\"top|center_horizontal\""));

        String backdropHelper = read("src/main/java/com/example/couplecredit/widget/liquid/LiquidBackdropHelper.java");
        assertTrue("LiquidBackdropHelper must cache GPU blur/lens RenderNodes in compositing layers",
                backdropHelper.contains("setUseCompositingLayer(true"));
        assertTrue("LiquidBackdropHelper must support scoping to a backdrop source view",
                backdropHelper.contains("setBackdropSourceView("));

        String mainActivity = read("src/main/java/com/example/couplecredit/activity/MainActivity.java");
        assertTrue("MainActivity must pause bottom bar scroll recapture while Feature Space is open",
                mainActivity.contains("setScrollCapturePaused(true)")
                        && mainActivity.contains("setBackdropScrimAlpha("));

        String billAdapter = read("src/main/java/com/example/couplecredit/adapter/BillAdapter.java");
        assertTrue("BillAdapter must recycle bill row views instead of inflating on every scroll bind",
                billAdapter.contains("recycledRowPool"));

        // 所有功能面板关闭纵向滚动波动，仅保留横向拖拽液态弹性
        assertTrue("feature_space_host must disable full-panel vertical press wobble via lgInteractive=false",
                mainXml.contains("app:lgInteractive=\"false\""));
        assertTrue("MainActivity must enable horizontal-only drag wobble on feature_space_host",
                mainActivity.contains("setHorizontalDragWobbleEnabled(true)"));
        assertTrue("rv_features must disable vertical overscroll stretch",
                featureDialogXml.contains("android:overScrollMode=\"never\""));

        // 底部导航栏拖拽需具备实时液态波动（过格波纹 + 横向拉边弹性 + 实时光学水波）
        assertTrue("LiquidBottomBar must trigger liquid wave/wobble during horizontal drag",
                bar.contains("triggerScrubSlotRipple(")
                        && bar.contains("barDragTx")
                        && bar.contains("scrubWaveIntensity"));

        // 任务待办状态与优先级筛选区禁止横向裁切，采用全宽等分布局
        String todoXml = read("src/main/res/layout/fragment_todo.xml");
        assertTrue("fragment_todo must use non-clipped full-width status segments and priority selector",
                todoXml.contains("@+id/layout_status_segments")
                        && todoXml.contains("@+id/layout_priority_selector")
                        && !todoXml.contains("HorizontalScrollView"));

        // 全局弹窗与交互控件液态水波纹覆层
        String pressHelper = read("src/main/java/com/example/couplecredit/widget/liquid/LiquidPressHelper.java");
        assertTrue("LiquidPressHelper must render dual-ring liquid water ripple",
                pressHelper.contains("triggerWaterRipple(") && pressHelper.contains("rippleRingPaint"));
        String windowStyler = read("src/main/java/com/example/couplecredit/widget/liquid/LiquidWindowStyler.java");
        assertTrue("LiquidWindowStyler must attach entrance & tap water ripple to dialogs",
                windowStyler.contains("attachDialogWaterRipple(")
                        && windowStyler.contains("LiquidWaterRippleDrawable"));
        assertTrue("MainActivity must enable tap & entrance water ripple on Feature Space",
                mainActivity.contains("setTapWaterRippleEnabled(true")
                        && mainActivity.contains("triggerEntranceWaterRipple()"));

        // 经期页面柔瓷玫瑰重设计与默认天数功能
        String periodXml = read("src/main/res/layout/activity_period.xml");
        String periodDialogXml = read("src/main/res/layout/dialog_period_record.xml");
        String periodActivity = read("src/main/java/com/example/couplecredit/activity/PeriodActivity.java");
        assertTrue("Period screen must include default period days selector and hero card",
                periodXml.contains("@+id/layout_default_days_selector")
                        && periodXml.contains("@drawable/bg_period_hero_card"));
        assertTrue("Period dialog must support duration pills and ongoing mode",
                periodDialogXml.contains("@+id/tab_mode_days")
                        && periodDialogXml.contains("@+id/tab_mode_ongoing")
                        && periodDialogXml.contains("@+id/ll_dialog_days_track"));
        assertTrue("PeriodActivity must persist defaultPeriodDays and attach rose water ripples",
                periodActivity.contains("defaultPeriodDays")
                        && periodActivity.contains("LiquidWaterRippleDrawable")
                        && periodActivity.contains("applyLiquidDialogStyle("));

        // 不同宽度机型统一左右留白（20dp），不再在 320dp 过早封顶导致宽屏安卓机底栏显得过窄
        String barTokens = read("src/main/res/values/liquid_bar.xml");
        assertTrue("lbar_max_width should allow full phone widths up to 400dp with uniform side margins",
                barTokens.contains("<dimen name=\"lbar_max_width\">400dp</dimen>"));
        assertTrue("LiquidBottomBar.onMeasure should respect parent available width",
                bar.contains("MeasureSpec.getMode(widthMeasureSpec)"));

        // 我的资产 & 账号保险箱柔瓷卡片重设计 + 真悬浮 FAB + 搜索与水波纹守护
        String assetsXml = read("src/main/res/layout/activity_assets.xml");
        assertTrue("activity_assets must use FrameLayout floating FAB, porcelain hero, search and status segments",
                assetsXml.contains("<FrameLayout")
                        && assetsXml.contains("@drawable/bg_asset_hero_card")
                        && assetsXml.contains("@+id/et_search")
                        && assetsXml.contains("@+id/tab_status_all")
                        && assetsXml.contains("@+id/pb_active_ratio")
                        && !assetsXml.contains("bg_gradient_blue"));

        String accountsXml = read("src/main/res/layout/activity_accounts.xml");
        assertTrue("activity_accounts must use FrameLayout floating FAB, porcelain indigo hero and search",
                accountsXml.contains("<FrameLayout")
                        && accountsXml.contains("@drawable/bg_vault_hero_card")
                        && accountsXml.contains("@+id/et_search")
                        && !accountsXml.contains("bg_gradient_blue"));

        String accountDetailXml = read("src/main/res/layout/activity_account_detail.xml");
        assertTrue("activity_account_detail must use rounded squircle avatar placeholder and grouped ceramic cards",
                accountDetailXml.contains("@drawable/bg_vault_avatar_default")
                        && !accountDetailXml.contains("android:background=\"@color/border_color\""));

        String assetDetailJava = read("src/main/java/com/example/couplecredit/activity/AssetDetailActivity.java");
        String accountDetailJava = read("src/main/java/com/example/couplecredit/activity/AccountDetailActivity.java");
        assertTrue("AssetDetailActivity and AccountDetailActivity must wire liquid frosted dialogs and water ripples",
                assetDetailJava.contains("LiquidWindowStyler.applyLiquidDialogStyle(")
                        && assetDetailJava.contains("LiquidWaterRippleDrawable")
                        && accountDetailJava.contains("LiquidWindowStyler.applyLiquidDialogStyle(")
                        && accountDetailJava.contains("LiquidWaterRippleDrawable"));

        // 共同小记 & 回忆册柔瓷编辑风重设计（去除旧绿顶栏、多图网格、双端头像配色、水波纹与毛玻璃弹窗）
        for (String diaryLayout : new String[]{
                "src/main/res/layout/activity_diary_home.xml",
                "src/main/res/layout/activity_diary_detail.xml",
                "src/main/res/layout/activity_diary_edit.xml",
                "src/main/res/layout/activity_diary_album.xml",
                "src/main/res/layout/activity_diary_album_export.xml"
        }) {
            String xml = read(diaryLayout);
            assertTrue(diaryLayout + " must replace solid brand_green AppBar with Silk & Ceramic editorial header",
                    !xml.contains("android:background=\"@color/brand_green\"")
                            && xml.contains("@drawable/bg_period_circle_btn"));
        }
        String diaryHomeXml = read("src/main/res/layout/activity_diary_home.xml");
        assertTrue("activity_diary_home must include cover scrim, scope segment track, and floating write pill",
                diaryHomeXml.contains("@drawable/bg_diary_cover_scrim")
                        && diaryHomeXml.contains("@+id/layout_scope_track")
                        && diaryHomeXml.contains("@+id/tv_month_summary"));
        String diaryAlbumXml = read("src/main/res/layout/activity_diary_album.xml");
        assertTrue("activity_diary_album must include keepsake porcelain hero card and stats",
                diaryAlbumXml.contains("@drawable/bg_asset_hero_card")
                        && diaryAlbumXml.contains("@+id/tv_album_stats"));
        String diaryHomeJava = read("src/main/java/com/example/couplecredit/activity/DiaryHomeActivity.java");
        String diaryDetailJava = read("src/main/java/com/example/couplecredit/activity/DiaryDetailActivity.java");
        String diaryEditJava = read("src/main/java/com/example/couplecredit/activity/DiaryEditActivity.java");
        assertTrue("Diary activities must wire DiaryUiHelper photo grid, water ripples, and Silk frosted dialogs",
                diaryHomeJava.contains("DiaryUiHelper.renderPhotoGrid(")
                        && diaryHomeJava.contains("LiquidWaterRippleDrawable")
                        && diaryDetailJava.contains("DialogHelper.showConfirm(")
                        && diaryEditJava.contains("DialogHelper.showConfirm("));

        // 情侣关系 & 聊天背景设置柔瓷重设计守护
        String coupleXml = read("src/main/res/layout/activity_couple_binding.xml");
        String coupleJava = read("src/main/java/com/example/couplecredit/activity/CoupleBindingActivity.java");
        assertTrue("CoupleBinding must have editorial ceramic header, bound/unbound sections, and rose hero card",
                coupleXml.contains("@drawable/bg_period_circle_btn")
                        && coupleXml.contains("@drawable/bg_couple_hero_card")
                        && coupleXml.contains("@+id/section_bound")
                        && coupleXml.contains("@+id/section_unbound"));
        assertTrue("CoupleBindingActivity must wire SystemBarUtils, queryCoupleInfo, liquid frosted dialogs and water ripples",
                coupleJava.contains("SystemBarUtils.apply(")
                        && coupleJava.contains("queryCoupleInfo(")
                        && coupleJava.contains("LiquidWindowStyler.applyLiquidDialogStyle(")
                        && coupleJava.contains("LiquidWaterRippleDrawable"));

        String chatBgXml = read("src/main/res/layout/activity_chat_background.xml");
        String chatBgJava = read("src/main/java/com/example/couplecredit/activity/ChatBackgroundActivity.java");
        assertTrue("ChatBackground must have ceramic header, live mini chat preview, and no legacy white toolbar",
                chatBgXml.contains("@drawable/bg_period_circle_btn")
                        && chatBgXml.contains("@+id/card_bg_preview")
                        && !chatBgXml.contains("android:background=\"@color/white\""));
        assertTrue("ChatBackgroundActivity must wire SystemBarUtils, clear custom URI when switching to preset, and ripples",
                chatBgJava.contains("SystemBarUtils.apply(")
                        && chatBgJava.contains(".remove(\"chat_background_uri\")")
                        && chatBgJava.contains("LiquidWaterRippleDrawable"));

        // 预算 & 分类管理柔瓷暖白重设计守护（瓷白总览卡、双端分类插画、账单/物资域切换、悬浮胶囊、毛玻璃弹窗与水波纹）
        String budgetXml = read("src/main/res/layout/activity_budget.xml");
        String budgetJava = read("src/main/java/com/example/couplecredit/activity/BudgetActivity.java");
        assertTrue("activity_budget must use ceramic header, emerald porcelain hero card, KPI strip, and pill save CTA",
                budgetXml.contains("@drawable/bg_period_circle_btn")
                        && budgetXml.contains("@drawable/bg_asset_hero_card")
                        && budgetXml.contains("@+id/tv_hero_amount")
                        && budgetXml.contains("@+id/tv_kpi_categories")
                        && budgetXml.contains("@drawable/bg_diary_button"));
        assertTrue("BudgetActivity must wire CategoryIconMapper, Silk frosted unsaved dialog, and tap ripples",
                budgetJava.contains("CategoryIconMapper.resolveIconDrawable(")
                        && budgetJava.contains("DialogHelper.showConfirm(")
                        && budgetJava.contains("LiquidWaterRippleDrawable"));

        String catXml = read("src/main/res/layout/activity_category_manage.xml");
        String catJava = read("src/main/java/com/example/couplecredit/activity/CategoryManageActivity.java");
        assertTrue("activity_category_manage must use FrameLayout floating pill FAB, unified filter card, and domain tracks",
                catXml.contains("<FrameLayout")
                        && catXml.contains("@drawable/bg_period_circle_btn")
                        && catXml.contains("@+id/tab_domain_bills")
                        && catXml.contains("@+id/tab_domain_inventory")
                        && catXml.contains("@drawable/bg_diary_button"));
        assertTrue("CategoryManageActivity must support bills/inventory domains, illustrated icons, frosted dialogs, and ripples",
                catJava.contains("CategoryApiClient.DOMAIN_INVENTORY")
                        && catJava.contains("CategoryIconMapper.resolveIconDrawable(")
                        && catJava.contains("dialog_category_editor")
                        && catJava.contains("LiquidWindowStyler.applyLiquidDialogStyle(")
                        && catJava.contains("LiquidWaterRippleDrawable"));

        // 热量管理、拍照识热与本餐选菜柔瓷重设计守护（瓷白营养卡、三态进度条、快捷目标、毛玻璃弹窗与水波纹）
        String calorieXml = read("src/main/res/layout/activity_calorie.xml");
        String calorieJava = read("src/main/java/com/example/couplecredit/activity/CalorieActivity.java");
        String calorieGoalXml = read("src/main/res/layout/dialog_calorie_goal.xml");
        assertTrue("activity_calorie must use ceramic header, sunken date track, porcelain hero card, and warm KPI source tiles",
                calorieXml.contains("@drawable/bg_period_circle_btn")
                        && calorieXml.contains("@+id/layout_calorie_date_track")
                        && calorieXml.contains("@drawable/bg_asset_hero_card")
                        && calorieXml.contains("@drawable/bg_fin_kpi_tile")
                        && calorieXml.contains("@drawable/bg_diary_pill_emerald_soft"));
        assertTrue("dialog_calorie_goal must provide quick preset goal chips and warm ceramic inputs",
                calorieGoalXml.contains("@+id/chip_goal_1800")
                        && calorieGoalXml.contains("@+id/chip_goal_2000")
                        && calorieGoalXml.contains("@drawable/bg_fin_input")
                        && calorieGoalXml.contains("@drawable/bg_diary_button"));
        assertTrue("CalorieActivity must wire 3-state progress drawables, Silk frosted delete dialog, and water ripples",
                calorieJava.contains("bg_calorie_progress_over")
                        && calorieJava.contains("bg_calorie_progress_warn")
                        && calorieJava.contains("DialogHelper.showConfirm(")
                        && calorieJava.contains("LiquidWaterRippleDrawable"));

        String foodAiXml = read("src/main/res/layout/activity_food_ai.xml");
        String foodAiJava = read("src/main/java/com/example/couplecredit/activity/FoodAiActivity.java");
        assertTrue("activity_food_ai must use ceramic header, porcelain hero cards, KPI macro tiles, and warm dock",
                foodAiXml.contains("@drawable/bg_period_circle_btn")
                        && foodAiXml.contains("@drawable/bg_asset_hero_card")
                        && foodAiXml.contains("@drawable/bg_fin_kpi_tile")
                        && foodAiXml.contains("@drawable/bg_diary_button"));
        assertTrue("FoodAiActivity must wire Silk frosted dialog and tap water ripples",
                (foodAiJava.contains("LiquidWindowStyler.applyLiquidDialogStyle(")
                        || foodAiJava.contains("DialogHelper.showChoices("))
                        && foodAiJava.contains("LiquidWaterRippleDrawable"));

        String cartXml = read("src/main/res/layout/activity_cart.xml");
        String cartItemXml = read("src/main/res/layout/item_cart_recipe.xml");
        String cartJava = read("src/main/java/com/example/couplecredit/activity/CartActivity.java");
        assertTrue("activity_cart must use ceramic header, porcelain hero card, count pill, and warm pill dock",
                cartXml.contains("@drawable/bg_period_circle_btn")
                        && cartXml.contains("@drawable/bg_asset_hero_card")
                        && cartXml.contains("@+id/tv_cart_count_pill")
                        && cartXml.contains("@drawable/bg_diary_button")
                        && cartXml.contains("@drawable/bg_diary_outline_button"));
        assertTrue("item_cart_recipe must use ceramic card and soft pill actions without legacy CardView",
                cartItemXml.contains("@drawable/bg_diary_card")
                        && cartItemXml.contains("@drawable/bg_diary_pill_emerald_soft")
                        && cartItemXml.contains("@drawable/bg_diary_pill_coral_soft")
                        && !cartItemXml.contains("CardView"));
        assertTrue("CartActivity must apply liquid frosted dialog style and water ripples",
                cartJava.contains("LiquidWindowStyler.applyLiquidDialogStyle(")
                        && cartJava.contains("LiquidWaterRippleDrawable"));

        // 拼豆库存、图纸与详情柔瓷暖白重设计守护（瓷白英雄卡、三列工作室动作、去旧 CardView、毛玻璃弹窗、水波纹与底栏避让）
        String beadInvXml = read("src/main/res/layout/fragment_bead_inventory.xml");
        String beadBpListXml = read("src/main/res/layout/fragment_bead_blueprint_list.xml");
        String beadBpDetailXml = read("src/main/res/layout/fragment_bead_blueprint_detail.xml");
        String beadColorItemXml = read("src/main/res/layout/item_bead_color.xml");
        String beadBpItemXml = read("src/main/res/layout/item_bead_blueprint.xml");
        String beadBpColorXml = read("src/main/res/layout/item_bead_blueprint_color.xml");
        assertTrue("fragment_bead_inventory must use ceramic header, porcelain hero KPIs, and pinned filter card",
                beadInvXml.contains("@drawable/bg_period_circle_btn")
                        && beadInvXml.contains("@drawable/bg_asset_hero_card")
                        && beadInvXml.contains("@drawable/bg_fin_kpi_tile")
                        && beadInvXml.contains("@drawable/bg_period_days_track")
                        && beadInvXml.contains("@drawable/bg_diary_button"));
        assertTrue("fragment_bead_blueprint_list must use ceramic header, porcelain hero, and floating pill CTA",
                beadBpListXml.contains("@drawable/bg_period_circle_btn")
                        && beadBpListXml.contains("@drawable/bg_asset_hero_card")
                        && beadBpListXml.contains("@drawable/bg_diary_button")
                        && !beadBpListXml.contains("FloatingActionButton"));
        assertTrue("fragment_bead_blueprint_detail must use ceramic circle actions, porcelain stats, dark studio mode, and ceramic sheet",
                beadBpDetailXml.contains("@drawable/bg_period_circle_btn")
                        && beadBpDetailXml.contains("@drawable/bg_ceramic_danger_circle_btn")
                        && beadBpDetailXml.contains("@drawable/bg_asset_hero_card")
                        && beadBpDetailXml.contains("@drawable/bg_diary_sheet")
                        && beadBpDetailXml.contains("@drawable/bg_diary_button"));
        assertTrue("Bead item rows must use Silk & Ceramic bg_diary_card without legacy CardView",
                beadColorItemXml.contains("@drawable/bg_diary_card") && !beadColorItemXml.contains("CardView")
                        && beadBpItemXml.contains("@drawable/bg_diary_card") && !beadBpItemXml.contains("CardView")
                        && beadBpColorXml.contains("@drawable/bg_diary_card") && !beadBpColorXml.contains("CardView"));

        for (String beadDialog : new String[]{
                "src/main/res/layout/dialog_bead_quantity.xml",
                "src/main/res/layout/dialog_bead_bulk_replenish.xml",
                "src/main/res/layout/dialog_bead_blueprint_editor.xml",
                "src/main/res/layout/dialog_bead_convert.xml",
                "src/main/res/layout/dialog_bead_recognize.xml",
                "src/main/res/layout/dialog_build_confirm.xml",
                "src/main/res/layout/dialog_confirm_delete.xml"
        }) {
            String xml = read(beadDialog);
            assertTrue(beadDialog + " must use dialog_background for liquid frosted styling",
                    xml.contains("@drawable/dialog_background")
                            && !xml.contains("android:background=\"@android:color/white\""));
        }

        String beadInvJava = read("src/main/java/com/example/couplecredit/fragment/BeadInventoryFragment.java");
        String beadDetailJava = read("src/main/java/com/example/couplecredit/fragment/BeadBlueprintDetailFragment.java");
        String floatInsetsJava = read("src/main/java/com/example/couplecredit/navigation/FloatingNavigationInsets.java");
        assertTrue("Bead fragments must wire water ripples, frosted dialogs, and safe back navigation",
                beadInvJava.contains("LiquidWaterRippleDrawable")
                        && beadInvJava.contains("navigateToLastTab()")
                        && beadDetailJava.contains("LiquidWindowStyler.applyLiquidDialogStyle(")
                        && beadDetailJava.contains("LiquidWaterRippleDrawable"));
        assertTrue("FloatingNavigationInsets must lift bead floating pill and build CTA above bottom bar",
                floatInsetsJava.contains("R.id.fab_add_bead_blueprint")
                        && floatInsetsJava.contains("R.id.btn_build_blueprint"));

        // Tier 3 ⑦：剩余非毛玻璃弹窗全局统一 + 弹窗布局柔瓷化守护
        assertTrue("LiquidWindowStyler must strip both solid GradientDrawable and opaque ColorDrawable cards",
                windowStyler.contains("bg instanceof ColorDrawable"));
        for (String dialogHost : new String[]{
                "src/main/java/com/example/couplecredit/activity/UserSettingsActivity.java",
                "src/main/java/com/example/couplecredit/activity/AutoBillSettingsActivity.java",
                "src/main/java/com/example/couplecredit/activity/MainActivity.java",
                "src/main/java/com/example/couplecredit/fragment/EatOutFragment.java",
                "src/main/java/com/example/couplecredit/fragment/InventoryFragment.java",
                "src/main/java/com/example/couplecredit/fragment/RecipeFragment.java",
                "src/main/java/com/example/couplecredit/fragment/ClassicModelFragment.java",
                "src/main/java/com/example/couplecredit/activity/CategoriesBillViewActivity.java",
                "src/main/java/com/example/couplecredit/utils/BillUtils.java",
                "src/main/java/com/example/couplecredit/view/BillImageStripView.java",
                "src/main/java/com/example/couplecredit/view/ReportMonthPickerDialog.java"
        }) {
            String src = read(dialogHost);
            assertTrue(dialogHost + " must wire LiquidWindowStyler or DialogHelper liquid frosted styling",
                    src.contains("LiquidWindowStyler.applyLiquid")
                            || src.contains("DialogHelper.showLiquid(")
                            || src.contains("DialogHelper.showWide")
                            || src.contains("DialogHelper.showConfirm(")
                            || src.contains("DialogHelper.showChoices("));
        }
        for (String legacyDialogXml : new String[]{
                "src/main/res/layout/dialog_ai_extraction_edit.xml",
                "src/main/res/layout/dialog_date_picker.xml",
                "src/main/res/layout/dialog_random_pick.xml",
                "src/main/res/layout/dialog_restaurant_detail.xml",
                "src/main/res/layout/dialog_restaurant_editor.xml",
                "src/main/res/layout/dialog_layout.xml",
                "src/main/res/layout/dialog_amount_input.xml",
                "src/main/res/layout/dialog_add_inventory.xml",
                "src/main/res/layout/dialog_delete_recipe.xml",
                "src/main/res/layout/dialog_add_recipe_category.xml"
        }) {
            String xml = read(legacyDialogXml);
            assertTrue(legacyDialogXml + " must use dialog_background without solid white background",
                    xml.contains("@drawable/dialog_background")
                            && !xml.contains("android:background=\"@android:color/white\""));
        }

        // Tier 3 ⑧：登录/注册页情侣 IP 瓷白升级守护
        String loginXml = read("src/main/res/layout/activity_login.xml");
        String registerXml = read("src/main/res/layout/activity_register.xml");
        String loginJava = read("src/main/java/com/example/couplecredit/activity/LoginActivity.java");
        String registerJava = read("src/main/java/com/example/couplecredit/activity/RegisterActivity.java");
        assertTrue("Login and Register layouts must render couple IP porcelain hero and warm inputs",
                loginXml.contains("@drawable/bg_home_ip_hero")
                        && loginXml.contains("@drawable/home_couple_ip")
                        && loginXml.contains("@drawable/bg_fin_input")
                        && registerXml.contains("@drawable/bg_home_ip_hero")
                        && registerXml.contains("@drawable/home_couple_ip")
                        && registerXml.contains("@drawable/bg_fin_input"));
        assertTrue("Login and Register activities must apply SystemBarUtils and water ripples",
                loginJava.contains("SystemBarUtils.apply(")
                        && loginJava.contains("LiquidWaterRippleDrawable")
                        && registerJava.contains("SystemBarUtils.apply(")
                        && registerJava.contains("LiquidWaterRippleDrawable"));

        // Optimization A+B: unified Silk activity transitions, residual Silk & Ceramic pages, DiffUtil & skeleton
        String themesXml = read("src/main/res/values/themes.xml");
        String stylesXml = read("src/main/res/values/styles.xml");
        assertTrue("App theme must apply unified SilkActivity windowAnimationStyle",
                themesXml.contains("@style/Animation.Couplecredit.SilkActivity")
                        && stylesXml.contains("@anim/silk_activity_open_enter")
                        && stylesXml.contains("@anim/silk_activity_close_exit"));

        for (String residualLayout : new String[]{
                "src/main/res/layout/activity_change_password.xml",
                "src/main/res/layout/activity_nutrition_review.xml",
                "src/main/res/layout/activity_goal_edit.xml",
                "src/main/res/layout/activity_goal_invite.xml",
                "src/main/res/layout/activity_auto_bill_settings.xml",
                "src/main/res/layout/layout_recipe_recommend.xml",
                "src/main/res/layout/item_restaurant.xml"
        }) {
            String xml = read(residualLayout);
            assertTrue(residualLayout + " must not retain solid @android:color/white background",
                    !xml.contains("android:background=\"@android:color/white\"")
                            && !xml.contains("app:cardBackgroundColor=\"@android:color/white\""));
        }

        for (String diffAdapter : new String[]{
                "src/main/java/com/example/couplecredit/adapter/BillAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/TodoAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/InventoryAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/RecentActivityAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/RecipeAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/RecommendAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/SharedPlanAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/AssetAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/AccountAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/BeadBlueprintAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/BeadBlueprintColorAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/RestaurantAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/FoodAiItemAdapter.java",
                "src/main/java/com/example/couplecredit/adapter/ReportBillAdapter.java"
        }) {
            String adapterSrc = read(diffAdapter);
            assertTrue(diffAdapter + " must use DiffUtil for incremental list updates",
                    adapterSrc.contains("DiffUtil.calculateDiff"));
        }

        // Optimization 1+4: Activity SWR DataLocalCache, remaining DiffUtil pages, Room 2.7.2 alignment, signed Release & ProGuard
        String periodJava = read("src/main/java/com/example/couplecredit/activity/PeriodActivity.java");
        assertTrue("PeriodActivity must use DataLocalCache SWR and DiffUtil RecordAdapter",
                periodJava.contains("DataLocalCache.get(")
                        && periodJava.contains("DataLocalCache.put(")
                        && periodJava.contains("DiffUtil.calculateDiff"));
        assertTrue("BudgetActivity must use DataLocalCache SWR for instant month open",
                budgetJava.contains("DataLocalCache.get(")
                        && budgetJava.contains("DataLocalCache.put("));
        assertTrue("CartActivity must use DiffUtil CartAdapter without notifyDataSetChanged",
                cartJava.contains("DiffUtil.calculateDiff")
                        && !cartJava.contains("cartAdapter.notifyDataSetChanged()"));
        assertTrue("FoodAiActivity must submit items via FoodAiItemAdapter.submitItems",
                foodAiJava.contains("adapter.submitItems(items)")
                        && !foodAiJava.contains(" adapter.notifyDataSetChanged()"));
        String catBillsJava = read("src/main/java/com/example/couplecredit/activity/CategoriesBillViewActivity.java");
        assertTrue("CategoriesBillViewActivity must dispatch DiffUtil submitItems to BillAdapter and ReportBillAdapter",
                catBillsJava.contains("submitDisplayItems()")
                        && catBillsJava.contains("((BillAdapter) billAdapter).submitItems(displayItems)")
                        && catBillsJava.contains("((ReportBillAdapter) billAdapter).submitItems(displayItems)"));

        String gradleKts = read("build.gradle.kts");
        assertTrue("app/build.gradle.kts must align Room runtime & compiler on 2.7.2 and sign release builds",
                gradleKts.contains("room-runtime:2.7.2")
                        && gradleKts.contains("room-compiler:2.7.2")
                        && gradleKts.contains("signingConfig ="));
        String proguard = read("proguard-rules.pro");
        assertTrue("proguard-rules.pro must retain custom View subclasses in app packages for R8",
                proguard.contains("extends android.view.View"));

        String skeletonSrc = read("src/main/java/com/example/couplecredit/widget/liquid/CeramicSkeletonView.java");
        String reviewLayout = read("src/main/res/layout/activity_nutrition_review.xml");
        assertTrue("CeramicSkeletonView must exist and be wired into review loading state",
                skeletonSrc.contains("class CeramicSkeletonView")
                        && reviewLayout.contains("CeramicSkeletonView"));

        // Optimization 2: Vault Biometric Lock + Background Privacy Protection
        assertTrue("app/build.gradle.kts must include androidx.biometric dependency",
                gradleKts.contains("androidx.biometric:biometric:"));
        String vaultSecJava = read("src/main/java/com/example/couplecredit/utils/VaultSecurityManager.java");
        assertTrue("VaultSecurityManager must support BiometricPrompt, device credential fallback, and API 33+ recents privacy",
                vaultSecJava.contains("BiometricPrompt")
                        && vaultSecJava.contains("DEVICE_CREDENTIAL")
                        && vaultSecJava.contains("setRecentsScreenshotEnabled(")
                        && vaultSecJava.contains("ensureSubScreenUnlocked("));
        assertTrue("MyApplication must install VaultSecurityManager lifecycle callbacks",
                read("src/main/java/com/example/couplecredit/MyApplication.java")
                        .contains("VaultSecurityManager.install(this)"));
        String accountsJava = read("src/main/java/com/example/couplecredit/activity/AccountsActivity.java");
        assertTrue("AccountsActivity must enforce FLAG_SECURE, biometric lock gate, manual lock, and never save plaintext list cache",
                accountsJava.contains("FLAG_SECURE")
                        && accountsJava.contains("VaultSecurityManager.authenticate(")
                        && accountsJava.contains("VaultSecurityManager.lockVault()")
                        && !accountsJava.contains("saveListCache("));
        assertTrue("activity_accounts must declare Silk indigo vault_lock_overlay and manual lock action",
                accountsXml.contains("@+id/vault_lock_overlay")
                        && accountsXml.contains("@+id/btn_vault_unlock")
                        && accountsXml.contains("@+id/iv_lock_vault"));
        assertTrue("AccountDetailActivity must re-mask secrets onPause and guard sub-screen unlock onResume",
                accountDetailJava.contains("FLAG_SECURE")
                        && accountDetailJava.contains("VaultSecurityManager.ensureSubScreenUnlocked(")
                        && accountDetailJava.contains("protected void onPause()"));
        String baseAccountFormJava = read("src/main/java/com/example/couplecredit/activity/BaseAccountFormActivity.java");
        assertTrue("BaseAccountFormActivity must enforce FLAG_SECURE and guard sub-screen unlock onResume",
                baseAccountFormJava.contains("FLAG_SECURE")
                        && baseAccountFormJava.contains("VaultSecurityManager.ensureSubScreenUnlocked("));
        String settingsXml = read("src/main/res/layout/activity_user_settings.xml");
        String settingsJava = read("src/main/java/com/example/couplecredit/activity/UserSettingsActivity.java");
        assertTrue("UserSettings must expose Vault biometric lock and background privacy LiquidToggles",
                settingsXml.contains("@+id/switch_vault_biometric_lock")
                        && settingsXml.contains("@+id/switch_privacy_blur")
                        && settingsJava.contains("VaultSecurityManager.setVaultLockEnabled(")
                        && settingsJava.contains("VaultSecurityManager.setPrivacyBlurEnabled("));

        // Optimization 3: Cross-platform Dark Liquid Glass Theme (跟随系统 / 柔瓷暖白 / 暗夜玻璃)
        String themeMgrJava = read("src/main/java/com/example/couplecredit/utils/ThemeManager.java");
        assertTrue("ThemeManager must support system/light/dark modes via AppCompatDelegate",
                themeMgrJava.contains("MODE_NIGHT_FOLLOW_SYSTEM")
                        && themeMgrJava.contains("MODE_NIGHT_NO")
                        && themeMgrJava.contains("MODE_NIGHT_YES")
                        && themeMgrJava.contains("applySavedTheme("));
        assertTrue("MyApplication must apply saved theme before installing window styler",
                read("src/main/java/com/example/couplecredit/MyApplication.java")
                        .contains("ThemeManager.applySavedTheme(this)"));
        String nightColors = read("src/main/res/values-night/colors.xml");
        assertTrue("values-night/colors.xml must define Obsidian Dark Liquid Glass semantic tokens",
                nightColors.contains("<color name=\"bg_page\">#0E1110</color>")
                        && nightColors.contains("<color name=\"surface_card\">#171B19</color>")
                        && nightColors.contains("<color name=\"text_title\">#F2F5F3</color>")
                        && nightColors.contains("<color name=\"brand_green_deep\">#38D882</color>"));
        String glassSurfaceJava = read("src/main/java/com/example/couplecredit/widget/liquid/LiquidGlassSurface.java");
        assertTrue("LiquidGlassSurface must retain view context instead of applicationContext so runtime night overrides work",
                !glassSurfaceJava.contains("this.context = context.getApplicationContext();"));
        assertTrue("UserSettings must expose 3-mode Dark Liquid Glass theme segmented control",
                settingsXml.contains("@+id/segmented_theme_mode")
                        && settingsJava.contains("ThemeManager.setThemeMode("));
        for (String nightDrawable : new String[]{
                "src/main/res/drawable-night/bg_home_ip_hero.xml",
                "src/main/res/drawable-night/bg_period_hero_card.xml",
                "src/main/res/drawable-night/bg_vault_hero_card.xml",
                "src/main/res/drawable-night/bg_asset_hero_card.xml",
                "src/main/res/drawable-night/bg_couple_hero_card.xml"
        }) {
            assertTrue(nightDrawable + " must exist for dark mode hero cards",
                    Files.exists(Paths.get(nightDrawable)));
        }

        // Optimization 5: Unified Silk & Ceramic Confirmation Dialogs + Home-Screen Quick Shortcuts
        String manifestXml = read("src/main/AndroidManifest.xml");
        assertTrue("AndroidManifest must register android.app.shortcuts on MainActivity",
                manifestXml.contains("android.app.shortcuts")
                        && manifestXml.contains("@xml/shortcuts"));
        String shortcutsXml = read("src/main/res/xml/shortcuts.xml");
        for (String shortcutId : new String[]{"quick_bill", "quick_food", "quick_vault", "quick_period"}) {
            assertTrue("shortcuts.xml must declare " + shortcutId,
                    shortcutsXml.contains("android:shortcutId=\"" + shortcutId + "\""));
        }
        for (String shortcutIcon : new String[]{
                "src/main/res/drawable/ic_shortcut_bill.xml",
                "src/main/res/drawable/ic_shortcut_food.xml",
                "src/main/res/drawable/ic_shortcut_vault.xml",
                "src/main/res/drawable/ic_shortcut_period.xml"
        }) {
            assertTrue(shortcutIcon + " must exist for launcher shortcuts",
                    Files.exists(Paths.get(shortcutIcon)));
        }
        assertTrue("MainActivity must route quick_bill, quick_food, quick_vault, and quick_period shortcuts",
                mainActivity.contains("EXTRA_QUICK_ACTION")
                        && mainActivity.contains("QUICK_ACTION_BILL")
                        && mainActivity.contains("QUICK_ACTION_FOOD")
                        && mainActivity.contains("QUICK_ACTION_VAULT")
                        && mainActivity.contains("QUICK_ACTION_PERIOD")
                        && mainActivity.contains("pendingQuickAction"));
        String dialogHelperJava = read("src/main/java/com/example/couplecredit/utils/DialogHelper.java");
        assertTrue("DialogHelper must provide Silk showConfirm, showChoices, and parseQuickAction",
                dialogHelperJava.contains("showConfirm(")
                        && dialogHelperJava.contains("showChoices(")
                        && dialogHelperJava.contains("parseQuickAction(")
                        && dialogHelperJava.contains("R.layout.dialog_silk_confirm")
                        && dialogHelperJava.contains("R.layout.dialog_silk_choices"));
        assertTrue("Silk dialog layouts must use semantic dark/light theme tokens",
                Files.exists(Paths.get("src/main/res/layout/dialog_silk_confirm.xml"))
                        && Files.exists(Paths.get("src/main/res/layout/dialog_silk_choices.xml")));
        for (String silkHost : new String[]{
                "src/main/java/com/example/couplecredit/activity/UserSettingsActivity.java",
                "src/main/java/com/example/couplecredit/activity/CoupleBindingActivity.java",
                "src/main/java/com/example/couplecredit/activity/BudgetActivity.java",
                "src/main/java/com/example/couplecredit/activity/CategoryManageActivity.java",
                "src/main/java/com/example/couplecredit/activity/DiaryDetailActivity.java",
                "src/main/java/com/example/couplecredit/activity/DiaryEditActivity.java",
                "src/main/java/com/example/couplecredit/activity/PeriodActivity.java",
                "src/main/java/com/example/couplecredit/activity/CalorieActivity.java",
                "src/main/java/com/example/couplecredit/activity/CategoriesBillViewActivity.java",
                "src/main/java/com/example/couplecredit/activity/AssetDetailActivity.java",
                "src/main/java/com/example/couplecredit/fragment/TodoFragment.java",
                "src/main/java/com/example/couplecredit/fragment/ClassicModelFragment.java",
                "src/main/java/com/example/couplecredit/fragment/BeadBlueprintDetailFragment.java"
        }) {
            String src = read(silkHost);
            assertTrue(silkHost + " must use unified Silk DialogHelper.showConfirm or DialogHelper.showChoices",
                    src.contains("DialogHelper.showConfirm(") || src.contains("DialogHelper.showChoices("));
        }
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }
}
