package com.example.couplecredit.utils;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AssetImageDisplayTest {
    @Test public void onlyControlledAssetCutoutNamesUseAlphaCrop() {
        assertTrue(AssetImageDisplay.isControlledCutout("/uploads/assetv_0123456789abcdef_fedcba9876543210.png"));
        assertTrue(AssetImageDisplay.isControlledCutout("/uploads/assetv_0123456789abcdef_fedcba9876543210.png?w=800"));
        assertTrue(AssetImageDisplay.isControlledCutout("/uploads/nobg_1730000000000.png"));
        assertFalse(AssetImageDisplay.isControlledCutout("/uploads/photo.png"));
        assertFalse(AssetImageDisplay.isControlledCutout("/uploads/assetv_invalid.png"));
        assertFalse(AssetImageDisplay.isControlledCutout("/uploads/mealv_0123456789abcdef_fedcba9876543210.png"));
        assertFalse(AssetImageDisplay.isControlledCutout(null));
    }
}
