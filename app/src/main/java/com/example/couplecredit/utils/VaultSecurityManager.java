package com.example.couplecredit.utils;

import android.app.Activity;
import android.app.Application;
import android.app.KeyguardManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.FragmentActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 账号保险箱生物识别锁与后台隐私保护统一管理器。
 *
 * <p>核心策略：
 * <ul>
 *   <li>单次解锁会话：在账号保险箱内跳转详情/新增/编辑不重复弹窗，退出保险箱或 App 切入后台后立即自动上锁；</li>
 *   <li>生物识别 + 锁屏凭据兜底：API 30+ 使用 {@code BIOMETRIC_WEAK | DEVICE_CREDENTIAL}，API 26-29
 *       自动兼容 {@code setDeviceCredentialAllowed(true)}；若设备未录入任何锁屏保护，则温和放行并提示，避免死锁；</li>
 *   <li>后台隐私模糊/防泄露：在 API 33+ 为所有 Activity 配置 {@code setRecentsScreenshotEnabled(false)}，
 *       屏蔽多任务预览缩略图泄露，同时不影响用户在前台手动截屏（保险箱页面依然强制保留 {@code FLAG_SECURE}）。</li>
 * </ul>
 */
public final class VaultSecurityManager {

    private static final String PREFS_NAME = "couplecredit_privacy_prefs";
    private static final String KEY_VAULT_LOCK_ENABLED = "vault_biometric_lock_enabled";
    private static final String KEY_PRIVACY_BLUR_ENABLED = "background_privacy_blur_enabled";
    private static final int RIPPLE_INDIGO = 0xFF4F5FD5;
    private static final int TAG_OVERLAY_VIEW_ID = 0x7F0B5A17;

    private static final AtomicBoolean installed = new AtomicBoolean(false);
    private static volatile boolean vaultUnlocked = false;
    private static volatile boolean authPromptInProgress = false;
    private static int startedActivityCount = 0;

    public interface AuthCallback {
        void onUnlocked();

        void onCancelled();

        void onError(@NonNull String message);

        /** 设备未开启生物识别且未设置系统锁屏密码时回调。 */
        void onUnavailable();
    }

    private VaultSecurityManager() {
    }

