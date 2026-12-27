package com.example.couplecredit.activity;

import android.app.DatePickerDialog;
import android.content.Intent;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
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
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.Calendar;
import java.util.List;

public class AddAssetActivity extends AppCompatActivity {

    private enum UploadState { IDLE, UPLOADING, PROCESSING }

    private ImageView ivAssetImage;
    private LinearLayout llImageLoading;
    private TextView tvImageHint;
    private Button btnRemoveBg;
    private EditText etAssetName, etPurchaseDate, etPurchasePrice, etCurrentValue, etNote;
    private Spinner spinnerCategory;
    private View btnSave;
    private int currentUserId;
    private static final String STATE_IMAGE_URL = "asset_image_url";
    private static final String STATE_ORIGINAL_IMAGE_URL = "asset_original_image_url";
    private AssetPhotoState photo;

    // Kept across configuration changes so an in-flight upload/segmentation can
    // finish against the new Activity without losing the original URL.
    static final class AssetPhotoState {
        String imageUrl;
        String originalImageUrl;
        UploadState uploadState = UploadState.IDLE;
        WeakReference<AddAssetActivity> activity = new WeakReference<>(null);

        void uploaded(String url) {
            originalImageUrl = url;
            imageUrl = url;
        }

        void cutout(String url) { imageUrl = url; }

        AuthApiModels.CreateAssetRequest createRequest(int userId, String name, String category,
                String purchaseDate, Double purchasePrice, Double currentValue, String note) {
            return new AuthApiModels.CreateAssetRequest(userId, name, category, imageUrl, originalImageUrl,
                    purchaseDate, purchasePrice, currentValue, "active", note);
        }

        void refresh() {
            AddAssetActivity current = activity.get();
            if (current != null && !current.isFinishing()) current.renderPhotoState();
        }
    }

    private static void onMainThread(Runnable action) {
        new Handler(Looper.getMainLooper()).post(action);
    }

    static final class PreparedImage {
        final byte[] bytes;
        final String mime;
        PreparedImage(byte[] bytes, String mime) { this.bytes = bytes; this.mime = mime; }
    }

