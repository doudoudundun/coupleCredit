package com.example.couplecredit.navigation;

import android.content.Intent;
import android.widget.Toast;

import com.example.couplecredit.activity.AccountsActivity;
import com.example.couplecredit.activity.AssetsActivity;
import com.example.couplecredit.activity.BudgetActivity;
import com.example.couplecredit.activity.CalorieActivity;
import com.example.couplecredit.activity.CartActivity;
import com.example.couplecredit.activity.CategoryManageActivity;
import com.example.couplecredit.activity.ChatBackgroundActivity;
import com.example.couplecredit.activity.CoupleBindingActivity;
import com.example.couplecredit.activity.DiaryAlbumActivity;
import com.example.couplecredit.activity.DiaryHomeActivity;
import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.activity.PeriodActivity;
import com.example.couplecredit.activity.UserSettingsActivity;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class FeatureRouter {
    private interface Route {
        void open(MainActivity activity);
    }

    private static final Map<String, Route> ROUTES;

    static {
        Map<String, Route> routes = new LinkedHashMap<>();
        register(routes, "main.bills", MainActivity::openBillsHome);
        register(routes, "head.addBill", MainActivity::openAddBill);
        register(routes, "head.chat", MainActivity::openChat);
        register(routes, "head.sharedPlans", MainActivity::openSharedPlans);
        register(routes, "head.report", MainActivity::openReport);
        register(routes, "activity.budget", activity -> launch(activity, BudgetActivity.class));
        register(routes, "activity.categories", activity -> launch(activity, CategoryManageActivity.class));
        register(routes, "main.inventory", MainActivity::openInventoryHome);
        register(routes, "main.beads", MainActivity::openBeadsHome);
        register(routes, "main.recipes", MainActivity::openRecipeHome);
        register(routes, "activity.cart", activity -> launch(activity, CartActivity.class));
        register(routes, "main.eatout", MainActivity::openEatOutHome);
        register(routes, "activity.calories", activity -> launch(activity, CalorieActivity.class));
        register(routes, "main.todos", MainActivity::openTodoHome);
        register(routes, "activity.assets", activity -> launch(activity, AssetsActivity.class));
        register(routes, "activity.vault", activity -> launch(activity, AccountsActivity.class));
        register(routes, "activity.period", activity -> launch(activity, PeriodActivity.class));
        register(routes, "activity.diary", activity -> launch(activity, DiaryHomeActivity.class));
        register(routes, "activity.diaryAlbum", activity -> launch(activity, DiaryAlbumActivity.class));
        register(routes, "main.profile", MainActivity::openProfileHome);
        register(routes, "activity.settings", activity -> launch(activity, UserSettingsActivity.class));
        register(routes, "activity.couple", activity -> launch(activity, CoupleBindingActivity.class));
        register(routes, "activity.chatBackground", activity -> launch(activity, ChatBackgroundActivity.class));
        ROUTES = Collections.unmodifiableMap(routes);
        if (!ROUTES.keySet().equals(FeatureRegistry.routeIds())) {
            throw new IllegalStateException("Feature routes and registry are out of sync");
        }
    }

    private FeatureRouter() {
    }

    private static void register(Map<String, Route> routes, String routeId, Route route) {
        if (routes.put(routeId, route) != null) {
            throw new IllegalStateException("Duplicate route: " + routeId);
        }
    }

    private static void launch(MainActivity activity, Class<?> activityClass) {
        activity.startActivity(new Intent(activity, activityClass));
    }

    public static boolean open(MainActivity activity, String featureId) {
        FeatureDef feature = FeatureRegistry.get(featureId);
        if (feature == null || feature.getAvailability() != FeatureDef.Availability.READY) {
            Toast.makeText(activity, "该功能当前不可进入", Toast.LENGTH_SHORT).show();
            return false;
        }
        if (feature.requiresLogin() && !activity.isFeatureSessionLoggedIn()) {
            activity.requestFeatureLogin(feature.getFeatureId());
            return true;
        }
        Route route = ROUTES.get(feature.getRouteId());
        if (route == null) {
            Toast.makeText(activity, "该功能暂未配置路由", Toast.LENGTH_SHORT).show();
            return false;
        }
        route.open(activity);
        return true;
    }

    public static boolean isInPlaceMainRoute(String featureId) {
        FeatureDef feature = FeatureRegistry.get(featureId);
        if (feature == null || feature.getAvailability() != FeatureDef.Availability.READY) {
            return false;
        }
        String routeId = feature.getRouteId();
        return routeId != null && (routeId.startsWith("main.") || routeId.startsWith("head."));
    }

    public static Set<String> registeredRouteIds() {
        return ROUTES.keySet();
    }
}
