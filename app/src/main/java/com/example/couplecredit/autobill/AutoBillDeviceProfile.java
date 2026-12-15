package com.example.couplecredit.autobill;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * 纯 Java 设备品牌与 ROM 适配配置（无 Android Framework 依赖，可在 JVM 单测直接覆盖）。
 *
 * <p>识别 OPPO / 一加 / 真我（ColorOS）、小米 / 红米（HyperOS / MIUI）及其他通用安卓设备，
 * 为设置页权限体检卡片提供品牌化指引、按钮文案与自启动/后台策略页面跳转候选。
 */
public final class AutoBillDeviceProfile {

    public enum RomFamily {
        COLOR_OS,
        HYPER_OS,
        GENERIC
    }

    public static final class ComponentTarget {
        public final String packageName;
        public final String className;

        public ComponentTarget(String packageName, String className) {
            this.packageName = packageName == null ? "" : packageName;
            this.className = className == null ? "" : className;
        }
    }

    private static final String[] COLOR_OS_BRAND_ALIASES = {"oppo", "oneplus", "realme", "oplus"};
    private static final String[] HYPER_OS_BRAND_ALIASES = {"xiaomi", "redmi", "poco", "blackshark"};
    private static final Pattern COLOR_OS_DISPLAY_PATTERN =
            Pattern.compile("(?i)(?:^|[^a-z0-9])(?:coloros|oplus)(?:[0-9]|$|[^a-z])");
    private static final Pattern HYPER_OS_DISPLAY_PATTERN =
            Pattern.compile("(?i)(?:^|[^a-z0-9])(?:hyperos|miui)(?:[0-9]|$|[^a-z])");
    private static final Pattern TOKEN_SPLIT = Pattern.compile("[^a-z0-9]+");

    public final RomFamily romFamily;
    public final String sectionTitle;
    public final String batteryButtonText;
    public final String autostartButtonText;
    public final String restrictedButtonText;
    public final String guideStepsText;
    public final List<ComponentTarget> autostartTargets;

    private AutoBillDeviceProfile(RomFamily romFamily,
                                  String sectionTitle,
                                  String batteryButtonText,
                                  String autostartButtonText,
                                  String restrictedButtonText,
                                  String guideStepsText,
                                  List<ComponentTarget> autostartTargets) {
        this.romFamily = romFamily;
        this.sectionTitle = sectionTitle;
        this.batteryButtonText = batteryButtonText;
        this.autostartButtonText = autostartButtonText;
        this.restrictedButtonText = restrictedButtonText;
        this.guideStepsText = guideStepsText;
        this.autostartTargets = Collections.unmodifiableList(new ArrayList<>(autostartTargets));
    }

    public static AutoBillDeviceProfile detect(String manufacturer, String brand, String display) {
        // 先检查更具体的 brand，再检查 manufacturer，避免冲突；display 仅以带词边界的 ROM 标记兜底
        if (matchesAnyBrandToken(brand, COLOR_OS_BRAND_ALIASES)) {
            return colorOs();
        }
        if (matchesAnyBrandToken(brand, HYPER_OS_BRAND_ALIASES)) {
            return hyperOs();
        }
        if (matchesAnyBrandToken(manufacturer, COLOR_OS_BRAND_ALIASES)) {
            return colorOs();
        }
        if (matchesAnyBrandToken(manufacturer, HYPER_OS_BRAND_ALIASES)) {
            return hyperOs();
        }
        if (display != null) {
            if (COLOR_OS_DISPLAY_PATTERN.matcher(display).find()) {
                return colorOs();
            }
            if (HYPER_OS_DISPLAY_PATTERN.matcher(display).find()) {
                return hyperOs();
            }
        }
        return generic();
    }

    private static boolean matchesAnyBrandToken(String value, String... aliases) {
        if (value == null || value.trim().isEmpty()) {
            return false;
        }
        String[] tokens = TOKEN_SPLIT.split(value.trim().toLowerCase(Locale.ROOT));
        for (String token : tokens) {
            if (token.isEmpty()) {
                continue;
            }
            for (String alias : aliases) {
                if (alias.equals(token)) {
                    return true;
                }
            }
        }
        return false;
    }

    public String autostartFallbackToast() {
        switch (romFamily) {
            case COLOR_OS:
                return "已打开应用详情，请点「耗电管理」开启「允许完全后台行为」和「允许自启动」";
            case HYPER_OS:
                return "已打开应用详情，请开启「自启动」并将省电策略设为「无限制」";
            default:
                return "已打开应用详情，请在电池/权限设置中允许后台运行与自启动";
        }
    }

    public String autostartManualGuideToast() {
        switch (romFamily) {
            case COLOR_OS:
                return "无法自动跳转，请手动进入「设置 → 应用 → 应用管理 → 本应用 → 耗电管理」开启完全后台行为与自启动";
            case HYPER_OS:
                return "无法自动跳转，请手动进入「设置 → 应用设置 → 应用管理 → 本应用」开启自启动与省电无限制";
            default:
                return "无法自动跳转，请长按桌面应用图标 → 应用详情 → 开启后台运行与自启动";
        }
    }

