package com.example.couplecredit.activity;

import android.Manifest;
import android.animation.ValueAnimator;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.speech.RecognizerIntent;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.adapter.FoodAiItemAdapter;
import com.example.couplecredit.api.ApiError;
import com.example.couplecredit.api.FoodVisionApiClient;
import com.example.couplecredit.api.FoodVisionModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.DialogHelper;
import com.example.couplecredit.utils.ImageCompressor;
import com.example.couplecredit.utils.FoodImageRequest;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.FoodAnnotationView;
import com.example.couplecredit.widget.FoodAnnotationLayout;
import com.example.couplecredit.widget.FoodScanProgressView;
import com.example.couplecredit.widget.FoodScanView;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.lang.reflect.Type;

/**
 * 拍照/文字记热量（docs/FOOD_AI_RECOGNITION_SPEC_20261026.md §4）。
 *
 * <p>三段式界面：入口（拍照 / 相册 / 文字）→ 识别中 → 确认页。
 * 识别结果只是草稿，用户在确认页改份量、换食物、删项之后才落库；
 * 中途返回不会产生任何记录。
 *
 * <p>两条体验关键点：
 * <ul>
 * <li>上传前本地预压缩（长边 1280 / q85）：直传 3-5MB 原图会多花 1-3 秒上传时间；</li>
 * <li>改份量按等比换算并且<b>不调服务器</b>，反复修改也不会累积四舍五入误差（以识别原始克数为基准）。</li>
 * </ul>
 */
public class FoodAiActivity extends AppCompatActivity implements FoodAiItemAdapter.Listener {

    /** The outer ScrollView owns scrolling, so measure every food row at its real height. */
    public static class ExpandedFoodList extends RecyclerView {
        public ExpandedFoodList(@NonNull Context context, AttributeSet attrs) {
            super(context, attrs);
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(widthMeasureSpec,
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        }
    }

    /** 想记录到哪一天（yyyy-MM-dd）；非今天时带上固定时刻，今天则交给服务端 NOW() */
    public static final String EXTRA_DATE = "extra_date";
    /** 结果回传：用户在失败页选择「切到手动输入」 */
    public static final String EXTRA_OPEN_MANUAL = "extra_open_manual";

    private static final DateTimeFormatter DATE_FORMATTER =
            DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.getDefault());
    /** 服务端 /analyze 的 text 上限（超限 400），客户端先挡一道 */
    private static final int MAX_TEXT_LENGTH = 200;
    /** 库外食物且模型没给热量（kcal:null）时的引导文案 */
    private static final String MANUAL_KCAL_HINT = "营养库没有热量数据，请填写这份食物的热量；0 kcal 也可以。之后改克数会按比例换算";
    private static final String STATE_IDENTITY = "food_ai.identity";
    private static final String STATE_SCREEN = "food_ai.screen";
    private static final String STATE_ITEMS = "food_ai.items";
    private static final String STATE_CANDIDATES = "food_ai.candidates";
    private static final String STATE_IMAGE_URL = "food_ai.image_url";
    private static final String STATE_MEAL_TYPE = "food_ai.meal_type";
    private static final String STATE_DATE = "food_ai.date";
    private static final String STATE_NOTE = "food_ai.note";
    private static final String STATE_HINT = "food_ai.hint";
    private static final String STATE_BADGE = "food_ai.badge";
    private static final String STATE_DEGRADED = "food_ai.degraded";
    private static final String STATE_REQUEST_PENDING = "food_ai.request_pending";
    private static final String STATE_SAVE_PENDING = "food_ai.save_pending";
    private static final String STATE_LAST_TEXT = "food_ai.last_text";
    private static final String STATE_ERROR = "food_ai.error";
    private static final String STATE_VISUAL = "food_ai.visual";
    private static final String STATE_SELECTED_ID = "food_ai.selected_id";
    private static final String STATE_CUTOUT_MODE = "food_ai.cutout_mode";
    private static final String STATE_ESTIMATE_LABEL = "food_ai.estimate_label";
    private static final String STATE_CAMERA_URI = "food_ai.camera_uri";
    private static final Gson STATE_GSON = new Gson();
    private static final Type SAVED_ITEMS_TYPE = new TypeToken<ArrayList<FoodVisionModels.SavedDraftItem>>() { }.getType();

    private View sectionEntry;
    private View sectionLoading;
    private FoodScanView scanView;
    private FoodScanProgressView scanProgress;
    private View scanPhotoFrame;
    private View scanDetails;
    private View scanRecognition;
    private View scanSaving;
    private TextView scanHeadline;
    private TextView scanReadyLabel;
    private TextView scanAnalyzingLabel;
    private TextView scanOverlayStatus;
    private View saveProgress;
    private View sectionError;
    private View sectionConfirm;
    private TextView tvLoading;
    private TextView tvLoadingHint;
    private TextView tvError;
    private TextView tvTotal;
    private TextView tvMacros;
    private TextView tvBadge;
    private TextView tvHint;
    private TextView tvEmpty;
    private TextView tvVisualStatus;
    private TextView btnLocate;
    private TextView tvHeader;
    private TextView tvDate;
    private TextView tvEstimate;
    private TextView tvProteinMissing;
    private TextView tvCarb;
    private TextView tvFat;
    private TextView btnPhotoMode;
    private TextView btnCutoutMode;
    private View visualControls;
    private View visualStatusGroup;
    private View confirmFooter;
    private FoodAnnotationView annotationView;
    private LinearLayout llCandidates;
    private LinearLayout llCandidateItems;
    private RecyclerView rvItems;
    private TextView btnTypeEatOut;
    private TextView btnTypeCook;
    private EditText etNote;

    private FoodAiItemAdapter adapter;
    private final List<FoodVisionModels.AnalysisItem> items = new ArrayList<>();

    /** 失败重试用：保留上一次的输入 */
    private byte[] lastImageBytes;
    private String lastText;
    /**
     * 服务端留存的那张 1024px 缩略图（/uploads/xxx.jpg）；保存记录时带回后端，
     * 历史列表才有图可看。文字识别与落盘失败时为 null。
     */
    private String imageUrl;
    private FoodVisionModels.VisualSummary visualSummary;
    private String selectedItemId;
    private String locatingItemId;
    private final Map<String, VisualTarget> visualTargets = new HashMap<>();
    private FoodImageRequest baseImageTarget;
    private String mealType = "eat_out";
    private String selectedDate;
    private boolean saving;
    private boolean analysisInFlight;
    private boolean scanPreviewReady;
    private boolean screenStarted;
    private boolean retryRequiresImage;
    private boolean degradedResult;
    private boolean cutoutMode;
    private State screenState = State.ENTRY;
    private final List<FoodVisionModels.AnalysisItem> candidates = new ArrayList<>();
    private String savedErrorMessage;
    private boolean draftIdentityMismatch;

    private Uri cameraImageUri;
    private final ExecutorService io = Executors.newSingleThreadExecutor();

