package com.example.couplecredit.activity;

import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.Context;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import android.provider.MediaStore;
import android.content.pm.PackageManager;
import android.os.Build;
import androidx.core.content.ContextCompat;
import androidx.core.app.ActivityCompat;
import android.Manifest;
import android.app.Activity;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.bumptech.glide.Glide;
import com.bumptech.glide.load.resource.bitmap.CircleCrop;
import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.api.AvatarUploadApi;
import com.example.couplecredit.utils.NicknameCache;
import com.example.couplecredit.utils.NotificationHelper;
import com.example.couplecredit.utils.DialogHelper;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.utils.AvatarCacheManager;
import com.example.couplecredit.utils.AvatarUpdateManager;
import com.example.couplecredit.utils.ThemeManager;
import com.example.couplecredit.utils.VaultSecurityManager;
import com.example.couplecredit.widget.liquid.LiquidSegmentedControl;
import com.example.couplecredit.widget.liquid.LiquidToggle;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.config.DatabaseConfig;
import com.example.couplecredit.activity.LoginActivity;

public class UserSettingsActivity extends AppCompatActivity {

    // UI组件声明
    private TextView tvUserInfo;           // 用户信息显示
    private LinearLayout llCoupleBinding;  // 情侣绑定选项
    private LinearLayout llChangeNickname; // 修改昵称选项
    private LinearLayout llChangeProfile;  // 修改头像选项
    private LinearLayout llChangePassword; // 修改密码选项
    private LinearLayout llServerSettings; // 服务器设置选项
    private LinearLayout llAutoBilling;   // 自动记账入口
    private LinearLayout llNutritionReview; // 营养库审核（管理员）
    private TextView tvServerUrl;          // 服务器地址显示
    private LinearLayout llSignOut;        // 退出登录选项
    private LinearLayout llLogout;         // 注销用户选项
    private LinearLayout llCoupleInfo, llUnbindCouple;
    private TextView tvCoupleInfo, tvCoupleHint;
    private TextView tvAvatarStatus;
    private ImageView ivUserAvatar, ivCoupleAvatar;
    private LiquidToggle switchVaultBiometricLock;
    private LiquidToggle switchPrivacyBlur;
    private LiquidToggle switchSmartReminders;
    private LiquidSegmentedControl segmentedThemeMode;
    private TextView tvThemeModeStatus;
    private boolean syncingSecurityToggles = false;

    // 用户信息
    private String username;
    private String userId;

    // 内容安全 scene：1=资料（服务端 SCENE.PROFILE，覆盖用户名/昵称）
    private static final int CONTENT_SCENE_PROFILE = 1;

