package com.example.couplecredit.activity;

import android.app.Dialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Bundle;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.SystemBarUtils;
import com.example.couplecredit.utils.UserInfoManager;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;
import com.example.couplecredit.widget.liquid.LiquidWindowStyler;

public class CoupleBindingActivity extends AppCompatActivity {
    private static final int RIPPLE_EMERALD = 0xFF07C160;
    private static final int RIPPLE_ROSE = 0xFFD95B7A;
    private static final int RIPPLE_CORAL = 0xFFC94A3F;

    private Button btnGenerateInvite;
    private Button btnInputInvite;
    private Button btnUnbindCouple;
    private View sectionBound;
    private View sectionUnbound;
    private TextView tvCoupleLoading;
    private TextView tvStatusPill;
    private TextView tvPartnerName;
    private ImageView ivPartnerAvatar;
    private int currentUserId;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_couple_binding);
        SystemBarUtils.apply(this, findViewById(R.id.couple_root), true);

        initViews();
        initData();
        setupListeners();
        loadCoupleStatus();
    }

    private void initViews() {
        btnGenerateInvite = findViewById(R.id.btn_generate_invite);
        btnInputInvite = findViewById(R.id.btn_input_invite);
        btnUnbindCouple = findViewById(R.id.btn_unbind_couple);
        sectionBound = findViewById(R.id.section_bound);
        sectionUnbound = findViewById(R.id.section_unbound);
        tvCoupleLoading = findViewById(R.id.tv_couple_loading);
        tvStatusPill = findViewById(R.id.tv_couple_status_pill);
        tvPartnerName = findViewById(R.id.tv_partner_name);
        ivPartnerAvatar = findViewById(R.id.iv_partner_avatar);
    }

    private void initData() {
        currentUserId = UserInfoManager.getCurrentUserId(this);
        if (currentUserId <= 0) {
            Toast.makeText(this, "用户信息异常，请重新登录", Toast.LENGTH_SHORT).show();
            finish();
        }
    }

    private void setupListeners() {
        View btnBack = findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> finish());
        btnGenerateInvite.setOnClickListener(v -> generateInviteCode());
        btnInputInvite.setOnClickListener(v -> showInputInviteDialog());
        btnUnbindCouple.setOnClickListener(v -> confirmUnbindCouple());

        LiquidWaterRippleDrawable.attachTapRipple(btnBack, 999f, RIPPLE_EMERALD);
        LiquidWaterRippleDrawable.attachTapRipple(btnGenerateInvite, 999f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnInputInvite, 999f, RIPPLE_ROSE);
        LiquidWaterRippleDrawable.attachTapRipple(btnUnbindCouple, 999f, RIPPLE_CORAL);
    }

    private void loadCoupleStatus() {
        if (currentUserId <= 0) return;
        tvCoupleLoading.setVisibility(View.VISIBLE);
        sectionBound.setVisibility(View.GONE);
        sectionUnbound.setVisibility(View.GONE);

        AuthApiClient.queryCoupleInfo(this, currentUserId, new AuthApiClient.CoupleInfoCallback() {
            @Override
            public void onCoupleFound(int partnerId, String partnerName, String partnerNickname,
                                      String partnerAvatarUrl, int relationshipId) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    tvCoupleLoading.setVisibility(View.GONE);
                    sectionBound.setVisibility(View.VISIBLE);
                    sectionUnbound.setVisibility(View.GONE);
                    tvStatusPill.setText("已绑定");
                    tvStatusPill.setBackgroundResource(R.drawable.bg_diary_pill_emerald_soft);
                    tvStatusPill.setTextColor(getColor(R.color.brand_green_deep));

                    String display = (partnerNickname != null && !partnerNickname.trim().isEmpty())
                            ? partnerNickname.trim()
                            : (partnerName != null && !partnerName.trim().isEmpty() ? partnerName.trim() : "我的伴侣");
                    tvPartnerName.setText(display);
                    loadPartnerAvatar(partnerAvatarUrl);
                });
            }

            @Override
            public void onNoCoupleFound() {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    showUnboundState();
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    showUnboundState();
                });
            }
        });
    }

    private void showUnboundState() {
        tvCoupleLoading.setVisibility(View.GONE);
        sectionBound.setVisibility(View.GONE);
        sectionUnbound.setVisibility(View.VISIBLE);
        tvStatusPill.setText("待绑定");
        tvStatusPill.setBackgroundResource(R.drawable.bg_diary_chip_pink);
        tvStatusPill.setTextColor(0xFFB84B6B);
    }

    private void loadPartnerAvatar(String avatarUrl) {
        if (avatarUrl == null || avatarUrl.trim().isEmpty()) {
            ivPartnerAvatar.setImageResource(R.drawable.diary_avatar_pink);
            return;
        }
        String trimmed = avatarUrl.trim();
        String resolved = trimmed;
        if (!trimmed.startsWith("http://") && !trimmed.startsWith("https://")) {
            String base = ApiConfigManager.getBaseUrl(this);
            if (base != null && !base.isEmpty()) {
                String cleanBase = base.endsWith("/") ? base.substring(0, base.length() - 1) : base;
                resolved = trimmed.startsWith("/") ? cleanBase + trimmed : cleanBase + "/" + trimmed;
            }
        }
        Glide.with(this)
                .load(resolved)
                .circleCrop()
                .placeholder(R.drawable.diary_avatar_pink)
                .error(R.drawable.diary_avatar_pink)
                .into(ivPartnerAvatar);
    }

    private void generateInviteCode() {
        btnGenerateInvite.setEnabled(false);
        btnGenerateInvite.setText("生成中…");

        AuthApiClient.generateInviteCode(this, currentUserId, new AuthApiClient.InviteCodeCallback() {
            @Override
            public void onSuccess(String inviteCode) {
                runOnUiThread(() -> {
                    btnGenerateInvite.setEnabled(true);
                    btnGenerateInvite.setText("发起邀请");
                    showInviteCodeDialog(inviteCode);
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    btnGenerateInvite.setEnabled(true);
                    btnGenerateInvite.setText("发起邀请");
                    Toast.makeText(CoupleBindingActivity.this, message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void showInviteCodeDialog(String inviteCode) {
        Dialog dialog = new Dialog(this);
        dialog.setContentView(R.layout.dialog_invite_code);
        dialog.setCancelable(true);

        TextView tvInviteCode = dialog.findViewById(R.id.tv_invite_code);
        LinearLayout llCopyButton = dialog.findViewById(R.id.ll_copy_button);
        ImageView ivClose = dialog.findViewById(R.id.iv_close);

        tvInviteCode.setText(inviteCode);

        LiquidWaterRippleDrawable.attachTapRipple(llCopyButton, 999f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(ivClose, 999f, RIPPLE_ROSE);

        llCopyButton.setOnClickListener(v -> {
            ClipboardManager clipboard = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            ClipData clip = ClipData.newPlainText("邀请码", inviteCode);
            clipboard.setPrimaryClip(clip);
            Toast.makeText(this, "邀请码已复制到剪贴板", Toast.LENGTH_SHORT).show();
        });

        ivClose.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, RIPPLE_ROSE);
    }

    private void showInputInviteDialog() {
        AlertDialog.Builder builder = new AlertDialog.Builder(this);
        View dialogView = getLayoutInflater().inflate(R.layout.dialog_input_invite, null);
        builder.setView(dialogView);

        EditText etInviteCode = dialogView.findViewById(R.id.et_invite_code);
        Button btnConfirm = dialogView.findViewById(R.id.btn_confirm);
        Button btnCancel = dialogView.findViewById(R.id.btn_cancel);

        AlertDialog dialog = builder.create();
        LiquidWaterRippleDrawable.attachTapRipple(btnConfirm, 999f, 0xFFFFFFFF);
        LiquidWaterRippleDrawable.attachTapRipple(btnCancel, 999f, RIPPLE_EMERALD);

        btnConfirm.setOnClickListener(v -> {
            String inviteCode = etInviteCode.getText().toString().trim().toUpperCase();
            if (inviteCode.isEmpty()) {
                Toast.makeText(this, "请输入邀请码", Toast.LENGTH_SHORT).show();
                return;
            }
            if (inviteCode.length() != 6) {
                Toast.makeText(this, "请输入 6 位邀请码", Toast.LENGTH_SHORT).show();
                return;
            }

            btnConfirm.setEnabled(false);
            btnConfirm.setText("核对中…");
            searchAndBindCouple(inviteCode, dialog, btnConfirm);
        });

        btnCancel.setOnClickListener(v -> dialog.dismiss());

        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, RIPPLE_EMERALD);
    }

    private void searchAndBindCouple(String inviteCode, AlertDialog dialog, Button btnConfirm) {
        AuthApiClient.searchByInviteCode(this, inviteCode, new AuthApiClient.UserSearchCallback() {
            @Override
            public void onFound(int userId, String username, String nickname) {
                runOnUiThread(() -> {
                    String displayName = (nickname != null && !nickname.isEmpty()) ? nickname : username;
                    showBindConfirmDialog(inviteCode, displayName, dialog, btnConfirm);
                });
            }

            @Override
            public void onError(String message) {
                runOnUiThread(() -> {
                    btnConfirm.setEnabled(true);
                    btnConfirm.setText("查找并核对");
                    Toast.makeText(CoupleBindingActivity.this, message, Toast.LENGTH_SHORT).show();
                });
            }
        });
    }

    private void showBindConfirmDialog(String inviteCode, String inviterUsername, AlertDialog inputDialog, Button btnConfirm) {
        AlertDialog confirmDialog = new AlertDialog.Builder(this)
                .setTitle("确认绑定")
                .setMessage("确定要与「" + inviterUsername + "」建立情侣关系吗？")
                .setPositiveButton("确定绑定", (d, which) -> AuthApiClient.bindCouple(CoupleBindingActivity.this, inviteCode, new AuthApiClient.SimpleIdCallback() {
                    @Override
                    public void onSuccess(int relationshipId) {
                        runOnUiThread(() -> {
                            Toast.makeText(CoupleBindingActivity.this, "绑定成功", Toast.LENGTH_LONG).show();
                            inputDialog.dismiss();
                            loadCoupleStatus();
                        });
                    }

                    @Override
                    public void onError(String message) {
                        runOnUiThread(() -> {
                            btnConfirm.setEnabled(true);
                            btnConfirm.setText("查找并核对");
                            Toast.makeText(CoupleBindingActivity.this, message, Toast.LENGTH_SHORT).show();
                        });
                    }
                }))
                .setNegativeButton("取消", (d, which) -> {
                    btnConfirm.setEnabled(true);
                    btnConfirm.setText("查找并核对");
                    d.dismiss();
                })
                .create();
        confirmDialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(confirmDialog, RIPPLE_ROSE);
    }

    private void confirmUnbindCouple() {
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle("解除情侣关系？")
                .setMessage("解除后共享空间会冻结；关系范围模块的可见性按服务端既有契约处理。")
                .setNegativeButton("取消", null)
                .setPositiveButton("确认解除", (d, which) -> {
                    btnUnbindCouple.setEnabled(false);
                    btnUnbindCouple.setText("解除中…");
                    AuthApiClient.unbindCouple(CoupleBindingActivity.this, currentUserId, new AuthApiClient.SimpleCallback() {
                        @Override
                        public void onSuccess() {
                            runOnUiThread(() -> {
                                btnUnbindCouple.setEnabled(true);
                                btnUnbindCouple.setText("解除情侣关系");
                                Toast.makeText(CoupleBindingActivity.this, "已解除情侣关系", Toast.LENGTH_SHORT).show();
                                showUnboundState();
                            });
                        }

                        @Override
                        public void onError(String message) {
                            runOnUiThread(() -> {
                                btnUnbindCouple.setEnabled(true);
                                btnUnbindCouple.setText("解除情侣关系");
                                Toast.makeText(CoupleBindingActivity.this, message, Toast.LENGTH_SHORT).show();
                            });
                        }
                    });
                })
                .create();
        dialog.show();
        LiquidWindowStyler.applyLiquidDialogStyle(dialog, RIPPLE_CORAL);
    }
}
