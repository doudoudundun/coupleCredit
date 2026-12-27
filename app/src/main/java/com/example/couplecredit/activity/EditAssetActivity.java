package com.example.couplecredit.activity;

import android.app.DatePickerDialog;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.AssetImageDisplay;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;

import java.io.ByteArrayInputStream;
import java.lang.ref.WeakReference;
import java.util.Calendar;
import java.util.List;

public class EditAssetActivity extends AppCompatActivity {

    private enum UploadState { IDLE, UPLOADING, PROCESSING }

    private ImageView ivAssetImage;
    private LinearLayout llImageLoading;
    private TextView tvImageHint;
    private Button btnRemoveBg;
    private EditText etAssetName, etPurchaseDate, etPurchasePrice, etCurrentValue, etNote;
    private Spinner spinnerCategory;
    private View btnSave;
    private ImageButton ivSave;
    private int currentUserId;
    private int assetId;
    private boolean assetLoaded;
    private static final String STATE_IMAGE_URL = "edit_asset_image_url";
    private static final String STATE_ORIGINAL_IMAGE_URL = "edit_asset_original_image_url";
    private static final String STATE_INITIALIZED = "edit_asset_photo_initialized";
    private EditPhotoState photo;

    static final class EditPhotoState {
        String imageUrl;
        String originalImageUrl;
        boolean initialized;
        UploadState uploadState = UploadState.IDLE;
        WeakReference<EditAssetActivity> activity = new WeakReference<>(null);

        void initialize(String image, String original) {
            if (initialized) return;
            imageUrl = image;
            originalImageUrl = original != null && !original.isEmpty() ? original : image;
            initialized = true;
        }

        void uploaded(String url) { imageUrl = url; originalImageUrl = url; initialized = true; }
        void cutout(String url) { imageUrl = url; }

        AuthApiModels.CreateAssetRequest createRequest(int userId, String name, String category,
                String date, Double price, Double value, String note) {
            return new AuthApiModels.CreateAssetRequest(userId, name, category, imageUrl, originalImageUrl,
                    date, price, value, "active", note);
        }

        void refresh() {
            EditAssetActivity current = activity.get();
            if (current != null && !current.isFinishing()) current.renderPhotoState();
        }
    }

    private static void onMainThread(Runnable action) { new Handler(Looper.getMainLooper()).post(action); }

    private final ActivityResultLauncher<Intent> imagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Uri imageUri = result.getData().getData();
                    // A picker result can arrive after configuration recreation,
                    // before the refreshed detail request finishes.
                    if (imageUri != null && photo != null && photo.initialized && photo.uploadState == UploadState.IDLE) {
                        uploadImage(imageUri);
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_asset);
        SystemBarUtils.apply(this, findViewById(R.id.add_asset_root), true);

        assetId = getIntent().getIntExtra("assetId", -1);
        currentUserId = UserInfoManager.getCurrentUserId(this);

