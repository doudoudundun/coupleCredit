package com.example.couplecredit.activity;

import android.graphics.drawable.Drawable;
import android.os.Bundle;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.example.couplecredit.R;
import com.example.couplecredit.widget.liquid.LiquidGlassBar;
import com.example.couplecredit.widget.liquid.LiquidSegmentedControl;

import java.util.ArrayList;
import java.util.List;

/**
 * Apple Liquid Glass 组件库交互展示页（保留品牌绿 #07C160）。
 *
 * <p>遵循规范：纯白 #FFFFFF 与浅灰 #EFEFF4 交替画布，每格展示单一核心交互控件，
 * 保留充足呼吸感留白，不添加装饰线、水印或技术读数。
 */
public class LiquidGlassDemoActivity extends AppCompatActivity {

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_liquid_glass_demo);

        LiquidSegmentedControl segmented = findViewById(R.id.demo_segmented);
        if (segmented != null) {
            segmented.setSegments("账单", "报表", "计划");
            segmented.setSelectedIndex(0, false);
        }

        LiquidGlassBar bar = findViewById(R.id.liquid_bar);
        if (bar != null) {
            List<LiquidGlassBar.Item> items = new ArrayList<>();
            items.add(new LiquidGlassBar.Item(icon(R.drawable.ic_money), "记账"));
            items.add(new LiquidGlassBar.Item(icon(R.drawable.ic_inventory), "库存"));
            items.add(new LiquidGlassBar.Item(icon(R.drawable.ic_todo), "待办"));
            items.add(new LiquidGlassBar.Item(icon(R.drawable.ic_profile), "我的"));
            bar.setItems(items);
            bar.setSelectedIndex(0);
        }
    }

    private Drawable icon(int res) {
        Drawable d = ContextCompat.getDrawable(this, res);
        return d != null ? d.mutate() : null;
    }
}