    /** 在 {@link Application#onCreate()} 中安装进程级前后台生命周期监听与多任务隐私保护。 */
    public static void install(@NonNull Application application) {
        if (!installed.compareAndSet(false, true)) {
            return;
        }
        application.registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityCreated(@NonNull Activity activity, @Nullable Bundle savedInstanceState) {
                applyRecentsPrivacy(activity);
            }

            @Override
            public void onActivityStarted(@NonNull Activity activity) {
                if (!activity.isChangingConfigurations()) {
                    startedActivityCount++;
                }
            }

            @Override
            public void onActivityResumed(@NonNull Activity activity) {
                applyRecentsPrivacy(activity);
            }

            @Override
            public void onActivityPaused(@NonNull Activity activity) {
            }

            @Override
            public void onActivityStopped(@NonNull Activity activity) {
                if (!activity.isChangingConfigurations()) {
                    startedActivityCount = Math.max(0, startedActivityCount - 1);
                    if (startedActivityCount == 0 && !authPromptInProgress) {
                        lockVault();
                    }
                }
            }

            @Override
            public void onActivitySaveInstanceState(@NonNull Activity activity, @NonNull Bundle outState) {
            }

            @Override
            public void onActivityDestroyed(@NonNull Activity activity) {
            }
        });
    }

    private static SharedPreferences prefs(@NonNull Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    /** 账号保险箱生物识别锁是否开启（默认开启）。 */
    public static boolean isVaultLockEnabled(@NonNull Context context) {
        return prefs(context).getBoolean(KEY_VAULT_LOCK_ENABLED, true);
    }

    public static void setVaultLockEnabled(@NonNull Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_VAULT_LOCK_ENABLED, enabled).apply();
        if (enabled) {
            lockVault();
        }
    }

    /** 后台多任务隐私保护是否开启（默认开启）。 */
    public static boolean isPrivacyBlurEnabled(@NonNull Context context) {
        return prefs(context).getBoolean(KEY_PRIVACY_BLUR_ENABLED, true);
    }

    public static void setPrivacyBlurEnabled(@NonNull Context context, boolean enabled) {
        prefs(context).edit().putBoolean(KEY_PRIVACY_BLUR_ENABLED, enabled).apply();
    }

    /**
     * 在 Android 13+ (API 33+) 应用多任务缩略图屏蔽（不干扰非保险箱页面的前台手动截屏）。
     */
    public static void applyRecentsPrivacy(@NonNull Activity activity) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                boolean hideRecents = isPrivacyBlurEnabled(activity);
                activity.setRecentsScreenshotEnabled(!hideRecents);
            } catch (Throwable ignored) {
            }
        }
    }

    /** 当前保险箱是否处于已解锁（或用户已关闭锁）状态。 */
    public static boolean isVaultUnlocked(@NonNull Context context) {
        return !isVaultLockEnabled(context) || vaultUnlocked;
    }

    public static void markVaultUnlocked() {
        vaultUnlocked = true;
    }

    public static void lockVault() {
        vaultUnlocked = false;
    }

    /** 检查设备是否支持生物识别或系统锁屏凭据。 */
    public static boolean canAuthenticate(@NonNull Context context) {
        BiometricManager bm = BiometricManager.from(context);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            int status = bm.canAuthenticate(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
                            | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
            return status == BiometricManager.BIOMETRIC_SUCCESS;
        }
        int bioStatus = bm.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK);
        if (bioStatus == BiometricManager.BIOMETRIC_SUCCESS) {
            return true;
        }
        KeyguardManager km = (KeyguardManager) context.getSystemService(Context.KEYGUARD_SERVICE);
        return km != null && km.isDeviceSecure();
    }

    /** 调起系统生物识别 / 锁屏密码验证框。 */
    public static void authenticate(
            @NonNull FragmentActivity activity,
            @NonNull String title,
            @NonNull String subtitle,
            @NonNull AuthCallback callback) {
        if (activity.isFinishing() || activity.isDestroyed()) {
            return;
        }
        if (!canAuthenticate(activity)) {
            markVaultUnlocked();
            callback.onUnavailable();
            return;
        }

        BiometricPrompt.PromptInfo.Builder builder = new BiometricPrompt.PromptInfo.Builder()
                .setTitle(title)
                .setSubtitle(subtitle)
                .setConfirmationRequired(false);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(
                    BiometricManager.Authenticators.BIOMETRIC_WEAK
                            | BiometricManager.Authenticators.DEVICE_CREDENTIAL);
        } else {
            //noinspection deprecation
            builder.setDeviceCredentialAllowed(true);
        }

        BiometricPrompt.PromptInfo promptInfo = builder.build();
        BiometricPrompt prompt = new BiometricPrompt(
                activity,
                ContextCompat.getMainExecutor(activity),
                new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                        super.onAuthenticationSucceeded(result);
                        authPromptInProgress = false;
                        markVaultUnlocked();
                        callback.onUnlocked();
                    }

                    @Override
                    public void onAuthenticationError(int errorCode, @NonNull CharSequence errString) {
                        super.onAuthenticationError(errorCode, errString);
                        authPromptInProgress = false;
                        if (errorCode == BiometricPrompt.ERROR_USER_CANCELED
                                || errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                                || errorCode == BiometricPrompt.ERROR_CANCELED) {
                            callback.onCancelled();
                        } else if (errorCode == BiometricPrompt.ERROR_NO_BIOMETRICS
                                || errorCode == BiometricPrompt.ERROR_NO_DEVICE_CREDENTIAL
                                || errorCode == BiometricPrompt.ERROR_HW_NOT_PRESENT) {
                            markVaultUnlocked();
                            callback.onUnavailable();
                        } else {
                            callback.onError(errString != null && errString.length() > 0
                                    ? errString.toString()
                                    : "身份验证未通过，请重试");
                        }
                    }

                    @Override
                    public void onAuthenticationFailed() {
                        super.onAuthenticationFailed();
                    }
                });

        authPromptInProgress = true;
        try {
            prompt.authenticate(promptInfo);
        } catch (Throwable t) {
            authPromptInProgress = false;
            callback.onError("无法调起生物识别验证，请稍后重试");
        }
    }

    /**
     * 为保险箱子页面（账号详情 / 新增 / 编辑）提供从后台返回时的全屏柔瓷锁定遮罩。
     * 已解锁时若存在旧遮罩则自动移除；未解锁时立即覆盖页面内容并调起验证。
     */
    public static void ensureSubScreenUnlocked(
            @NonNull FragmentActivity activity,
            @Nullable Runnable onUnlocked,
            @Nullable Runnable onCancel) {
        ViewGroup content = activity.findViewById(android.R.id.content);
        if (content == null) {
            return;
        }
        View existing = content.findViewById(TAG_OVERLAY_VIEW_ID);
        if (isVaultUnlocked(activity)) {
            if (existing != null) {
                content.removeView(existing);
            }
            if (onUnlocked != null) {
                onUnlocked.run();
            }
            return;
        }
        if (existing != null) {
            return;
        }

        float density = activity.getResources().getDisplayMetrics().density;
        int dp16 = Math.round(16 * density);
        int dp20 = Math.round(20 * density);
        int dp24 = Math.round(24 * density);

        FrameLayout overlay = new FrameLayout(activity);
        overlay.setId(TAG_OVERLAY_VIEW_ID);
        overlay.setBackgroundColor(ContextCompat.getColor(activity, R.color.bg_page));
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setElevation(24f * density);
        SystemBarUtils.apply(activity, overlay, true);

        // Top back button
        ImageButton btnBack = new ImageButton(activity);
        btnBack.setBackgroundResource(R.drawable.bg_period_circle_btn);
        btnBack.setImageResource(R.drawable.ic_arrow_back);
        btnBack.setColorFilter(ContextCompat.getColor(activity, R.color.text_title));
        btnBack.setContentDescription("返回");
        int dp38 = Math.round(38 * density);
        int dp9 = Math.round(9 * density);
        btnBack.setPadding(dp9, dp9, dp9, dp9);
        FrameLayout.LayoutParams backLp = new FrameLayout.LayoutParams(dp38, dp38);
        backLp.gravity = Gravity.TOP | Gravity.START;
        backLp.setMargins(dp16, Math.round(10 * density), 0, 0);
        btnBack.setLayoutParams(backLp);
        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, RIPPLE_INDIGO);
        btnBack.setOnClickListener(v -> {
            if (onCancel != null) {
                onCancel.run();
            } else {
                activity.finish();
            }
        });
        overlay.addView(btnBack);

        // Centered Porcelain Indigo Card
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackgroundResource(R.drawable.bg_vault_hero_card);
        card.setElevation(4f * density);
        card.setPadding(dp24, Math.round(28 * density), dp24, dp24);
        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cardLp.gravity = Gravity.CENTER;
        cardLp.setMargins(dp24, 0, dp24, 0);
        card.setLayoutParams(cardLp);

        FrameLayout medallion = new FrameLayout(activity);
        medallion.setBackgroundResource(R.drawable.bg_vault_pill_soft_indigo);
        int dp64 = Math.round(64 * density);
        LinearLayout.LayoutParams medLp = new LinearLayout.LayoutParams(dp64, dp64);
        medallion.setLayoutParams(medLp);
        ImageView icon = new ImageView(activity);
        icon.setImageResource(R.drawable.ic_vault_lock);
        icon.setColorFilter(ContextCompat.getColor(activity, R.color.vault_indigo_deep));
        int dp28 = Math.round(28 * density);
        FrameLayout.LayoutParams iconLp = new FrameLayout.LayoutParams(dp28, dp28);
        iconLp.gravity = Gravity.CENTER;
        icon.setLayoutParams(iconLp);
        medallion.addView(icon);
        card.addView(medallion);

        TextView tvTitle = new TextView(activity);
        tvTitle.setText("账号保险箱已锁定");
        tvTitle.setTextColor(ContextCompat.getColor(activity, R.color.text_title));
        tvTitle.setTextSize(19f);
        tvTitle.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleLp.topMargin = dp16;
        tvTitle.setLayoutParams(titleLp);
        card.addView(tvTitle);

        TextView tvSub = new TextView(activity);
        tvSub.setText("切回后台已自动保护敏感凭据，请重新验证身份");
        tvSub.setTextColor(ContextCompat.getColor(activity, R.color.text_muted));
        tvSub.setTextSize(13f);
        tvSub.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subLp.topMargin = Math.round(6 * density);
        tvSub.setLayoutParams(subLp);
        card.addView(tvSub);

        TextView tvStatus = new TextView(activity);
        tvStatus.setTextColor(ContextCompat.getColor(activity, R.color.vault_indigo_deep));
        tvStatus.setTextSize(12f);
        tvStatus.setGravity(Gravity.CENTER);
        tvStatus.setVisibility(View.GONE);
        LinearLayout.LayoutParams statusLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusLp.topMargin = Math.round(10 * density);
        tvStatus.setLayoutParams(statusLp);
        card.addView(tvStatus);

        TextView btnUnlock = new TextView(activity);
        btnUnlock.setText("验证指纹 / 锁屏密码解锁");
        btnUnlock.setTextColor(Color.WHITE);
        btnUnlock.setTextSize(15f);
        btnUnlock.setTypeface(null, Typeface.BOLD);
        btnUnlock.setGravity(Gravity.CENTER);
        btnUnlock.setBackgroundResource(R.drawable.bg_vault_unlock_btn);
        btnUnlock.setPadding(dp20, Math.round(13 * density), dp20, Math.round(13 * density));
        LinearLayout.LayoutParams btnLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        btnLp.topMargin = dp20;
        btnUnlock.setLayoutParams(btnLp);
        LiquidWaterRippleDrawable.attachTapRipple(btnUnlock, 999f, Color.WHITE);
        card.addView(btnUnlock);

        overlay.addView(card);
        content.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Runnable triggerAuth = () -> authenticate(
                activity,
                "解锁账号保险箱",
                "验证指纹、面容或锁屏密码以继续查看",
                new AuthCallback() {
                    @Override
                    public void onUnlocked() {
                        dismissOverlay(content, overlay, onUnlocked);
                    }

                    @Override
                    public void onCancelled() {
                        tvStatus.setText("验证已取消，点击下方按钮重试或返回");
                        tvStatus.setVisibility(View.VISIBLE);
                    }

                    @Override
                    public void onError(@NonNull String message) {
                        tvStatus.setText(message);
                        tvStatus.setVisibility(View.VISIBLE);
                    }

                    @Override
                    public void onUnavailable() {
                        dismissOverlay(content, overlay, onUnlocked);
                    }
                });

        btnUnlock.setOnClickListener(v -> {
            tvStatus.setVisibility(View.GONE);
            triggerAuth.run();
        });
        overlay.post(triggerAuth);
    }

    private static void dismissOverlay(
            @NonNull ViewGroup content,
            @NonNull View overlay,
            @Nullable Runnable onUnlocked) {
        overlay.animate()
                .alpha(0f)
                .setDuration(160)
                .withEndAction(() -> {
                    content.removeView(overlay);
                    if (onUnlocked != null) {
                        onUnlocked.run();
                    }
                })
                .start();
    }
}
