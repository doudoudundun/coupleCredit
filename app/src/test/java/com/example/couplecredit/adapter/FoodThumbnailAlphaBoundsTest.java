package com.example.couplecredit.adapter;

import org.junit.Test;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertNull;

public class FoodThumbnailAlphaBoundsTest {
    @Test
    public void smallOffCenterFoodUsesOnlyNontransparentPixels() {
        int width = 10;
        int[] pixels = new int[width * 8];
        pixels[2 * width + 5] = 0xff8b4b23;
        pixels[5 * width + 7] = 0xffd39a47;
        pixels[4 * width + 4] = 0x00ffffff;
        assertArrayEquals(new int[]{5, 2, 8, 6}, FoodThumbnailAlphaBounds.find(pixels, width, 8));
    }

    @Test
    public void preservesBorderAndFaintAlphaPixels() {
        int[] pixels = new int[4 * 3];
        pixels[0] = 0x01000000;
        pixels[pixels.length - 1] = 0xff000000;
        assertArrayEquals(new int[]{0, 0, 4, 3}, FoodThumbnailAlphaBounds.find(pixels, 4, 3));
    }

    @Test
    public void transparentOrInvalidImagesHaveNoBounds() {
        assertNull(FoodThumbnailAlphaBounds.find(new int[]{0x00ffffff, 0}, 2, 1));
        assertNull(FoodThumbnailAlphaBounds.find(new int[3], 2, 2));
        assertNull(FoodThumbnailAlphaBounds.find(null, 2, 2));
        assertNull(FoodThumbnailAlphaBounds.find(new int[0], 0, 0));
    }
}
