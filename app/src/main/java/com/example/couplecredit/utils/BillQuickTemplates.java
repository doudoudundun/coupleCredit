package com.example.couplecredit.utils;

import android.content.Context;
import android.content.SharedPreferences;

import com.example.couplecredit.model.BillBean;
import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 本地「快捷复记」高频账单模板推断器（纯本地计算，零额外网络请求，离线可用）。
 * 结合首页已加载账单与近期手动保存记录，按「频次优先 + 最近使用」提取每个方向最多 5 个一键复记胶囊。
 */
public final class BillQuickTemplates {

    private static final String PREFS_NAME = "couplecredit_quick_bill_templates_v1";
    private static final String KEY_PREFIX = "records_u_";
    private static final int MAX_STORED_RECORDS = 80;
    private static final Gson GSON = new Gson();
    private static final Type RECORD_LIST_TYPE = new TypeToken<List<Record>>() {}.getType();

    private BillQuickTemplates() {}

    public static final class Record {
        public final int incomeType; // 0=支出, 1=收入
        public final String category;
        public final String title; // 与 category 相同时归一化为 ""
        public final long amountCents;
        public final String owner; // "自己" / "对方" / "共同"
        public final long timestampMs;
        public final String sourceKey; // 用于去重首页重复播种（如 "bill:123"）

        public Record(int incomeType, String category, String title, long amountCents,
                      String owner, long timestampMs, String sourceKey) {
            this.incomeType = incomeType == 1 ? 1 : 0;
            this.category = normalizeText(category);
            String normTitle = normalizeText(title);
            this.title = normTitle.equals(this.category) ? "" : normTitle;
            this.amountCents = amountCents;
            this.owner = normalizeOwner(owner);
            this.timestampMs = timestampMs;
            this.sourceKey = sourceKey == null ? "" : sourceKey;
        }
    }

    public static final class Template {
        public final int incomeType;
        public final String category;
        public final String title;
        public final long amountCents;
        public final String owner;
        public final int count;
        public final long lastUsedMs;

        public Template(int incomeType, String category, String title, long amountCents,
                        String owner, int count, long lastUsedMs) {
            this.incomeType = incomeType;
            this.category = category;
            this.title = title;
            this.amountCents = amountCents;
            this.owner = owner;
            this.count = count;
            this.lastUsedMs = lastUsedMs;
        }

        /** 紧凑胶囊展示名（优先展示备注，否则展示分类）+ 金额，例如 "拿铁 ¥18" 或 "饮品 ¥18"。 */
        public String displayLabel() {
            String name = (title != null && !title.isEmpty()) ? title : category;
            return name + " ¥" + BillCalculator.centsToYuanCompact(amountCents);
        }

        public String amountInput() {
            return BillCalculator.centsToYuanCompact(amountCents);
        }
    }

