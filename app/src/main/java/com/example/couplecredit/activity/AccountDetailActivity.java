package com.example.couplecredit.activity;

import android.content.ClipData;
import android.content.ClipDescription;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PersistableBundle;
import android.view.View;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.PlatformIconHelper;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.utils.VaultSecurityManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

public class AccountDetailActivity extends AppCompatActivity {

    private static final int RIPPLE_INDIGO = 0xFF4F5FD5;
    private static final int RIPPLE_CORAL = 0xFFC94A3F;

    private int accountId;
    private int currentUserId;
    private AuthApiModels.PasswordAccountItemData currentAccount;

    private boolean passwordVisible = false;
    private boolean answerVisible = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        setContentView(R.layout.activity_account_detail);
        SystemBarUtils.apply(this, findViewById(R.id.account_detail_root), true);

        accountId = getIntent().getIntExtra("accountId", -1);
        currentUserId = UserInfoManager.getCurrentUserId(this);

        if (accountId == -1 || currentUserId == -1) {
            Toast.makeText(this, "参数错误", Toast.LENGTH_SHORT).show();
            finish();
            return;
        }

        initViews();
        loadAccountDetail();
    }

    private void initViews() {
        View btnBack = findViewById(R.id.iv_back);
        btnBack.setOnClickListener(v -> finish());
        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, RIPPLE_INDIGO);

        View btnEdit = findViewById(R.id.iv_edit);
        btnEdit.setOnClickListener(v -> {
            Intent intent = new Intent(this, EditAccountActivity.class);
            intent.putExtra("accountId", accountId);
            startActivity(intent);
        });
        LiquidWaterRippleDrawable.attachTapRipple(btnEdit, 999f, RIPPLE_INDIGO);

        View btnDelete = findViewById(R.id.iv_delete);
        btnDelete.setOnClickListener(v -> confirmDelete());
        LiquidWaterRippleDrawable.attachTapRipple(btnDelete, 999f, RIPPLE_CORAL);

        View btnCopyAccount = findViewById(R.id.iv_copy_account);
        btnCopyAccount.setOnClickListener(v -> {
            pulseView(v);
            copyToClipboard("账号", currentAccount != null ? currentAccount.accountIdentifier : null, false);
        });
        LiquidWaterRippleDrawable.attachTapRipple(btnCopyAccount, 999f, RIPPLE_INDIGO);

        View btnTogglePwd = findViewById(R.id.iv_toggle_password);
        btnTogglePwd.setOnClickListener(v -> togglePassword());
        LiquidWaterRippleDrawable.attachTapRipple(btnTogglePwd, 999f, RIPPLE_INDIGO);

        View btnCopyPwd = findViewById(R.id.iv_copy_password);
        btnCopyPwd.setOnClickListener(v -> {
            pulseView(v);
            copyToClipboard("密码", currentAccount != null ? currentAccount.password : null, true);
        });
        LiquidWaterRippleDrawable.attachTapRipple(btnCopyPwd, 999f, RIPPLE_INDIGO);

        View btnCopyPhone = findViewById(R.id.iv_copy_phone);
        btnCopyPhone.setOnClickListener(v -> {
            pulseView(v);
            copyToClipboard("手机号", currentAccount != null ? currentAccount.phone : null, false);
        });
        LiquidWaterRippleDrawable.attachTapRipple(btnCopyPhone, 12f, RIPPLE_INDIGO);

        View btnCopyEmail = findViewById(R.id.iv_copy_email);
        btnCopyEmail.setOnClickListener(v -> {
            pulseView(v);
            copyToClipboard("邮箱", currentAccount != null ? currentAccount.email : null, false);
        });
        LiquidWaterRippleDrawable.attachTapRipple(btnCopyEmail, 12f, RIPPLE_INDIGO);

        View btnToggleAnswer = findViewById(R.id.iv_toggle_answer);
        btnToggleAnswer.setOnClickListener(v -> toggleAnswer());
        LiquidWaterRippleDrawable.attachTapRipple(btnToggleAnswer, 999f, RIPPLE_INDIGO);
    }

    private void pulseView(View v) {
        v.animate().scaleX(0.88f).scaleY(0.88f).setDuration(80)
                .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(110).start())
                .start();
    }

    private void loadAccountDetail() {
        AuthApiClient.getPasswordAccountById(this, accountId, currentUserId,
                new AuthApiClient.PasswordAccountDetailCallback() {
                    @Override
                    public void onSuccess(AuthApiModels.PasswordAccountItemData account) {
                        runOnUiThread(() -> {
                            currentAccount = account;
                            displayDetails();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            if (currentAccount == null) {
                                Toast.makeText(AccountDetailActivity.this, "加载失败: " + message, Toast.LENGTH_SHORT).show();
                                finish();
                            }
                        });
                    }
                });
    }

    private void displayDetails() {
        if (currentAccount == null) return;

        ImageView ivIcon = findViewById(R.id.iv_platform_icon);
        TextView tvInitial = findViewById(R.id.tv_platform_initial);
        int iconRes = PlatformIconHelper.getIconResForPlatform(this, currentAccount.platformName);
        if (iconRes != 0) {
            ivIcon.setVisibility(View.VISIBLE);
            tvInitial.setVisibility(View.GONE);
            ivIcon.setImageResource(iconRes);
        } else {
            ivIcon.setVisibility(View.GONE);
            tvInitial.setVisibility(View.VISIBLE);
            tvInitial.setText(PlatformIconHelper.getInitial(currentAccount.platformName));
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(18f * getResources().getDisplayMetrics().density);
            bg.setColor(PlatformIconHelper.getColorForPlatform(currentAccount.platformName));
            tvInitial.setBackground(bg);
        }

        ((TextView) findViewById(R.id.tv_platform_name)).setText(currentAccount.platformName);
        String category = currentAccount.category != null && !currentAccount.category.isEmpty()
                ? currentAccount.category : "其他";
        ((TextView) findViewById(R.id.tv_category)).setText(category);

        setTextOrEmpty(R.id.tv_account_value, currentAccount.accountIdentifier);
        setTextOrEmpty(R.id.tv_phone_value, currentAccount.phone);
        setTextOrEmpty(R.id.tv_email_value, currentAccount.email);
        setTextOrEmpty(R.id.tv_security_question, currentAccount.securityQuestion);

        findViewById(R.id.iv_copy_phone).setVisibility(
                currentAccount.phone != null && !currentAccount.phone.isEmpty() ? View.VISIBLE : View.GONE);
        findViewById(R.id.iv_copy_email).setVisibility(
                currentAccount.email != null && !currentAccount.email.isEmpty() ? View.VISIBLE : View.GONE);

        TextView tvPassword = findViewById(R.id.tv_password);
        tvPassword.setText(maskIfHidden(currentAccount.password, passwordVisible));

        TextView tvAnswer = findViewById(R.id.tv_security_answer);
        tvAnswer.setText(maskIfHidden(currentAccount.securityAnswer, answerVisible));

        TextView tvWebsite = findViewById(R.id.tv_website);
        if (currentAccount.websiteUrl != null && !currentAccount.websiteUrl.isEmpty()) {
            tvWebsite.setText(currentAccount.websiteUrl);
            tvWebsite.setOnClickListener(v -> openUrl(currentAccount.websiteUrl));
        } else {
            tvWebsite.setText("未设置");
            tvWebsite.setOnClickListener(null);
        }

        TextView tvNote = findViewById(R.id.tv_note);
        tvNote.setText(currentAccount.note != null && !currentAccount.note.isEmpty() ? currentAccount.note : "未设置");

        ((TextView) findViewById(R.id.tv_created)).setText("创建：" + (currentAccount.createdAt != null ? currentAccount.createdAt : "-"));
        ((TextView) findViewById(R.id.tv_updated)).setText("更新：" + (currentAccount.updatedAt != null ? currentAccount.updatedAt : "-"));
    }

    private void setTextOrEmpty(int viewId, String value) {
        TextView tv = findViewById(viewId);
        if (tv == null) return;
        tv.setText(value != null && !value.isEmpty() ? value : "未设置");
    }

    private String maskIfHidden(String value, boolean visible) {
        if (value == null || value.isEmpty()) return "未设置";
        if (visible) return value;
        return "••••••••";
    }

    private void togglePassword() {
        passwordVisible = !passwordVisible;
        ImageView toggle = findViewById(R.id.iv_toggle_password);
        pulseView(toggle);
        toggle.setImageResource(passwordVisible ? R.drawable.ic_visibility : R.drawable.ic_visibility_off);
        if (currentAccount != null) {
            TextView tv = findViewById(R.id.tv_password);
            tv.animate().alpha(0.25f).setDuration(80).withEndAction(() -> {
                tv.setText(maskIfHidden(currentAccount.password, passwordVisible));
                tv.animate().alpha(1f).setDuration(140).start();
            }).start();
        }
    }

    private void toggleAnswer() {
        answerVisible = !answerVisible;
        ImageView toggle = findViewById(R.id.iv_toggle_answer);
        pulseView(toggle);
        toggle.setImageResource(answerVisible ? R.drawable.ic_visibility : R.drawable.ic_visibility_off);
        if (currentAccount != null) {
            TextView tv = findViewById(R.id.tv_security_answer);
            tv.animate().alpha(0.25f).setDuration(80).withEndAction(() -> {
                tv.setText(maskIfHidden(currentAccount.securityAnswer, answerVisible));
                tv.animate().alpha(1f).setDuration(140).start();
            }).start();
        }
    }

    private void copyToClipboard(String label, String value, boolean sensitive) {
        if (value == null || value.isEmpty()) {
            Toast.makeText(this, "无内容可复制", Toast.LENGTH_SHORT).show();
            return;
        }
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            ClipData clip = ClipData.newPlainText(label, value);
            if (sensitive) {
                PersistableBundle extras = new PersistableBundle();
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    extras.putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true);
                } else {
                    extras.putBoolean("android.content.extra.IS_SENSITIVE", true);
                }
                clip.getDescription().setExtras(extras);
            }
            cm.setPrimaryClip(clip);
            Toast.makeText(this, "已复制" + label, Toast.LENGTH_SHORT).show();
        }
    }

    private void openUrl(String url) {
        String target = url;
        if (!target.startsWith("http://") && !target.startsWith("https://")) {
            target = "https://" + target;
        }
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
        } catch (Exception e) {
            Toast.makeText(this, "无法打开链接", Toast.LENGTH_SHORT).show();
        }
    }

    private void confirmDelete() {
        View view = getLayoutInflater().inflate(R.layout.dialog_confirm_delete, null);
        ((TextView) view.findViewById(R.id.tv_confirm_title)).setText("删除账号");
        ((TextView) view.findViewById(R.id.tv_confirm_message)).setText("确定要删除这条账号记录吗？删除后无法恢复。");

        AlertDialog dialog = new AlertDialog.Builder(this, R.style.CustomDialogStyle)
                .setView(view)
                .create();
        view.findViewById(R.id.btn_confirm_cancel).setOnClickListener(v -> dialog.dismiss());
        view.findViewById(R.id.btn_confirm_delete).setOnClickListener(v -> {
            dialog.dismiss();
            deleteAccount();
        });
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, RIPPLE_CORAL);
    }

    private void deleteAccount() {
        AuthApiClient.deletePasswordAccount(this, accountId, currentUserId, new AuthApiClient.SimpleCallback() {
            @Override
            public void onSuccess() {
                runOnUiThread(() -> {
                    Toast.makeText(AccountDetailActivity.this, "删除成功", Toast.LENGTH_SHORT).show();
                    finish();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() ->
                        Toast.makeText(AccountDetailActivity.this, "删除失败: " + message, Toast.LENGTH_SHORT).show());
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        // 切出页面或进入后台前立即恢复敏感字段遮蔽，防止明文残留在视图中
        if (passwordVisible || answerVisible) {
            passwordVisible = false;
            answerVisible = false;
            ImageView pwdToggle = findViewById(R.id.iv_toggle_password);
            if (pwdToggle != null) pwdToggle.setImageResource(R.drawable.ic_visibility_off);
            ImageView ansToggle = findViewById(R.id.iv_toggle_answer);
            if (ansToggle != null) ansToggle.setImageResource(R.drawable.ic_visibility_off);
            if (currentAccount != null) {
                TextView tvPwd = findViewById(R.id.tv_password);
                if (tvPwd != null) tvPwd.setText(maskIfHidden(currentAccount.password, false));
                TextView tvAns = findViewById(R.id.tv_security_answer);
                if (tvAns != null) tvAns.setText(maskIfHidden(currentAccount.securityAnswer, false));
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        SystemBarUtils.refreshInsets(findViewById(R.id.account_detail_root));
        VaultSecurityManager.ensureSubScreenUnlocked(this, () -> {
            if (currentAccount != null) {
                loadAccountDetail();
            }
        }, this::finish);
    }
}
