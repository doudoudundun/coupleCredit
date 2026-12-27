package com.example.couplecredit.adapter;

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.PopupMenu;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.widget.liquid.LiquidWaterRippleDrawable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

public class SharedPlanAdapter extends RecyclerView.Adapter<SharedPlanAdapter.ViewHolder> {

    public interface SharedPlanActionListener {
        void onAddMoney(AuthApiModels.SharedPlanData item);
        void onDelete(AuthApiModels.SharedPlanData item);
    }

    private final List<AuthApiModels.SharedPlanData> items = new ArrayList<>();
    private final SharedPlanActionListener listener;

    public SharedPlanAdapter(List<AuthApiModels.SharedPlanData> items, SharedPlanActionListener listener) {
        if (items != null) {
            this.items.addAll(items);
        }
        this.listener = listener;
    }

    public void updateData(List<AuthApiModels.SharedPlanData> newItems) {
        List<AuthApiModels.SharedPlanData> oldList = new ArrayList<>(items);
        List<AuthApiModels.SharedPlanData> nextList = newItems != null ? new ArrayList<>(newItems) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return oldList.get(oldPos).planId == nextList.get(newPos).planId;
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                AuthApiModels.SharedPlanData a = oldList.get(oldPos);
                AuthApiModels.SharedPlanData b = nextList.get(newPos);
                return Double.compare(a.currentBalance, b.currentBalance) == 0
                        && Double.compare(a.initialAmount, b.initialAmount) == 0
                        && Objects.equals(a.name, b.name)
                        && Objects.equals(a.visibility, b.visibility)
                        && Objects.equals(a.updatedAt, b.updatedAt);
            }
        });
        items.clear();
        items.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_shared_plan, parent, false);
        ViewHolder holder = new ViewHolder(view);
        LiquidWaterRippleDrawable.attachTapRipple(holder.btnAddMoney, 999f, 0xFF07C160);
        LiquidWaterRippleDrawable.attachTapRipple(holder.btnDelete, 18f, 0xFF6B726D);
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        AuthApiModels.SharedPlanData item = items.get(position);
        boolean selfOnly = "self".equals(item.visibility);
        holder.tvName.setText(item.name);
        holder.tvVisibility.setText(selfOnly ? "仅自己" : "双方可见");
        holder.tvVisibility.setBackgroundResource(selfOnly
                ? R.drawable.plan_redesign_badge_self_background
                : R.drawable.plan_redesign_badge_background);
        holder.tvVisibility.setTextColor(Color.parseColor(selfOnly ? "#7B858E" : "#009C66"));
        holder.tvBalance.setText(formatMoney(item.currentBalance));
        holder.tvInitial.setText("初始金额  " + formatMoney(item.initialAmount));
        holder.btnAddMoney.setContentDescription("向" + item.name + "存入");
        holder.btnAddMoney.setOnClickListener(v -> {
            if (listener != null) listener.onAddMoney(item);
        });
        holder.btnDelete.setContentDescription(item.name + "的更多操作");
        holder.btnDelete.setOnClickListener(v -> {
            PopupMenu popupMenu = new PopupMenu(v.getContext(), v);
            popupMenu.getMenu().add("删除计划");
            popupMenu.setOnMenuItemClickListener(menuItem -> {
                if (listener != null) listener.onDelete(item);
                return true;
            });
            popupMenu.show();
        });
    }

    @Override
    public int getItemCount() {
        return items != null ? items.size() : 0;
    }

    private String formatMoney(double amount) {
        return "¥ " + String.format(Locale.getDefault(), "%,.2f", amount);
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        TextView tvName;
        TextView tvVisibility;
        TextView tvBalance;
        TextView tvInitial;
        View btnAddMoney;
        View btnDelete;

        ViewHolder(View itemView) {
            super(itemView);
            tvName = itemView.findViewById(R.id.tv_plan_name);
            tvVisibility = itemView.findViewById(R.id.tv_visibility);
            tvBalance = itemView.findViewById(R.id.tv_balance);
            tvInitial = itemView.findViewById(R.id.tv_initial);
            btnAddMoney = itemView.findViewById(R.id.btn_add_money);
            btnDelete = itemView.findViewById(R.id.btn_delete);
        }
    }
}