    // 权限和图片选择相关常量
    private static final int REQUEST_PERMISSION_READ_EXTERNAL_STORAGE = 1001;
    private static final int REQUEST_IMAGE_PICK = 1002;
    // 使用统一的常量配置

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_user_settings);

        // 优先从Intent获取用户信息，否则从UserInfoManager获取
        Intent intent = getIntent();
        username = intent.getStringExtra("username");
        userId = intent.getStringExtra("id");
        
        // 如果Intent中没有用户信息，从UserInfoManager获取
        if (username == null || userId == null) {
            username = UserInfoManager.getCurrentUsername(this);
            int userIdInt = UserInfoManager.getCurrentUserId(this);
            if (userIdInt != -1) {
                userId = String.valueOf(userIdInt);
            }
        }
        
        // 检查用户是否已登录，如果未登录则直接返回登录页面
        if (username == null || userId == null || !UserInfoManager.isUserLoggedIn(this)) {
            Toast.makeText(this, "请先登录", Toast.LENGTH_SHORT).show();
            Intent loginIntent = new Intent(this, LoginActivity.class);
            startActivity(loginIntent);
            finish();
            return;
        }
        
        // 初始化UI组件
        initViews();
        
        // 设置点击事件
        setupListeners();
        
        // 更新用户信息显示
        updateUserInfo();

        // 更新服务器地址显示
        updateServerUrlDisplay();

        // 加载情侣信息
        loadCoupleInfo();

        // 加载保存的头像
        loadSavedAvatar();

        // 加载头像审核状态
        loadAvatarSecurityStatus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        loadCoupleInfo();
    }

    /**
     * 初始化UI组件
     */
    private void initViews() {
        tvUserInfo = findViewById(R.id.tv_user_info);
        ivUserAvatar = findViewById(R.id.iv_user_avatar);
        tvCoupleHint = findViewById(R.id.tv_couple_hint);
        llCoupleInfo = findViewById(R.id.ll_couple_info);
        tvCoupleInfo = findViewById(R.id.tv_couple_info);
        tvAvatarStatus = findViewById(R.id.tv_avatar_status);
        ivCoupleAvatar = findViewById(R.id.iv_couple_avatar);
        llUnbindCouple = findViewById(R.id.ll_unbind_couple);
        llCoupleBinding = findViewById(R.id.ll_couple_binding);
        llChangeNickname = findViewById(R.id.ll_change_nickname);
        llChangeProfile = findViewById(R.id.ll_change_profile);
        llChangePassword = findViewById(R.id.ll_change_password);
        llServerSettings = findViewById(R.id.ll_server_settings);
        llAutoBilling = findViewById(R.id.ll_auto_billing);
        llNutritionReview = findViewById(R.id.ll_nutrition_review);
        tvServerUrl = findViewById(R.id.tv_server_url);
        llSignOut = findViewById(R.id.ll_sign_out);
        llLogout = findViewById(R.id.ll_logout);
        switchVaultBiometricLock = findViewById(R.id.switch_vault_biometric_lock);
        switchPrivacyBlur = findViewById(R.id.switch_privacy_blur);
        switchSmartReminders = findViewById(R.id.switch_smart_reminders);
        segmentedThemeMode = findViewById(R.id.segmented_theme_mode);
        tvThemeModeStatus = findViewById(R.id.tv_theme_mode_status);

        if (segmentedThemeMode != null) {
            segmentedThemeMode.setSegments("跟随系统", "柔瓷暖白", "暗夜玻璃");
            String currentMode = ThemeManager.getThemeMode(this);
            segmentedThemeMode.setSelectedIndex(ThemeManager.indexForMode(currentMode), false);
            if (tvThemeModeStatus != null) {
                tvThemeModeStatus.setText(ThemeManager.displayName(currentMode));
            }
        }

        syncingSecurityToggles = true;
        if (switchVaultBiometricLock != null) {
            switchVaultBiometricLock.setChecked(VaultSecurityManager.isVaultLockEnabled(this));
        }
        if (switchPrivacyBlur != null) {
            switchPrivacyBlur.setChecked(VaultSecurityManager.isPrivacyBlurEnabled(this));
        }
        if (switchSmartReminders != null) {
            switchSmartReminders.setChecked(com.example.couplecredit.utils.SmartReminderScheduler.isEnabled(this));
        }
        syncingSecurityToggles = false;
    }

    /**
     * 设置点击事件监听器
     */
    private void setupListeners() {
        // 情侣绑定点击事件
        llCoupleBinding.setOnClickListener(v -> {
            Intent intent = new Intent(UserSettingsActivity.this, CoupleBindingActivity.class);
            intent.putExtra("username", username);
            intent.putExtra("id", userId);
            startActivity(intent);
        });
        
        // 修改昵称点击事件
        llChangeNickname.setOnClickListener(v -> showChangeNicknameDialog());
        
        // 修改头像点击事件
        llChangeProfile.setOnClickListener(v -> openImagePicker());
        
        // 修改密码点击事件
        llChangePassword.setOnClickListener(v -> {
            Intent intent = new Intent(UserSettingsActivity.this, ChangePasswordActivity.class);
            intent.putExtra("username", username);
            startActivity(intent);
        });

        // 外观与主题切换（跟随系统 / 柔瓷暖白 / 暗夜玻璃）
        if (segmentedThemeMode != null) {
            segmentedThemeMode.setOnSegmentSelectedListener((index, title) -> {
                String nextMode = ThemeManager.modeForIndex(index);
                String currentMode = ThemeManager.getThemeMode(UserSettingsActivity.this);
                if (tvThemeModeStatus != null) {
                    tvThemeModeStatus.setText(ThemeManager.displayName(nextMode));
                }
                if (!nextMode.equals(currentMode)) {
                    ThemeManager.setThemeMode(UserSettingsActivity.this, nextMode);
                }
            });
        }

        // 隐私与安全开关
        if (switchVaultBiometricLock != null) {
            switchVaultBiometricLock.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (syncingSecurityToggles) return;
                if (isChecked) {
                    VaultSecurityManager.setVaultLockEnabled(UserSettingsActivity.this, true);
                    Toast.makeText(UserSettingsActivity.this, "已开启账号保险箱生物识别锁", Toast.LENGTH_SHORT).show();
                } else {
                    // 关闭保险箱生物识别锁前需验证身份，防止他人临时拿起手机关闭保护
                    VaultSecurityManager.authenticate(
                            UserSettingsActivity.this,
                            "关闭保险箱生物识别锁",
                            "验证指纹、面容或锁屏密码以确认关闭保护",
                            new VaultSecurityManager.AuthCallback() {
                                @Override
                                public void onUnlocked() {
                                    VaultSecurityManager.setVaultLockEnabled(UserSettingsActivity.this, false);
                                    Toast.makeText(UserSettingsActivity.this, "已关闭账号保险箱生物识别锁", Toast.LENGTH_SHORT).show();
                                }

                                @Override
                                public void onCancelled() {
                                    revertVaultLockToggle();
                                }

                                @Override
                                public void onError(@NonNull String message) {
                                    revertVaultLockToggle();
                                    Toast.makeText(UserSettingsActivity.this, message, Toast.LENGTH_SHORT).show();
                                }

                                @Override
                                public void onUnavailable() {
                                    VaultSecurityManager.setVaultLockEnabled(UserSettingsActivity.this, false);
                                }
                            });
                }
            });
        }
        if (switchPrivacyBlur != null) {
            switchPrivacyBlur.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (syncingSecurityToggles) return;
                VaultSecurityManager.setPrivacyBlurEnabled(UserSettingsActivity.this, isChecked);
                VaultSecurityManager.applyRecentsPrivacy(UserSettingsActivity.this);
                Toast.makeText(UserSettingsActivity.this,
                        isChecked ? "已开启后台多任务隐私保护" : "已关闭后台多任务隐私保护",
                        Toast.LENGTH_SHORT).show();
            });
        }
        if (switchSmartReminders != null) {
            switchSmartReminders.setOnCheckedChangeListener((buttonView, isChecked) -> {
                if (syncingSecurityToggles) return;
                if (isChecked && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                        && ContextCompat.checkSelfPermission(UserSettingsActivity.this, Manifest.permission.POST_NOTIFICATIONS)
                        != PackageManager.PERMISSION_GRANTED) {
                    ActivityCompat.requestPermissions(UserSettingsActivity.this,
                            new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2048);
                }
                com.example.couplecredit.utils.SmartReminderScheduler.setEnabled(UserSettingsActivity.this, isChecked);
                if (isChecked) {
                    int uid = UserInfoManager.getCurrentUserId(UserSettingsActivity.this);
                    if (uid > 0) {
                        AuthApiClient.getPeriodRecords(UserSettingsActivity.this, uid, new AuthApiClient.PeriodListCallback() {
                            @Override
                            public void onSuccess(AuthApiModels.PeriodListResponse response) {
                                if (response != null && response.data != null) {
                                    com.example.couplecredit.utils.SmartReminderScheduler.syncPeriod(
                                            UserSettingsActivity.this,
                                            response.data.predictedNextStart,
                                            response.data.partnerPredictedNextStart);
                                }
                            }
                            @Override public void onError(String message) {}
                        });
                        AuthApiClient.queryInventory(UserSettingsActivity.this, uid, new AuthApiClient.InventoryListCallback() {
                            @Override
                            public void onSuccess(AuthApiModels.InventoryListResponse response) {
                                if (response != null && response.data != null) {
                                    com.example.couplecredit.utils.SmartReminderScheduler.syncInventory(
                                            UserSettingsActivity.this, response.data.items);
                                }
                            }
                            @Override public void onError(String message) {}
                        });
                    }
                    Toast.makeText(UserSettingsActivity.this, "已开启智能提醒（经期前2天含伴侣、物资临期前3天）", Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(UserSettingsActivity.this, "已关闭智能本地提醒", Toast.LENGTH_SHORT).show();
                }
            });
        }

        // 服务器设置点击事件
        llServerSettings.setOnClickListener(v -> showServerSettingsDialog());

        // 自动记账入口
        llAutoBilling.setOnClickListener(v ->
                startActivity(new Intent(UserSettingsActivity.this, AutoBillSettingsActivity.class)));

        // 营养库审核：权限在服务端判定，非管理员进去会看到明确的 403 提示
        llNutritionReview.setOnClickListener(v ->
                startActivity(new Intent(UserSettingsActivity.this, NutritionReviewActivity.class)));

        // 退出登录点击事件
        llSignOut.setOnClickListener(v -> showSignOutDialog());
        
        // 解绑情侣关系点击事件
        llUnbindCouple.setOnClickListener(v -> showUnbindDialog());
        
        // 注销用户点击事件
        llLogout.setOnClickListener(v -> {
            showLogoutDialog();
        });
    }
    
    /**
     * 打开图片选择器
     */
    private void openImagePicker() {
        // 检查权限
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13及以上使用新的媒体权限
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_MEDIA_IMAGES) 
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, 
                        new String[]{Manifest.permission.READ_MEDIA_IMAGES}, 
                        REQUEST_PERMISSION_READ_EXTERNAL_STORAGE);
                return;
            }
        } else {
            // Android 12及以下使用传统权限
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_EXTERNAL_STORAGE) 
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this, 
                        new String[]{Manifest.permission.READ_EXTERNAL_STORAGE}, 
                        REQUEST_PERMISSION_READ_EXTERNAL_STORAGE);
                return;
            }
        }
        
        // 权限已授予，打开图片选择器
        launchImagePicker();
    }
    
    /**
     * 启动图片选择器
     */
    private void launchImagePicker() {
        Intent intent = new Intent(Intent.ACTION_PICK, MediaStore.Images.Media.EXTERNAL_CONTENT_URI);
        intent.setType("image/*");
        
        // 检查是否有应用可以处理这个Intent
        if (intent.resolveActivity(getPackageManager()) != null) {
            startActivityForResult(intent, REQUEST_IMAGE_PICK);
        } else {
            Toast.makeText(this, "没有找到可用的图片选择应用", Toast.LENGTH_SHORT).show();
        }
    }
    
    /**
     * 处理权限请求结果
     */
    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        
        if (requestCode == REQUEST_PERMISSION_READ_EXTERNAL_STORAGE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                // 权限被授予，打开图片选择器
                launchImagePicker();
            } else {
                // 权限被拒绝
                Toast.makeText(this, "需要存储权限才能选择头像", Toast.LENGTH_SHORT).show();
            }
        }
    }
    
    /**
     * 处理Activity结果
     */
    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        
        if (requestCode == REQUEST_IMAGE_PICK && resultCode == Activity.RESULT_OK && data != null) {
            Uri selectedImageUri = data.getData();
            if (selectedImageUri != null) {
                uploadAvatarToServer(selectedImageUri);
            }
        }
    }
    
    /**
     * 保存头像URI到SharedPreferences
     * @param uri 图片URI
     */
    private void saveAvatarUri(Uri uri) {
        if (userId != null) {
            SharedPreferences prefs = getSharedPreferences("user_avatars", Context.MODE_PRIVATE);
            prefs.edit().putString(DatabaseConfig.PREF_AVATAR_URI + userId, uri.toString()).apply();
        }
    }
    
    /**
     * 加载保存的头像
     */
    private void loadSavedAvatar() {
        if (userId != null) {
            try {
                int userIdInt = Integer.parseInt(userId);
                SharedPreferences prefs = getSharedPreferences("user_avatars", Context.MODE_PRIVATE);
                String savedUriString = prefs.getString(DatabaseConfig.PREF_AVATAR_URI + userId, null);
                AvatarCacheManager.getInstance(this).loadAvatar(this, ivUserAvatar, userIdInt, savedUriString);
            } catch (Exception e) {
                ivUserAvatar.setImageResource(R.drawable.ic_default_avatar);
            }
        }
    }
    
    /**
     * 更新用户信息显示
     */
    private void updateUserInfo() {
        if (username != null && userId != null) {
            // 通过 HTTP API 获取用户昵称，如果有昵称则显示昵称，否则显示用户名
            int userIdInt = Integer.parseInt(userId);
            AuthApiClient.getUserProfile(this, userIdInt, new AuthApiClient.ProfileCallback() {
                @Override
                public void onSuccess(AuthApiModels.UserProfileData profile) {
                    runOnUiThread(() -> {
                        String nickname = profile.nickname;
                        String displayName = (nickname != null && !nickname.trim().isEmpty()) ? nickname : username;
                        String userInfoText = displayName + "\nID: " + userId;
                        tvUserInfo.setText(userInfoText);
                    });
                }

                @Override
                public void onError(String message) {
                    runOnUiThread(() -> {
                        // 查询昵称失败，使用用户名显示
                        String userInfoText = "用户名: " + username + "\nID: " + userId;
                        tvUserInfo.setText(userInfoText);
                    });
                }
            });
        }
    }
    
    /**
     * 加载情侣信息
     */
    private void loadCoupleInfo() {
        int userIdInt = Integer.parseInt(userId);
        AuthApiClient.queryCoupleInfo(this, userIdInt, new AuthApiClient.CoupleInfoCallback() {
            @Override
            public void onCoupleFound(int partnerId, String partnerName, String partnerNickname, String partnerAvatarUrl, int relationshipId) {
                runOnUiThread(() -> {
                    String displayName = (partnerNickname != null && !partnerNickname.trim().isEmpty()) ? partnerNickname : partnerName;
                    tvCoupleInfo.setText(displayName);
                    tvCoupleHint.setVisibility(View.VISIBLE);
                    llCoupleInfo.setVisibility(View.VISIBLE);
                    llUnbindCouple.setVisibility(View.VISIBLE);
                    llCoupleBinding.setVisibility(View.GONE);
                });
            }

            @Override
            public void onNoCoupleFound() {
                runOnUiThread(() -> {
                    tvCoupleHint.setVisibility(View.GONE);
                    llCoupleInfo.setVisibility(View.GONE);
                    llUnbindCouple.setVisibility(View.GONE);
                    llCoupleBinding.setVisibility(View.VISIBLE);
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    tvCoupleHint.setVisibility(View.GONE);
                    llCoupleInfo.setVisibility(View.GONE);
                    llUnbindCouple.setVisibility(View.GONE);
                    llCoupleBinding.setVisibility(View.VISIBLE);
                });
            }
        });
    }
    
    /**
     * 显示解绑情侣关系确认对话框
     */
    private void showUnbindDialog() {
        DialogHelper.showConfirm(
                this,
                "解绑情侣关系",
                "确定要解绑情侣关系吗？解绑后将无法查看对方的账单记录。",
                "确认解绑",
                "取消",
                DialogHelper.SilkTone.DANGER,
                this::performUnbind);
    }

    /**
     * 显示退出登录确认对话框
     */
    private void showSignOutDialog() {
        DialogHelper.showConfirm(
                this,
                "确认退出登录",
                "确定要退出当前账号吗？本机安全会话将被清除。",
                "退出登录",
                "取消",
                DialogHelper.SilkTone.DANGER,
                this::performSignOut);
    }

    /**
     * 显示注销确认对话框
     */
    private void showLogoutDialog() {
        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_password_confirm, null);
        EditText etPassword = dialogView.findViewById(R.id.et_password_confirm);
        DialogHelper.showConfirm(
                this,
                "确认注销账户",
                "注销后将永久删除您的所有数据，此操作不可恢复。请输入密码确认：",
                "确认注销",
                "取消",
                DialogHelper.SilkTone.DANGER,
                dialogView,
                () -> {
                    String password = etPassword.getText().toString().trim();
                    if (password.isEmpty()) {
                        Toast.makeText(this, "请输入密码", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    performLogout(password);
                },
                null);
    }
    
    /**
     * 执行解绑情侣关系操作
     */
    private void performUnbind() {
        int userIdInt = Integer.parseInt(userId);
        AuthApiClient.unbindCouple(this, userIdInt, new AuthApiClient.SimpleCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    Toast.makeText(UserSettingsActivity.this, "解绑成功", Toast.LENGTH_SHORT).show();
                    // 重新加载情侣信息，隐藏相关UI
                    loadCoupleInfo();
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    Toast.makeText(UserSettingsActivity.this, "解绑失败: " + error, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void revertVaultLockToggle() {
        if (switchVaultBiometricLock == null) return;
        syncingSecurityToggles = true;
        switchVaultBiometricLock.setChecked(true);
        syncingSecurityToggles = false;
    }

    /**
     * 执行退出登录操作
     */
    private void performSignOut() {
        VaultSecurityManager.lockVault();
        // 删除服务端推送 token（需要登录态，必须在清空本地登录态之前）
        NotificationHelper.clearRegisteredToken(this);

        // 使用UserInfoManager清除用户信息
        UserInfoManager.clearUserInfo(this);

        // 发送退出登录广播
        Intent broadcastIntent = new Intent("com.example.couplecredit.USER_LOGOUT");
        LocalBroadcastManager.getInstance(this).sendBroadcast(broadcastIntent);

        Toast.makeText(this, "已退出登录", Toast.LENGTH_SHORT).show();

        // 跳转到登录界面
        Intent intent = new Intent(UserSettingsActivity.this, MainActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        startActivity(intent);
        finish();
    }

    /**
     * 执行注销操作
     */
    private void performLogout(String password) {
        if (username == null || username.isEmpty()) {
            Toast.makeText(this, "用户信息异常，无法注销", Toast.LENGTH_SHORT).show();
            return;
        }

        Toast.makeText(this, "正在注销账户...", Toast.LENGTH_SHORT).show();

        int userIdInt = Integer.parseInt(userId);
        AuthApiClient.deleteAccount(this, userIdInt, password, new AuthApiClient.SimpleCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    // 删除服务端推送 token（需要登录态，必须在清空本地登录态之前）
                    VaultSecurityManager.lockVault();
                    NotificationHelper.clearRegisteredToken(UserSettingsActivity.this);

                    // 使用UserInfoManager清空用户登录状态
                    UserInfoManager.clearUserInfo(UserSettingsActivity.this);

                    // 发送退出登录广播
                    Intent broadcastIntent = new Intent("com.example.couplecredit.USER_LOGOUT");
                    LocalBroadcastManager.getInstance(UserSettingsActivity.this).sendBroadcast(broadcastIntent);

                    Toast.makeText(UserSettingsActivity.this, "账户注销成功", Toast.LENGTH_SHORT).show();

                    // 返回登录界面
                    Intent intent = new Intent(UserSettingsActivity.this, LoginActivity.class);
                    intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(intent);
                    finish();
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    Toast.makeText(UserSettingsActivity.this, "注销失败: " + error, Toast.LENGTH_LONG).show();
                });
            }
        });
    }
    
    /**
     * 显示修改昵称对话框
     *
     * 昵称属 UGC，走 /api/security/check-text 审核（scene=资料）：
     * 输入时防抖预检并内联提示；点确定后再做一次终检，未通过不关闭对话框。
     */
    private void showChangeNicknameDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("修改昵称");

        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);

        final EditText input = new EditText(this);
        input.setHint("请输入新昵称");
        input.setBackgroundResource(R.drawable.bg_fin_input);
        int inputPad = (int) (14 * getResources().getDisplayMetrics().density);
        input.setPadding(inputPad, inputPad * 3 / 4, inputPad, inputPad * 3 / 4);
        container.addView(input);

        final TextView securityHint = new TextView(this);
        securityHint.setTextSize(12);
        securityHint.setVisibility(View.GONE);
        container.addView(securityHint);

        builder.setView(container);
        builder.setPositiveButton("确定", null);
        builder.setNegativeButton("取消", null);

        final AlertDialog dialog = builder.create();
        final Handler debounceHandler = new Handler(Looper.getMainLooper());
        final int[] checkSeq = {0};

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}

            @Override
            public void afterTextChanged(Editable s) {
                String text = s.toString().trim();
                debounceHandler.removeCallbacksAndMessages(null);
                if (text.isEmpty() || text.length() > 20) {
                    securityHint.setVisibility(View.GONE);
                    return;
                }
                final int seq = ++checkSeq[0];
                debounceHandler.postDelayed(() -> AuthApiClient.checkTextContent(UserSettingsActivity.this, text,
                        CONTENT_SCENE_PROFILE, new AuthApiClient.SecurityCheckCallback() {
                            @Override
                            public void onResult(boolean pass, boolean degraded, String message) {
                                if (seq != checkSeq[0]) return;
                                showSecurityHint(securityHint, pass, message);
                            }

                            @Override
                            public void onError(String m) {
                                // 预检失败不打扰用户，提交时的终检兜底
                                if (seq != checkSeq[0]) return;
                                securityHint.setVisibility(View.GONE);
                            }
                        }), 600);
            }
        });

        DialogHelper.showLiquid(dialog);
        // 覆盖默认点击行为：终检未通过时保持对话框打开，让用户直接改
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String newNickname = input.getText().toString().trim();
            if (newNickname.isEmpty()) {
                Toast.makeText(this, "昵称不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            if (newNickname.length() > 20) {
                Toast.makeText(this, "昵称长度不能超过20个字符", Toast.LENGTH_SHORT).show();
                return;
            }
            final int seq = ++checkSeq[0];
            securityHint.setTextColor(Color.GRAY);
            securityHint.setText("正在检查内容…");
            securityHint.setVisibility(View.VISIBLE);
            AuthApiClient.checkTextContent(this, newNickname, CONTENT_SCENE_PROFILE,
                    new AuthApiClient.SecurityCheckCallback() {
                        @Override
                        public void onResult(boolean pass, boolean degraded, String message) {
                            if (seq != checkSeq[0]) return;
                            if (pass) {
                                debounceHandler.removeCallbacksAndMessages(null);
                                dialog.dismiss();
                                updateNickname(newNickname);
                            } else {
                                showSecurityHint(securityHint, false, message);
                            }
                        }

                        @Override
                        public void onError(String m) {
                            // 审核服务不可用时不阻断用户（与服务端 fail-open 口径一致）
                            if (seq != checkSeq[0]) return;
                            debounceHandler.removeCallbacksAndMessages(null);
                            dialog.dismiss();
                            updateNickname(newNickname);
                        }
                    });
        });
    }

    private void showSecurityHint(TextView hint, boolean pass, String message) {
        hint.setTextColor(pass ? Color.rgb(56, 142, 60) : Color.rgb(211, 47, 47));
        hint.setText(message);
        hint.setVisibility(View.VISIBLE);
    }

    /**
     * 更新用户昵称
     */
    private void updateNickname(String newNickname) {
        if (username == null || username.isEmpty()) {
            Toast.makeText(this, "用户信息异常，无法修改昵称", Toast.LENGTH_SHORT).show();
            return;
        }
        
        Toast.makeText(this, "正在更新昵称...", Toast.LENGTH_SHORT).show();

        int userIdInt = Integer.parseInt(userId);
        AuthApiClient.updateNickname(this, userIdInt, newNickname, new AuthApiClient.SimpleCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    Toast.makeText(UserSettingsActivity.this, "昵称修改成功", Toast.LENGTH_SHORT).show();

                    // 清空昵称缓存，确保下次获取最新昵称
                    NicknameCache.clearNicknameCache(UserSettingsActivity.this, username);

                    // 刷新用户信息显示
                    updateUserInfo();
                });
            }

            @Override
            public void onError(String error) {
                runOnUiThread(() -> {
                    Toast.makeText(UserSettingsActivity.this, "昵称修改失败: " + error, Toast.LENGTH_LONG).show();
                });
            }
        });
    }
    
    /**
     * 加载头像审核状态：pending=审核中，rejected=未通过。失败时静默隐藏提示。
     */
    private void loadAvatarSecurityStatus() {
        AuthApiClient.getAvatarSecurityStatus(this, new AuthApiClient.AvatarStatusCallback() {
            @Override
            public void onLoaded(String avatarStatus, boolean shouldNotify) {
                runOnUiThread(() -> applyAvatarStatusHint(avatarStatus));
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> tvAvatarStatus.setVisibility(View.GONE));
            }
        });
    }

    private void applyAvatarStatusHint(String avatarStatus) {
        if ("pending".equals(avatarStatus)) {
            tvAvatarStatus.setText("头像审核中，审核通过前对方暂时看不到");
            tvAvatarStatus.setVisibility(View.VISIBLE);
        } else if ("rejected".equals(avatarStatus)) {
            tvAvatarStatus.setText("头像审核未通过，请更换头像");
            tvAvatarStatus.setVisibility(View.VISIBLE);
        } else {
            tvAvatarStatus.setVisibility(View.GONE);
        }
    }

    /**
     * 上传头像到服务器
     * @param imageUri 图片URI
     */
    private void uploadAvatarToServer(Uri imageUri) {
        if (userId == null) {
            Toast.makeText(this, "用户信息异常，无法上传头像", Toast.LENGTH_SHORT).show();
            return;
        }

        try {
            int userIdInt = Integer.parseInt(userId);
            AvatarUploadApi.uploadAvatar(this, userIdInt, imageUri, new AvatarUploadApi.AvatarUploadCallback() {
                @Override
                 public void onUploadSuccess(String avatarUrl, String avatarStatus) {
                    runOnUiThread(() -> {
                        AvatarCacheManager.getInstance(UserSettingsActivity.this).clearUserAvatarCache(userIdInt);
                        SharedPreferences prefs = getSharedPreferences("user_avatars", Context.MODE_PRIVATE);
                        prefs.edit().putString(DatabaseConfig.PREF_AVATAR_URI + userId, avatarUrl).apply();
                        AvatarUpdateManager.notifyAvatarUpdated(UserSettingsActivity.this, userIdInt, avatarUrl);
                        AvatarCacheManager.getInstance(UserSettingsActivity.this).loadAvatar(UserSettingsActivity.this, ivUserAvatar, userIdInt, avatarUrl);
                        if ("pending".equals(avatarStatus)) {
                            Toast.makeText(UserSettingsActivity.this, "头像已提交审核，审核通过前对方暂时看不到", Toast.LENGTH_LONG).show();
                            applyAvatarStatusHint("pending");
                        } else {
                            Toast.makeText(UserSettingsActivity.this, "头像上传成功", Toast.LENGTH_SHORT).show();
                            applyAvatarStatusHint(avatarStatus);
                        }
                    });
                }

                @Override
                public void onUploadError(String error) {
                    runOnUiThread(() -> {
                        Toast.makeText(UserSettingsActivity.this, "头像上传失败: " + error, Toast.LENGTH_SHORT).show();
                    });
                }
            });
        } catch (NumberFormatException e) {
            Log.e("UserSettingsActivity", "Invalid userId format: " + userId, e);
            Toast.makeText(this, "用户ID格式错误", Toast.LENGTH_SHORT).show();
        }
    }
    
    /**
     * 设置用户头像
     * @param imageUri 图片URI
     */
    private void setUserAvatar(Uri imageUri) {
        if (imageUri != null && ivUserAvatar != null) {
            try {
                // 使用Glide加载并设置头像
                Glide.with(this)
                    .load(imageUri)
                    .transform(new CircleCrop())
                    .placeholder(R.drawable.ic_default_avatar)
                    .error(R.drawable.ic_default_avatar)
                    .into(ivUserAvatar);
            } catch (Exception e) {
                e.printStackTrace();
                // 如果加载失败，使用默认头像
                ivUserAvatar.setImageResource(R.drawable.ic_default_avatar);
            }
        }
    }

    /**
     * 显示服务器设置对话框
     */
    private void showServerSettingsDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        builder.setTitle("服务器设置");

        // 显示当前地址
        String currentUrl = ApiConfigManager.getBaseUrl(this);
        String defaultUrl = ApiConfigManager.getDefaultUrl();

        // 创建输入框
        final EditText input = new EditText(this);
        input.setText(currentUrl);
        input.setHint("输入服务器地址（默认：https://api.couplecredit.top）");
        input.setBackgroundResource(R.drawable.bg_fin_input);
        int inputPad = (int) (14 * getResources().getDisplayMetrics().density);
        input.setPadding(inputPad, inputPad * 3 / 4, inputPad, inputPad * 3 / 4);

        // 创建提示文本
        TextView tvHint = new TextView(this);
        tvHint.setText("默认地址: " + defaultUrl + "\n优先使用稳定域名 https://api.couplecredit.top\n只有在你明确切换到其他服务器时，才需要手动修改这里。");
        tvHint.setTextSize(12);
        tvHint.setPadding(0, 0, 0, inputPad);

        // 创建容器
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        LinearLayout container = new LinearLayout(this);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(pad, pad / 2, pad, 0);
        container.addView(tvHint);
        container.addView(input);

        builder.setView(container);

        builder.setPositiveButton("保存", (dialog, which) -> {
            String newUrl = input.getText().toString().trim();
            if (newUrl.isEmpty()) {
                Toast.makeText(this, "地址不能为空", Toast.LENGTH_SHORT).show();
                return;
            }
            // 简单验证 URL 格式
            if (!newUrl.startsWith("http://") && !newUrl.startsWith("https://")) {
                Toast.makeText(this, "地址必须以 http:// 或 https:// 开头", Toast.LENGTH_SHORT).show();
                return;
            }
            ApiConfigManager.setCustomBaseUrl(this, newUrl);
            updateServerUrlDisplay();
            Toast.makeText(this, "服务器地址已更新，建议测试连接", Toast.LENGTH_SHORT).show();
        });

        builder.setNegativeButton("取消", null);

        builder.setNeutralButton("测试连接", (dialog, which) -> {
            // 测试当前输入的地址
            String testUrl = input.getText().toString().trim();
            if (testUrl.isEmpty() || (!testUrl.startsWith("http://") && !testUrl.startsWith("https://"))) {
                Toast.makeText(this, "请输入有效的地址后再测试", Toast.LENGTH_SHORT).show();
                return;
            }
            Toast.makeText(this, "正在测试连接...", Toast.LENGTH_SHORT).show();

            // 仅探测输入地址，不改变当前配置；保存按钮才负责持久化地址。
            ApiConfigManager.testConnection(this, testUrl, new ApiConfigManager.ConnectionTestCallback() {
                @Override
                public void onSuccess(String url) {
                    runOnUiThread(() -> {
                        Toast.makeText(UserSettingsActivity.this, "连接成功！", Toast.LENGTH_SHORT).show();
                    });
                }

                @Override
                public void onError(String error) {
                    runOnUiThread(() -> {
                        Toast.makeText(UserSettingsActivity.this, "连接失败: " + error, Toast.LENGTH_LONG).show();
                    });
                }
            });
        });

        AlertDialog dialog = builder.create();
        DialogHelper.showLiquid(dialog);
    }

    /**
     * 更新服务器地址显示
     */
    private void updateServerUrlDisplay() {
        String currentUrl = ApiConfigManager.getBaseUrl(this);
        boolean isCustom = ApiConfigManager.hasCustomUrl(this);
        if (isCustom) {
            tvServerUrl.setText("当前: " + currentUrl);
            tvServerUrl.setTextColor(getResources().getColor(android.R.color.holo_blue_dark));
        } else {
            tvServerUrl.setText("当前: 默认地址");
            tvServerUrl.setTextColor(getResources().getColor(android.R.color.darker_gray));
        }
    }
}
