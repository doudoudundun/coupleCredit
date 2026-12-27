package com.example.couplecredit.adapter;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.PlatformIconHelper;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class AccountAdapter extends RecyclerView.Adapter<AccountAdapter.ViewHolder> {

    public interface OnAccountClickListener {
        void onAccountClick(AuthApiModels.PasswordAccountItemData account);
    }

    private final List<AuthApiModels.PasswordAccountItemData> accounts = new ArrayList<>();
    private final OnAccountClickListener listener;

    public AccountAdapter(List<AuthApiModels.PasswordAccountItemData> accounts, OnAccountClickListener listener) {
        if (accounts != null) {
            this.accounts.addAll(accounts);
        }
        this.listener = listener;
    }

    public void updateData(List<AuthApiModels.PasswordAccountItemData> newAccounts) {
        List<AuthApiModels.PasswordAccountItemData> oldList = new ArrayList<>(accounts);
        List<AuthApiModels.PasswordAccountItemData> nextList = newAccounts != null ? new ArrayList<>(newAccounts) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return oldList.get(oldPos).accountId == nextList.get(newPos).accountId;
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                AuthApiModels.PasswordAccountItemData a = oldList.get(oldPos);
                AuthApiModels.PasswordAccountItemData b = nextList.get(newPos);
                return Objects.equals(a.platformName, b.platformName)
                        && Objects.equals(a.accountIdentifier, b.accountIdentifier)
                        && Objects.equals(a.category, b.category)
                        && Objects.equals(a.updatedAt, b.updatedAt);
            }
        });
        accounts.clear();
        accounts.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_account_card, parent, false);
        return new ViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        AuthApiModels.PasswordAccountItemData account = accounts.get(position);
        Context ctx = holder.itemView.getContext();

        holder.tvPlatformName.setText(account.platformName);
        holder.tvAccount.setText(account.accountIdentifier);

        String category = account.category != null && !account.category.isEmpty() ? account.category : "其他";
        holder.tvCategory.setText(category);

        int iconRes = PlatformIconHelper.getIconResForPlatform(ctx, account.platformName);
        if (iconRes != 0) {
            holder.ivPlatformIcon.setVisibility(View.VISIBLE);
            holder.tvPlatformInitial.setVisibility(View.GONE);
            holder.ivPlatformIcon.setImageResource(iconRes);
        } else {
            holder.ivPlatformIcon.setVisibility(View.GONE);
            holder.tvPlatformInitial.setVisibility(View.VISIBLE);
            holder.tvPlatformInitial.setText(PlatformIconHelper.getInitial(account.platformName));
            GradientDrawable bg = new GradientDrawable();
            bg.setShape(GradientDrawable.RECTANGLE);
            bg.setCornerRadius(15f * ctx.getResources().getDisplayMetrics().density);
            bg.setColor(PlatformIconHelper.getColorForPlatform(account.platformName));
            holder.tvPlatformInitial.setBackground(bg);
        }

        holder.ivCopy.setOnClickListener(v -> {
            v.animate().scaleX(0.90f).scaleY(0.90f).setDuration(80)
                    .withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(110).start())
                    .start();
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("account", account.accountIdentifier));
                Toast.makeText(ctx, "已复制账号", Toast.LENGTH_SHORT).show();
            }
        });

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onAccountClick(account);
            }
        });
    }

    @Override
    public int getItemCount() {
        return accounts == null ? 0 : accounts.size();
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        ImageView ivPlatformIcon;
        TextView tvPlatformInitial;
        TextView tvPlatformName, tvAccount, tvCategory;
        ImageView ivCopy;

        ViewHolder(@NonNull View itemView) {
            super(itemView);
            ivPlatformIcon = itemView.findViewById(R.id.iv_platform_icon);
            tvPlatformInitial = itemView.findViewById(R.id.tv_platform_initial);
            tvPlatformName = itemView.findViewById(R.id.tv_platform_name);
            tvAccount = itemView.findViewById(R.id.tv_account);
            tvCategory = itemView.findViewById(R.id.tv_category);
            ivCopy = itemView.findViewById(R.id.iv_copy);
            LiquidWaterRippleDrawable.attachTapRipple(itemView, 20f, 0xFF4F5FD5);
            LiquidWaterRippleDrawable.attachTapRipple(ivCopy, 12f, 0xFF4F5FD5);
        }
    }
}
