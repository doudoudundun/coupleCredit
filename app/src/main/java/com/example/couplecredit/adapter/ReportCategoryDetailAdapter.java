package com.example.couplecredit.adapter;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.CategoriesBillViewActivity;
import com.example.couplecredit.utils.CategoryIconMapper;

import java.text.NumberFormat;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/** 报表专属分类明细，避免改变其他页面使用的 CategoryDetailAdapter。 */
public class ReportCategoryDetailAdapter extends RecyclerView.Adapter<ReportCategoryDetailAdapter.CategoryViewHolder> {
    private final List<CategoryDetail> categoryDetails = new ArrayList<>();
    private int currentYear;
    private int currentMonth;
    private int incomeType;
    private int currentUserRole = -1;
    private String memberFilter = "all";

    public ReportCategoryDetailAdapter(List<CategoryDetail> details, int year, int month) {
        if (details != null) {
            categoryDetails.addAll(details);
        }
        currentYear = year;
        currentMonth = month;
    }

    @NonNull
    @Override
    public CategoryViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.report_redesign_item_category_detail, parent, false);
        return new CategoryViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull CategoryViewHolder holder, int position) {
        CategoryDetail detail = categoryDetails.get(position);
        String amountText = formatMoney(detail.amount, true);
        String percentageText = String.format(Locale.CHINA, "%.2f%%", detail.percentage);

        holder.tvCategoryName.setText(detail.categoryName);
        holder.tvBillCount.setText(detail.billCount + "笔");
        holder.tvCategoryAmount.setText(amountText);
        holder.tvCategoryPercentage.setText(percentageText);
        holder.ivCategoryIcon.setImageResource(getCategoryIcon(detail.categoryName));
        holder.ivCategoryIcon.setContentDescription(detail.categoryName + "图标");
        holder.progressCategoryPercentage.setMax(10000);
        holder.progressCategoryPercentage.setProgress(Math.round(detail.percentage * 100f));
        holder.progressCategoryPercentage.setProgressTintList(ColorStateList.valueOf(detail.color));
        holder.itemView.setContentDescription(detail.categoryName + "，" + detail.billCount
                + "笔，金额" + amountText + "，占比" + percentageText + "，查看账单");
        holder.itemView.setOnClickListener(v -> openCategoryBills(v.getContext(), detail));
    }

    private void openCategoryBills(Context context, CategoryDetail detail) {
        Intent intent = new Intent(context, CategoriesBillViewActivity.class);
        intent.putExtra("categoryName", detail.categoryName);
        intent.putExtra("year", currentYear);
        intent.putExtra("month", currentMonth);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_REDESIGN, true);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_INCOME_TYPE, incomeType);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_MEMBER_FILTER, memberFilter);
        intent.putExtra(CategoriesBillViewActivity.EXTRA_REPORT_USER_ROLE, currentUserRole);
        context.startActivity(intent);
    }

    private int getCategoryIcon(String categoryName) {
        if ("餐饮".equals(categoryName)) {
            return R.drawable.img_category_food;
        }
        return CategoryIconMapper.getIconForCategory(categoryName);
    }

    @Override
    public int getItemCount() {
        return categoryDetails.size();
    }

    public void updateData(List<CategoryDetail> newCategoryDetails) {
        List<CategoryDetail> oldList = new ArrayList<>(categoryDetails);
        List<CategoryDetail> nextList = newCategoryDetails != null
                ? new ArrayList<>(newCategoryDetails) : new ArrayList<>();
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return Objects.equals(oldList.get(oldPos).categoryName, nextList.get(newPos).categoryName);
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                CategoryDetail a = oldList.get(oldPos);
                CategoryDetail b = nextList.get(newPos);
                return Objects.equals(a.categoryName, b.categoryName)
                        && a.billCount == b.billCount
                        && Double.compare(a.amount, b.amount) == 0
                        && Float.compare(a.percentage, b.percentage) == 0
                        && a.color == b.color;
            }
        });
        categoryDetails.clear();
        categoryDetails.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    public void updateDrillDownContext(int year, int month, int type, String filter, int userRole) {
        currentYear = year;
        currentMonth = month;
        incomeType = type;
        memberFilter = filter;
        currentUserRole = userRole;
    }

    public void updateYearMonth(int year, int month) {
        currentYear = year;
        currentMonth = month;
    }

    static String formatMoney(double amount, boolean withDecimals) {
        NumberFormat formatter = NumberFormat.getNumberInstance(Locale.CHINA);
        formatter.setGroupingUsed(true);
        formatter.setMinimumFractionDigits(withDecimals ? 2 : 0);
        formatter.setMaximumFractionDigits(withDecimals ? 2 : 0);
        return "¥" + formatter.format(amount);
    }

    static class CategoryViewHolder extends RecyclerView.ViewHolder {
        final TextView tvCategoryName;
        final TextView tvBillCount;
        final TextView tvCategoryAmount;
        final TextView tvCategoryPercentage;
        final ImageView ivCategoryIcon;
        final ProgressBar progressCategoryPercentage;

        CategoryViewHolder(@NonNull View itemView) {
            super(itemView);
            tvCategoryName = itemView.findViewById(R.id.tv_category_name);
            tvBillCount = itemView.findViewById(R.id.tv_bill_count);
            tvCategoryAmount = itemView.findViewById(R.id.tv_category_amount);
            tvCategoryPercentage = itemView.findViewById(R.id.tv_category_percentage);
            ivCategoryIcon = itemView.findViewById(R.id.iv_category_icon);
            progressCategoryPercentage = itemView.findViewById(R.id.progress_category_percentage);
        }
    }

    public static class CategoryDetail {
        private final String categoryName;
        private final int billCount;
        private final float amount;
        private final float percentage;
        private final int color;

        public CategoryDetail(String categoryName, int billCount, float amount, float percentage, int color) {
            this.categoryName = categoryName;
            this.billCount = billCount;
            this.amount = amount;
            this.percentage = percentage;
            this.color = color;
        }

        public String getCategoryName() {
            return categoryName;
        }

        public int getBillCount() {
            return billCount;
        }

        public float getAmount() {
            return amount;
        }

        public float getPercentage() {
            return percentage;
        }

        public int getColor() {
            return color;
        }
    }
}
