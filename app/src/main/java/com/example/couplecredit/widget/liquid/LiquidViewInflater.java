package com.example.couplecredit.widget.liquid;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatButton;
import androidx.appcompat.widget.AppCompatEditText;
import androidx.appcompat.widget.AppCompatImageButton;
import androidx.appcompat.widget.AppCompatSeekBar;

import com.google.android.material.theme.MaterialComponentsViewInflater;

/**
 * 全局液态玻璃视图充气器（通过主题 {@code viewInflaterClass} 统一接入）。
 *
 * <p>大规模自动将全应用悬浮交互控件层升级为 Apple Liquid Glass 原生组件，同时保持 100% 类型兼容：
 * <ul>
 *   <li>{@code <Button>} / {@code <AppCompatButton>} / {@code <MaterialButton>} → {@link LiquidButton}</li>
 *   <li>{@code <ImageButton>} / {@code <AppCompatImageButton>} → {@link LiquidImageButton}</li>
 *   <li>{@code <EditText>} / {@code <AppCompatEditText>} → {@link LiquidEditText}</li>
 *   <li>{@code <SwitchCompat>} → {@link LiquidSwitch}</li>
 *   <li>{@code <SeekBar>} / {@code <AppCompatSeekBar>} → {@link LiquidSeekBar}</li>
 *   <li>{@code <FloatingActionButton>} → {@link LiquidFloatingActionButton}</li>
 *   <li>{@code <ExtendedFloatingActionButton>} → {@link LiquidExtendedFab}</li>
 *   <li>{@code <TabLayout>} → {@link LiquidTabLayout}</li>
 * </ul>
 */
public class LiquidViewInflater extends MaterialComponentsViewInflater {

    private static final String TAG_APPCOMPAT_BUTTON =
            "androidx.appcompat.widget.AppCompatButton";
    private static final String TAG_MATERIAL_BUTTON =
            "com.google.android.material.button.MaterialButton";
    private static final String TAG_APPCOMPAT_IMAGE_BUTTON =
            "androidx.appcompat.widget.AppCompatImageButton";
    private static final String TAG_APPCOMPAT_EDIT_TEXT =
            "androidx.appcompat.widget.AppCompatEditText";
    private static final String TAG_SWITCH_COMPAT =
            "androidx.appcompat.widget.SwitchCompat";
    private static final String TAG_APPCOMPAT_SEEK_BAR =
            "androidx.appcompat.widget.AppCompatSeekBar";
    private static final String TAG_FAB =
            "com.google.android.material.floatingactionbutton.FloatingActionButton";
    private static final String TAG_EXTENDED_FAB =
            "com.google.android.material.floatingactionbutton.ExtendedFloatingActionButton";
    private static final String TAG_TAB_LAYOUT =
            "com.google.android.material.tabs.TabLayout";
    private static final String TAG_CARD_VIEW =
            "androidx.cardview.widget.CardView";
    private static final String TAG_MATERIAL_CARD_VIEW =
            "com.google.android.material.card.MaterialCardView";

    @NonNull
    @Override
    protected AppCompatButton createButton(@NonNull Context context, @NonNull AttributeSet attrs) {
        return new LiquidButton(context, attrs);
    }

    @NonNull
    @Override
    protected AppCompatImageButton createImageButton(@NonNull Context context, @NonNull AttributeSet attrs) {
        return new LiquidImageButton(context, attrs);
    }

    @NonNull
    @Override
    protected AppCompatEditText createEditText(@NonNull Context context, @NonNull AttributeSet attrs) {
        return new LiquidEditText(context, attrs);
    }

    @NonNull
    @Override
    protected AppCompatSeekBar createSeekBar(@NonNull Context context, @NonNull AttributeSet attrs) {
        return new LiquidSeekBar(context, attrs);
    }

    @Nullable
    @Override
    protected View createView(Context context, String name, AttributeSet attrs) {
        if (TAG_APPCOMPAT_BUTTON.equals(name) || TAG_MATERIAL_BUTTON.equals(name)) {
            return new LiquidButton(context, attrs);
        }
        if (TAG_APPCOMPAT_IMAGE_BUTTON.equals(name)) {
            return new LiquidImageButton(context, attrs);
        }
        if (TAG_APPCOMPAT_EDIT_TEXT.equals(name)) {
            return new LiquidEditText(context, attrs);
        }
        if (TAG_SWITCH_COMPAT.equals(name)) {
            return new LiquidSwitch(context, attrs);
        }
        if (TAG_APPCOMPAT_SEEK_BAR.equals(name)) {
            return new LiquidSeekBar(context, attrs);
        }
        if (TAG_FAB.equals(name)) {
            return new LiquidFloatingActionButton(context, attrs);
        }
        if (TAG_EXTENDED_FAB.equals(name)) {
            return new LiquidExtendedFab(context, attrs);
        }
        if (TAG_TAB_LAYOUT.equals(name)) {
            return new LiquidTabLayout(context, attrs);
        }
        if (TAG_CARD_VIEW.equals(name)) {
            return new LiquidCardView(context, attrs);
        }
        if (TAG_MATERIAL_CARD_VIEW.equals(name)) {
            return new LiquidMaterialCardView(context, attrs);
        }
        return super.createView(context, name, attrs);
    }
}