    private ActivityResultLauncher<Intent> takePictureLauncher;
    private ActivityResultLauncher<Intent> pickImageLauncher;
    private ActivityResultLauncher<Intent> voiceLauncher;
    private ActivityResultLauncher<String> cameraPermissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_food_ai);
        SystemBarUtils.apply(this, findViewById(R.id.food_ai_root), true);
        selectedDate = getIntent().getStringExtra(EXTRA_DATE);
        if (TextUtils.isEmpty(selectedDate)) {
            selectedDate = LocalDate.now().format(DATE_FORMATTER);
        }

        bindViews();
        registerLaunchers();
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override public void handleOnBackPressed() {
                if (locatingItemId != null) {
                    locatingItemId = null;
                    annotationView.setLocatingItemId(null);
                    updateVisualStatus();
                } else if (sectionConfirm.getVisibility() == View.VISIBLE) {
                    showState(State.ENTRY);
                } else {
                    setEnabled(false);
                    try {
                        getOnBackPressedDispatcher().onBackPressed();
                    } finally {
                        setEnabled(true);
                    }
                }
            }
        });
        if (savedInstanceState != null) {
            restoreDraft(savedInstanceState);
        } else {
            selectMealType(mealType);
            showState(State.ENTRY);
        }
    }

    @Override
    protected void onSaveInstanceState(@NonNull Bundle outState) {
        super.onSaveInstanceState(outState);
        if (isFinishing()) return;
        outState.putString(STATE_IDENTITY, currentDraftIdentity());
        outState.putString(STATE_SCREEN, screenState.name());
        outState.putString(STATE_ITEMS, serializeItems(items));
        outState.putString(STATE_CANDIDATES, serializeItems(candidates));
        outState.putString(STATE_IMAGE_URL, imageUrl);
        outState.putString(STATE_VISUAL, STATE_GSON.toJson(visualSummary));
        outState.putString(STATE_SELECTED_ID, selectedItemId);
        outState.putBoolean(STATE_CUTOUT_MODE, cutoutMode);
        outState.putString(STATE_ESTIMATE_LABEL, tvEstimate.getText().toString());
        outState.putString(STATE_MEAL_TYPE, mealType);
        outState.putString(STATE_DATE, selectedDate);
        outState.putString(STATE_NOTE, etNote == null ? "" : etNote.getText().toString());
        outState.putString(STATE_HINT, tvHint == null ? "" : tvHint.getText().toString());
        outState.putBoolean(STATE_BADGE, tvBadge != null && tvBadge.getVisibility() == View.VISIBLE);
        outState.putBoolean(STATE_DEGRADED, degradedResult);
        outState.putBoolean(STATE_REQUEST_PENDING, analysisInFlight);
        outState.putBoolean(STATE_SAVE_PENDING, saving);
        outState.putString(STATE_LAST_TEXT, lastText);
        outState.putString(STATE_ERROR, tvError == null ? savedErrorMessage : tvError.getText().toString());
        outState.putString(STATE_CAMERA_URI, cameraImageUri == null ? null : cameraImageUri.toString());
        // lastImageBytes is deliberately excluded: local recreation state must stay small.
    }

    @Override
    protected void onRestoreInstanceState(@NonNull Bundle savedInstanceState) {
        super.onRestoreInstanceState(savedInstanceState);
        if (!draftIdentityMismatch) return;

        // Activity restores view hierarchy after onCreate; reapply the account gate after
        // that pass so another account never sees the prior note or confirmation screen.
        items.clear();
        candidates.clear();
        imageUrl = null;
        visualSummary = null;
        selectedItemId = null;
        locatingItemId = null;
        lastImageBytes = null;
        lastText = null;
        retryRequiresImage = false;
        degradedResult = false;
        etNote.setText("");
        adapter.notifyDataSetChanged();
        renderCandidates(candidates, false);
        renderPhoto();
        updateSummary();
        selectMealType(mealType);
        showError(savedErrorMessage);
    }

    private String currentDraftIdentity() {
        return UserInfoManager.getCurrentUserId(this) + "@" + ApiConfigManager.getBaseUrl(this);
    }

    private String serializeItems(List<FoodVisionModels.AnalysisItem> source) {
        ArrayList<FoodVisionModels.SavedDraftItem> snapshots = new ArrayList<>();
        for (FoodVisionModels.AnalysisItem item : source) {
            if (item != null) snapshots.add(item.snapshotForRestore());
        }
        return STATE_GSON.toJson(snapshots);
    }

    private void restoreItems(String json, List<FoodVisionModels.AnalysisItem> target) {
        target.clear();
        if (TextUtils.isEmpty(json)) return;
        try {
            ArrayList<FoodVisionModels.SavedDraftItem> snapshots = STATE_GSON.fromJson(json, SAVED_ITEMS_TYPE);
            if (snapshots == null) return;
            for (FoodVisionModels.SavedDraftItem snapshot : snapshots) {
                FoodVisionModels.AnalysisItem item = FoodVisionModels.AnalysisItem.restore(snapshot);
                if (item != null) target.add(item);
            }
        } catch (RuntimeException malformedSnapshot) {
            target.clear();
        }
    }

    private void restoreDraft(Bundle state) {
        if (!TextUtils.equals(state.getString(STATE_IDENTITY), currentDraftIdentity())) {
            draftIdentityMismatch = true;
            savedErrorMessage = state.getBoolean(STATE_SAVE_PENDING, false)
                    ? "账号或服务器已变化，出于隐私保护没有恢复之前的草稿。之前发出的保存请求仍可能在原账号中完成，请切回原账号核对热量历史。"
                    : "账号或服务器已变化，出于隐私保护没有恢复之前的食物草稿。";
            showError(savedErrorMessage);
            return;
        }

        restoreItems(state.getString(STATE_ITEMS), items);
        restoreItems(state.getString(STATE_CANDIDATES), candidates);
        String savedCameraUri = state.getString(STATE_CAMERA_URI);
        cameraImageUri = TextUtils.isEmpty(savedCameraUri) ? null : Uri.parse(savedCameraUri);
        imageUrl = state.getString(STATE_IMAGE_URL);
        try {
            visualSummary = STATE_GSON.fromJson(state.getString(STATE_VISUAL), FoodVisionModels.VisualSummary.class);
        } catch (RuntimeException malformedVisual) {
            visualSummary = null;
        }
        selectedItemId = state.getString(STATE_SELECTED_ID);
        locatingItemId = null;
        adapter.setSelectedItemId(selectedItemId);
        annotationView.setSelectedItemId(selectedItemId);
        mealType = state.getString(STATE_MEAL_TYPE, "eat_out");
        selectedDate = state.getString(STATE_DATE, selectedDate);
        tvEstimate.setText(state.getString(STATE_ESTIMATE_LABEL, "AI 估算"));
        updateDateLabel();
        setVisualMode(state.getBoolean(STATE_CUTOUT_MODE, false));
        etNote.setText(state.getString(STATE_NOTE, ""));
        degradedResult = state.getBoolean(STATE_DEGRADED, false);
        tvBadge.setVisibility(state.getBoolean(STATE_BADGE, false) ? View.VISIBLE : View.GONE);
        tvHint.setText(state.getString(STATE_HINT, ""));
        lastText = state.getString(STATE_LAST_TEXT);
        selectMealType(mealType);
        adapter.notifyDataSetChanged();
        renderCandidates(candidates, degradedResult);
        renderPhoto();
        updateSummary();

        if (state.getBoolean(STATE_SAVE_PENDING, false)) {
            // POST 已经发出，页面重建后无法判定服务端是否提交成功；锁住重试以防重复记账。
            saving = true;
            savedErrorMessage = "保存请求已发出，但页面重建前没有收到结果。请关闭本页并核对热量历史；为避免重复记账，本页不会重发。";
            findViewById(R.id.btn_food_ai_retry).setVisibility(View.GONE);
            TextView close = findViewById(R.id.btn_food_ai_manual);
            close.setText("关闭并核对热量历史");
            close.setOnClickListener(v -> finish());
            showError(savedErrorMessage);
            return;
        }

        if (state.getBoolean(STATE_REQUEST_PENDING, false)) {
            analysisInFlight = false;
            retryRequiresImage = state.getString(STATE_LAST_TEXT) == null;
            savedErrorMessage = retryRequiresImage
                    ? "页面重建时识别尚未完成。图片没有保存在临时草稿中，请返回入口重新选择后再识别。"
                    : "页面重建时文字识别尚未完成，可点重试再次识别。";
            showError(savedErrorMessage);
            if (retryRequiresImage) {
                TextView retry = findViewById(R.id.btn_food_ai_retry);
                retry.setText("返回重新选择图片");
            }
            return;
        }

        String restoredError = state.getString(STATE_ERROR);
        String savedScreen = state.getString(STATE_SCREEN, State.ENTRY.name());
        if (State.ERROR.name().equals(savedScreen) && !TextUtils.isEmpty(restoredError)) {
            savedErrorMessage = restoredError;
            showError(restoredError);
            return;
        }
        if (State.CONFIRM.name().equals(savedScreen)) {
            showState(State.CONFIRM);
        } else {
            showState(State.ENTRY);
        }
    }

    private void bindViews() {
        sectionEntry = findViewById(R.id.section_food_ai_entry);
        sectionLoading = findViewById(R.id.section_food_ai_loading);
        scanView = findViewById(R.id.food_ai_scan);
        scanProgress = findViewById(R.id.food_scan_progress);
        scanPhotoFrame = findViewById(R.id.food_scan_photo_frame);
        scanDetails = findViewById(R.id.food_scan_details);
        scanRecognition = findViewById(R.id.food_scan_recognition);
        scanSaving = findViewById(R.id.food_scan_saving);
        scanHeadline = findViewById(R.id.tv_food_scan_headline);
        scanReadyLabel = findViewById(R.id.tv_food_scan_ready);
        scanAnalyzingLabel = findViewById(R.id.tv_food_scan_analyzing);
        scanOverlayStatus = findViewById(R.id.tv_food_scan_overlay_status);
        sectionLoading.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> updateScanPhotoHeight());
        scanDetails.addOnLayoutChangeListener((view, left, top, right, bottom,
                oldLeft, oldTop, oldRight, oldBottom) -> updateScanPhotoHeight());
        saveProgress = findViewById(R.id.food_ai_save_progress);
        sectionError = findViewById(R.id.section_food_ai_error);
        sectionConfirm = findViewById(R.id.section_food_ai_confirm);
        tvLoading = findViewById(R.id.tv_food_ai_loading);
        tvLoadingHint = findViewById(R.id.tv_food_ai_loading_hint);
        tvError = findViewById(R.id.tv_food_ai_error);
        tvTotal = findViewById(R.id.tv_food_ai_total);
        tvMacros = findViewById(R.id.tv_food_ai_macros);
        tvBadge = findViewById(R.id.tv_food_ai_badge);
        tvHint = findViewById(R.id.tv_food_ai_hint);
        tvEmpty = findViewById(R.id.tv_food_ai_empty);
        tvVisualStatus = findViewById(R.id.tv_food_ai_visual_status);
        btnLocate = findViewById(R.id.btn_food_ai_locate);
        tvHeader = findViewById(R.id.tv_food_nosh_header);
        tvDate = findViewById(R.id.tv_food_nosh_date);
        tvEstimate = findViewById(R.id.tv_food_nosh_estimate);
        tvProteinMissing = findViewById(R.id.tv_food_nosh_protein_missing);
        tvCarb = findViewById(R.id.tv_food_nosh_carb);
        tvFat = findViewById(R.id.tv_food_nosh_fat);
        btnPhotoMode = findViewById(R.id.btn_food_nosh_photo);
        btnCutoutMode = findViewById(R.id.btn_food_nosh_cutout);
        visualControls = findViewById(R.id.food_nosh_visual_controls);
        visualStatusGroup = findViewById(R.id.food_nosh_visual_status_group);
        confirmFooter = findViewById(R.id.food_nosh_footer);
        if (getResources().getConfiguration().fontScale >= 1.4f) {
            LinearLayout dateRow = findViewById(R.id.food_nosh_date_row);
            dateRow.setOrientation(LinearLayout.VERTICAL);
            for (TextView label : new TextView[]{tvEstimate, tvBadge}) {
                LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) label.getLayoutParams();
                params.setMarginStart(0);
                params.topMargin = dp(4);
                label.setLayoutParams(params);
            }
        }
        annotationView = findViewById(R.id.food_ai_annotation);
        llCandidates = findViewById(R.id.ll_food_ai_candidates);
        llCandidateItems = findViewById(R.id.ll_food_ai_candidate_items);
        etNote = findViewById(R.id.et_food_ai_note);
        btnTypeEatOut = findViewById(R.id.btn_food_ai_type_eat_out);
        btnTypeCook = findViewById(R.id.btn_food_ai_type_cook);

        rvItems = findViewById(R.id.rv_food_ai_items);
        rvItems.setLayoutManager(new LinearLayoutManager(this));
        adapter = new FoodAiItemAdapter(items, this);
        rvItems.setAdapter(adapter);
        annotationView.setListener(new FoodAnnotationView.Listener() {
            @Override
            public void onFoodClick(String itemId) {
                focusFoodById(itemId);
            }

            @Override
            public void onManualAnchor(String itemId, float x, float y, boolean insideExistingMask) {
                applyManualAnchor(itemId, x, y, insideExistingMask);
            }
        });
        btnLocate.setOnClickListener(v -> chooseLocationItem());
        btnPhotoMode.setOnClickListener(v -> setVisualMode(false));
        btnCutoutMode.setOnClickListener(v -> setVisualMode(true));
        tvVisualStatus.setOnClickListener(v -> retryFailedImages());
        tvVisualStatus.setMinHeight(dp(48));
        setVisualMode(false);
        updateDateLabel();

        View btnBack = findViewById(R.id.btn_food_ai_back);
        View btnCamera = findViewById(R.id.btn_food_ai_camera);
        View btnGallery = findViewById(R.id.btn_food_ai_gallery);
        View btnVoice = findViewById(R.id.btn_food_ai_voice);
        View btnText = findViewById(R.id.btn_food_ai_text);
        View btnRetry = findViewById(R.id.btn_food_ai_retry);
        View btnManual = findViewById(R.id.btn_food_ai_manual);
        View btnAdd = findViewById(R.id.btn_food_ai_add);
        View btnSave = findViewById(R.id.btn_food_ai_save);
        btnBack.setOnClickListener(v -> finish());
        btnCamera.setOnClickListener(v -> requestCamera());
        btnGallery.setOnClickListener(v -> requestGallery());
        btnVoice.setOnClickListener(v -> requestVoice());
        btnText.setOnClickListener(v -> showTextDialog());
        btnRetry.setOnClickListener(v -> retryLastRequest());
        btnManual.setOnClickListener(v -> switchToManual());
        btnAdd.setOnClickListener(v -> showFoodSearchDialog(-1, ""));
        btnSave.setOnClickListener(v -> save());
        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnCamera, 25f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnGallery, 24f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnVoice, 24f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnText, 24f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnRetry, 24f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnManual, 24f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnAdd, 17f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnSave, 25f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnTypeEatOut, 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnTypeCook, 19f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnPhotoMode, 18f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(btnCutoutMode, 18f, 0xFF07C160);
        // This value is persisted explicitly only after the identity check above.
        etNote.setSaveEnabled(false);

        btnTypeEatOut.setOnClickListener(v -> selectMealType("eat_out"));
        btnTypeCook.setOnClickListener(v -> selectMealType("cook"));
        // Meal type and initial state are restored after all views and launchers are bound.
    }

    private void registerLaunchers() {
        takePictureLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> handleCameraResult(result.getResultCode()));
        pickImageLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if (result.getResultCode() == RESULT_OK && result.getData() != null) {
                        Uri uri = result.getData().getData();
                        if (uri != null) startRecognizeImage(uri);
                    }
                });
        cameraPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(), granted -> {
                    if (granted) {
                        openCamera();
                    } else {
                        Toast.makeText(this, "没有相机权限，可从相册选择图片", Toast.LENGTH_SHORT).show();
                    }
                });
        voiceLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(), result -> {
                    if (result.getResultCode() != RESULT_OK || result.getData() == null) return;
                    ArrayList<String> spoken =
                            result.getData().getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
                    if (spoken == null || spoken.isEmpty() || TextUtils.isEmpty(spoken.get(0))) {
                        Toast.makeText(this, "没听清，请再说一次或改用文字输入", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    startRecognizeText(spoken.get(0).trim());
                });
    }

    // ===== 入口与权限 =====

    private void handleCameraResult(int resultCode) {
        Uri capturedUri = cameraImageUri;
        cameraImageUri = null;
        if (resultCode != RESULT_OK) return;
        if (capturedUri == null || draftIdentityMismatch) {
            Toast.makeText(this, "拍摄结果不可用，请重新拍照", Toast.LENGTH_SHORT).show();
            return;
        }
        startRecognizeImage(capturedUri);
    }

    private void requestCamera() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED) {
            openCamera();
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA);
        }
    }

    private void requestGallery() {
        // The system picker grants read access to the selected URI; collection-wide
        // storage permission is unnecessary, including Android's limited-photo mode.
        openGallery();
    }

    private void openCamera() {
        File dir = getExternalFilesDir(Environment.DIRECTORY_PICTURES);
        if (dir == null) {
            Toast.makeText(this, "无法创建拍照文件", Toast.LENGTH_SHORT).show();
            return;
        }
        File photo = new File(dir, "meal_" + System.currentTimeMillis() + ".jpg");
        cameraImageUri = FileProvider.getUriForFile(this,
                "com.example.couplecredit.fileprovider", photo);
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        intent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (intent.resolveActivity(getPackageManager()) != null) {
            takePictureLauncher.launch(intent);
        } else {
            Toast.makeText(this, "没有找到可用的相机应用", Toast.LENGTH_SHORT).show();
        }
    }

    private void openGallery() {
        Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("image/*");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            pickImageLauncher.launch(intent);
        } catch (android.content.ActivityNotFoundException unavailable) {
            Toast.makeText(this, "没有找到可用的图片选择应用", Toast.LENGTH_SHORT).show();
        }
    }

    /**
     * 语音入口：走系统 ASR 转成文字后复用 text 通道，服务端不需要任何新接口。
     *
     * <p>用 {@link RecognizerIntent} 而不是 {@code SpeechRecognizer}：录音权限由系统识别界面
     * 自己申请，我们不必持有 RECORD_AUDIO；识别出的文本还能让用户看到再确认。
     * 精简 ROM 可能没有识别服务，此时直接落到文字输入，不留死路。
     */
    private void requestVoice() {
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        // 显式中文：跟随系统语言时，英文系统下中文菜名会被识别成拼音或别的词
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN");
        intent.putExtra(RecognizerIntent.EXTRA_PROMPT, "说说这顿饭吃了什么");
        // 用 queryIntentActivities 而不是 resolveActivity：设备上装了多个识别器且没有默认项时，
        // resolveActivity 返回 null，会把「能识别」误判成「没服务」
        List<ResolveInfo> handlers = getPackageManager().queryIntentActivities(intent, 0);
        if (handlers == null || handlers.isEmpty()) {
            Toast.makeText(this, "此设备没有语音识别服务，请改用文字输入", Toast.LENGTH_SHORT).show();
            showTextDialog();
            return;
        }
        try {
            voiceLauncher.launch(intent);
        } catch (Exception e) {
            Toast.makeText(this, "无法启动语音识别，请改用文字输入", Toast.LENGTH_SHORT).show();
        }
    }

    private void showTextDialog() {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_food_ai_search, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle).setView(view).create();
        TextView title = view.findViewById(R.id.tv_food_search_status);
        TextView btnSearch = view.findViewById(R.id.btn_food_search);
        EditText etSearch = view.findViewById(R.id.et_food_search);
        ListView listView = view.findViewById(R.id.lv_food_search);
        listView.setVisibility(View.GONE);
        title.setText("例如：两个鸡蛋一碗米饭");
        etSearch.setHint("描述这顿饭吃了什么");
        // 服务端 text 上限 200 字（超限直接 400），在这里就截断比让用户看到报错好
        etSearch.setFilters(new InputFilter[]{new InputFilter.LengthFilter(MAX_TEXT_LENGTH)});
        btnSearch.setText("识别");
        btnSearch.setOnClickListener(v -> {
            String text = etSearch.getText().toString().trim();
            if (text.isEmpty()) {
                Toast.makeText(this, "请输入食物描述", Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            startRecognizeText(text);
        });
        DialogHelper.showWide(dialog, this);
    }

    // ===== 识别 =====

    private void startRecognizeImage(Uri uri) {
        analysisInFlight = true;
        retryRequiresImage = false;
        savedErrorMessage = null;
        scanView.clearPreview();
        scanPreviewReady = false;
        setScanProgress(false, false, false);
        showState(State.LOADING);
        String note = etNote.getText().toString().trim();
        io.execute(() -> {
            // 长边 1280 / q85：肉眼看不出差别，但上传与视觉编码都明显更快
            byte[] bytes = ImageCompressor.compress(this, uri, 1280, 85);
            Bitmap preview = decodeScanPreview(bytes);
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                if (bytes == null || bytes.length == 0) {
                    analysisInFlight = false;
                    showError("图片读取失败，请重试");
                    return;
                }
                lastImageBytes = bytes;
                lastText = null;
                scanView.setPreviewBitmap(preview);
                scanPreviewReady = preview != null;
                setScanProgress(scanPreviewReady, false, true);
                FoodVisionApiClient.analyzeImage(this, bytes, note,
                        new FoodVisionApiClient.AnalyzeCallback() {
                            @Override
                            public void onSuccess(FoodVisionModels.AnalysisResult result) {
                                applyResult(result);
                            }

                            @Override
                            public void onError(ApiError error) {
                                showAnalyzeError(error);
                            }
                        });
            });
        });
    }

    /** Small local preview only; never added to saved state or uploaded separately. */
    private Bitmap decodeScanPreview(byte[] bytes) {
        if (bytes == null || bytes.length == 0) return null;
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        options.inSampleSize = 1;
        while (Math.max(options.outWidth, options.outHeight) / options.inSampleSize > 768) {
            options.inSampleSize *= 2;
        }
        options.inJustDecodeBounds = false;
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
    }

    private void startRecognizeText(String text) {
        if (text != null && text.length() > MAX_TEXT_LENGTH) {
            // 语音识别出的一大段话容易超限，回到入口态让用户改文字，而不是直接报服务端错误
            Toast.makeText(this, "描述最多 " + MAX_TEXT_LENGTH + " 字，请精简后再试", Toast.LENGTH_SHORT).show();
            analysisInFlight = false;
            showState(State.ENTRY);
            return;
        }
        analysisInFlight = true;
        retryRequiresImage = false;
        savedErrorMessage = null;
        lastText = text;
        lastImageBytes = null;
        scanView.clearPreview();
        scanPreviewReady = false;
        setScanProgress(true, true, true);
        showState(State.LOADING);
        FoodVisionApiClient.analyzeText(this, text, new FoodVisionApiClient.AnalyzeCallback() {
            @Override
            public void onSuccess(FoodVisionModels.AnalysisResult result) {
                applyResult(result);
            }

            @Override
            public void onError(ApiError error) {
                showAnalyzeError(error);
            }
        });
    }

    private void applyResult(FoodVisionModels.AnalysisResult result) {
        analysisInFlight = false;
        if (result == null) {
            showError("识别没有返回结果，请重试");
            return;
        }
        lastImageBytes = null;
        lastText = null;
        items.clear();
        if (result.items != null) {
            for (FoodVisionModels.AnalysisItem item : result.items) {
                if (item != null && !TextUtils.isEmpty(item.label())) {
                    item.ensureItemId();
                    items.add(item);
                }
            }
        }
        imageUrl = result.imageUrl;
        visualSummary = result.visual;
        selectedItemId = null;
        locatingItemId = null;
        adapter.setSelectedItemId(null);
        annotationView.setSelectedItemId(null);
        degradedResult = result.degraded;
        tvEstimate.setText(result.degraded || result.isTextFallback() ? "营养库估算" : "AI 估算");
        setVisualMode(false);
        candidates.clear();
        if (result.candidates != null) {
            for (FoodVisionModels.AnalysisItem candidate : result.candidates) {
                if (candidate != null) candidates.add(candidate.copy());
            }
        }
        renderPhoto();
        adapter.notifyDataSetChanged();
        renderCandidates(result.candidates, result.degraded);
        tvBadge.setVisibility(result.degraded ? View.VISIBLE : View.GONE);
        if (result.degraded) {
            tvHint.setText("模型暂时不可用，下面是营养库里最接近的条目，请挑选并核对份量");
        } else if (result.isTextFallback()) {
            tvHint.setText("已按营养库匹配，请核对份量");
        } else {
            tvHint.setText("点任一项可改名称与份量；份量按等比换算热量");
        }
        showState(State.CONFIRM);
        updateSummary();
    }

    private static final class VisualTarget {
        final String url;
        final FoodImageRequest target;

        VisualTarget(String url, FoodImageRequest target) {
            this.url = url;
            this.target = target;
        }
    }

    /** 原图与派生图只从当前 API 的受控 /uploads 路径加载，Bitmap 不进入草稿 Bundle。 */
    private void renderPhoto() {
        clearVisualTargets();
        annotationView.clearBitmaps();
        if (TextUtils.isEmpty(imageUrl)) {
            annotationView.setVisibility(View.GONE);
            tvVisualStatus.setVisibility(View.GONE);
            btnLocate.setVisibility(View.GONE);
            visualControls.setVisibility(View.GONE);
            visualStatusGroup.setVisibility(View.GONE);
            return;
        }
        annotationView.setVisibility(View.VISIBLE);
        tvVisualStatus.setVisibility(View.VISIBLE);
        visualControls.setVisibility(View.VISIBLE);
        visualStatusGroup.setVisibility(View.VISIBLE);
        final String requestedImage = imageUrl;
        baseImageTarget = new FoodImageRequest(Glide.with(this), Glide.with(this).asBitmap()
                .load(ApiConfigManager.getBaseUrl(this) + requestedImage).override(1024),
                (request, state, bitmap) -> {
                    if (isDestroyed() || baseImageTarget != request
                            || !TextUtils.equals(requestedImage, imageUrl)) return;
                    if (state == FoodImageRequest.State.LOADING) annotationView.setBaseBitmap(null);
                    if (state == FoodImageRequest.State.LOADED) annotationView.setBaseBitmap(bitmap);
                    if (state == FoodImageRequest.State.FAILED) annotationView.setBaseLoadFailed();
                    updateVisualStatus();
                });
        baseImageTarget.start();
        annotationView.setItems(items);
        syncVisualTargets();
    }

    private void clearVisualTargets() {
        if (baseImageTarget != null) baseImageTarget.cancel();
        baseImageTarget = null;
        for (VisualTarget entry : visualTargets.values()) entry.target.cancel();
        visualTargets.clear();
    }

    private void syncVisualTargets() {
        for (String itemId : new ArrayList<>(visualTargets.keySet())) {
            FoodVisionModels.AnalysisItem item = findItemById(itemId);
            VisualTarget target = visualTargets.get(itemId);
            if (item == null || item.visual == null || !item.visual.isReady()
                    || !isControlledCutout(item) || !TextUtils.equals(target.url, item.visual.cutoutUrl)) {
                visualTargets.remove(itemId);
                target.target.cancel();
                annotationView.removeCutout(itemId);
            }
        }
        if (TextUtils.isEmpty(imageUrl)) return;
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual == null || !item.visual.isReady() || !isControlledCutout(item)) continue;
            final String itemId = item.ensureItemId();
            final String url = item.visual.cutoutUrl;
            VisualTarget existing = visualTargets.get(itemId);
            if (existing != null && TextUtils.equals(existing.url, url)) continue;
            if (existing != null) {
                visualTargets.remove(itemId);
                existing.target.cancel();
                annotationView.removeCutout(itemId);
            }
            final String requestedImage = imageUrl;
            FoodImageRequest target = new FoodImageRequest(Glide.with(this), Glide.with(this).asBitmap()
                    .load(ApiConfigManager.getBaseUrl(this) + url).override(1024),
                    (request, state, bitmap) -> {
                    FoodVisionModels.AnalysisItem current = findItemById(itemId);
                    VisualTarget active = visualTargets.get(itemId);
                    if (isDestroyed() || active == null || active.target != request
                            || !TextUtils.equals(requestedImage, imageUrl)
                            || current == null || current.visual == null || !current.visual.isReady()
                            || !TextUtils.equals(url, current.visual.cutoutUrl)) return;
                    if (state == FoodImageRequest.State.LOADED) annotationView.setCutoutBitmap(itemId, url, bitmap);
                    updateVisualStatus();
                });
            visualTargets.put(itemId, new VisualTarget(url, target));
            target.start();
        }
    }

    private void retryFailedImages() {
        if (isDestroyed() || locatingItemId != null) return;
        syncVisualTargets();
        if (baseImageTarget != null) baseImageTarget.retryFailed();
        for (VisualTarget entry : visualTargets.values()) entry.target.retryFailed();
        adapter.retryFailedImages();
        updateVisualStatus();
    }

    @Override public void onImageLoadStateChanged() {
        if (!isDestroyed()) updateVisualStatus();
    }

    private boolean isControlledCutout(FoodVisionModels.AnalysisItem item) {
        if (item == null || item.visual == null || item.visual.cutoutUrl == null) return false;
        String url = item.visual.cutoutUrl;
        return url.matches("/uploads/mealv_[a-f0-9]{16}_[a-f0-9]{16}\\.png")
                && url.endsWith("_" + item.ensureItemId() + ".png");
    }

    private FoodVisionModels.AnalysisItem findItemById(String itemId) {
        int position = findItemPosition(itemId);
        return position < 0 ? null : items.get(position);
    }

    private int findItemPosition(String itemId) {
        if (itemId == null) return -1;
        for (int index = 0; index < items.size(); index++) {
            if (itemId.equals(items.get(index).itemId)) return index;
        }
        return -1;
    }

    private void focusFoodById(String itemId) {
        int position = findItemPosition(itemId);
        if (position < 0) return;
        selectedItemId = itemId;
        adapter.setSelectedItemId(itemId);
        annotationView.setSelectedItemId(itemId);
        rvItems.smoothScrollToPosition(position);
        onEditGrams(position);
    }

    private void chooseLocationItem() {
        if (locatingItemId != null) {
            locatingItemId = null;
            annotationView.setLocatingItemId(null);
            updateVisualStatus();
            return;
        }
        if (items.isEmpty()) {
            Toast.makeText(this, "请先添加一项食物", Toast.LENGTH_SHORT).show();
            return;
        }
        String[] names = new String[items.size()];
        for (int index = 0; index < items.size(); index++) names[index] = items.get(index).label();
        AlertDialog locateDialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle)
                .setTitle("要为哪项食物定位？")
                .setItems(names, (dialog, which) -> {
                    FoodVisionModels.AnalysisItem item = items.get(which);
                    setVisualMode(false);
                    locatingItemId = item.ensureItemId();
                    selectedItemId = locatingItemId;
                    annotationView.setLocatingItemId(locatingItemId);
                    adapter.setSelectedItemId(locatingItemId);
                    sectionConfirm.scrollTo(0, 0);
                    updateVisualStatus();
                })
                .setNegativeButton("取消", null)
                .create();
        locateDialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(locateDialog);
    }

    private void applyManualAnchor(String itemId, float x, float y, boolean insideExistingMask) {
        FoodVisionModels.AnalysisItem item = findItemById(itemId);
        if (item == null || x < 0 || x > 1 || y < 0 || y > 1) return;
        if (item.visual != null && item.visual.isReady() && insideExistingMask) {
            item.visual.anchor = new FoodVisionModels.VisualPoint(x, y);
        } else {
            // 轮廓外重新指定意味着不再相信旧 mask；明确降为人工点，不保留错误抠图。
            item.visual = FoodVisionModels.VisualInfo.manual(x, y);
        }
        selectedItemId = itemId;
        locatingItemId = null;
        annotationView.setLocatingItemId(null);
        adapter.setSelectedItemId(itemId);
        updateSummary();
        Toast.makeText(this, "已更新「" + item.label() + "」的指向位置", Toast.LENGTH_SHORT).show();
    }

    private void updateVisualStatus() {
        tvVisualStatus.setClickable(false);
        tvVisualStatus.setFocusable(false);
        tvVisualStatus.setContentDescription(null);
        if (TextUtils.isEmpty(imageUrl)) {
            tvVisualStatus.setVisibility(View.GONE);
            btnLocate.setVisibility(View.GONE);
            visualStatusGroup.setVisibility(View.GONE);
            return;
        }
        tvVisualStatus.setVisibility(View.VISIBLE);
        visualStatusGroup.setVisibility(View.VISIBLE);
        btnLocate.setVisibility(items.isEmpty() ? View.GONE : View.VISIBLE);
        if (locatingItemId != null) {
            FoodVisionModels.AnalysisItem locating = findItemById(locatingItemId);
            btnLocate.setText("取消定位");
            tvVisualStatus.setText("请点照片中「" + (locating == null ? "这项食物" : locating.label())
                    + "」的实际位置；轮廓外点击会改用人工点并移除旧轮廓");
            return;
        }
        btnLocate.setText("调整标记");
        int located = 0;
        int manual = 0;
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual != null && item.visual.hasLocation()) {
                located++;
                if ("manual".equals(item.visual.status)) manual++;
            }
        }
        int ready = 0, loading = 0, failed = 0;
        for (FoodVisionModels.AnalysisItem item : items) {
            if (item.visual == null || !item.visual.isReady() || !isControlledCutout(item)) continue;
            ready++;
            VisualTarget entry = visualTargets.get(item.ensureItemId());
            if (entry == null || entry.target.getState() == FoodImageRequest.State.LOADING) loading++;
            else if (entry.target.getState() == FoodImageRequest.State.FAILED) failed++;
        }
        String cutoutDetail = ready > 0 ? "；抠图已就绪 " + ready + " 项，已显示 "
                + annotationView.getLoadedCutoutCount() + " 项" : "";
        if (loading > 0) cutoutDetail += "，加载中 " + loading + " 项";
        if (failed > 0) cutoutDetail += "，加载失败 " + failed + " 项";
        boolean baseFailed = baseImageTarget != null
                && baseImageTarget.getState() == FoodImageRequest.State.FAILED;
        if (baseImageTarget != null && baseImageTarget.getState() == FoodImageRequest.State.LOADING) {
            cutoutDetail += "；原图加载中";
        }
        int thumbnailFailed = adapter == null ? 0 : adapter.getFailedImageCount();
        if (baseFailed) cutoutDetail += "；原图暂未加载";
        if (thumbnailFailed > 0) cutoutDetail += "；列表图片 " + thumbnailFailed + " 项待重试";
        boolean canRetry = failed > 0 || baseFailed || thumbnailFailed > 0;
        if (canRetry) cutoutDetail += "；点此重试图片";
        String status;
        if (located == 0) {
            String reason = visualSummary == null ? null : visualSummary.reason;
            if (reason == null || "NO_USABLE_LOCATION".equals(reason)) {
                for (FoodVisionModels.AnalysisItem item : items) {
                    if (item.visual != null && item.visual.reason != null) {
                        reason = item.visual.reason;
                        break;
                    }
                }
            }
            status = "未生成可靠像素标注（" + visualReasonText(reason)
                    + "）。已保留原图和列表，不影响记录；可手动定位" + cutoutDetail + "。";
        } else if (located < items.size()) {
            status = "已标记 " + located + " 项 · " + (items.size() - located)
                    + " 项待定位" + cutoutDetail;
        } else {
            status = "已标记 " + located + " 项"
                    + (manual > 0 ? "（含人工定位）" : "") + cutoutDetail;
        }
        if (located > FoodAnnotationLayout.MAX_LABELS) {
            status += "；点食物或清单可切换其他标签";
        }
        tvVisualStatus.setText(status);
        tvVisualStatus.setClickable(canRetry);
        tvVisualStatus.setFocusable(canRetry);
        tvVisualStatus.setContentDescription(status);
    }

    private void setVisualMode(boolean cutouts) {
        if (cutouts && locatingItemId != null) {
            locatingItemId = null;
            annotationView.setLocatingItemId(null);
        }
        cutoutMode = cutouts;
        annotationView.setCutoutMode(cutouts);
        btnPhotoMode.setSelected(!cutouts);
        btnCutoutMode.setSelected(cutouts);
        btnPhotoMode.setBackgroundResource(cutouts ? R.drawable.food_nosh_chip_default : R.drawable.food_nosh_chip_selected);
        btnCutoutMode.setBackgroundResource(cutouts ? R.drawable.food_nosh_chip_selected : R.drawable.food_nosh_chip_default);
        btnPhotoMode.setTextColor(ContextCompat.getColor(this, cutouts ? R.color.food_nosh_ink : android.R.color.white));
        btnCutoutMode.setTextColor(ContextCompat.getColor(this, cutouts ? android.R.color.white : R.color.food_nosh_ink));
        btnPhotoMode.setContentDescription(cutouts ? "原图" : "原图，已选中");
        btnCutoutMode.setContentDescription(cutouts ? "抠图，已选中" : "抠图");
        updateVisualStatus();
    }

    private void updateDateLabel() {
        String today = LocalDate.now().format(DATE_FORMATTER);
        tvDate.setText(TextUtils.isEmpty(selectedDate) || today.equals(selectedDate) ? "今天" : selectedDate);
    }

    private String visualReasonText(String reason) {
        if ("VISUAL_NOT_CONFIGURED".equals(reason)) return "本地抠图组件未配置";
        if ("VISUAL_TIMEOUT".equals(reason) || "VISUAL_DEADLINE_EXCEEDED".equals(reason)) return "视觉处理超时";
        if ("VISUAL_QUEUE_FULL".equals(reason)) return "抠图队列繁忙";
        if ("AMBIGUOUS_SHARED_BOX".equals(reason) || "AMBIGUOUS_MASK_OVERLAP".equals(reason)) {
            return "食物区域重叠，无法可靠区分";
        }
        if (reason == null || reason.isEmpty() || "NO_USABLE_LOCATION".equals(reason)
                || "BOX_MISSING_OR_INVALID".equals(reason)) return "模型未给出可靠位置";
        return "可选视觉处理失败";
    }

    private void renderCandidates(List<FoodVisionModels.AnalysisItem> candidates, boolean degraded) {
        llCandidateItems.removeAllViews();
        if (!degraded || candidates == null || candidates.isEmpty()) {
            llCandidates.setVisibility(View.GONE);
            return;
        }
        llCandidates.setVisibility(View.VISIBLE);
        for (FoodVisionModels.AnalysisItem candidate : candidates) {
            TextView chip = new TextView(this);
            chip.setText(candidate.label());
            chip.setTextSize(12);
            chip.setTextColor(ContextCompat.getColor(this, R.color.text_body));
            chip.setBackgroundResource(R.drawable.bg_chip_default);
            chip.setPadding(dp(12), dp(6), dp(12), dp(6));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            params.setMarginEnd(dp(8));
            chip.setLayoutParams(params);
            chip.setOnClickListener(v -> pickCandidate(candidate));
            llCandidateItems.addView(chip);
        }
    }

    /** 降级候选：替换当前第一项（没有则新增），保留候选自身的克数与营养值 */
    private void pickCandidate(FoodVisionModels.AnalysisItem candidate) {
        FoodVisionModels.AnalysisItem copy = candidate.copy();
        if (items.isEmpty()) {
            items.add(copy);
        } else {
            items.set(0, copy);
        }
        adapter.notifyDataSetChanged();
        updateSummary();
    }

    private void showAnalyzeError(ApiError error) {
        analysisInFlight = false;
        saving = false;
        retryRequiresImage = false;
        String message;
        if (error != null && error.hasCode("VISION_NOT_CONFIGURED")) {
            message = "识别服务未配置，请先手动记录";
        } else if (error != null && error.hasCode("VISION_TIMEOUT")) {
            message = "识别超时（模型忙或图片太复杂），可重试或改手动输入";
        } else if (error != null && error.hasCode("VISION_CALL_FAILED")) {
            message = "识别服务暂时不可用（模型可能未启动），可重试或改手动输入";
        } else if (error != null && error.hasCode("FILE_TOO_LARGE")) {
            message = "图片超过 5MB，请重新选择";
        } else {
            message = error == null ? "识别失败，请重试" : error.legacyMessage();
        }
        showError(message);
    }

    private void retryLastRequest() {
        if (retryRequiresImage) {
            retryRequiresImage = false;
            lastImageBytes = null;
            lastText = null;
            showState(State.ENTRY);
        } else if (lastImageBytes != null) {
            analysisInFlight = true;
            savedErrorMessage = null;
            setScanProgress(scanPreviewReady, false, true);
            showState(State.LOADING);
            FoodVisionApiClient.analyzeImage(this, lastImageBytes,
                    etNote.getText().toString().trim(), new FoodVisionApiClient.AnalyzeCallback() {
                        @Override
                        public void onSuccess(FoodVisionModels.AnalysisResult result) {
                            applyResult(result);
                        }

                        @Override
                        public void onError(ApiError error) {
                            showAnalyzeError(error);
                        }
                    });
        } else if (lastText != null) {
            startRecognizeText(lastText);
        } else {
            showState(State.ENTRY);
        }
    }

    private void switchToManual() {
        Intent data = new Intent();
        data.putExtra(EXTRA_OPEN_MANUAL, true);
        setResult(RESULT_OK, data);
        finish();
    }

    // ===== 确认页编辑 =====

    @Override
    public void onEditGrams(int position) {
        if (position < 0 || position >= items.size()) return;
        FoodVisionModels.AnalysisItem item = items.get(position);
        selectedItemId = item.ensureItemId();
        if (cutoutMode && item.visual != null && item.visual.hasLocation()
                && !annotationView.hasLoadedCutout(selectedItemId)) {
            setVisualMode(false);
        }
        annotationView.setSelectedItemId(selectedItemId);
        adapter.setSelectedItemId(selectedItemId);
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_food_ai_grams, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle).setView(view).create();
        TextView title = view.findViewById(R.id.tv_food_grams_title);
        EditText etName = view.findViewById(R.id.et_food_grams_name);
        EditText etGrams = view.findViewById(R.id.et_food_grams);
        EditText etKcal = view.findViewById(R.id.et_food_grams_kcal);
        TextView preview = view.findViewById(R.id.tv_food_grams_preview);
        title.setText(item.label());
        etName.setText(item.label());
        etName.setSelection(etName.getText().length());
        if (item.grams > 0) {
            etGrams.setText(FoodVisionModels.formatNumber(item.grams));
            etGrams.setSelection(etGrams.getText().length());
        }
        // 库外食物模型没给热量时（kcal:null）给一个手填口，否则用户只能「换」成库里别的食物
        final boolean manualKcal = item.userEnteredKcal || !item.hasKcal();
        etKcal.setVisibility(manualKcal ? View.VISIBLE : View.GONE);
        if (manualKcal && item.hasKcal()) {
            etKcal.setText(FoodVisionModels.formatNumber(item.kcal));
            etKcal.setSelection(etKcal.getText().length());
        }
        preview.setText(manualKcal
                ? (item.userEnteredKcal && item.hasKcal()
                ? previewText(item, item.grams) : MANUAL_KCAL_HINT)
                : previewText(item, item.grams));
        etGrams.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }

            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }

            @Override
            public void afterTextChanged(Editable s) {
                if (manualKcal) {
                    updateManualKcalPreview(item, preview, etKcal.getText().toString(), s.toString());
                } else {
                    preview.setText(previewText(item, parseGrams(s.toString())));
                }
            }
        });
        if (manualKcal) {
            etKcal.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
                @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
                @Override
                public void afterTextChanged(Editable s) {
                    updateManualKcalPreview(item, preview, s.toString(), etGrams.getText().toString());
                }
            });
        }
        view.findViewById(R.id.btn_food_grams_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_food_grams_confirm).setOnClickListener(v -> {
            // 名称与份量一起提交：用户多半是「这份不是鸡蛋是鸭蛋」顺带改份量，分两步弹窗反而烦
            String newName = etName.getText().toString().trim();
            if (TextUtils.isEmpty(newName)) {
                Toast.makeText(this, "名称不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            double enteredGrams = parseGrams(etGrams.getText().toString());
            double grams = Math.round(enteredGrams);
            if (!FoodVisionModels.isValidRecordGrams(grams)) {
                Toast.makeText(this, "克数需为 1–" + (int) FoodVisionModels.MAX_RECORD_GRAMS + "g", Toast.LENGTH_SHORT).show();
                return;
            }
            if (manualKcal) {
                double kcal = parseGrams(etKcal.getText().toString());
                if (!FoodVisionModels.isValidManualKcal(kcal)) {
                    Toast.makeText(this, "热量需为 0–" + (int) FoodVisionModels.MAX_RECORD_KCAL + " kcal", Toast.LENGTH_SHORT).show();
                    return;
                }
                boolean sameManualKcal = item.userEnteredKcal && item.hasKcal()
                        && Math.round(kcal) == Math.round(item.kcal);
                if (sameManualKcal) {
                    if (!item.rescale(grams)) {
                        Toast.makeText(this, "热量或克数超出可记录范围", Toast.LENGTH_SHORT).show();
                        return;
                    }
                } else if (!item.applyManualKcal(kcal, grams)) {
                    Toast.makeText(this, "热量或克数超出可记录范围", Toast.LENGTH_SHORT).show();
                    return;
                }
                item.rename(newName);
                dialog.dismiss();
                adapter.notifyDataSetChanged();
                updateSummary();
                return;
            }
            if (!item.rescale(grams)) {
                // 缺少基准克数（手动新增项）：只能按营养库重算，交回搜索流程
                dialog.dismiss();
                showFoodSearchDialog(position, newName);
                return;
            }
            item.rename(newName);
            dialog.dismiss();
            adapter.notifyDataSetChanged();
            updateSummary();
        });
        DialogHelper.showWide(dialog, this);
    }

    /** 对话框内的实时预览：只算预览，不写回 item（避免取消后脏数据） */
    private String previewText(FoodVisionModels.AnalysisItem item, double grams) {
        if (item.baseGrams <= 0 || !FoodVisionModels.isValidRecordGrams(grams)) {
            return "请输入 1–" + (int) FoodVisionModels.MAX_RECORD_GRAMS + "g";
        }
        if (item.baseKcal == null || !FoodVisionModels.isValidManualKcal(item.baseKcal)) {
            return "该项没有热量数据，可手动填写或点「换」重新选择";
        }
        FoodVisionModels.AnalysisItem previewItem = item.copy();
        if (!previewItem.rescale(grams) || previewItem.kcal == null
                || !FoodVisionModels.isValidManualKcal(previewItem.kcal)) {
            return "热量或食材克数超出可记录范围，请减少克数";
        }
        return "约 " + FoodVisionModels.nutrientText(previewItem.kcal,
                previewItem.nutritionCoverage == null ? null : previewItem.nutritionCoverage.calories, " kcal");
    }

    private void updateManualKcalPreview(FoodVisionModels.AnalysisItem item, TextView preview,
                                         String kcalText, String gramsText) {
        double kcal = parseGrams(kcalText);
        double grams = Math.round(parseGrams(gramsText));
        if (!FoodVisionModels.isValidManualKcal(kcal)) {
            preview.setText(MANUAL_KCAL_HINT);
        } else if (!FoodVisionModels.isValidRecordGrams(grams)) {
            preview.setText("请输入 1–" + (int) FoodVisionModels.MAX_RECORD_GRAMS + "g");
        } else if (item.userEnteredKcal && item.hasKcal() && Math.round(kcal) == Math.round(item.kcal)) {
            preview.setText(previewText(item, grams));
        } else {
            preview.setText("当前这份约 " + FoodVisionModels.formatNumber(Math.round(kcal))
                    + " kcal；改克数时会按比例换算");
        }
    }

    @Override
    public void onReplace(int position) {
        if (position < 0 || position >= items.size()) return;
        showFoodSearchDialog(position, items.get(position).label());
    }

    @Override
    public void onRemove(int position) {
        if (position < 0 || position >= items.size()) return;
        String removedId = items.get(position).ensureItemId();
        items.remove(position);
        if (removedId.equals(selectedItemId)) selectedItemId = null;
        if (removedId.equals(locatingItemId)) locatingItemId = null;
        annotationView.setLocatingItemId(locatingItemId);
        adapter.setSelectedItemId(selectedItemId);
        adapter.notifyDataSetChanged();
        updateSummary();
    }

    /** 搜索营养库换食物；position < 0 表示新增一项 */
    private void showFoodSearchDialog(int position, String initialQuery) {
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_food_ai_search, null);
        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle).setView(view).create();
        EditText etSearch = view.findViewById(R.id.et_food_search);
        TextView btnSearch = view.findViewById(R.id.btn_food_search);
        TextView status = view.findViewById(R.id.tv_food_search_status);
        ListView listView = view.findViewById(R.id.lv_food_search);

        final List<FoodVisionModels.NutritionOption> options = new ArrayList<>();
        final List<String> rows = new ArrayList<>();
        android.widget.ArrayAdapter<String> listAdapter =
                new android.widget.ArrayAdapter<>(this, android.R.layout.simple_list_item_2,
                        android.R.id.text1, rows) {
                    @NonNull
                    @Override
                    public View getView(int position1, View convertView, @NonNull android.view.ViewGroup parent) {
                        View row = super.getView(position1, convertView, parent);
                        TextView first = row.findViewById(android.R.id.text1);
                        TextView second = row.findViewById(android.R.id.text2);
                        FoodVisionModels.NutritionOption option = options.get(position1);
                        first.setText(option.name);
                        first.setTextColor(ContextCompat.getColor(FoodAiActivity.this, R.color.text_title));
                        first.setTextSize(14);
                        second.setText(option.subtitle());
                        second.setTextColor(ContextCompat.getColor(FoodAiActivity.this, R.color.text_muted));
                        second.setTextSize(11);
                        return row;
                    }
                };
        listView.setAdapter(listAdapter);

        Runnable search = () -> {
            String query = etSearch.getText().toString().trim();
            status.setText("搜索中…");
            FoodVisionApiClient.searchNutrition(this, query, new FoodVisionApiClient.NutritionSearchCallback() {
                @Override
                public void onSuccess(List<FoodVisionModels.NutritionOption> result) {
                    options.clear();
                    rows.clear();
                    if (result != null) options.addAll(result);
                    for (FoodVisionModels.NutritionOption option : options) {
                        rows.add(option.name + "\n" + option.subtitle());
                    }
                    listAdapter.notifyDataSetChanged();
                    status.setText(options.isEmpty()
                            ? "营养库没有匹配项，换个关键词试试（可先用 AI 识别一次，条目会自动入库）"
                            : "共 " + options.size() + " 项，点选替换");
                }

                @Override
                public void onError(ApiError error) {
                    status.setText(error == null ? "搜索失败" : error.legacyMessage());
                }
            });
        };

        btnSearch.setOnClickListener(v -> search.run());
        etSearch.setOnEditorActionListener((v, actionId, event) -> {
            search.run();
            return true;
        });
        listView.setOnItemClickListener((parent, view1, which, id) -> {
            if (which < 0 || which >= options.size()) return;
            applyNutritionOption(position, options.get(which));
            dialog.dismiss();
        });

        if (!TextUtils.isEmpty(initialQuery)) {
            etSearch.setText(initialQuery);
            etSearch.setSelection(etSearch.getText().length());
            search.run();
        } else {
            search.run();
        }
        DialogHelper.showWide(dialog, this);
    }

    private void applyNutritionOption(int position, FoodVisionModels.NutritionOption option) {
        if (option == null) return;
        if (position >= 0 && position < items.size()) {
            FoodVisionModels.AnalysisItem item = items.get(position);
            double keepGrams = item.grams > 0 ? item.grams : 100;
            item.replaceWith(option, keepGrams);
        } else {
            FoodVisionModels.AnalysisItem added = new FoodVisionModels.AnalysisItem();
            added.ensureItemId();
            added.replaceWith(option, option.gramsPerUnit != null ? option.gramsPerUnit : 100);
            items.add(added);
        }
        adapter.notifyDataSetChanged();
        updateSummary();
    }

    private void selectMealType(String type) {
        mealType = type;
        boolean eatOut = "eat_out".equals(type);
        btnTypeEatOut.setBackgroundResource(eatOut ? R.drawable.food_nosh_chip_selected : R.drawable.food_nosh_chip_default);
        btnTypeEatOut.setTextColor(ContextCompat.getColor(this, eatOut ? android.R.color.white : R.color.food_nosh_ink));
        btnTypeCook.setBackgroundResource(eatOut ? R.drawable.food_nosh_chip_default : R.drawable.food_nosh_chip_selected);
        btnTypeCook.setTextColor(ContextCompat.getColor(this, eatOut ? R.color.food_nosh_ink : android.R.color.white));
    }

    private void updateSummary() {
        FoodVisionModels.Totals totals = FoodVisionModels.AnalysisItem.sum(items);
        FoodVisionModels.NutritionCoverage coverage = totals.nutritionCoverage;
        boolean hasMacros = totals.protein != null || totals.fat != null || totals.carb != null;
        tvTotal.setText(FoodVisionModels.nutrientText(totals.calories, coverage.calories, ""));
        tvMacros.setText(FoodVisionModels.nutrientText(totals.protein, coverage.protein, " g"));
        tvCarb.setText(FoodVisionModels.nutrientText(totals.carb, coverage.carb, " g"));
        tvFat.setText(FoodVisionModels.nutrientText(totals.fat, coverage.fat, " g"));
        // Keep the legacy macros view hidden for an entirely unknown result.
        tvMacros.setVisibility(hasMacros ? View.VISIBLE : View.GONE);
        tvProteinMissing.setVisibility(hasMacros ? View.GONE : View.VISIBLE);
        boolean empty = items.isEmpty();
        tvEmpty.setVisibility(empty ? View.VISIBLE : View.GONE);
        rvItems.setVisibility(empty ? View.GONE : View.VISIBLE);
        annotationView.setItems(items);
        syncVisualTargets();
        updateVisualStatus();
    }

    // ===== 保存 =====

    private void save() {
        if (saving) return;
        if (items.isEmpty()) {
            Toast.makeText(this, "请至少保留一项食物", Toast.LENGTH_SHORT).show();
            return;
        }
        if (items.size() > 12) {
            Toast.makeText(this, "一次最多记录 12 项，请删除多余食物", Toast.LENGTH_SHORT).show();
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            FoodVisionModels.AnalysisItem item = items.get(i);
            if (item == null) continue;
            if (!FoodVisionModels.isValidRecordGrams(Math.round(item.grams))) {
                rvItems.scrollToPosition(i);
                Toast.makeText(this, "「" + item.label() + "」克数无效，请点开修改", Toast.LENGTH_SHORT).show();
                return;
            }
            if (!item.hasKcal() || !FoodVisionModels.isValidManualKcal(item.kcal)) {
                rvItems.scrollToPosition(i);
                Toast.makeText(this, "「" + item.label() + "」还没有有效热量，请点开填写", Toast.LENGTH_SHORT).show();
                return;
            }
        }
        FoodVisionModels.RecordDraft draft = new FoodVisionModels.RecordDraft();
        draft.mealType = mealType;
        draft.calorieSource = "auto";
        draft.items.addAll(items);
        draft.eatenAt = resolveEatenAt();
        draft.imageUrl = imageUrl;
        saving = true;
        showState(State.LOADING);
        tvLoading.setText("保存中…");
        tvLoadingHint.setText("正在写入今日记录");
        FoodVisionApiClient.record(this, draft, new FoodVisionApiClient.RecordCallback() {
            @Override
            public void onSuccess(int recordId, Double calories, FoodVisionModels.NutritionCoverage coverage) {
                saving = false;
                DataRefreshBus.refreshAll();
                Toast.makeText(FoodAiActivity.this,
                        "已记录 " + FoodVisionModels.nutrientText(calories,
                                coverage == null ? null : coverage.calories, " kcal"), Toast.LENGTH_SHORT).show();
                setResult(RESULT_OK);
                finish();
            }

            @Override
            public void onError(ApiError error) {
                saving = false;
                showState(State.CONFIRM);
                Toast.makeText(FoodAiActivity.this,
                        error == null ? "保存失败，请重试" : error.legacyMessage(), Toast.LENGTH_SHORT).show();
            }
        });
    }

    /** 补记历史日期时给固定时刻（12:00），记录今天则交给服务端 NOW() */
    private String resolveEatenAt() {
        String today = LocalDate.now().format(DATE_FORMATTER);
        if (TextUtils.isEmpty(selectedDate) || selectedDate.equals(today)) return null;
        return selectedDate + " 12:00:00";
    }

    // ===== 状态机 =====

    private enum State { ENTRY, LOADING, ERROR, CONFIRM }

    /** The labels reflect real input readiness and request state, never an elapsed timer. */
    private void setScanProgress(boolean prepared, boolean textInput, boolean analysisStarted) {
        scanProgress.setPrepared(prepared);
        scanReadyLabel.setText(textInput ? "描述就绪" : prepared ? "照片就绪"
                : analysisStarted ? "预览未就绪" : "准备照片");
        scanAnalyzingLabel.setText(analysisStarted ? "正在分析" : "等待分析");
        scanAnalyzingLabel.setTextColor(android.graphics.Color.parseColor(
                analysisStarted ? "#007D4D" : "#818E9C"));
        scanOverlayStatus.setText(!analysisStarted ? "正在准备照片"
                : textInput ? "正在分析食物描述" : "正在分析食物特征");
    }

    /** Prefer the design ratio, shrinking only enough to fit measured text at normal font sizes. */
    private void updateScanPhotoHeight() {
        if (sectionLoading.getVisibility() != View.VISIBLE || saving) return;
        int width = scanPhotoFrame.getWidth();
        int viewportHeight = sectionLoading.getHeight();
        int detailsHeight = scanDetails.getMeasuredHeight();
        if (width <= 0 || viewportHeight <= 0 || detailsHeight <= 0) return;
        int titleMaxWidth = Math.max(1, width - dp(49));
        if (scanHeadline.getMaxWidth() != titleMaxWidth) scanHeadline.setMaxWidth(titleMaxWidth);
        int preferred = Math.round(width * 1.355f);
        int desired = preferred;
        if (getResources().getConfiguration().fontScale < 1.3f) {
            int available = viewportHeight - detailsHeight;
            int minimum = Math.round(width * 1.2f);
            desired = Math.max(minimum, Math.min(preferred, available));
        }
        android.view.ViewGroup.LayoutParams params = scanPhotoFrame.getLayoutParams();
        if (params.height != desired) {
            params.height = desired;
            scanPhotoFrame.setLayoutParams(params);
        }
    }

    private void updateScanAnimation() {
        boolean active = screenStarted && screenState == State.LOADING && !saving;
        scanView.setScanning(active);
        scanProgress.setActive(active);
    }

    private void showState(State state) {
        boolean revealResult = screenState == State.LOADING && state == State.CONFIRM;
        screenState = state;
        sectionConfirm.animate().cancel();
        sectionConfirm.setAlpha(1f);
        sectionEntry.setVisibility(state == State.ENTRY ? View.VISIBLE : View.GONE);
        sectionLoading.setVisibility(state == State.LOADING ? View.VISIBLE : View.GONE);
        sectionError.setVisibility(state == State.ERROR ? View.VISIBLE : View.GONE);
        sectionConfirm.setVisibility(state == State.CONFIRM ? View.VISIBLE : View.GONE);
        confirmFooter.setVisibility(state == State.CONFIRM ? View.VISIBLE : View.GONE);
        findViewById(R.id.food_ai_header).setMinimumHeight(dp(state == State.LOADING ? 48 : 56));
        findViewById(R.id.food_ai_root).setBackgroundResource(
                state == State.LOADING ? android.R.color.white : R.color.food_nosh_page);
        scanRecognition.setVisibility(saving ? View.GONE : View.VISIBLE);
        scanPhotoFrame.setVisibility(saving ? View.GONE : View.VISIBLE);
        scanDetails.setVisibility(saving ? View.GONE : View.VISIBLE);
        scanSaving.setVisibility(saving ? View.VISIBLE : View.GONE);
        scanView.setVisibility(saving ? View.GONE : View.VISIBLE);
        saveProgress.setVisibility(saving ? View.VISIBLE : View.GONE);
        updateScanAnimation();
        if (state == State.ENTRY || state == State.CONFIRM) {
            scanView.clearPreview();
            scanPreviewReady = false;
        }
        if (revealResult && ValueAnimator.areAnimatorsEnabled()) {
            sectionConfirm.setAlpha(0f);
            sectionConfirm.animate().alpha(1f).setDuration(220).start();
        }
        tvHeader.setText(state == State.CONFIRM ? "这一餐" : "拍照记热量");
    }

    private void showError(String message) {
        savedErrorMessage = message;
        tvError.setText(message);
        showState(State.ERROR);
    }

    private double parseGrams(String raw) {
        try {
            return Double.parseDouble(raw.trim());
        } catch (Exception e) {
            return Double.NaN;
        }
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    @Override
    protected void onStart() {
        super.onStart();
        screenStarted = true;
        updateScanAnimation();
    }

    @Override
    protected void onStop() {
        screenStarted = false;
        updateScanAnimation();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        scanView.setScanning(false);
        scanProgress.setActive(false);
        scanView.clearPreview();
        clearVisualTargets();
        if (adapter != null) adapter.clearImages();
        io.shutdownNow();
        super.onDestroy();
    }
}
