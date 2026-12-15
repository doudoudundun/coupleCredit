package com.example.couplecredit.featurehub;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public class FeatureSpaceXmlGuardTest {
    /**
     * 底栏已换成自绘的液态胶囊（中央熔核），旧的 BottomNavigationView + menu XML 体系整体退出。
     * 这条守卫防止有人再次引入第二套底栏或菜单资源。
     */
    @Test
    public void bottomBarIsLiquidControlWithoutLegacyMenu() throws Exception {
        String layout = read("src/main/res/layout/activity_main.xml");
        String activity = read("src/main/java/com/example/couplecredit/activity/MainActivity.java");
        assertFalse("menu 体系已删除，不应再出现",
                Files.exists(Paths.get("src/main/res/menu/bottom_nav_menu.xml")));
        assertFalse(activity.contains("BottomNavigationView"));
        assertFalse(activity.contains("bottomItemFeatures"));
        assertFalse(layout.contains("BottomNavigationView"));
        for (String legacyId : new String[]{"nav_head", "nav_inventory", "nav_todo", "nav_my", "nav_feature_space"}) {
            assertFalse("旧的菜单占位 " + legacyId + " 不应残留", layout.contains("@+id/" + legacyId));
        }

        String bar = openingTag(layout, "bottom_nav");
        assertTrue(bar.startsWith("<com.example.couplecredit.widget.liquid.LiquidBottomBar"));
        assertTrue(bar.contains("android:id=\"@+id/bottom_nav\""));
        assertTrue(bar.contains("app:layout_constraintBottom_toBottomOf=\"parent\""));
    }

    @Test
    public void mainLayoutKeepsLiquidCoreUnclippedAndNoLegacyStrip() throws Exception {
        String xml = read("src/main/res/layout/activity_main.xml");
        // 熔核鼓出胶囊的部分靠根布局 clipChildren=false 才画得出来
        assertTrue(openingTag(xml, "main").contains("android:clipChildren=\"false\""));
        assertFalse("旧的独立圆形入口已被熔核取代", xml.contains("@+id/feature_space_entry"));
        assertFalse(xml.contains("@drawable/bg_feature_space_button"));
        assertFalse("old feature strip text must be gone", xml.contains("全部功能 · 自定义"));
        assertTrue("底栏不能被面板覆盖", xml.contains("app:layout_constraintBottom_toTopOf=\"@id/bottom_nav\""));

        String bar = read("src/main/java/com/example/couplecredit/widget/liquid/LiquidBottomBar.java");
        // 底栏是自绘 View，MainActivity 只能通过这四个入口驱动它；改成 Menu 体系会立刻断开
        for (String api : new String[]{"setSlots(", "setSelectedFeature(", "isEditing(", "isDragging("}) {
            assertTrue("底栏缺少入口 " + api, bar.contains(api));
        }
    }

    @Test
    public void panelDialogKeepsManageNavigationAndEditorControls() throws Exception {
        String dialog = read("src/main/res/layout/dialog_feature_space.xml");
        String card = read("src/main/res/layout/item_feature_card.xml");
        assertTrue(dialog.contains("androidx.recyclerview.widget.RecyclerView"));
        String manage = openingTag(dialog, "layout_manage_navigation");
        assertTrue(manage.contains("android:clickable=\"true\""));
        assertTrue(manage.contains("android:focusable=\"true\""));
        assertTrue(dialog.contains("管理导航"));
        assertTrue(dialog.contains("btn_undo_layout"));
        assertTrue(dialog.contains("btn_reset_layout"));
        assertTrue(dialog.contains("btn_save_layout"));
        assertTrue(dialog.contains("btn_cancel_layout"));
        assertTrue(dialog.contains("btn_add_group"));
        assertTrue(dialog.contains("layout_bottom_slots"));
        assertTrue(card.contains("btn_card_earlier"));
        assertTrue(card.contains("btn_card_later"));
        assertTrue(card.contains("btn_card_more"));
        assertTrue(card.contains("android:minHeight=\"48dp\""));
    }

    @Test
    public void panelUsesThreeColumnGridInEmbeddedHostAboveBottomNavigation() throws Exception {
        String source = read(
                "src/main/java/com/example/couplecredit/featurehub/FeatureSpaceDialogFragment.java");
        String activity = read("src/main/java/com/example/couplecredit/activity/MainActivity.java");
        String layout = read("src/main/res/layout/activity_main.xml");
        assertTrue(source.contains("int spanCount = widthDp >= 600 ? 4 : 3;"));
        assertFalse(source.contains("window.setGravity"));
        assertTrue(activity.contains("featureSpace.setShowsDialog(false)"));
        assertTrue(activity.contains(".add(R.id.feature_space_host, featureSpace, TAG_FEATURE_SPACE)"));
        assertTrue(openingTag(layout, "feature_space_layer")
                .contains("app:layout_constraintBottom_toTopOf=\"@id/bottom_nav\""));
        assertTrue(openingTag(layout, "feature_space_host")
                .contains("app:layout_constraintBottom_toBottomOf=\"parent\""));
        assertTrue(openingTag(layout, "feature_space_scrim")
                .contains("android:background=\"#59000000\""));
        assertFalse("旧的独立圆形入口已被中央熔核取代", layout.contains("feature_space_entry"));
    }

    private static String read(String path) throws Exception {
        return new String(Files.readAllBytes(Paths.get(path)), StandardCharsets.UTF_8);
    }

    private static String openingTag(String xml, String id) {
        int idPosition = xml.indexOf("@+id/" + id);
        assertTrue(idPosition >= 0);
        int start = xml.lastIndexOf('<', idPosition);
        int end = xml.indexOf('>', idPosition);
        return xml.substring(start, end + 1);
    }
}
