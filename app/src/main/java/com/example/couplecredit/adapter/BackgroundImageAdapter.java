package com.example.couplecredit.adapter;

import android.content.Context;
import android.content.res.ColorStateList;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.example.couplecredit.R;

import java.util.List;

/**
 * 背景图片网格适配器（Silk & Ceramic 柔瓷色块与精选壁纸瓷砖）
 */
public class BackgroundImageAdapter extends BaseAdapter {

    private final Context context;
    private final List<Integer> backgroundImages;
    private final LayoutInflater inflater;
    private int selectedResId = -1;

    public BackgroundImageAdapter(Context context, List<Integer> backgroundImages) {
        this.context = context;
        this.backgroundImages = backgroundImages;
        this.inflater = LayoutInflater.from(context);
    }

    public void setSelectedResId(int selectedResId) {
        this.selectedResId = selectedResId;
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return backgroundImages.size();
    }

    @Override
    public Object getItem(int position) {
        return backgroundImages.get(position);
    }

    @Override
    public long getItemId(int position) {
        return position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_background_image, parent, false);
            holder = new ViewHolder();
            holder.imageView = convertView.findViewById(R.id.iv_background);
            holder.llColorSwatch = convertView.findViewById(R.id.ll_color_swatch);
            holder.viewColorOrb = convertView.findViewById(R.id.view_color_orb);
            holder.tvSwatchLabel = convertView.findViewById(R.id.tv_swatch_label);
            holder.viewSelectedBorder = convertView.findViewById(R.id.view_selected_border);
            holder.tvSelectedBadge = convertView.findViewById(R.id.tv_selected_badge);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        int resId = backgroundImages.get(position);
        SwatchMeta swatch = swatchFor(resId);
        if (swatch != null) {
            holder.imageView.setVisibility(View.GONE);
            holder.llColorSwatch.setVisibility(View.VISIBLE);
            holder.llColorSwatch.setBackgroundColor(swatch.surfaceColor);
            holder.viewColorOrb.setBackgroundTintList(ColorStateList.valueOf(swatch.orbColor));
            holder.tvSwatchLabel.setText(swatch.label);
        } else {
            holder.llColorSwatch.setVisibility(View.GONE);
            holder.imageView.setVisibility(View.VISIBLE);
            holder.imageView.setImageResource(resId);
        }

        boolean isSelected = resId == selectedResId;
        holder.viewSelectedBorder.setVisibility(isSelected ? View.VISIBLE : View.GONE);
        holder.tvSelectedBadge.setVisibility(isSelected ? View.VISIBLE : View.GONE);
        return convertView;
    }

    public static SwatchMeta swatchFor(int resId) {
        if (resId == R.drawable.circle_bg_pink) return new SwatchMeta(0xFFFFF0F5, 0xFFF5A9B8, "柔雾粉");
        if (resId == R.drawable.circle_bg_blue) return new SwatchMeta(0xFFEDF5FC, 0xFF9AC5EE, "晴空蓝");
        if (resId == R.drawable.circle_bg_green) return new SwatchMeta(0xFFEAF8EF, 0xFF8CD6A9, "薄荷绿");
        if (resId == R.drawable.circle_bg_purple) return new SwatchMeta(0xFFF3EDFC, 0xFFBFA5EB, "薰衣草");
        if (resId == R.drawable.circle_bg_orange) return new SwatchMeta(0xFFFFF5E8, 0xFFF2BE85, "暖杏橙");
        if (resId == R.drawable.circle_bg_teal) return new SwatchMeta(0xFFE9F6F4, 0xFF86CEC5, "海盐青");
        return null;
    }

    public static final class SwatchMeta {
        public final int surfaceColor;
        public final int orbColor;
        public final String label;

        SwatchMeta(int surfaceColor, int orbColor, String label) {
            this.surfaceColor = surfaceColor;
            this.orbColor = orbColor;
            this.label = label;
        }
    }

    static class ViewHolder {
        ImageView imageView;
        LinearLayout llColorSwatch;
        View viewColorOrb;
        TextView tvSwatchLabel;
        View viewSelectedBorder;
        TextView tvSelectedBadge;
    }
}
