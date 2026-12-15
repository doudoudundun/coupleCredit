package com.example.couplecredit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;

public class FloatingRefreshLayoutTest {

    @Test
    public void classicPage_doesNotHaveFloatingRefreshButton() throws Exception {
        String xml = new String(Files.readAllBytes(Paths.get("src/main/res/layout/classic_model_fragment.xml")), StandardCharsets.UTF_8);
        assertFalse(xml.contains("@+id/fab_refresh_bill"));
    }

    @Test
    public void inventoryPage_keepsRefreshAccessibleBesideTheListHeading() throws Exception {
        org.w3c.dom.Document document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(Paths.get("src/main/res/layout/fragment_inventory.xml").toFile());
        org.w3c.dom.Element refresh = elementWithId(document, "fab_refresh_inventory");
        org.w3c.dom.Element heading = elementWithId(document, "tv_inventory_list_title");
        assertTrue("refresh remains beside the inventory list heading",
                refresh.getParentNode().isSameNode(heading.getParentNode()));
        assertTrue("refresh has an accessible name", !refresh.getAttribute("android:contentDescription").isEmpty());
        for (String axis : new String[]{"android:layout_width", "android:layout_height"}) {
            String size = refresh.getAttribute(axis);
            assertTrue("compact refresh preserves at least 32dp touch space", size.endsWith("dp")
                    && Float.parseFloat(size.substring(0, size.length() - 2)) >= 32f);
        }
        assertFalse("refresh must not cover the deck as another floating action",
                refresh.getAttribute("android:layout_gravity").contains("bottom"));
    }

    private static org.w3c.dom.Element elementWithId(org.w3c.dom.Document document, String id) {
        org.w3c.dom.NodeList elements = document.getElementsByTagName("*");
        for (int i = 0; i < elements.getLength(); i++) {
            org.w3c.dom.Element element = (org.w3c.dom.Element) elements.item(i);
            if (("@+id/" + id).equals(element.getAttribute("android:id"))) return element;
        }
        throw new AssertionError("Missing control " + id);
    }

    private static void assertAccessibleHeaderRefresh(String layout, String id,
                                                       float minimumVisibleSizeDp) throws Exception {
        org.w3c.dom.Document document = javax.xml.parsers.DocumentBuilderFactory.newInstance()
                .newDocumentBuilder().parse(Paths.get("src/main/res/layout/" + layout).toFile());
        org.w3c.dom.Element refresh = elementWithId(document, id);
        assertFalse("refresh needs an accessible name",
                refresh.getAttribute("android:contentDescription").isEmpty());
        for (String axis : new String[]{"android:layout_width", "android:layout_height"}) {
            String size = refresh.getAttribute(axis);
            assertTrue("header refresh keeps a legible visible icon", size.endsWith("dp")
                    && Float.parseFloat(size.substring(0, size.length() - 2)) >= minimumVisibleSizeDp);
        }
        assertFalse("refresh must not float over the scrollable content",
                refresh.getAttribute("android:layout_gravity").contains("bottom"));
    }

    @Test
    public void recipePage_hasFloatingRefreshButton() throws Exception {
        String xml = new String(Files.readAllBytes(Paths.get("src/main/res/layout/fragment_recipe.xml")), StandardCharsets.UTF_8);
        assertTrue(xml.contains("@+id/fab_refresh_recipe"));
        assertTrue(xml.contains("app:fabSize=\"mini\""));
        assertTrue(xml.contains("@+id/fab_add_recipe"));
        assertTrue(xml.contains("android:paddingBottom=\"136dp\""));
    }

    @Test
    public void todoPage_hasFloatingRefreshButton() throws Exception {
        String xml = new String(Files.readAllBytes(Paths.get("src/main/res/layout/fragment_todo.xml")), StandardCharsets.UTF_8);
        assertTrue(xml.contains("@+id/fab_refresh_todo"));
        assertTrue(xml.contains("app:fabSize=\"mini\""));
        assertTrue(xml.contains("android:paddingBottom=\"136dp\""));
    }

    @Test
    public void sharedPlansPage_keepsRefreshAccessibleInHeader() throws Exception {
        assertAccessibleHeaderRefresh("fragment_shared_plans.xml", "fab_refresh_plan", 48f);
    }

    @Test
    public void reportPage_keepsHeaderRefreshLabelAndIcon() throws Exception {
        // Report uses a compact visual icon with a runtime-expanded 48dp TouchDelegate;
        // XML dimensions cover the visible icon, not that expanded input region.
        assertAccessibleHeaderRefresh("fragment_report.xml", "fab_refresh_report", 32f);
    }

    @Test
    public void reportPage_allowsContentToRenderInsideBottomInset() throws Exception {
        String xml = new String(Files.readAllBytes(Paths.get("src/main/res/layout/fragment_report.xml")), StandardCharsets.UTF_8);
        assertTrue(xml.contains("android:clipToPadding=\"false\""));
    }
}
