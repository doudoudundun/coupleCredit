package com.example.couplecredit.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.model.BillBean;
import com.example.couplecredit.utils.ReportBillListLogic;
import com.example.couplecredit.utils.ReportMemberContext;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** 报表专属日期分组账单列表；真实 billId 与编辑流程仍由 Activity 处理。 */
public class ReportBillAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    public interface OnItemClickListener {
        void onItemClick(BillBean bill);
    }

    private final Context context;
    private final List<Object> items = new ArrayList<>();
    private final OnItemClickListener listener;
    private ReportMemberContext memberContext;

    public ReportBillAdapter(Context context, List<Object> items, ReportMemberContext memberContext,
                             OnItemClickListener listener) {
        this.context = context;
        this.items.addAll(snapshotItems(items));
        this.memberContext = memberContext;
        this.listener = listener;
    }

    public void setMemberContext(ReportMemberContext memberContext) {
        this.memberContext = memberContext;
        if (!items.isEmpty()) {
            notifyItemRangeChanged(0, items.size());
        }
    }

    public void submitItems(List<Object> newItems) {
        List<Object> oldList = new ArrayList<>(items);
        List<Object> nextList = snapshotItems(newItems);
        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                return Objects.equals(extractGroupKey(oldList.get(oldPos)), extractGroupKey(nextList.get(newPos)));
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                return sameDateGroup(oldList.get(oldPos), nextList.get(newPos));
            }
        });
        items.clear();
        items.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    @SuppressWarnings("unchecked")
    private static List<Object> snapshotItems(List<Object> source) {
        List<Object> copy = new ArrayList<>();
        if (source == null) return copy;
        for (Object obj : source) {
            if (obj instanceof Map) {
                Map<String, List<BillBean>> map = (Map<String, List<BillBean>>) obj;
                Map<String, List<BillBean>> cloned = new LinkedHashMap<>();
                for (Map.Entry<String, List<BillBean>> e : map.entrySet()) {
                    cloned.put(e.getKey(), e.getValue() != null ? new ArrayList<>(e.getValue()) : Collections.emptyList());
                }
                copy.add(cloned);
            } else {
                copy.add(obj);
            }
        }
        return copy;
    }

    @SuppressWarnings("unchecked")
    private static String extractGroupKey(Object obj) {
        if (obj instanceof Map) {
            Map<String, List<BillBean>> map = (Map<String, List<BillBean>>) obj;
            if (!map.isEmpty()) return map.keySet().iterator().next();
        }
        return String.valueOf(obj);
    }

    @SuppressWarnings("unchecked")
    private static boolean sameDateGroup(Object a, Object b) {
        if (!(a instanceof Map) || !(b instanceof Map)) return Objects.equals(a, b);
        Map<String, List<BillBean>> mapA = (Map<String, List<BillBean>>) a;
        Map<String, List<BillBean>> mapB = (Map<String, List<BillBean>>) b;
        if (mapA.size() != mapB.size()) return false;
        for (Map.Entry<String, List<BillBean>> e : mapA.entrySet()) {
            List<BillBean> listA = e.getValue();
            List<BillBean> listB = mapB.get(e.getKey());
            if (listA == null || listB == null || listA.size() != listB.size()) return false;
            for (int i = 0; i < listA.size(); i++) {
                BillBean x = listA.get(i);
                BillBean y = listB.get(i);
                if (x.getBillId() != y.getBillId()
                        || Double.compare(x.getFare(), y.getFare()) != 0
                        || x.getIncomeType() != y.getIncomeType()
                        || x.getIsHelp() != y.getIsHelp()
                        || x.getImageCount() != y.getImageCount()
                        || !Objects.equals(x.getTitle(), y.getTitle())
                        || !Objects.equals(x.getCategoryName(), y.getCategoryName())
                        || !Objects.equals(x.getOwner(), y.getOwner())
                        || !Objects.equals(x.getSharedPlanName(), y.getSharedPlanName())) {
                    return false;
                }
            }
        }
        return true;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context)
                .inflate(R.layout.report_redesign_item_date_group, parent, false);
        return new DateGroupViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        DateGroupViewHolder groupHolder = (DateGroupViewHolder) holder;
        Map<String, List<BillBean>> dateGroup = (Map<String, List<BillBean>>) items.get(position);
        Map.Entry<String, List<BillBean>> entry = dateGroup.entrySet().iterator().next();
        String date = entry.getKey();
        List<BillBean> bills = entry.getValue();

        groupHolder.tvDate.setText(formatDate(date));
        groupHolder.tvDateTotal.setText(ReportBillListLogic.formatMoney(
                ReportBillListLogic.sum(bills)));
        groupHolder.llBillsContainer.removeAllViews();
        for (BillBean bill : bills) {
            View billView = LayoutInflater.from(context).inflate(
                    R.layout.report_redesign_item_bill, groupHolder.llBillsContainer, false);
            bindBill(billView, bill);
            groupHolder.llBillsContainer.addView(billView);
        }
    }

    private void bindBill(View billView, BillBean bill) {
        TextView tvCategory = billView.findViewById(R.id.tv_category_name);
        TextView tvOwner = billView.findViewById(R.id.tv_owner);
        TextView tvAmount = billView.findViewById(R.id.tv_amount);
        ImageView ivIcon = billView.findViewById(R.id.iv_category_icon);
        LinearLayout imageBadge = billView.findViewById(R.id.ll_image_badge);
        TextView imageCount = billView.findViewById(R.id.tv_image_count);

        String category = bill.getCategoryName();
        tvCategory.setText(category);
        String note = bill.getTitle() == null ? "" : bill.getTitle().trim();
        String owner = ownerText(bill);
        tvOwner.setText(note.isEmpty() || note.equals(category) ? owner : note + " · " + owner);
        String sign = bill.getIncomeType() == 1 ? "+" : "-";
        tvAmount.setText(sign + ReportBillListLogic.formatMoney(
                ReportBillListLogic.sum(java.util.Collections.singletonList(bill))));
        tvAmount.setContentDescription((bill.getIncomeType() == 1 ? "收入" : "支出")
                + ReportBillListLogic.formatMoney(
                ReportBillListLogic.sum(java.util.Collections.singletonList(bill))));
        ivIcon.setImageResource(bill.getIconResId());
        ivIcon.setContentDescription(category + "图标");

        int count = bill.getImageCount();
        imageBadge.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
        imageCount.setText(String.valueOf(count));
        billView.setContentDescription(category + "，" + tvOwner.getText() + "，"
                + tvAmount.getText() + "，查看账单详情");
        billView.setOnClickListener(v -> {
            if (listener != null) listener.onItemClick(bill);
        });
    }

    private String ownerText(BillBean bill) {
        String label = memberContext.ownerLabel(bill.getOwner());
        if (bill.getIsHelp() == 1) label += "（帮）";
        String planName = bill.getSharedPlanName();
        if (planName != null && !planName.trim().isEmpty()) {
            label += " · " + planName.trim();
        }
        return label;
    }

    private String formatDate(String date) {
        String[] parts = date.split("-");
        if (parts.length == 3) {
            return Integer.parseInt(parts[1]) + "月" + Integer.parseInt(parts[2]) + "日";
        }
        return date;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class DateGroupViewHolder extends RecyclerView.ViewHolder {
        final TextView tvDate;
        final TextView tvDateTotal;
        final LinearLayout llBillsContainer;

        DateGroupViewHolder(@NonNull View itemView) {
            super(itemView);
            tvDate = itemView.findViewById(R.id.tv_date_header);
            tvDateTotal = itemView.findViewById(R.id.tv_date_total);
            llBillsContainer = itemView.findViewById(R.id.ll_bills_container);
        }
    }
}
