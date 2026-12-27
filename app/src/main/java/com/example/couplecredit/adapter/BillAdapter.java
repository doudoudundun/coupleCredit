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

import com.example.couplecredit.model.BillBean;
import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.utils.NicknameCache;
import com.example.couplecredit.utils.UserInfoManager;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

public class BillAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
    
    private static final int TYPE_DATE_HEADER = 0;
    private static final int TYPE_BILL_ITEM = 1;
    private static final int MAX_ROW_POOL_SIZE = 32;
    
    private final List<Object> items = new ArrayList<>(); // 混合数据：Map<String, List<BillBean>>(日期组) 
    private Context context;
    private final LayoutInflater inflater;
    private final float density;
    private final int dividerColor;
    private final int expenseRedColor;
    private final int incomeGreenColor;
    private final int dividerHeightPx;
    private final int dividerStartMarginPx;
    private final int dividerEndMarginPx;
    private final ArrayDeque<BillRowHolder> recycledRowPool = new ArrayDeque<>(MAX_ROW_POOL_SIZE);
    private OnItemClickListener mListener;
    private int currentUserId = -1;
    private Integer currentRelationshipId = null;
    private int currentUserRole = -1; // 1=邀请者, 2=被邀请者
    
    // 昵称缓存
    private String currentUserNickname = null;
    private String partnerNickname = null;
    private boolean nicknamesCached = false;
    
    // 定义RecyclerView专用的点击监听器接口
    public interface OnItemClickListener {
        void onItemClick(View view, int position, BillBean bill);
    }
    
    public BillAdapter(Context context, List<Object> items, OnItemClickListener listener) {
        this.context = context;
        this.inflater = LayoutInflater.from(context);
        this.density = context.getResources().getDisplayMetrics().density;
        this.dividerColor = context.getResources().getColor(R.color.divider_soft);
        this.expenseRedColor = context.getResources().getColor(R.color.expense_red);
        this.incomeGreenColor = context.getResources().getColor(R.color.brand_green_deep);
        this.dividerHeightPx = Math.max(1, Math.round(0.5f * density));
        this.dividerStartMarginPx = Math.round(68f * density);
        this.dividerEndMarginPx = Math.round(16f * density);
        this.items.addAll(snapshotItems(items));
        this.mListener = listener;
        
        // 获取当前用户信息
        loadCurrentUserInfo();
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
        return obj != null ? obj.toString() : "";
    }

    @SuppressWarnings("unchecked")
    private static boolean sameDateGroup(Object a, Object b) {
        if (!(a instanceof Map) || !(b instanceof Map)) return Objects.equals(a, b);
        Map<String, List<BillBean>> ma = (Map<String, List<BillBean>>) a;
        Map<String, List<BillBean>> mb = (Map<String, List<BillBean>>) b;
        if (ma.size() != mb.size()) return false;
        for (Map.Entry<String, List<BillBean>> entry : ma.entrySet()) {
            List<BillBean> listA = entry.getValue();
            List<BillBean> listB = mb.get(entry.getKey());
            if (listA == null || listB == null || listA.size() != listB.size()) return false;
            for (int i = 0; i < listA.size(); i++) {
                BillBean ba = listA.get(i);
                BillBean bb = listB.get(i);
                if (ba.getBillId() != bb.getBillId()
                        || Double.compare(ba.getFare(), bb.getFare()) != 0
                        || ba.getIncomeType() != bb.getIncomeType()
                        || ba.getOwner() != bb.getOwner()
                        || ba.getIsHelp() != bb.getIsHelp()
                        || ba.getIconResId() != bb.getIconResId()
                        || ba.getImageCount() != bb.getImageCount()
                        || !Objects.equals(ba.getTitle(), bb.getTitle())
                        || !Objects.equals(ba.getCategoryName(), bb.getCategoryName())) {
                    return false;
                }
            }
        }
        return true;
    }
    
    private void loadCurrentUserInfo() {
        UserInfoManager.getCurrentUserInfo(context, new UserInfoManager.UserInfoCallback() {
            @Override
            public void onUserInfoLoaded(int userId, String username, Integer relationshipId) {
                currentUserId = userId;
                currentRelationshipId = relationshipId;

                // 获取用户角色
                AuthApiClient.getCoupleRole(context, userId, new AuthApiClient.CoupleRoleCallback() {
                    @Override
                    public void onResult(boolean hasRelationship, int role, int relId) {
                        if (hasRelationship) {
                            currentUserRole = role;
                        } else {
                            currentUserRole = 1;
                        }
                        preloadNicknames();
                    }

                    @Override
                    public void onError(String error) {
                        currentUserRole = 1;
                        preloadNicknames();
                    }
                });
            }

            @Override
            public void onError(String error) {
                // 获取失败时使用默认值
                currentUserId = UserInfoManager.getCurrentUserId(context);
                currentUserRole = 1;
                preloadNicknames();
            }
        });
    }
    
    private void setOwnerText(TextView tvOwner, BillBean bill) {
        int ownerValue = bill.getOwner();
        boolean isHelp = bill.getIsHelp() == 1;
        String ownerText;

        if (ownerValue == 3) {
            ownerText = "共同";
        } else if (currentRelationshipId == null) {
            ownerText = "自己";
        } else if (currentUserRole != 1 && currentUserRole != 2) {
            ownerText = "自己";
        } else {
            switch (ownerValue) {
                case 1:
                    ownerText = (currentUserRole == 1)
                            ? ((nicknamesCached && currentUserNickname != null) ? currentUserNickname : "自己")
                            : ((nicknamesCached && partnerNickname != null) ? partnerNickname : "对方");
                    break;
                case 2:
                    ownerText = (currentUserRole == 2)
                            ? ((nicknamesCached && currentUserNickname != null) ? currentUserNickname : "自己")
                            : ((nicknamesCached && partnerNickname != null) ? partnerNickname : "对方");
                    break;
                default:
                    ownerText = "未知";
                    break;
            }
        }

        if (isHelp) ownerText += "（帮）";

        String planName = bill.getSharedPlanName();
        if (planName != null && !planName.trim().isEmpty()) {
            ownerText += " · " + planName;
        }

        tvOwner.setText(ownerText);
    }

    // 预加载昵称缓存，避免每次显示账单时都查询数据库
    private void preloadNicknames() {
        if (currentUserId == -1) {
            nicknamesCached = true;
            notifyItemRangeChanged(0, getItemCount());
            return;
        }

        String cachedNickname = NicknameCache.getCachedNickname(context, String.valueOf(currentUserId));
        if (cachedNickname != null) {
            currentUserNickname = cachedNickname;

            if (currentRelationshipId != null) {
                loadPartnerNickname();
            } else {
                nicknamesCached = true;
                notifyItemRangeChanged(0, getItemCount());
            }
            return;
        }
        
        // 缓存不存在或过期，查询API
        AuthApiClient.getUserProfile(context, currentUserId, new AuthApiClient.ProfileCallback() {
            @Override
            public void onSuccess(AuthApiModels.UserProfileData profile) {
                String nickname = profile.nickname;
                String displayName = (nickname != null && !nickname.trim().isEmpty()) ? nickname : "自己";
                currentUserNickname = displayName;

                // 缓存昵称
                NicknameCache.cacheNickname(context, String.valueOf(currentUserId), displayName);

                // 如果有情侣关系，继续获取对方昵称
                if (currentRelationshipId != null) {
                    loadPartnerNickname();
                } else {
                    nicknamesCached = true;
                    notifyItemRangeChanged(0, getItemCount());
                }
            }

            @Override
            public void onError(String e) {
                currentUserNickname = "自己";

                // 即使查询失败也缓存默认值
                NicknameCache.cacheNickname(context, String.valueOf(currentUserId), "自己");

                if (currentRelationshipId != null) {
                    loadPartnerNickname();
                } else {
                    nicknamesCached = true;
                    notifyItemRangeChanged(0, getItemCount());
                }
            }
        });
    }
    
    private void loadPartnerNickname() {
        AuthApiClient.queryCoupleInfo(context, currentUserId, new AuthApiClient.CoupleInfoCallback() {
            @Override
            public void onCoupleFound(int partnerId, String partnerName, String partnerNickname, String partnerAvatarUrl, int relationshipId) {
                BillAdapter.this.partnerNickname = (partnerNickname != null && !partnerNickname.trim().isEmpty()) ? partnerNickname : partnerName;
                if (BillAdapter.this.partnerNickname == null) BillAdapter.this.partnerNickname = "对方";

                nicknamesCached = true;
                notifyItemRangeChanged(0, getItemCount());
            }

            @Override
            public void onNoCoupleFound() {
                partnerNickname = "对方";
                nicknamesCached = true;
                notifyItemRangeChanged(0, getItemCount());
            }

            @Override
            public void onError(String error) {
                partnerNickname = "对方";
                nicknamesCached = true;
                notifyItemRangeChanged(0, getItemCount());
            }
        });
    }
    
    @Override
    public int getItemViewType(int position) {
        // 根据ClassicModelFragment的处理方式，所有项都是日期分组
        return TYPE_DATE_HEADER;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = inflater.inflate(R.layout.item_date_header, parent, false);
        return new DateHeaderViewHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof DateHeaderViewHolder) {
            DateHeaderViewHolder dateHolder = (DateHeaderViewHolder) holder;
            Map<String, List<BillBean>> dateGroup = (Map<String, List<BillBean>>) items.get(position);
            
            // 获取日期和对应的账单列表
            Map.Entry<String, List<BillBean>> entry = dateGroup.entrySet().iterator().next();
            String date = entry.getKey();
            List<BillBean> bills = entry.getValue();
            
            // 设置日期（去掉年份）
            String displayDate = date;
            if (date.length() >= 10 && date.contains("-")) {
                // 假设日期格式为 YYYY-MM-DD，提取 MM-DD 部分
                displayDate = date.substring(5); // 从第5个字符开始，跳过 "YYYY-"
            }
            dateHolder.tvDate.setText(displayDate);
            
            int needed = bills.size();
            List<BillRowHolder> attached = dateHolder.attachedRows;
            // 多余行回收到池中而非销毁重建，滚动期间实现零 XML 充气
            while (attached.size() > needed) {
                BillRowHolder surplus = attached.remove(attached.size() - 1);
                dateHolder.llBillsContainer.removeView(surplus.divider);
                dateHolder.llBillsContainer.removeView(surplus.root);
                if (recycledRowPool.size() < MAX_ROW_POOL_SIZE) {
                    recycledRowPool.addLast(surplus);
                }
            }
            while (attached.size() < needed) {
                BillRowHolder rowHolder = recycledRowPool.pollLast();
                if (rowHolder == null) {
                    View billView = inflater.inflate(R.layout.item_bill, dateHolder.llBillsContainer, false);
                    View divider = new View(context);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, dividerHeightPx);
                    lp.setMarginStart(dividerStartMarginPx);
                    lp.setMarginEnd(dividerEndMarginPx);
                    divider.setLayoutParams(lp);
                    divider.setBackgroundColor(dividerColor);
                    rowHolder = new BillRowHolder(billView, divider);
                    final BillRowHolder clickHolder = rowHolder;
                    billView.setOnClickListener(v -> {
                        if (mListener != null && clickHolder.boundBill != null) {
                            mListener.onItemClick(v, clickHolder.boundPosition, clickHolder.boundBill);
                        }
                    });
                }
                dateHolder.llBillsContainer.addView(rowHolder.root);
                dateHolder.llBillsContainer.addView(rowHolder.divider);
                attached.add(rowHolder);
            }

            for (int i = 0; i < needed; i++) {
                BillBean bill = bills.get(i);
                BillRowHolder row = attached.get(i);
                row.tvKind.setText(bill.getTitle());
                setOwnerText(row.tvOwner, bill);

                int imageCount = bill.getImageCount();
                if (row.llImageBadge != null) {
                    row.llImageBadge.setVisibility(imageCount > 0 ? View.VISIBLE : View.GONE);
                }
                if (row.tvImageCount != null && imageCount > 0) {
                    row.tvImageCount.setText(String.valueOf(imageCount));
                }
                
                int iconRes = bill.getIconResId();
                if (row.boundIconRes != iconRes) {
                    row.boundIconRes = iconRes;
                    row.ivIcon.setImageResource(iconRes);
                }
                
                if (bill.getIncomeType() == 0) { // 支出
                    row.tvMoney.setTextColor(expenseRedColor);
                    row.tvMoney.setText(String.format(Locale.US, "-%.2f", bill.getFare()));
                } else { // 收入
                    row.tvMoney.setTextColor(incomeGreenColor);
                    row.tvMoney.setText(String.format(Locale.US, "+%.2f", bill.getFare()));
                }
                
                row.boundBill = bill;
                row.boundPosition = position;
                row.divider.setVisibility(i < needed - 1 ? View.VISIBLE : View.GONE);
            }
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }
    
    static final class BillRowHolder {
        final View root;
        final View divider;
        final TextView tvKind;
        final TextView tvMoney;
        final TextView tvOwner;
        final ImageView ivIcon;
        final LinearLayout llImageBadge;
        final TextView tvImageCount;
        int boundIconRes;
        BillBean boundBill;
        int boundPosition;

        BillRowHolder(@NonNull View root, @NonNull View divider) {
            this.root = root;
            this.divider = divider;
            this.tvKind = root.findViewById(R.id.tv_category_name);
            this.tvMoney = root.findViewById(R.id.tv_amount);
            this.tvOwner = root.findViewById(R.id.tv_owner);
            this.ivIcon = root.findViewById(R.id.iv_category_icon);
            this.llImageBadge = root.findViewById(R.id.ll_image_badge);
            this.tvImageCount = root.findViewById(R.id.tv_image_count);
            this.ivIcon.setBackground(null);
        }
    }

    static class DateHeaderViewHolder extends RecyclerView.ViewHolder {
        TextView tvDate;
        LinearLayout llBillsContainer;
        final List<BillRowHolder> attachedRows = new ArrayList<>();
        
        public DateHeaderViewHolder(@NonNull View itemView) {
            super(itemView);
            tvDate = itemView.findViewById(R.id.tv_date_header);
            llBillsContainer = itemView.findViewById(R.id.ll_bills_container);
        }
    }
    
    // 账单项ViewHolder（用于聊天模式）

}