    // Asset photos need their alpha and EXIF orientation preserved independently
    // of the JPEG-only compressor used by the rest of the app.
    static PreparedImage prepareAssetImage(Context context, Uri uri) throws Exception {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(stream, null, options);
        }
        if (options.outWidth <= 0 || options.outHeight <= 0) throw new IllegalArgumentException("无法读取图片");
        boolean png = "image/png".equalsIgnoreCase(options.outMimeType);
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 4096) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        Bitmap bitmap;
        try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
            bitmap = BitmapFactory.decodeStream(stream, null, options);
        }
        if (bitmap == null) throw new IllegalArgumentException("无法读取图片");
        // Transparent WebP and other decoded raster inputs must not lose their alpha in JPEG.
        png = png || bitmap.hasAlpha();
        try {
            int orientation = ExifInterface.ORIENTATION_NORMAL;
            try (InputStream stream = context.getContentResolver().openInputStream(uri)) {
                if (stream != null) orientation = new ExifInterface(stream).getAttributeInt(
                        ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
            } catch (Exception ignored) { /* Images without EXIF use their encoded orientation. */ }
            Matrix matrix = new Matrix();
            switch (orientation) {
                case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: matrix.setScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_180: matrix.setRotate(180); break;
                case ExifInterface.ORIENTATION_FLIP_VERTICAL: matrix.setScale(1, -1); break;
                case ExifInterface.ORIENTATION_TRANSPOSE: matrix.setRotate(90); matrix.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_90: matrix.setRotate(90); break;
                case ExifInterface.ORIENTATION_TRANSVERSE: matrix.setRotate(-90); matrix.postScale(-1, 1); break;
                case ExifInterface.ORIENTATION_ROTATE_270: matrix.setRotate(-90); break;
                default: break;
            }
            float scale = Math.min(1f, 2048f / Math.max(bitmap.getWidth(), bitmap.getHeight()));
            matrix.postScale(scale, scale);
            Bitmap transformed = Bitmap.createBitmap(bitmap, 0, 0, bitmap.getWidth(), bitmap.getHeight(), matrix, true);
            if (transformed != bitmap) { bitmap.recycle(); bitmap = transformed; }
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            if (!bitmap.compress(png ? Bitmap.CompressFormat.PNG : Bitmap.CompressFormat.JPEG, 90, output)) {
                throw new IllegalArgumentException("图片编码失败");
            }
            byte[] bytes = output.toByteArray();
            if (bytes.length > 5 * 1024 * 1024) throw new IllegalArgumentException("图片超过 5 MB，请选择较小的图片");
            return new PreparedImage(bytes, png ? "image/png" : "image/jpeg");
        } finally {
            bitmap.recycle();
        }
    }

    private final ActivityResultLauncher<Intent> imagePickerLauncher =
            registerForActivityResult(new ActivityResultContracts.StartActivityForResult(), result -> {
                if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                    Uri imageUri = result.getData().getData();
                    if (imageUri != null) {
                        uploadImage(imageUri);
                    }
                }
            });

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_add_asset);
        SystemBarUtils.apply(this, findViewById(R.id.add_asset_root), true);

        currentUserId = UserInfoManager.getCurrentUserId(this);
        if (currentUserId == -1) {
            Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        Object retained = getLastCustomNonConfigurationInstance();
        photo = retained instanceof AssetPhotoState ? (AssetPhotoState) retained : new AssetPhotoState();
        if (retained == null && savedInstanceState != null) {
            photo.imageUrl = savedInstanceState.getString(STATE_IMAGE_URL);
            photo.originalImageUrl = savedInstanceState.getString(STATE_ORIGINAL_IMAGE_URL);
        }
        photo.activity = new WeakReference<>(this);
        initViews();
        setupListeners();
        renderPhotoState();
        loadCategories();
    }

    @Override
    public Object onRetainCustomNonConfigurationInstance() { return photo; }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        if (photo != null) {
            outState.putString(STATE_IMAGE_URL, photo.imageUrl);
            outState.putString(STATE_ORIGINAL_IMAGE_URL, photo.originalImageUrl);
        }
        super.onSaveInstanceState(outState);
    }

    @Override
    protected void onDestroy() {
        if (photo != null && photo.activity.get() == this) photo.activity.clear();
        super.onDestroy();
    }

    private void renderPhotoState() {
        boolean busy = photo.uploadState != UploadState.IDLE;
        llImageLoading.setVisibility(busy ? View.VISIBLE : View.GONE);
        tvImageHint.setText(photo.uploadState == UploadState.UPLOADING ? "正在上传..."
                : photo.uploadState == UploadState.PROCESSING ? "正在抠图..."
                : photo.imageUrl != null ? "点击更换照片" : "点击拍照或选择照片");
        btnSave.setEnabled(!busy);
        btnSave.setAlpha(busy ? 0.5f : 1.0f);
        btnRemoveBg.setVisibility(photo.originalImageUrl != null ? View.VISIBLE : View.GONE);
        btnRemoveBg.setEnabled(!busy);
        btnRemoveBg.setAlpha(busy ? 0.5f : 1.0f);
        if (photo.imageUrl != null) {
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

        findViewById(R.id.iv_back).setOnClickListener(v -> finish());
    }

    private void setupListeners() {
        ivAssetImage.setOnClickListener(v -> {
            if (photo.uploadState == UploadState.IDLE) openImagePicker();
        });
        etPurchaseDate.setOnClickListener(v -> showDatePicker());
        btnRemoveBg.setOnClickListener(v -> {
            if (photo.uploadState == UploadState.IDLE && photo.originalImageUrl != null) doRemoveBackground();
        });
        btnSave.setOnClickListener(v -> saveAsset());
    }

    private void loadCategories() {
        AuthApiClient.getAssetCategories(this, currentUserId, new AuthApiClient.AssetCategoryListCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetCategoryListResponse response) {
                runOnUiThread(() -> {
                    if (response.data != null && response.data.categories != null) {
                        ArrayAdapter<String> adapter = new ArrayAdapter<>(
                                AddAssetActivity.this,
                                android.R.layout.simple_spinner_item,
                                response.data.categories
                        );
                        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
                        spinnerCategory.setAdapter(adapter);
                    }
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> Toast.makeText(AddAssetActivity.this, "加载分类失败", Toast.LENGTH_SHORT).show());
            }
        });
    }

    private void openImagePicker() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        intent.setType("image/*");
        imagePickerLauncher.launch(intent);
    }

    private void uploadImage(Uri imageUri) {
        final AssetPhotoState state = photo;
        final Context context = getApplicationContext();
        state.uploadState = UploadState.UPLOADING;
        renderPhotoState();
        startUpload(context, imageUri, state);
    }

    private static void startUpload(Context context, Uri imageUri, AssetPhotoState state) {
        new Thread(() -> {
            PreparedImage prepared;
            try {
                prepared = prepareAssetImage(context, imageUri);
            } catch (Exception error) {
                String detail = error.getMessage() == null ? "图片处理失败" : error.getMessage();
                onMainThread(() -> {
                    state.uploadState = UploadState.IDLE;
                    state.refresh();
                    AddAssetActivity current = state.activity.get();
                    if (current != null) Toast.makeText(current, detail, Toast.LENGTH_SHORT).show();
                });
                return;
            }

            ByteArrayInputStream inputStream = new ByteArrayInputStream(prepared.bytes);
            String fileName = "asset_" + System.currentTimeMillis() + ("image/png".equals(prepared.mime) ? ".png" : ".jpg");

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
                        AddAssetActivity current = state.activity.get();
                        if (current != null) Toast.makeText(current, "图片上传失败: " + message, Toast.LENGTH_SHORT).show();
                    });
                }
            });
        }).start();
    }

    private void doRemoveBackground() {
        final AssetPhotoState state = photo;
        state.uploadState = UploadState.PROCESSING;
        renderPhotoState();
        startRemoveBackground(getApplicationContext(), state);
    }

    private static void startRemoveBackground(Context context, AssetPhotoState state) {
        AuthApiClient.removeBackground(context, state.originalImageUrl, new AuthApiClient.RemoveBgCallback() {
            @Override
            public void onSuccess(AuthApiModels.RemoveBgResponse response) {
                onMainThread(() -> {
                    state.uploadState = UploadState.IDLE;
                    boolean ready = response.data != null && response.data.imageUrl != null
                            && !response.data.imageUrl.trim().isEmpty();
                    if (ready) state.cutout(response.data.imageUrl);
                    state.refresh();
                    AddAssetActivity current = state.activity.get();
                    if (current != null) Toast.makeText(current, ready ? "抠图完成" : "抠图失败：未返回图片", Toast.LENGTH_SHORT).show();
                });
            }

            @Override
            public void onError(String message) {
                onMainThread(() -> {
                    state.uploadState = UploadState.IDLE;
                    state.refresh();
                    AddAssetActivity current = state.activity.get();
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

    private void saveAsset() {
        if (photo.uploadState != UploadState.IDLE) {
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

        AuthApiClient.createAsset(this, request, new AuthApiClient.AssetMutationCallback() {
            @Override
            public void onSuccess(AuthApiModels.AssetMutationResponse response) {
                runOnUiThread(() -> {
                    Toast.makeText(AddAssetActivity.this, "资产添加成功", Toast.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    btnSave.setEnabled(true);
                    btnSave.setAlpha(1.0f);
                    Toast.makeText(AddAssetActivity.this, "添加失败: " + message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }
}