    /**
     * 纯算法：从记录列表中提炼高频快捷模板。
     * 1. 先按精确签名 (incomeType, category, title, amountCents, owner) 聚合计数与最近时间；
     * 2. 按 count 降序、lastUsedMs 降序排序；
     * 3. 对相同 (category, title) 仅保留排名最高的一个金额，避免同一类目刷屏占满 5 个位置。
     */
    public static List<Template> rankTemplates(List<Record> records, int incomeType, int limit) {
        if (records == null || records.isEmpty() || limit <= 0) {
            return Collections.emptyList();
        }
        int targetType = incomeType == 1 ? 1 : 0;
        Map<String, Bucket> buckets = new LinkedHashMap<>();
        for (Record r : records) {
            if (r == null || r.incomeType != targetType) continue;
            if (r.amountCents <= 0L) continue;
            String cat = normalizeText(r.category);
            if (cat.isEmpty()) continue;
            String rawTitle = normalizeText(r.title);
            String title = rawTitle.equals(cat) ? "" : rawTitle;
            String owner = normalizeOwner(r.owner);

            String key = targetType + "|" + cat + "|" + title.toLowerCase(Locale.ROOT)
                    + "|" + r.amountCents + "|" + owner;
            Bucket bucket = buckets.get(key);
            if (bucket == null) {
                bucket = new Bucket(targetType, cat, title, r.amountCents, owner, r.timestampMs);
                buckets.put(key, bucket);
            } else {
                bucket.count += 1;
                if (r.timestampMs > bucket.lastUsedMs) {
                    bucket.lastUsedMs = r.timestampMs;
                }
            }
        }

        if (buckets.isEmpty()) {
            return Collections.emptyList();
        }

        List<Bucket> sorted = new ArrayList<>(buckets.values());
        Collections.sort(sorted, new Comparator<Bucket>() {
            @Override
            public int compare(Bucket a, Bucket b) {
                int c = Integer.compare(b.count, a.count);
                if (c != 0) return c;
                int t = Long.compare(b.lastUsedMs, a.lastUsedMs);
                if (t != 0) return t;
                return a.category.compareTo(b.category);
            }
        });

        List<Template> out = new ArrayList<>(Math.min(limit, sorted.size()));
        Set<String> seenDisplaySlot = new HashSet<>();
        for (Bucket b : sorted) {
            String slotKey = b.category + "|" + b.title.toLowerCase(Locale.ROOT);
            if (!seenDisplaySlot.add(slotKey)) {
                continue;
            }
            out.add(new Template(b.incomeType, b.category, b.title, b.amountCents, b.owner, b.count, b.lastUsedMs));
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    /** 记录用户刚刚保存的一笔账单，立即可在「快捷复记」中复用。 */
    public static void recordSavedBill(Context context, int userId, int incomeType, String category,
                                       String title, long amountCents, String owner) {
        if (context == null || userId <= 0 || amountCents <= 0L) return;
        String cat = normalizeText(category);
        if (cat.isEmpty()) return;
        synchronized (BillQuickTemplates.class) {
            List<Record> list = readRecordsLocked(context, userId);
            long now = System.currentTimeMillis();
            list.add(0, new Record(incomeType, cat, title, amountCents, owner, now, "save:" + now));
            trimAndWriteLocked(context, userId, list);
        }
    }

    /** 使用首页当前月已加载账单为老用户自动播种快捷模板（按 billId 去重，不覆盖用户手动记录）。 */
    public static void seedFromBills(Context context, int userId, List<BillBean> bills) {
        if (context == null || userId <= 0 || bills == null || bills.isEmpty()) return;
        synchronized (BillQuickTemplates.class) {
            List<Record> existing = readRecordsLocked(context, userId);
            Set<String> knownKeys = new HashSet<>();
            for (Record r : existing) {
                if (r != null && r.sourceKey != null && !r.sourceKey.isEmpty()) {
                    knownKeys.add(r.sourceKey);
                }
            }
            boolean changed = false;
            Calendar cal = Calendar.getInstance();
            for (BillBean b : bills) {
                if (b == null || b.getBillId() <= 0) continue;
                String sourceKey = "bill:" + b.getBillId();
                if (!knownKeys.add(sourceKey)) continue;
                long cents = Math.round(b.getFare() * 100.0);
                if (cents <= 0L) continue;
                String cat = normalizeText(b.getCategoryName());
                if (cat.isEmpty()) continue;
                String owner = b.getOwner() == 3 ? "共同" : (b.getIsHelp() == 1 ? "对方" : "自己");
                cal.clear();
                int hour = 0, min = 0, sec = 0;
                String t = b.getTime();
                if (t != null && t.length() >= 5) {
                    try {
                        String[] tp = t.trim().split(":");
                        if (tp.length >= 2) {
                            hour = Integer.parseInt(tp[0]);
                            min = Integer.parseInt(tp[1]);
                            if (tp.length >= 3) sec = Integer.parseInt(tp[2].substring(0, Math.min(2, tp[2].length())));
                        }
                    } catch (Exception ignored) {}
                }
                cal.set(b.getYear(), Math.max(0, b.getMonth() - 1), Math.max(1, b.getDay()), hour, min, sec);
                existing.add(new Record(b.getIncomeType(), cat, b.getTitle(), cents, owner,
                        cal.getTimeInMillis(), sourceKey));
                changed = true;
            }
            if (changed) {
                Collections.sort(existing, (a, b) -> Long.compare(
                        b == null ? 0L : b.timestampMs,
                        a == null ? 0L : a.timestampMs));
                trimAndWriteLocked(context, userId, existing);
            }
        }
    }

    /** 读取指定用户的快捷复记模板。 */
    public static List<Template> loadTemplates(Context context, int userId, int incomeType, int limit) {
        if (context == null || userId <= 0) {
            return Collections.emptyList();
        }
        synchronized (BillQuickTemplates.class) {
            List<Record> records = readRecordsLocked(context, userId);
            return rankTemplates(records, incomeType, limit);
        }
    }

    private static List<Record> readRecordsLocked(Context context, int userId) {
        try {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            String json = prefs.getString(KEY_PREFIX + userId, null);
            if (json == null || json.isEmpty()) {
                return new ArrayList<>();
            }
            List<Record> parsed = GSON.fromJson(json, RECORD_LIST_TYPE);
            return parsed != null ? new ArrayList<>(parsed) : new ArrayList<>();
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
    }

    private static void trimAndWriteLocked(Context context, int userId, List<Record> list) {
        List<Record> trimmed = list.size() > MAX_STORED_RECORDS
                ? new ArrayList<>(list.subList(0, MAX_STORED_RECORDS))
                : list;
        try {
            SharedPreferences prefs = context.getApplicationContext()
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
            prefs.edit().putString(KEY_PREFIX + userId, GSON.toJson(trimmed)).apply();
        } catch (Exception ignored) {
            // 本地快捷模板属于体验增强，写入异常静默降级
        }
    }

    private static String normalizeText(String value) {
        return value == null ? "" : value.trim();
    }

    private static String normalizeOwner(String value) {
        if ("对方".equals(value) || "共同".equals(value)) {
            return value;
        }
        return "自己";
    }

    private static final class Bucket {
        final int incomeType;
        final String category;
        final String title;
        final long amountCents;
        final String owner;
        int count = 1;
        long lastUsedMs;

        Bucket(int incomeType, String category, String title, long amountCents, String owner, long ts) {
            this.incomeType = incomeType;
            this.category = category;
            this.title = title;
            this.amountCents = amountCents;
            this.owner = owner;
            this.lastUsedMs = ts;
        }
    }
}
