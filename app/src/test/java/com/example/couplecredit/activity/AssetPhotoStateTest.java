package com.example.couplecredit.activity;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.example.couplecredit.api.AuthApiModels;
import org.junit.Test;

public class AssetPhotoStateTest {
    @Test public void originalSurvivesRepeatedCutoutsAndIsReplacedWithNewUpload() {
        AddAssetActivity.AssetPhotoState photo = new AddAssetActivity.AssetPhotoState();
        AuthApiModels.CreateAssetRequest empty = photo.createRequest(1, "书", "书籍", null, null, null, null);
        assertNull(empty.imageUrl);
        assertNull(empty.originalImageUrl);

        photo.uploaded("/uploads/original.jpg");
        photo.cutout("/uploads/first.png");
        photo.cutout("/uploads/second.png");
        AuthApiModels.CreateAssetRequest saved = photo.createRequest(1, "书", "书籍", null, null, null, null);
        assertEquals("/uploads/second.png", saved.imageUrl);
        assertEquals("/uploads/original.jpg", saved.originalImageUrl);

        photo.uploaded("/uploads/replacement.png");
        AuthApiModels.CreateAssetRequest replaced = photo.createRequest(1, "书", "书籍", null, null, null, null);
        assertEquals("/uploads/replacement.png", replaced.imageUrl);
        assertEquals("/uploads/replacement.png", replaced.originalImageUrl);
    }
}
