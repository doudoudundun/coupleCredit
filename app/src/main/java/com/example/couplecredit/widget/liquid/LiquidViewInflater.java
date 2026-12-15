package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatButton;

import com.google.android.material.theme.MaterialComponentsViewInflater;

/**
 * 全局液态玻璃视图充气器（通过主题 {@code viewInflaterClass} 统一接入）。
 *
 * <p>遵循极简克制原则，仅拦截悬浮交互控件层：
 * <ul>
 *   <li>{@code <Button>} → {@link LiquidButton}（保留 {@code <android.widget.Button>} 显式豁免）</li>
 *   <li>{@code <FloatingActionButton>} → {@link LiquidFloatingActionButton}</li>
 *   <li>{@code <ExtendedFloatingActionButton>} → {@link LiquidExtendedFab}</li>
 *   <li>{@code <TabLayout>} → {@link LiquidTabLayout}</li>
 * </ul>
 * 底层画布、纯文本列表与普通卡片容器不做玻璃化。
 */
public class LiquidViewInflater extends MaterialComponentsViewInflater {

    private static final String TAG_FAB =
            "com.google.android.material.floatingactionbutton.FloatingActionButton";
    private static final String TAG_EXTENDED_FAB =
            "com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton";
    private static final String TAG_TAB_LAYOUT =
            "com.google.android.material.tabs.TabLayout";

    @NonNull
    @Override
    protected AppCompatButton createButton(@NonNull Context context, @NonNull AttributeSet attrs) {
        return new LiquidButton(context, attrs);
    }

    @Nullable
    @Override
    protected View createView(Context context, String name, AttributeSet attrs) {
        if (TAG_FAB.equals(name)) {
            return new LiquidFloatingActionButton(context, attrs);
        }
        if (TAG_EXTENDED_FAB.equals(name)) {
            return new LiquidExtendedFab(context, attrs);
        }
        if (TAG_TAB_LAYOUT.equals(name)) {
            return new LiquidTabLayout(context, attrs);
        }
        return super.createView(context, name, attrs);
    }
}
