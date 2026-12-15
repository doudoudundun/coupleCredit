package com.example.couplecredit.autobill;

import org.junit.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.Assert.assertEquals;

/**
 * 验证本地分类推荐器（商户记忆优先 + 关键词规则兜底）。
 */
public class AutoBillCategoryMatcherTest {

    private static final class MemoryKeyValueStore implements KeyValueStore {
        private final Map<String, String> map = new HashMap<>();

        @Override
        public String getString(String key, String defaultValue) {
            return map.containsKey(key) ? map.get(key) : defaultValue;
        }

        @Override
        public void putString(String key, String value) {
            map.put(key, value);
        }

        @Override
        public boolean getBoolean(String key, boolean defaultValue) {
            return map.containsKey(key) ? "true".equals(map.get(key)) : defaultValue;
        }

        @Override
        public void putBoolean(String key, boolean value) {
            map.put(key, String.valueOf(value));
        }

        @Override
        public void remove(String key) {
            map.remove(key);
        }
    }

    @Test
    public void rememberedMerchantRuleOverridesKeywordRulesAndRespectsDirection() {
        AutoBillLocalStore store = new AutoBillLocalStore(new MemoryKeyValueStore());
        store.saveMerchantCategory("瑞幸咖啡", 0, "日常");

        assertEquals("日常", AutoBillCategoryMatcher.suggestCategory(store, "瑞幸咖啡", "微信支付 ¥16.00", 0));
        // 收入方向不串用支出方向的商户记忆
        assertEquals("其他", AutoBillCategoryMatcher.suggestCategory(store, "瑞幸咖啡", "微信收款 ¥16.00", 1));
    }

    @Test
    public void expenseKeywordsMapToStandardCategories() {
        assertEquals("饮品", AutoBillCategoryMatcher.suggestCategory(null, "星巴克", "支付成功¥32.00", 0));
        assertEquals("餐品", AutoBillCategoryMatcher.suggestCategory(null, "麦当劳", "支付成功¥28.50", 0));
        assertEquals("水果", AutoBillCategoryMatcher.suggestCategory(null, "百果园", "支付成功¥45.00", 0));
        assertEquals("停车", AutoBillCategoryMatcher.suggestCategory(null, "万象城停车场", "缴费¥10.00", 0));
        assertEquals("交通", AutoBillCategoryMatcher.suggestCategory(null, "滴滴出行", "车费¥19.80", 0));
        assertEquals("购物", AutoBillCategoryMatcher.suggestCategory(null, "盒马鲜生", "支付成功¥88.00", 0));
        assertEquals("娱乐", AutoBillCategoryMatcher.suggestCategory(null, "猫眼电影", "消费¥59.00", 0));
        assertEquals("医疗", AutoBillCategoryMatcher.suggestCategory(null, "海王星辰大药房", "消费¥24.00", 0));
        assertEquals("通讯", AutoBillCategoryMatcher.suggestCategory(null, "中国移动", "充值¥50.00", 0));
        assertEquals("住宿", AutoBillCategoryMatcher.suggestCategory(null, "亚朵酒店", "消费¥399.00", 0));
        assertEquals("会员", AutoBillCategoryMatcher.suggestCategory(null, "哔哩哔哩会员", "扣费¥25.00", 0));
        assertEquals("日常", AutoBillCategoryMatcher.suggestCategory(null, "顺丰快递", "支付¥12.00", 0));
        assertEquals("其他", AutoBillCategoryMatcher.suggestCategory(null, "张三的小店", "微信支付¥15.00", 0));
    }

    @Test
    public void incomeKeywordsMapToIncomeCategories() {
        assertEquals("工资", AutoBillCategoryMatcher.suggestCategory(null, "某科技公司", "代发工资¥12000.00", 1));
        assertEquals("礼金", AutoBillCategoryMatcher.suggestCategory(null, null, "收到微信红包¥200.00", 1));
        assertEquals("理财", AutoBillCategoryMatcher.suggestCategory(null, "余额宝", "收益到账¥3.25", 1));
        assertEquals("兼职", AutoBillCategoryMatcher.suggestCategory(null, "兼职报酬", "到账¥500.00", 1));
        assertEquals("其他", AutoBillCategoryMatcher.suggestCategory(null, "朋友", "收款¥30.00", 1));
    }
}