    public String batteryFallbackToast() {
        switch (romFamily) {
            case COLOR_OS:
                return "已打开应用详情，请进入「耗电管理」设为「允许完全后台行为 / 不优化」";
            case HYPER_OS:
                return "已打开应用详情，请将「省电策略」设为「无限制」";
            default:
                return "已打开应用详情，请将电池用量设为「无限制 / 不优化」";
        }
    }

    public String batteryManualGuideToast() {
        switch (romFamily) {
            case COLOR_OS:
                return "无法自动打开电池设置，请手动进入「设置 → 电池 → 应用耗电管理」将本应用设为允许完全后台行为";
            case HYPER_OS:
                return "无法自动打开省电设置，请手动进入「设置 → 省电与电池 → 应用省电策略」将本应用设为无限制";
            default:
                return "无法自动打开电池设置，请长按应用图标 → 应用详情 → 电池 → 选择无限制";
        }
    }

    private static AutoBillDeviceProfile colorOs() {
        List<ComponentTarget> targets = new ArrayList<>();
        // ColorOS 16+ 实测自启动/后台控制均收口在 com.oplus.battery
        targets.add(new ComponentTarget("com.oplus.battery",
                "com.oplus.startupapp.view.StartupAppListActivity"));
        targets.add(new ComponentTarget("com.oplus.battery",
                "com.oplus.powermanager.fuelgaue.PowerUsageModelActivity"));
        targets.add(new ComponentTarget("com.oplus.safecenter",
                "com.oplus.safecenter.startupapp.StartupAppListActivity"));
        targets.add(new ComponentTarget("com.coloros.safecenter",
                "com.coloros.safecenter.startupapp.StartupAppListActivity"));
        targets.add(new ComponentTarget("com.coloros.safecenter",
                "com.coloros.safecenter.permission.startup.StartupAppListActivity"));
        targets.add(new ComponentTarget("com.oppo.safe",
                "com.oppo.safe.permission.startup.StartupAppListActivity"));

        String guide = "OPPO / ColorOS 配置步骤：\n"
                + "① 若通知使用权灰显被拦：先点一次「通知使用权」触发提示，再进「应用详情 → 右上角更多 → 允许受限制的设置」\n"
                + "② 开启「设备与应用通知 / 通知使用权」（勾选本应用）\n"
                + "③ 打开「耗电管理 → 允许完全后台行为」与「允许自启动」，并在最近任务右上角点「锁定」防杀后台\n"
                + "④ 微信/支付宝开启通知显示详情，关闭通知智能隐藏（防窥），先用仅探针模式测试 2–3 笔";

        return new AutoBillDeviceProfile(
                RomFamily.COLOR_OS,
                "OPPO / ColorOS 权限体检",
                "去设置耗电优化（电池无限制）",
                "去设置自启动 / 完全后台行为",
                "去解锁受限制设置（应用详情）",
                guide,
                targets);
    }

    private static AutoBillDeviceProfile hyperOs() {
        List<ComponentTarget> targets = new ArrayList<>();
        targets.add(new ComponentTarget("com.miui.securitycenter",
                "com.miui.permcenter.autostart.AutoStartManagementActivity"));

        String guide = "小米 / 红米 HyperOS 配置步骤：\n"
                + "① 应用信息 → 右上角更多/底部 → 允许受限制的设置\n"
                + "② 开启「通知使用权（设备与应用通知）」\n"
                + "③ 自启动 + 省电策略无限制 + 多任务卡片加锁\n"
                + "④ 微信/支付宝开启「通知显示消息详情」，先用仅探针模式测试 2–3 笔";

        return new AutoBillDeviceProfile(
                RomFamily.HYPER_OS,
                "小米 / 红米 HyperOS 权限体检",
                "去设置省电无限制",
                "去设置自启动管理",
                "去解锁受限制设置（应用详情）",
                guide,
                targets);
    }

    private static AutoBillDeviceProfile generic() {
        String guide = "通用安卓配置步骤：\n"
                + "① Android 13+ 侧载需先在「应用详情 → 右上角更多」打开「允许受限制的设置」\n"
                + "② 开启「通知使用权（设备与应用通知）」并确认服务显示为运行中\n"
                + "③ 在电池/应用管理中设置为「无限制 / 允许后台运行与自启动」并锁定最近任务卡片\n"
                + "④ 微信/支付宝开启「通知显示消息详情」，先用仅探针模式测试 2–3 笔";

        return new AutoBillDeviceProfile(
                RomFamily.GENERIC,
                "安卓通知监听权限体检",
                "去设置省电无限制",
                "去设置应用后台权限",
                "去解锁受限制设置（应用详情）",
                guide,
                Collections.emptyList());
    }
}
