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

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }
}
