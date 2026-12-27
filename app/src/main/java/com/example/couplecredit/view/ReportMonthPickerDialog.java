package com.example.couplecredit.view;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.NumberPicker;
import android.widget.TextView;

import com.example.couplecredit.R;

/** 报表专属月份选择器，保留原 2020–2080 年、1–12 月范围。 */
public final class ReportMonthPickerDialog {
    public interface Callback {
        void onMonthSelected(int year, int month);
    }

    private ReportMonthPickerDialog() {
    }

    public static void show(Context context, int currentYear, int currentMonth, Callback callback) {
        Dialog dialog = new Dialog(context);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setContentView(R.layout.report_redesign_dialog_month_picker);

        NumberPicker yearPicker = dialog.findViewById(R.id.np_year);
        NumberPicker monthPicker = dialog.findViewById(R.id.np_month);
        TextView currentMonthView = dialog.findViewById(R.id.tv_report_current_month);
        Button cancelButton = dialog.findViewById(R.id.btn_report_month_cancel);
        Button confirmButton = dialog.findViewById(R.id.btn_report_month_confirm);

        currentMonthView.setText("当前月份：" + currentYear + "年" + currentMonth + "月");
        yearPicker.setMinValue(2020);
        yearPicker.setMaxValue(2080);
        yearPicker.setValue(Math.max(2020, Math.min(2080, currentYear)));
        yearPicker.setWrapSelectorWheel(false);
        yearPicker.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);

        String[] months = new String[12];
        for (int i = 0; i < months.length; i++) months[i] = String.format("%02d", i + 1);
        monthPicker.setMinValue(1);
        monthPicker.setMaxValue(12);
        monthPicker.setDisplayedValues(months);
        monthPicker.setValue(Math.max(1, Math.min(12, currentMonth)));
        monthPicker.setDescendantFocusability(NumberPicker.FOCUS_BLOCK_DESCENDANTS);

        cancelButton.setOnClickListener(v -> dialog.dismiss());
        confirmButton.setOnClickListener(v -> {
            if (callback != null) callback.onMonthSelected(yearPicker.getValue(), monthPicker.getValue());
            dialog.dismiss();
        });

        dialog.show();
        com.example.couplecredit.widget.liquid.LiquidWindowStyler.applyLiquidDialogStyle(dialog);
        Window window = dialog.getWindow();
        if (window != null) {
            int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
            int margin = dp(context, 24);
            window.setLayout(Math.min(dp(context, 311), screenWidth - margin * 2),
                    WindowManager.LayoutParams.WRAP_CONTENT);
        }
    }

    private static int dp(Context context, int value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }
}
