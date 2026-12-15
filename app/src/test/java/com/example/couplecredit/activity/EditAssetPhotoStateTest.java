package com.example.couplecredit.activity;

import static org.junit.Assert.assertEquals;

import com.example.couplecredit.api.AuthApiModels;
import com.google.gson.Gson;
import com.google.gson.JsonObject;
import org.junit.Test;

public class EditAssetPhotoStateTest {
    @Test public void replacingPhotoThenRecuttingPersistsNewOriginalAndSeparateCutout() {
        EditAssetActivity.EditPhotoState photo = new EditAssetActivity.EditPhotoState();
        photo.initialize("/uploads/old-cutout.png", "/uploads/old-original.jpg");
        photo.uploaded("/uploads/new-original.png");
        assertEquals("/uploads/new-original.png", photo.originalImageUrl);
        assertEquals("/uploads/new-original.png", photo.imageUrl);

        photo.cutout("/uploads/assetv_0123456789abcdef_fedcba9876543210.png");
        photo.initialize("/uploads/old-cutout.png", "/uploads/old-original.jpg"); // Late detail response.
        photo.cutout("/uploads/assetv_fedcba9876543210_0123456789abcdef.png");
        AuthApiModels.CreateAssetRequest request = photo.createRequest(7, "杯子", "其他", null, null, null, null);
        JsonObject body = new Gson().toJsonTree(request).getAsJsonObject();
        assertEquals("/uploads/new-original.png", body.get("originalImageUrl").getAsString());
        assertEquals("/uploads/assetv_fedcba9876543210_0123456789abcdef.png", body.get("imageUrl").getAsString());
    }

    @Test public void legacyAssetWithoutOriginalUsesItsCurrentImageAsSource() {
        EditAssetActivity.EditPhotoState photo = new EditAssetActivity.EditPhotoState();
        photo.initialize("/uploads/legacy.jpg", null);
        assertEquals("/uploads/legacy.jpg", photo.originalImageUrl);
        photo.cutout("/uploads/nobg_123.png");
        assertEquals("/uploads/legacy.jpg", photo.originalImageUrl);
    }
}
