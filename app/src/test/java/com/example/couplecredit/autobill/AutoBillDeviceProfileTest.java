package com.example.couplecredit.autobill;

import org.junit.Test;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * 验证 OPPO/ColorOS、小米/HyperOS 与通用安卓品牌识别及引导配置。
 */
public class AutoBillDeviceProfileTest {

    @Test
    public void colorOsFamilyDetectedForOppoOnePlusRealmeAndOplus() {
        AutoBillDeviceProfile[] profiles = new AutoBillDeviceProfile[]{
                AutoBillDeviceProfile.detect("OPPO", "OPPO", "CPH2581"),
                AutoBillDeviceProfile.detect("OnePlus", "OnePlus", "PJD110"),
                AutoBillDeviceProfile.detect("realme", "realme", "RMX3800"),
                AutoBillDeviceProfile.detect("OPLUS", "oplus", "ColorOS 15")
        };

        for (AutoBillDeviceProfile profile : profiles) {
            assertEquals(AutoBillDeviceProfile.RomFamily.COLOR_OS, profile.romFamily);
            assertTrue(profile.sectionTitle.contains("ColorOS"));
            assertTrue(profile.guideStepsText.contains("允许完全后台行为"));
            assertTrue(profile.guideStepsText.contains("允许自启动"));
            assertTrue(profile.guideStepsText.contains("允许受限制的设置"));
            assertFalse(profile.autostartFallbackToast().isEmpty());
            assertFalse(profile.autostartManualGuideToast().isEmpty());
            assertFalse(profile.batteryFallbackToast().isEmpty());
            assertFalse(profile.batteryManualGuideToast().isEmpty());
            assertEquals("com.oplus.battery", profile.autostartTargets.get(0).packageName);
            assertEquals("com.oplus.startupapp.view.StartupAppListActivity",
                    profile.autostartTargets.get(0).className);
            assertTrue(hasPackage(profile.autostartTargets, "com.coloros.safecenter"));
        }

        // 仅 display 命中或仅单字段命中也能识别
        assertEquals(AutoBillDeviceProfile.RomFamily.COLOR_OS,
                AutoBillDeviceProfile.detect(null, null, "ColorOS 15.0").romFamily);
        assertEquals(AutoBillDeviceProfile.RomFamily.COLOR_OS,
                AutoBillDeviceProfile.detect("OPPO", null, null).romFamily);
    }

    @Test
    public void hyperOsFamilyDetectedForXiaomiRedmiAndPoco() {
        AutoBillDeviceProfile[] profiles = new AutoBillDeviceProfile[]{
                AutoBillDeviceProfile.detect("Xiaomi", "Redmi", "24090RA29C"),
                AutoBillDeviceProfile.detect("Xiaomi", "Xiaomi", "HyperOS 2"),
                AutoBillDeviceProfile.detect("Xiaomi", "POCO", "MIUI 14")
        };

        for (AutoBillDeviceProfile profile : profiles) {
            assertEquals(AutoBillDeviceProfile.RomFamily.HYPER_OS, profile.romFamily);
            assertTrue(profile.sectionTitle.contains("HyperOS"));
            assertTrue(hasPackage(profile.autostartTargets, "com.miui.securitycenter"));
            assertFalse(profile.autostartFallbackToast().isEmpty());
            assertFalse(profile.autostartManualGuideToast().isEmpty());
            assertFalse(profile.batteryFallbackToast().isEmpty());
            assertFalse(profile.batteryManualGuideToast().isEmpty());
        }

        assertEquals(AutoBillDeviceProfile.RomFamily.HYPER_OS,
                AutoBillDeviceProfile.detect(null, null, "OS2.0.HyperOS").romFamily);
    }

    @Test
    public void genericFamilyGuardsSubstringFalsePositivesAndResolvesFieldPriority() {
        AutoBillDeviceProfile[] profiles = new AutoBillDeviceProfile[]{
                AutoBillDeviceProfile.detect("Google", "google", "Pixel 9"),
                AutoBillDeviceProfile.detect("samsung", "samsung", "One UI 7"),
                AutoBillDeviceProfile.detect("Generic", "Generic", "OPPORTUNITY_2026"),
                AutoBillDeviceProfile.detect(null, null, null),
                AutoBillDeviceProfile.detect("", "   ", "")
        };

        for (AutoBillDeviceProfile profile : profiles) {
            assertEquals(AutoBillDeviceProfile.RomFamily.GENERIC, profile.romFamily);
            assertTrue(profile.autostartTargets.isEmpty());
            assertFalse(profile.sectionTitle.isEmpty());
            assertFalse(profile.guideStepsText.isEmpty());
            assertFalse(profile.autostartFallbackToast().isEmpty());
            assertFalse(profile.autostartManualGuideToast().isEmpty());
            assertFalse(profile.batteryFallbackToast().isEmpty());
            assertFalse(profile.batteryManualGuideToast().isEmpty());
        }

        // brand 优先于 manufacturer
        assertEquals(AutoBillDeviceProfile.RomFamily.COLOR_OS,
                AutoBillDeviceProfile.detect("Xiaomi", "OPPO", "build").romFamily);
        assertEquals(AutoBillDeviceProfile.RomFamily.HYPER_OS,
                AutoBillDeviceProfile.detect("OPPO", "Redmi", "build").romFamily);
    }

    private static boolean hasPackage(List<AutoBillDeviceProfile.ComponentTarget> targets, String packageName) {
        for (AutoBillDeviceProfile.ComponentTarget target : targets) {
            if (packageName.equals(target.packageName)) {
                return true;
            }
        }
        return false;
    }
}