        if (assetId == -1 || currentUserId == -1) {
            Toast.makeText(this, "参数错误", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        Object retained = getLastCustomNonConfigurationInstance();
        photo = retained instanceof EditPhotoState ? (EditPhotoState) retained : new EditPhotoState();
        if (retained == null && savedInstanceState != null && savedInstanceState.getBoolean(STATE_INITIALIZED)) {
            photo.initialize(savedInstanceState.getString(STATE_IMAGE_URL), savedInstanceState.getString(STATE_ORIGINAL_IMAGE_URL));
        }
        photo.activity = new WeakReference<>(this);
        initViews();
        setupListeners();
        renderPhotoState();
        loadAssetDetail();
    }

    @Override public Object onRetainCustomNonConfigurationInstance() { return photo; }

    @Override protected void onSaveInstanceState(Bundle outState) {
        if (photo != null) {
            outState.putBoolean(STATE_INITIALIZED, photo.initialized);
            outState.putString(STATE_IMAGE_URL, photo.imageUrl);
            outState.putString(STATE_ORIGINAL_IMAGE_URL, photo.originalImageUrl);
        }
        super.onSaveInstanceState(outState);
    }

    @Override protected void onDestroy() {
        if (photo != null && photo.activity.get() == this) photo.activity.clear();
        super.onDestroy();
    }

    private void renderPhotoState() {
        boolean busy = photo.uploadState != UploadState.IDLE;
        boolean enabled = assetLoaded && !busy;
        llImageLoading.setVisibility(busy ? View.VISIBLE : View.GONE);
        tvImageHint.setText(photo.uploadState == UploadState.UPLOADING ? "正在上传..."
                : photo.uploadState == UploadState.PROCESSING ? "正在抠图..."
                : photo.imageUrl != null ? "点击更换照片" : "点击拍照或选择照片");
        btnSave.setEnabled(enabled);
        btnSave.setAlpha(enabled ? 1.0f : 0.5f);
        ivSave.setEnabled(enabled);
        ivSave.setAlpha(enabled ? 1.0f : 0.5f);
        btnRemoveBg.setVisibility(photo.originalImageUrl != null && !photo.originalImageUrl.isEmpty() ? View.VISIBLE : View.GONE);
        btnRemoveBg.setEnabled(enabled);
        btnRemoveBg.setAlpha(enabled ? 1.0f : 0.5f);
        if (photo.imageUrl != null && !photo.imageUrl.isEmpty()) {
            ivAssetImage.setPadding(0, 0, 0, 0);
            String baseUrl = ApiConfigManager.getBaseUrl(this);
            AssetImageDisplay.load(ivAssetImage, baseUrl, photo.imageUrl, 0, 800, false, 0);
        }
    }

    private void initViews() {
        ivAssetImage = findViewById(R.id.iv_asset_image);
        llImageLoading = findViewById(R.id.ll_image_loading);
        tvImageHint = findViewById(R.id.tv_image_hint);
        btnRemoveBg = findViewById(R.id.btn_remove_bg);
        etAssetName = findViewById(R.id.et_asset_name);
        etPurchaseDate = findViewById(R.id.et_purchase_date);
        etPurchasePrice = findViewById(R.id.et_purchase_price);
        etCurrentValue = findViewById(R.id.et_current_value);
        etNote = findViewById(R.id.et_note);
        spinnerCategory = findViewById(R.id.spinner_category);
        btnSave = findViewById(R.id.btn_save);

        ((TextView) findViewById(R.id.tv_title)).setText("编辑资产");
        ivSave = findViewById(R.id.iv_save);
        ivSave.setVisibility(View.VISIBLE);

        findViewById(R.id.iv_back).setOnClickListener(v -> finish());
        ivSave.setOnClickListener(v -> updateAsset());
    }

    private void setupListeners() {
        ivAssetImage.setOnClickListener(v -> {
            if (assetLoaded && photo.uploadState == UploadState.IDLE) openImagePicker();
        });
        etPurchaseDate.setOnClickListener(v -> showDatePicker());
        btnRemoveBg.setOnClickListener(v -> {
            if (assetLoaded && photo.uploadState == UploadState.IDLE
                    && photo.originalImageUrl != null && !photo.originalImageUrl.isEmpty()) doRemoveBackground();
        });
        btnSave.setOnClickListener(v -> updateAsset());
    }

    private void loadAssetDetail() {
        AuthApiClient.getAssetById(this, assetId, currentUserId, new AuthApiClient.AssetDetailCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetItemData asset) {
                runOnUiThread(() -> populateFields(asset));
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    Toast.makeText(EditAssetActivity.this, "加载失败: " + message, Toast.LENGTH_SHORT).show();
                    finish();
                });
            }
        });
    }

    private void populateFields(AuthApiModels.AssetItemData asset) {
        etAssetName.setText(asset.name);
        etPurchaseDate.setText(asset.purchaseDate != null ? asset.purchaseDate : "");
        etPurchasePrice.setText(asset.purchasePrice != null ? String.valueOf(asset.purchasePrice) : "");
        etCurrentValue.setText(asset.currentValue != null ? String.valueOf(asset.currentValue) : "");
        etNote.setText(asset.note != null ? asset.note : "");
        photo.initialize(asset.imageUrl, asset.originalImageUrl);
        assetLoaded = true;
        renderPhotoState();

        AuthApiClient.getAssetCategories(this, currentUserId, new AuthApiClient.AssetCategoryListCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetCategoryListResponse response) {
                runOnUiThread(() -> {
                    if (response.data != null && response.data.categories != null) {
                        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                                EditAssetActivity.this,
                                android.R.layout.simple_spinner_item,
                                response.data.categories
                        );
                        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                        spinnerCategory.setAdapter(adapter);

                        int pos = response.data.categories.indexOf(asset.category);
                        if (pos >= 0) spinnerCategory.setSelection(pos);
                    }
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(EditAssetActivity.this, "加载分类失败", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void openImagePicker() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        intent.setType("image/*");
        imagePickerLauncher.launch(intent);
    }

    private void uploadImage(Uri imageUri) {
        final EditPhotoState state = photo;
        state.uploadState = UploadState.UPLOADING;
        renderPhotoState();
        startUpload(getApplicationContext(), imageUri, state);
    }

    private static void startUpload(Context context, Uri imageUri, EditPhotoState state) {
        new Thread(() -> {
            AddAssetActivity.PreparedImage prepared;
            try {
                prepared = AddAssetActivity.prepareAssetImage(context, imageUri);
            } catch (Exception error) {
                String detail = error.getMessage() == null ? "图片处理失败" : error.getMessage();
                onMainThread(() -> {
                    state.uploadState = UploadState.IDLE;
                    state.refresh();
                    EditAssetActivity current = state.activity.get();
                    if (current != null) Toast.makeText(current, detail, Toast.LENGTH_SHORT).show();
                });
                return;
            }

            ByteArrayInputStream inputStream = new ByteArrayInputStream(prepared.bytes);
            String fileName = "asset_" + System.currentTimeMillis()
                    + ("image/png".equals(prepared.mime) ? ".png" : ".jpg");

            AuthApiClient.uploadImage(context, inputStream, fileName, prepared.mime, new AuthApiClient.ImageUploadCallback() {
                @Override
                public void onSuccess(String serverImageUrl) {
                    onMainThread(() -> {
                        state.uploaded(serverImageUrl);
                        state.uploadState = UploadState.IDLE;
                        state.refresh();
                    });
                }

                @Override
                public void onError(String message) {
                    onMainThread(() -> {
                        state.uploadState = UploadState.IDLE;
                        state.refresh();
                        EditAssetActivity current = state.activity.get();
                        if (current != null) Toast.makeText(current, "图片上传失败: " + message, Toast.LENGTH_SHORT).show();
                    });
                }
            });
        }).start();
    }

    private void doRemoveBackground() {
        final EditPhotoState state = photo;
        state.uploadState = UploadState.PROCESSING;
        renderPhotoState();
        startRemoveBackground(getApplicationContext(), state);
    }

    private static void startRemoveBackground(Context context, EditPhotoState state) {
        AuthApiClient.removeBackground(context, state.originalImageUrl, new AuthApiClient.RemoveBgCallback() {
            @Override
            public void onSuccess(AuthApiModels.RemoveBgResponse response) {
                onMainThread(() -> {
                    state.uploadState = UploadState.IDLE;
                    boolean ready = response.data != null && response.data.imageUrl != null
                            && !response.data.imageUrl.trim().isEmpty();
                    if (ready) state.cutout(response.data.imageUrl);
                    state.refresh();
                    EditAssetActivity current = state.activity.get();
                    if (current != null) Toast.makeText(current, ready ? "抠图完成" : "抠图失败：未返回图片", Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onError(String message) {
                onMainThread(() -> {
                    state.uploadState = UploadState.IDLE;
                    state.refresh();
                    EditAssetActivity current = state.activity.get();
                    if (current != null) Toast.makeText(current, "抠图失败: " + message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void showDatePicker() {
        Calendar calendar = Calendar.getInstance();
        DatePickerDialog dialog = new DatePickerDialog(this,
                (view, year, month, dayOfMonth) -> {
                    String date = String.format("%04d-%02d-%02d", year, month + 1, dayOfMonth);
                    etPurchaseDate.setText(date);
                },
                calendar.get(Calendar.YEAR),
                calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH)
        );
        dialog.show();
    }

    private void updateAsset() {
        if (!assetLoaded || photo.uploadState != UploadState.IDLE) {
            Toast.makeText(this, "图片正在处理中，请稍候", Toast.LENGTH_SHORT).show();
            return;
        }

        String name = etAssetName.getText().toString().trim();
        String category = spinnerCategory.getSelectedItem() != null ?
                spinnerCategory.getSelectedItem().toString() : "";
        String purchaseDate = etPurchaseDate.getText().toString().trim();
        String priceStr = etPurchasePrice.getText().toString().trim();
        String valueStr = etCurrentValue.getText().toString().trim();
        String note = etNote.getText().toString().trim();

        if (name.isEmpty()) {
            etAssetName.setError("请输入资产名称");
            etAssetName.requestFocus();
            return;
        }

        if (category.isEmpty()) {
            Toast.makeText(this, "请选择分类", Toast.LENGTH_SHORT).show();
            return;
        }

        Double purchasePrice = null;
        if (!priceStr.isEmpty()) {
            try {
                purchasePrice = Double.parseDouble(priceStr);
            } catch (NumberFormatException e) {
                etPurchasePrice.setError("请输入有效价格");
                etPurchasePrice.requestFocus();
                return;
            }
        }

        Double currentValue = null;
        if (!valueStr.isEmpty()) {
            try {
                currentValue = Double.parseDouble(valueStr);
            } catch (NumberFormatException e) {
                etCurrentValue.setError("请输入有效价格");
                etCurrentValue.requestFocus();
                return;
            }
        }

        AuthApiModels.CreateAssetRequest request = photo.createRequest(
                currentUserId, name, category,
                purchaseDate.isEmpty() ? null : purchaseDate,
                purchasePrice, currentValue, note.isEmpty() ? null : note
        );

        btnSave.setEnabled(false);
        btnSave.setAlpha(0.5f);

        AuthApiClient.updateAsset(this, assetId, request, new AuthApiClient.SimpleCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    Toast.makeText(EditAssetActivity.this, "更新成功", Toast.LENGTH_SHORT).show();
                    finish();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    btnSave.setEnabled(true);
                    btnSave.setAlpha(1.0f);
                    Toast.makeText(EditAssetActivity.this, "更新失败: " + message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }
}
