package com.example.couplecredit.adapter;

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.PopupWindow;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.RecyclerView;

import com.bumptech.glide.Glide;
import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiModels;
import com.example.couplecredit.config.ApiConfigManager;
import com.example.couplecredit.utils.CalorieFormatUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public class RecipeAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {

    private static final int TYPE_CATEGORY = 0;
    private static final int TYPE_RECIPE = 1;

    public interface RecipeActionListener {
        void onItemClick(AuthApiModels.RecipeItemData item);
        void onAddToCart(AuthApiModels.RecipeItemData item);
        void onEdit(AuthApiModels.RecipeItemData item);
        void onDelete(AuthApiModels.RecipeItemData item);
    }

    private final List<Object> flatList = new ArrayList<>();
    private final RecipeActionListener listener;
    private final List<Integer> categoryPositions = new ArrayList<>();
    private final List<Integer> categoryIds = new ArrayList<>();

    public RecipeAdapter(RecipeActionListener listener) {
        this.listener = listener;
    }

    public void setData(List<AuthApiModels.RecipeCategoryData> categories, List<AuthApiModels.RecipeItemData> allRecipes) {
        List<Object> oldList = new ArrayList<>(flatList);
        List<Object> nextList = new ArrayList<>();
        categoryPositions.clear();
        categoryIds.clear();

        Map<Integer, List<AuthApiModels.RecipeItemData>> byCategory = new LinkedHashMap<>();
        List<AuthApiModels.RecipeItemData> uncategorized = new ArrayList<>();

        for (AuthApiModels.RecipeItemData r : allRecipes) {
            if (r.categoryId != null) {
                byCategory.computeIfAbsent(r.categoryId, k -> new ArrayList<>()).add(r);
            } else {
                uncategorized.add(r);
            }
        }

        for (AuthApiModels.RecipeCategoryData cat : categories) {
            List<AuthApiModels.RecipeItemData> catRecipes = byCategory.get(cat.categoryId);
            categoryPositions.add(nextList.size());
            categoryIds.add(cat.categoryId);
            nextList.add(cat.name);
            if (catRecipes != null && !catRecipes.isEmpty()) {
                nextList.addAll(catRecipes);
            }
        }

        if (!uncategorized.isEmpty()) {
            categoryPositions.add(nextList.size());
            categoryIds.add(0);
            nextList.add("未分类");
            nextList.addAll(uncategorized);
        }

        if (nextList.isEmpty() && !allRecipes.isEmpty()) {
            nextList.addAll(allRecipes);
        }

        DiffUtil.DiffResult diff = DiffUtil.calculateDiff(new DiffUtil.Callback() {
            @Override public int getOldListSize() { return oldList.size(); }
            @Override public int getNewListSize() { return nextList.size(); }
            @Override public boolean areItemsTheSame(int oldPos, int newPos) {
                Object a = oldList.get(oldPos);
                Object b = nextList.get(newPos);
                if (a instanceof String && b instanceof String) {
                    return a.equals(b);
                }
                if (a instanceof AuthApiModels.RecipeItemData && b instanceof AuthApiModels.RecipeItemData) {
                    return ((AuthApiModels.RecipeItemData) a).recipeId == ((AuthApiModels.RecipeItemData) b).recipeId;
                }
                return false;
            }
            @Override public boolean areContentsTheSame(int oldPos, int newPos) {
                Object a = oldList.get(oldPos);
                Object b = nextList.get(newPos);
                if (a instanceof String && b instanceof String) return a.equals(b);
                if (a instanceof AuthApiModels.RecipeItemData && b instanceof AuthApiModels.RecipeItemData) {
                    AuthApiModels.RecipeItemData ra = (AuthApiModels.RecipeItemData) a;
                    AuthApiModels.RecipeItemData rb = (AuthApiModels.RecipeItemData) b;
                    return ra.ingredientCount == rb.ingredientCount
                            && Objects.equals(ra.title, rb.title)
                            && Objects.equals(ra.description, rb.description)
                            && Objects.equals(ra.imageUrl, rb.imageUrl)
                            && Objects.equals(ra.totalCalories, rb.totalCalories)
                            && Objects.equals(ra.calorieSource, rb.calorieSource)
                            && Objects.equals(ra.updatedAt, rb.updatedAt);
                }
                return false;
            }
        });
        flatList.clear();
        flatList.addAll(nextList);
        diff.dispatchUpdatesTo(this);
    }

    public int getCategoryPosition(int categoryId) {
        for (int i = 0; i < categoryIds.size(); i++) {
            if (categoryIds.get(i) == categoryId) {
                return categoryPositions.get(i);
            }
        }
        return 0;
    }

    public int getCategoryIdAt(int flatPosition) {
        if (flatPosition < 0 || flatPosition >= flatList.size()) return 0;
        Object item = flatList.get(flatPosition);
        if (item instanceof String) {
            for (int i = flatPosition + 1; i < flatList.size(); i++) {
                Object next = flatList.get(i);
                if (next instanceof AuthApiModels.RecipeItemData) {
                    Integer cid = ((AuthApiModels.RecipeItemData) next).categoryId;
                    return cid != null ? cid : 0;
                }
            }
            return 0;
        }
        if (item instanceof AuthApiModels.RecipeItemData) {
            Integer cid = ((AuthApiModels.RecipeItemData) item).categoryId;
            return cid != null ? cid : 0;
        }
        return 0;
    }

    @Override
    public int getItemViewType(int position) {
        return flatList.get(position) instanceof String ? TYPE_CATEGORY : TYPE_RECIPE;
    }

    @NonNull
    @Override
    public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        if (viewType == TYPE_CATEGORY) {
            TextView tv = new TextView(parent.getContext());
            tv.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            tv.setPadding(24, 24, 16, 8);
            tv.setTextSize(16);
            tv.setTextColor(Color.parseColor("#333333"));
            tv.setTypeface(null, android.graphics.Typeface.BOLD);
            return new CategoryHolder(tv);
        }
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_recipe, parent, false);
        return new RecipeHolder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
        if (holder instanceof CategoryHolder) {
            ((CategoryHolder) holder).tv.setText((String) flatList.get(position));
        } else {
            AuthApiModels.RecipeItemData item = (AuthApiModels.RecipeItemData) flatList.get(position);
            RecipeHolder rh = (RecipeHolder) holder;
            rh.tvTitle.setText(item.title);
            rh.tvDesc.setText(item.description != null ? item.description : "");
            rh.tvCalories.setText(CalorieFormatUtils.formatCalories(item.totalCalories, item.calorieSource));
            rh.tvCalories.setTextColor(CalorieFormatUtils.resolveCalorieColor(item.totalCalories, item.calorieSource));
            rh.tvIngredients.setText(item.ingredientCount + " 种食材");

            if (item.imageUrl != null && !item.imageUrl.isEmpty()) {
                String resolvedUrl = ApiConfigManager.resolveResourceUrl(rh.ivImage.getContext(), item.imageUrl);
                Glide.with(rh.ivImage.getContext())
                        .load(resolvedUrl)
                        .placeholder(R.drawable.ic_inventory_placeholder)
                        .error(R.drawable.ic_inventory_placeholder)
                        .centerCrop()
                        .into(rh.ivImage);
            } else {
                rh.ivImage.setImageResource(R.drawable.ic_inventory_placeholder);
            }

            rh.btnAdd.setOnClickListener(v -> {
                if (listener != null) listener.onAddToCart(item);
            });
            rh.btnMore.setOnClickListener(v -> showRecipeActions(v, item));
            rh.itemView.setOnClickListener(v -> {
                if (listener != null) listener.onItemClick(item);
            });
        }
    }

    private void showRecipeActions(View anchor, AuthApiModels.RecipeItemData item) {
        View popupView = LayoutInflater.from(anchor.getContext()).inflate(R.layout.popup_recipe_actions, null, false);
        PopupWindow popupWindow = new PopupWindow(popupView, ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, true);
        popupWindow.setOutsideTouchable(true);
        popupView.findViewById(R.id.btn_recipe_edit).setOnClickListener(v -> {
            popupWindow.dismiss();
            if (listener != null) listener.onEdit(item);
        });
        popupView.findViewById(R.id.btn_recipe_delete).setOnClickListener(v -> {
            popupWindow.dismiss();
            if (listener != null) listener.onDelete(item);
        });
        popupView.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        popupWindow.showAsDropDown(anchor, -popupView.getMeasuredWidth() + anchor.getWidth(), 0);
    }

    @Override
    public int getItemCount() { return flatList.size(); }

    static class CategoryHolder extends RecyclerView.ViewHolder {
        TextView tv;
        CategoryHolder(TextView tv) { super(tv); this.tv = tv; }
    }

    static class RecipeHolder extends RecyclerView.ViewHolder {
        ImageView ivImage;
        TextView tvTitle;
        TextView tvDesc;
        TextView tvCalories;
        TextView tvIngredients;
        ImageButton btnAdd;
        ImageButton btnMore;

        RecipeHolder(View itemView) {
            super(itemView);
            ivImage = itemView.findViewById(R.id.iv_recipe_image);
            tvTitle = itemView.findViewById(R.id.tv_recipe_title);
            tvDesc = itemView.findViewById(R.id.tv_recipe_desc);
            tvCalories = itemView.findViewById(R.id.tv_recipe_calories);
            tvIngredients = itemView.findViewById(R.id.tv_recipe_ingredients);
            btnAdd = itemView.findViewById(R.id.btn_recipe_add);
            btnMore = itemView.findViewById(R.id.btn_recipe_more);
        }
    }
}
