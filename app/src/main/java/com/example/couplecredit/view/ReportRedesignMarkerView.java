package com.example.couplecredit.view;

import android.content.Context;
import android.widget.TextView;

import com.example.couplecredit.R;
import com.github.mikephil.charting.components.MarkerView;
import com.github.mikephil.charting.data.Entry;
import com.github.mikephil.charting.highlight.Highlight;
import com.github.mikephil.charting.utils.MPPointF;

import java.text.NumberFormat;
import java.util.Locale;

/** 折线点值只在点击后展示，避免整月金额标签互相遮挡。 */
public class ReportRedesignMarkerView extends MarkerView {
    private final TextView tvMarkerValue;

    public ReportRedesignMarkerView(Context context) {
        super(context, R.layout.report_redesign_chart_marker);
        tvMarkerValue = findViewById(R.id.tv_marker_value);
    }

    @Override
    public void refreshContent(Entry entry, Highlight highlight) {
        NumberFormat formatter = NumberFormat.getNumberInstance(Locale.CHINA);
        formatter.setMinimumFractionDigits(2);
        formatter.setMaximumFractionDigits(2);
        tvMarkerValue.setText(((int) entry.getX()) + "日\n¥" + formatter.format(entry.getY()));
        super.refreshContent(entry, highlight);
    }

    @Override
    public MPPointF getOffset() {
        return new MPPointF(-getWidth() / 2f, -getHeight() - 12f);
    }
}
