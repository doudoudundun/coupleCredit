package com.example.couplecredit.activity;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.Manifest;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageButton;

import androidx.activity.EdgeToEdge;
import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.constraintlayout.widget.ConstraintLayout;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.fragment.app.Fragment;
import androidx.fragment.app.FragmentManager;
import androidx.fragment.app.FragmentTransaction;
import androidx.localbroadcastmanager.content.LocalBroadcastManager;

import com.example.couplecredit.R;
import com.example.couplecredit.api.AuthApiClient;
import com.example.couplecredit.featurehub.AndroidLayoutIdentity;
import com.example.couplecredit.featurehub.FeatureLayout;
import com.example.couplecredit.featurehub.FeatureSpaceDialogFragment;
import com.example.couplecredit.featurehub.LayoutIdentity;
import com.example.couplecredit.featurehub.LayoutRepository;
import com.example.couplecredit.featurehub.SharedPreferencesLayoutStore;
import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;
import com.example.couplecredit.navigation.FeatureRouter;
import com.example.couplecredit.navigation.FloatingNavigationInsets;
import com.example.couplecredit.utils.DataRefreshBus;
import com.example.couplecredit.utils.PollingManager;
import com.example.couplecredit.fragment.BeadInventoryFragment;
import com.example.couplecredit.fragment.HeadFragment;
import com.example.couplecredit.fragment.InventoryFragment;
import com.example.couplecredit.fragment.MyFragment;
import com.example.couplecredit.fragment.RecipeFragment;
import com.example.couplecredit.fragment.EatOutFragment;
import com.example.couplecredit.fragment.TodoFragment;
import com.example.couplecredit.repository.ChatRepository;
import com.example.couplecredit.utils.UserInfoManager;
import com.github.mikephil.charting.utils.Utils;
import com.example.couplecredit.widget.liquid.LiquidBottomBar;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

public class MainActivity extends AppCompatActivity {

    private static final String TAG_HEAD = "head";
    private static final String TAG_INVENTORY = "inventory";
    private static final String TAG_RECIPE = "recipe";
    private static final String TAG_EATOUT = "eatOut";
    private static final String TAG_BEADS = "beads";
    private static final String TAG_TODO = "todo";
    private static final String TAG_MY = "my";
    private static final String TAG_FEATURE_SPACE = "feature_space";
    private static final int REQUEST_FEATURE_LOGIN = 4101;

    private FragmentManager fragmentManager;
    private HeadFragment headFragment;
    private final Map<String, Fragment> fragmentPool = new HashMap<>();

    private LiquidBottomBar mBottomNav;
    private View featureSpaceLayer;
    private View featureSpaceHost;
    private View featureSpaceScrim;
    private ValueAnimator featureSpaceAnimator;
    private ViewTreeObserver.OnPreDrawListener featureSpacePreDraw;
    private float featureSpaceProgress;
    private boolean featureSpaceVisible;
    private boolean featureSpaceEditing;
    private boolean scrubPreviewSwitching;
    private Fragment currentFragment;
    private Fragment lastTabFragment;
    private volatile ChatRepository chatRepository;
    private boolean hasResumedOnce;
    private String currentFeatureId = FeatureRegistry.BILLS_HOME;
    private String currentHeadFeatureId = FeatureRegistry.BILLS_HOME;
    private String lastTabFeatureId;
    private String pendingFeatureId;
    private LayoutRepository layoutRepository;
    private LayoutIdentity layoutIdentity;
    private FeatureLayout currentLayout;

    private static final String KEY_CURRENT_FRAGMENT_TAG = "currentFragmentTag";
    private static final String KEY_LAST_TAB_FRAGMENT_TAG = "lastTabFragmentTag";
    private static final String KEY_CURRENT_FEATURE_ID = "currentFeatureId";
    private static final String KEY_HEAD_FEATURE_ID = "headFeatureId";
    private static final String KEY_LAST_TAB_FEATURE_ID = "lastTabFeatureId";
    private static final String KEY_PENDING_FEATURE_ID = "pendingFeatureId";
    private static final String KEY_PENDING_QUICK_ACTION = "pendingQuickAction";

    public static final String EXTRA_QUICK_ACTION = "quick_action";
    public static final String QUICK_ACTION_BILL = "quick_bill";
    public static final String QUICK_ACTION_FOOD = "quick_food";
    public static final String QUICK_ACTION_VAULT = "quick_vault";
    public static final String QUICK_ACTION_PERIOD = "quick_period";

    private String pendingQuickAction;

    private BroadcastReceiver loginStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            Log.d("MainActivity", "收到登录状态变化广播: " + intent.getAction());
            refreshAllFragmentsLoginState();
        }
    };

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        EdgeToEdge.enable(this);
        setContentView(R.layout.activity_main);
        mBottomNav = findViewById(R.id.bottom_nav);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                ActivityCompat.requestPermissions(this,
                        new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1001);
            }
        }

        Utils.init(this);

        // ChatRepository 构造无 I/O，主线程同步创建，避免后续 getChatRepository() 竞态
        try {
            chatRepository = new ChatRepository(this);
            Log.d("MainActivity", "聊天数据仓库初始化完成");
            if (UserInfoManager.isUserLoggedIn(this)) {
                Log.d("MainActivity", "用户已登录，开始预加载聊天数据");
                chatRepository.loadAllMessages();
            } else {
                Log.d("MainActivity", "用户未登录，跳过聊天数据预加载");
            }
        } catch (Exception e) {
            Log.e("MainActivity", "聊天数据仓库初始化失败", e);
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main), (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            // 根布局保持零 padding，使全屏蒙层（feature_space_scrim）可真正铺满状态栏至底栏全屏；
            // 内容容器与功能面板层各自避让状态栏与左右刘海。
            v.setPadding(0, 0, 0, 0);
            applyHorizontalTopMargins(findViewById(R.id.fragment_container), systemBars);
            applyHorizontalTopMargins(findViewById(R.id.feature_space_layer), systemBars);
            return insets;
        });

        fragmentManager = getSupportFragmentManager();
        fragmentManager.registerFragmentLifecycleCallbacks(
                new FragmentManager.FragmentLifecycleCallbacks() {
                    @Override
                    public void onFragmentViewCreated(@NonNull FragmentManager fm,
                            @NonNull Fragment fragment, @NonNull View view,
                            @Nullable Bundle state) {
                        attachFloatingNavigationInsets(fragment);
                    }

                    @Override
                    public void onFragmentViewDestroyed(@NonNull FragmentManager fm,
                            @NonNull Fragment fragment) {
                        View view = fragment.getView();
                        if (view != null) FloatingNavigationInsets.detach(view);
                    }
                }, true);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (mBottomNav != null && mBottomNav.handleBackPressed()) {
                    return;
                }
                FeatureSpaceDialogFragment featureSpace = getFeatureSpace();
                if (featureSpace != null) {
                    featureSpace.handleBackPressed();
                    return;
                }
                if (currentFragment instanceof EatOutFragment) {
                    navigateToLastTab();
                    return;
                }
                // Let FragmentManager/AppCompat handle regular back-stack entries and activity finish.
                setEnabled(false);
                getOnBackPressedDispatcher().onBackPressed();
                setEnabled(true);
            }
        });

        layoutRepository = new LayoutRepository(new SharedPreferencesLayoutStore(this));
        headFragment = (HeadFragment) fragmentManager.findFragmentByTag(TAG_HEAD);
        if (headFragment == null) {
            headFragment = new HeadFragment();
        }
        restoreFragmentPool();

        if (savedInstanceState == null) {
            FragmentTransaction addHead = fragmentManager.beginTransaction().setReorderingAllowed(true);
            if (!headFragment.isAdded()) {
                addHead.add(R.id.fragment_container, headFragment, TAG_HEAD);
            }
            addHead.commitNow();
        } else {
            String currentTag = savedInstanceState.getString(KEY_CURRENT_FRAGMENT_TAG, TAG_HEAD);
            Fragment restored = fragmentManager.findFragmentByTag(currentTag);
            currentFragment = restored != null ? restored : headFragment;
            currentHeadFeatureId = savedInstanceState.getString(KEY_HEAD_FEATURE_ID,
                    FeatureRegistry.BILLS_HOME);
            currentFeatureId = savedInstanceState.getString(KEY_CURRENT_FEATURE_ID,
                    getFeatureIdForFragment(currentFragment));

            String lastTabTag = savedInstanceState.getString(KEY_LAST_TAB_FRAGMENT_TAG, null);
            if (lastTabTag != null) {
                lastTabFragment = fragmentManager.findFragmentByTag(lastTabTag);
            }
            lastTabFeatureId = savedInstanceState.getString(KEY_LAST_TAB_FEATURE_ID, null);
            pendingFeatureId = savedInstanceState.getString(KEY_PENDING_FEATURE_ID, null);
            pendingQuickAction = savedInstanceState.getString(KEY_PENDING_QUICK_ACTION, null);
        }

        featureSpaceLayer = findViewById(R.id.feature_space_layer);
        featureSpaceHost = findViewById(R.id.feature_space_host);
        featureSpaceScrim = findViewById(R.id.feature_space_scrim);
        View contentContainer = findViewById(R.id.fragment_container);
        if (mBottomNav != null) {
            mBottomNav.setBackdropSourceView(contentContainer);
        }
        if (featureSpaceHost instanceof com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout) {
            com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout glassHost =
                    (com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout) featureSpaceHost;
            glassHost.setBackdropSourceView(contentContainer);
            glassHost.setHorizontalDragWobbleEnabled(true);
            glassHost.setTapWaterRippleEnabled(true, 0xFF07C160);
        }
        updateFeatureSpacePanelBounds();
        setupBottomBar();
        applyCurrentLayoutIdentity(true);
        featureSpaceScrim.setOnClickListener(v -> closeFeatureSpaceForNavigation());
        FeatureSpaceDialogFragment restoredFeatureSpace = getFeatureSpace();
        if (savedInstanceState != null && restoredFeatureSpace != null
                && !restoredFeatureSpace.isClosing()) {
            showFeatureSpaceLayer(false);
        }
        if (savedInstanceState == null) {
            openBillsHome();
        } else {
            if (currentFragment == null) currentFragment = headFragment;
            restoreFragmentVisibility(currentFragment);
        }

        LocalBroadcastManager.getInstance(this).registerReceiver(
                loginStateReceiver,
                new IntentFilter("com.example.couplecredit.USER_LOGIN")
        );
        LocalBroadcastManager.getInstance(this).registerReceiver(
                loginStateReceiver,
                new IntentFilter("com.example.couplecredit.USER_LOGOUT")
        );

        ViewCompat.setOnApplyWindowInsetsListener(mBottomNav, (v, insets) -> {
            Insets systemBars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            if (v.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams) {
                android.view.ViewGroup.MarginLayoutParams lp =
                        (android.view.ViewGroup.MarginLayoutParams) v.getLayoutParams();
                int base = (int) getResources().getDimension(R.dimen.lbar_bottom_margin);
                int target = base + systemBars.bottom;
                if (lp.bottomMargin != target) {
                    lp.bottomMargin = target;
                    v.setLayoutParams(lp);
                }
            }
            return insets;
        });

        fragmentManager.addOnBackStackChangedListener(() -> {
            Fragment top = findVisibleTopFragment();
            if (top != null && isOneOfTopFragments(top)) {
                currentFragment = top;
                currentFeatureId = getFeatureIdForFragment(top);
                syncBottomNavigationSelection(top);
                configurePollingForFragment(top);
            }
        });
        handleNavigationIntent(getIntent());
        resumePendingFeatureAfterLogin();
        attachFloatingNavigationInsets(fragmentManager);
    }

    private void attachFloatingNavigationInsets(FragmentManager manager) {
        for (Fragment fragment : manager.getFragments()) {
            attachFloatingNavigationInsets(fragment);
            if (fragment.isAdded()) {
                attachFloatingNavigationInsets(fragment.getChildFragmentManager());
            }
        }
    }

    private void attachFloatingNavigationInsets(Fragment fragment) {
        // The Head container hosts the actual pages; the feature sheet already ends above the bar.
        if (fragment instanceof HeadFragment || fragment instanceof FeatureSpaceDialogFragment) return;
        Fragment parent = fragment.getParentFragment();
        if (fragment.getId() != R.id.fragment_container && !(parent instanceof HeadFragment)) return;
        View view = fragment.getView();
        if (view != null) FloatingNavigationInsets.attach(view, mBottomNav);
    }

    private void restoreFragmentPool() {
        String[] tags = {TAG_INVENTORY, TAG_RECIPE, TAG_EATOUT, TAG_BEADS, TAG_TODO, TAG_MY};
        for (String tag : tags) {
            Fragment fragment = fragmentManager.findFragmentByTag(tag);
            if (fragment != null) fragmentPool.put(tag, fragment);
        }
    }

    private Fragment findVisibleTopFragment() {
        Fragment result = null;
        for (Fragment fragment : fragmentManager.getFragments()) {
            if (fragment != null && fragment.getId() == R.id.fragment_container
                    && fragment.isAdded() && !fragment.isHidden()) {
                result = fragment;
            }
        }
        return result;
    }

    /**
     * 懒创建/获取顶层 Fragment。
     * - 先从 FragmentManager 查找（恢复场景）
     * - 再从本地缓存查找（同一会话内已创建）
     * - 否则用 factory 创建并缓存（但不 add 到 manager，由 showFragment 负责 add）
     */
    private Fragment getOrCreateFragment(String tag, Supplier<Fragment> factory) {
        Fragment existing = fragmentManager.findFragmentByTag(tag);
        if (existing != null) {
            fragmentPool.put(tag, existing);
            return existing;
        }
        Fragment cached = fragmentPool.get(tag);
        if (cached != null) {
            return cached;
        }
        Fragment created = factory.get();
        fragmentPool.put(tag, created);
        return created;
    }

    private boolean isOneOfTopFragments(Fragment fragment) {
        return fragment == headFragment
                || fragmentPool.containsValue(fragment);
    }

    private void restoreFragmentVisibility(Fragment target) {
        FragmentTransaction transaction = fragmentManager.beginTransaction().setReorderingAllowed(true);
        for (Fragment fragment : fragmentManager.getFragments()) {
            if (fragment == null || !fragment.isAdded() || fragment.getId() != R.id.fragment_container) {
                continue;
            }
            if (fragment == target) {
                transaction.show(fragment);
            } else {
                transaction.hide(fragment);
            }
        }
        transaction.commit();
        syncBottomNavigationSelection(target);
        configurePollingForFragment(target);
    }

    public void showFragment(Fragment fragment) {
        if (fragment == null) {
            return;
        }
        currentFeatureId = getFeatureIdForFragment(fragment);
        if (fragment == currentFragment) {
            syncBottomNavigationSelection(fragment);
            configurePollingForFragment(fragment);
            refreshFragmentData(fragment);
            return;
        }

        // Pop all back stack entries (sub-pages like BeadBlueprintListFragment, etc.)
        // before switching tabs, otherwise the sub-page overlay causes white screen.
        if (fragmentManager.getBackStackEntryCount() > 0) {
            fragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        }

        boolean wasAdded = fragment.isAdded();
        FragmentTransaction transaction = fragmentManager.beginTransaction().setReorderingAllowed(true);

        // 懒加载：尚未 add 的 Fragment 先 add
        if (!fragment.isAdded()) {
            String tag = getFragmentTag(fragment);
            transaction.add(R.id.fragment_container, fragment, tag != null ? tag : TAG_HEAD);
        }

        for (Fragment existingFragment : fragmentManager.getFragments()) {
            if (existingFragment != null && existingFragment.isAdded()
                    && existingFragment.getId() == R.id.fragment_container) {
                if (existingFragment == fragment) {
                    transaction.show(existingFragment);
                } else {
                    transaction.hide(existingFragment);
                }
            }
        }

        currentFragment = fragment;
        if (wasAdded && !scrubPreviewSwitching) {
            // A newly created page loads from onViewCreated; returning to an existing page needs one active refresh.
            transaction.runOnCommit(() -> refreshFragmentData(fragment));
        }
        transaction.runOnCommit(() -> {
            if (mBottomNav != null) mBottomNav.refreshBackdrop();
        });
        transaction.commit();
        syncBottomNavigationSelection(fragment);
        configurePollingForFragment(fragment);
    }

    private void configurePollingForFragment(Fragment fragment) {
        PollingManager.getInstance().setRefreshAction(getRefreshAction(fragment));
    }

    private Runnable getRefreshAction(Fragment fragment) {
        if (fragment instanceof InventoryFragment) {
            return ((InventoryFragment) fragment)::refreshInventoryData;
        } else if (fragment instanceof RecipeFragment) {
            return ((RecipeFragment) fragment)::refreshData;
        } else if (fragment instanceof EatOutFragment) {
            return ((EatOutFragment) fragment)::refreshData;
        } else if (fragment instanceof TodoFragment) {
            return ((TodoFragment) fragment)::refreshData;
        } else if (fragment instanceof MyFragment) {
            return ((MyFragment) fragment)::refreshData;
        }
        return null;
    }

    private void refreshFragmentData(Fragment fragment) {
        Runnable refreshAction = getRefreshAction(fragment);
        if (refreshAction != null) {
            refreshAction.run();
        }
    }

    public void openFeature(String featureId) {
        if (fragmentManager != null && fragmentManager.isStateSaved()) {
            pendingFeatureId = featureId;
            return;
        }
        FeatureRouter.open(this, featureId);
    }

    public boolean isFeatureSessionLoggedIn() {
        return UserInfoManager.isUserLoggedIn(this);
    }

    public void requestFeatureLogin(String featureId) {
        pendingFeatureId = featureId;
        startActivityForResult(new Intent(this, LoginActivity.class), REQUEST_FEATURE_LOGIN);
    }

    private void resumePendingFeatureAfterLogin() {
        if (mBottomNav == null || fragmentManager.isStateSaved()) return;
        if (pendingQuickAction != null && isFeatureSessionLoggedIn()) {
            String action = pendingQuickAction;
            pendingQuickAction = null;
            executeQuickAction(action);
            return;
        }
        if (pendingFeatureId == null) return;
        FeatureDef feature = FeatureRegistry.get(pendingFeatureId);
        if (feature == null) {
            pendingFeatureId = null;
            return;
        }
        if (feature.requiresLogin() && !isFeatureSessionLoggedIn()) return;
        String featureId = pendingFeatureId;
        pendingFeatureId = null;
        openFeature(featureId);
    }

    private void showBillsContainer() {
        currentFeatureId = FeatureRegistry.BILLS_HOME;
        showFragment(headFragment);
    }

    public void openBillsHome() {
        showBillsContainer();
        if (headFragment != null) headFragment.switchToFeature(FeatureRegistry.BILLS_HOME);
    }

    public void onHeadFeatureChanged(String featureId) {
        if (!FeatureRegistry.contains(featureId)) return;
        currentHeadFeatureId = featureId;
        if (currentFragment != headFragment) return;
        currentFeatureId = featureId;
        syncBottomNavigationSelection(featureId);
        if (mBottomNav != null) mBottomNav.refreshBackdrop();
    }

    public void openInventoryHome() {
        showFragment(getOrCreateFragment(TAG_INVENTORY, InventoryFragment::new));
    }

    public void openRecipeHome() {
        showFragment(getOrCreateFragment(TAG_RECIPE, RecipeFragment::new));
    }

    public void openTodoHome() {
        showFragment(getOrCreateFragment(TAG_TODO, TodoFragment::new));
    }

    public void openProfileHome() {
        Fragment my = getOrCreateFragment(TAG_MY, MyFragment::new);
        if (!my.isAdded() && my.getArguments() == null && isFeatureSessionLoggedIn()) {
            Bundle bundle = new Bundle();
            bundle.putString("username", UserInfoManager.getCurrentUsername(this));
            bundle.putString("id", String.valueOf(UserInfoManager.getCurrentUserId(this)));
            my.setArguments(bundle);
        }
        showFragment(my);
    }

    public void openAddBill() {
        showBillsContainer();
        if (headFragment != null) headFragment.switchToFeature(FeatureRegistry.BILLS_CREATE);
    }

    public void openChat() {
        showBillsContainer();
        if (headFragment != null) headFragment.switchToFeature(FeatureRegistry.CHAT_HOME);
    }

    public void openSharedPlans() {
        showBillsContainer();
        if (headFragment != null) headFragment.switchToFeature(FeatureRegistry.BILLS_PLANS);
    }

    public void openReport() {
        showBillsContainer();
        if (headFragment != null) headFragment.switchToFeature(FeatureRegistry.BILLS_REPORT);
    }

    public void openEatOutHome() {
        EatOutFragment eatOut = (EatOutFragment) getOrCreateFragment(TAG_EATOUT, EatOutFragment::new);
        if (eatOut == currentFragment) {
            currentFeatureId = FeatureRegistry.EATOUT_HOME;
            syncBottomNavigationSelection(eatOut);
            return;
        }
        lastTabFragment = currentFragment instanceof BeadInventoryFragment ? headFragment : currentFragment;
        lastTabFeatureId = getFeatureIdForFragment(lastTabFragment);
        showFragment(eatOut);
        currentFeatureId = FeatureRegistry.EATOUT_HOME;
    }

    public void openBeadsHome() {
        BeadInventoryFragment beads = (BeadInventoryFragment) getOrCreateFragment(TAG_BEADS, BeadInventoryFragment::new);
        if (beads == currentFragment) return;
        if (fragmentManager.getBackStackEntryCount() > 0) {
            fragmentManager.popBackStackImmediate(null, FragmentManager.POP_BACK_STACK_INCLUSIVE);
        }
        if (!(currentFragment instanceof EatOutFragment)) {
            lastTabFragment = currentFragment;
            lastTabFeatureId = currentFeatureId;
        }
        FragmentTransaction transaction = fragmentManager.beginTransaction().setReorderingAllowed(true);
        if (!beads.isAdded()) transaction.add(R.id.fragment_container, beads, TAG_BEADS);
        for (Fragment fragment : fragmentManager.getFragments()) {
            if (fragment != null && fragment.isAdded() && fragment.getId() == R.id.fragment_container
                    && fragment != beads) {
                transaction.hide(fragment);
            }
        }
        transaction.show(beads);
        transaction.addToBackStack("feature_beads");
        transaction.commit();
        currentFragment = beads;
        currentFeatureId = FeatureRegistry.BEADS_HOME;
        syncBottomNavigationSelection(beads);
        configurePollingForFragment(beads);
    }

    public void showFeatureSpace(boolean startEditing) {
        if (fragmentManager.isStateSaved() || getFeatureSpace() != null) return;
        FeatureSpaceDialogFragment featureSpace = FeatureSpaceDialogFragment.newInstance(startEditing);
        featureSpace.setShowsDialog(false);
        onFeatureSpaceVisibilityChanged(true);
        fragmentManager.beginTransaction()
                .add(R.id.feature_space_host, featureSpace, TAG_FEATURE_SPACE)
                .commitNow();
    }

    private FeatureSpaceDialogFragment getFeatureSpace() {
        Fragment fragment = fragmentManager.findFragmentByTag(TAG_FEATURE_SPACE);
        return fragment instanceof FeatureSpaceDialogFragment
                ? (FeatureSpaceDialogFragment) fragment : null;
    }

    private void toggleFeatureSpace() {
        FeatureSpaceDialogFragment featureSpace = getFeatureSpace();
        if (featureSpace == null) {
            showFeatureSpace(false);
        } else if (featureSpace.cancelPendingDismiss()) {
            // The core can reverse an exit that is still in progress.
        } else {
            featureSpace.requestClose();
        }
    }

    private boolean closeFeatureSpaceForNavigation() {
        FeatureSpaceDialogFragment featureSpace = getFeatureSpace();
        if (featureSpace == null) return true;
        if (featureSpace.hasUnsavedChanges()) {
            featureSpace.requestClose();
            return false;
        }
        featureSpace.dismiss();
        return true;
    }

    public void onFeatureSpaceVisibilityChanged(boolean visible) {
        if (featureSpaceLayer == null) return;
        if (visible) {
            showFeatureSpaceLayer(true);
            return;
        }
        featureSpaceVisible = false;
        featureSpaceEditing = false;
        cancelFeatureSpaceAnimation();
        applyFeatureSpaceProgress(0f);
        featureSpaceLayer.setVisibility(View.GONE);
        if (featureSpaceScrim != null) featureSpaceScrim.setVisibility(View.GONE);
        if (mBottomNav != null) {
            mBottomNav.setBackdropScrimAlpha(0f);
            mBottomNav.setScrollCapturePaused(false);
            mBottomNav.setCoreExpanded(false);
        }
    }

    private void showFeatureSpaceLayer(boolean animate) {
        if (featureSpaceLayer == null || featureSpaceVisible) return;
        featureSpaceVisible = true;
        cancelFeatureSpaceAnimation();
        updateFeatureSpacePanelBounds();
        if (featureSpaceHost instanceof com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout) {
            com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout glassHost =
                    (com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout) featureSpaceHost;
            glassHost.refreshBackdrop();
            if (animate) {
                glassHost.triggerEntranceWaterRipple();
            }
        }
        featureSpaceLayer.setVisibility(View.VISIBLE);
        if (featureSpaceScrim != null) featureSpaceScrim.setVisibility(View.VISIBLE);
        if (mBottomNav != null) {
            mBottomNav.setScrollCapturePaused(true);
            mBottomNav.setCoreExpanded(true);
        }

        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            applyFeatureSpaceProgress(1f);
        } else if (featureSpaceHost.getHeight() > 0) {
            animateFeatureSpaceTo(1f, null);
        } else {
            // The host has no height while its parent is GONE. Wait until its first layout,
            // keeping it transparent so it cannot flash at its final position.
            featureSpaceHost.setAlpha(0f);
            featureSpaceScrim.setAlpha(0f);
            featureSpacePreDraw = () -> {
                removeFeatureSpacePreDraw();
                if (featureSpaceVisible) {
                    applyFeatureSpaceProgress(featureSpaceProgress);
                    animateFeatureSpaceTo(1f, null);
                }
                return true;
            };
            featureSpaceHost.getViewTreeObserver().addOnPreDrawListener(featureSpacePreDraw);
        }
    }

    /** Runs the exit before the embedded fragment is removed. */
    public void animateFeatureSpaceClosed(@NonNull Runnable onFinished) {
        if (featureSpaceLayer == null || !featureSpaceVisible) {
            onFinished.run();
            return;
        }
        featureSpaceVisible = false;
        cancelFeatureSpaceAnimation();
        if (mBottomNav != null) mBottomNav.setCoreExpanded(false);
        animateFeatureSpaceTo(0f, () -> {
            featureSpaceLayer.setVisibility(View.GONE);
            if (featureSpaceScrim != null) featureSpaceScrim.setVisibility(View.GONE);
            if (mBottomNav != null) {
                mBottomNav.setBackdropScrimAlpha(0f);
                mBottomNav.setScrollCapturePaused(false);
                mBottomNav.refreshBackdrop();
            }
            onFinished.run();
        });
    }

    private void animateFeatureSpaceTo(float target, @Nullable Runnable onFinished) {
        float distance = Math.abs(target - featureSpaceProgress);
        if (!ValueAnimator.areAnimatorsEnabled() || distance < 0.001f) {
            applyFeatureSpaceProgress(target);
            if (onFinished != null) onFinished.run();
            return;
        }
        ValueAnimator animator = ValueAnimator.ofFloat(featureSpaceProgress, target);
        featureSpaceAnimator = animator;
        animator.setDuration(Math.max(1L, Math.round((target > featureSpaceProgress ? 300f : 240f)
                * distance)));
        animator.setInterpolator(target > featureSpaceProgress
                ? new DecelerateInterpolator() : new AccelerateInterpolator());
        animator.addUpdateListener(value -> applyFeatureSpaceProgress((float) value.getAnimatedValue()));
        animator.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                if (featureSpaceAnimator != animation) return;
                featureSpaceAnimator = null;
                applyFeatureSpaceProgress(target);
                if (onFinished != null) onFinished.run();
            }
        });
        animator.start();
    }

    private void applyFeatureSpaceProgress(float progress) {
        featureSpaceProgress = progress;
        featureSpaceHost.setTranslationY((1f - progress) * featureSpaceHost.getHeight());
        featureSpaceHost.setAlpha(progress <= 0f ? 0f : 0.84f + 0.16f * progress);
        if (featureSpaceScrim != null) {
            featureSpaceScrim.setAlpha(progress);
        }
        if (mBottomNav != null) {
            // 仅同步 GPU 蒙层暗化系数（#59000000 ≈ 0.349），面板弹入/弹出 120Hz 零底层软件重捕
            mBottomNav.setBackdropScrimAlpha(progress * 0.349f);
        }
    }

    private static void applyHorizontalTopMargins(@Nullable View view, @NonNull Insets systemBars) {
        if (view == null || !(view.getLayoutParams() instanceof android.view.ViewGroup.MarginLayoutParams)) {
            return;
        }
        android.view.ViewGroup.MarginLayoutParams lp =
                (android.view.ViewGroup.MarginLayoutParams) view.getLayoutParams();
        if (lp.leftMargin != systemBars.left || lp.topMargin != systemBars.top
                || lp.rightMargin != systemBars.right) {
            lp.leftMargin = systemBars.left;
            lp.topMargin = systemBars.top;
            lp.rightMargin = systemBars.right;
            view.setLayoutParams(lp);
        }
    }

    private void cancelFeatureSpaceAnimation() {
        removeFeatureSpacePreDraw();
        if (featureSpaceAnimator != null) {
            featureSpaceAnimator.removeAllUpdateListeners();
            featureSpaceAnimator.removeAllListeners();
            featureSpaceAnimator.cancel();
            featureSpaceAnimator = null;
        }
    }

    private void removeFeatureSpacePreDraw() {
        if (featureSpacePreDraw == null || featureSpaceHost == null) return;
        ViewTreeObserver observer = featureSpaceHost.getViewTreeObserver();
        if (observer.isAlive()) observer.removeOnPreDrawListener(featureSpacePreDraw);
        featureSpacePreDraw = null;
    }

    private void updateFeatureSpacePanelBounds() {
        if (featureSpaceHost == null) return;
        ConstraintLayout.LayoutParams params =
                (ConstraintLayout.LayoutParams) featureSpaceHost.getLayoutParams();
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        float height = landscape || featureSpaceEditing ? 1.0f : 0.74f;
        if (params.matchConstraintPercentHeight != height) {
            params.matchConstraintPercentHeight = height;
            featureSpaceHost.setLayoutParams(params);
        }
    }

    /** Browse in the original half sheet; give navigation editing the full working area. */
    public void onFeatureSpaceEditingChanged(boolean editing) {
        featureSpaceEditing = editing;
        if (featureSpaceHost instanceof com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout) {
            ((com.example.couplecredit.widget.liquid.LiquidGlassFrameLayout) featureSpaceHost)
                    .setHorizontalDragWobbleEnabled(!editing);
        }
        updateFeatureSpacePanelBounds();
    }

    public void navigateToHome() { openFeature(FeatureRegistry.BILLS_HOME); }
    public void navigateToInventory() { openFeature(FeatureRegistry.INVENTORY_HOME); }
    public void navigateToRecipe() { openFeature(FeatureRegistry.RECIPES_HOME); }
    public void navigateToTodo() { openFeature(FeatureRegistry.TODOS_HOME); }
    public void navigateToAddBillTab() { openFeature(FeatureRegistry.BILLS_CREATE); }
    public void navigateToReportTab() { openFeature(FeatureRegistry.BILLS_REPORT); }
    public void navigateToBeads() { openFeature(FeatureRegistry.BEADS_HOME); }
    public void showEatOutFragment() { openFeature(FeatureRegistry.EATOUT_HOME); }

    public void navigateToLastTab() {
        if (lastTabFeatureId != null && FeatureRegistry.contains(lastTabFeatureId)) {
            openFeature(lastTabFeatureId);
        } else if (lastTabFragment != null && !(lastTabFragment instanceof BeadInventoryFragment)) {
            showFragment(lastTabFragment);
        } else {
            openBillsHome();
        }
    }

    public HeadFragment getHeadFragment() {
        return headFragment;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode == REQUEST_FEATURE_LOGIN) {
            if (resultCode == RESULT_OK) {
                resumePendingFeatureAfterLogin();
            } else if (!isFeatureSessionLoggedIn()) {
                pendingFeatureId = null;
                pendingQuickAction = null;
            }
        }
        if (resultCode == RESULT_OK && data != null) {
            boolean refreshNeeded = data.getBooleanExtra("refresh_needed", false);
            if (refreshNeeded) {
                refreshHomePageData();
            }
        }
    }

    private void refreshHomePageData() {
        if (headFragment != null) {
            headFragment.refreshCurrentFragmentData();
        }

        Fragment inventory = fragmentPool.get(TAG_INVENTORY);
        if (inventory instanceof InventoryFragment) {
            ((InventoryFragment) inventory).refreshInventoryData();
        }

        Fragment recipe = fragmentPool.get(TAG_RECIPE);
        if (recipe instanceof RecipeFragment) {
            ((RecipeFragment) recipe).refreshData();
        }

        Fragment todo = fragmentPool.get(TAG_TODO);
        if (todo instanceof TodoFragment) {
            ((TodoFragment) todo).refreshData();
        }

    }

    private void refreshAllFragmentsLoginState() {
        applyCurrentLayoutIdentity(true);
        refreshHomePageData();
        DataRefreshBus.refreshAll();
        resumePendingFeatureAfterLogin();
    }

    public void onFeatureLayoutSaved(FeatureLayout layout) {
        layoutIdentity = AndroidLayoutIdentity.current(this);
        currentLayout = layout.deepCopy();
        applyBottomSlots(currentLayout);
    }

    private void applyCurrentLayoutIdentity(boolean force) {
        LayoutIdentity newIdentity = AndroidLayoutIdentity.current(this);
        if (!force && newIdentity.equals(layoutIdentity)) return;
        layoutIdentity = newIdentity;
        currentLayout = layoutRepository.load(newIdentity);
        applyBottomSlots(currentLayout);
        String issue = layoutRepository.getLastLoadIssue();
        if (issue != null) {
            android.widget.Toast.makeText(this, issue, android.widget.Toast.LENGTH_LONG).show();
        }
    }

    // ==================================================================
    // 液态底部栏：接线 + 渲染 + 编辑态落盘
    // ==================================================================

    private void setupBottomBar() {
        mBottomNav.setListener(new LiquidBottomBar.Listener() {
            @Override
            public void onTabSelected(@NonNull String featureId, int slotIndex) {
                if (!closeFeatureSpaceForNavigation()) {
                    // 面板有未保存改动，本次切换被拦下：把高亮还原
                    mBottomNav.setSelectedFeature(currentFeatureId);
                    return;
                }
                openFeature(featureId);
            }

            @Override
            public void onTabScrubPreview(@NonNull String featureId, int slotIndex) {
                if (fragmentManager == null || fragmentManager.isStateSaved()) return;
                if (!FeatureRouter.isInPlaceMainRoute(featureId)) return;
                FeatureDef feature = FeatureRegistry.get(featureId);
                if (feature == null || (feature.requiresLogin() && !isFeatureSessionLoggedIn())) {
                    return;
                }
                FeatureSpaceDialogFragment panel = getFeatureSpace();
                if (panel != null) {
                    if (panel.hasUnsavedChanges()) return;
                    panel.dismiss();
                }
                if (featureId.equals(currentFeatureId)) return;
                scrubPreviewSwitching = true;
                try {
                    openFeature(featureId);
                } finally {
                    scrubPreviewSwitching = false;
                }
            }

            @Override
            public void onCoreClick() {
                if (mBottomNav.isEditing()) {
                    mBottomNav.setEditing(false);
                    return;
                }
                toggleFeatureSpace();
            }

            @Override
            public void onEmptySlotClick(int slotIndex) {
                showBottomSlotPicker(slotIndex);
            }

            @Override
            public void onSlotsEdited(@NonNull String[] featureIds) {
                // 拖拽过程中的交换/移出，实时反馈由控件自己画；
                // 真正的落盘等编辑态结束时统一做一次。
            }

            @Override
            public void onEditModeChanged(boolean editing) {
                if (!editing) return;
                FeatureSpaceDialogFragment panel = getFeatureSpace();
                if (panel != null) panel.dismiss();
                // 这里刻意不弹 Toast：提示框会正好压在底栏上，挡住用户正要操作的地方。
                // 编辑态的反馈已经由"熔核旋成 × + tab 缩小 + 上方把手点 + 触觉"承担。
            }

            @Override
            public void onEditModeFinished(boolean changed) {
                if (changed) commitSlots(mBottomNav.getSlotFeatureIds());
            }
        });
    }

    /** 把 FeatureLayout 的四个常用槽位渲染到底部栏。 */
    private void applyBottomSlots(FeatureLayout layout) {
        if (mBottomNav == null || layout == null) return;
        List<String> slots = layout.getBottomSlots();
        String[] ids = new String[LiquidBottomBar.SLOT_COUNT];
        CharSequence[] labels = new CharSequence[ids.length];
        int[] icons = new int[ids.length];
        for (int i = 0; i < ids.length; i++) {
            String featureId = i < slots.size() ? slots.get(i) : null;
            ids[i] = featureId;
            FeatureDef feature = featureId == null ? null : FeatureRegistry.get(featureId);
            labels[i] = feature == null ? "" : feature.getShortLabel();
            icons[i] = feature == null ? 0 : feature.getIconResId();
        }
        mBottomNav.setSlots(ids, labels, icons);
        syncBottomNavigationSelection(currentFragment);
    }

    /** 编辑态里点空槽：挑一个功能填进去，或留空。 */
    private void showBottomSlotPicker(int slotIndex) {
        List<String> labels = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        String current = mBottomNav.getSlotFeatureId(slotIndex);
        for (FeatureDef feature : FeatureRegistry.pinnableFeatures()) {
            if (feature.getFeatureId().equals(current)) continue;
            labels.add(feature.getTitle());
            ids.add(feature.getFeatureId());
        }
        // "清空"只在槽位非空时出现，且放最后 —— 否则它排第一，太容易误点
        if (current != null) {
            labels.add("清空这个位置");
            ids.add(null);
        }
        int destructiveIndex = current != null ? labels.size() - 1 : -1;
        com.example.couplecredit.utils.DialogHelper.showChoices(
                this,
                "常用位置 " + (slotIndex + 1),
                "选择要固定在底部液态导航栏的功能",
                labels.toArray(new CharSequence[0]),
                destructiveIndex,
                "取消",
                com.example.couplecredit.utils.DialogHelper.RIPPLE_EMERALD,
                which -> applySlotChoice(slotIndex, ids.get(which)));
    }

    /** 写入某个槽位；若该功能已在别的槽位，则两者互换而不是产生重复。 */
    private void applySlotChoice(int slotIndex, @Nullable String featureId) {
        String[] ids = mBottomNav.getSlotFeatureIds();
        if (featureId != null) {
            for (int i = 0; i < ids.length; i++) {
                if (i != slotIndex && featureId.equals(ids[i])) {
                    ids[i] = ids[slotIndex];
                    break;
                }
            }
        }
        ids[slotIndex] = featureId;

        CharSequence[] labels = new CharSequence[ids.length];
        int[] icons = new int[ids.length];
        for (int i = 0; i < ids.length; i++) {
            FeatureDef feature = ids[i] == null ? null : FeatureRegistry.get(ids[i]);
            labels[i] = feature == null ? "" : feature.getShortLabel();
            icons[i] = feature == null ? 0 : feature.getIconResId();
        }
        mBottomNav.setSlots(ids, labels, icons);
        mBottomNav.clearEditFlag();
        mBottomNav.setEditing(false);
        commitSlots(ids);
    }

    /** 把槽位写进当前身份的布局并落盘；失败则回滚显示。 */
    private void commitSlots(String[] ids) {
        if (layoutIdentity == null) return;
        FeatureLayout saved = layoutRepository.saveBottomSlots(layoutIdentity,
                new ArrayList<>(Arrays.asList(ids)));
        if (saved == null) {
            String issue = layoutRepository.getLastSaveIssue();
            android.widget.Toast.makeText(this,
                    issue == null ? "常用栏保存失败" : issue,
                    android.widget.Toast.LENGTH_LONG).show();
            if (currentLayout != null) applyBottomSlots(currentLayout);
            return;
        }
        onFeatureLayoutSaved(saved);
    }

    private void syncBottomNavigationSelection(Fragment fragment) {
        if (mBottomNav == null || fragment == null) return;
        syncBottomNavigationSelection(getFeatureIdForFragment(fragment));
    }

    private void syncBottomNavigationSelection(String featureId) {
        if (mBottomNav == null) return;
        String selection = FeatureRegistry.BILLS_CREATE.equals(featureId)
                ? FeatureRegistry.BILLS_HOME : featureId;
        mBottomNav.setSelectedFeature(selection);
    }

    private String getFeatureIdForFragment(Fragment fragment) {
        if (fragment == headFragment) {
            return currentHeadFeatureId == null ? FeatureRegistry.BILLS_HOME : currentHeadFeatureId;
        } else if (fragment == null) {
            return FeatureRegistry.BILLS_HOME;
        } else if (fragment instanceof InventoryFragment) {
            return FeatureRegistry.INVENTORY_HOME;
        } else if (fragment instanceof RecipeFragment) {
            return FeatureRegistry.RECIPES_HOME;
        } else if (fragment instanceof TodoFragment) {
            return FeatureRegistry.TODOS_HOME;
        } else if (fragment instanceof MyFragment) {
            return FeatureRegistry.PROFILE_HOME;
        } else if (fragment instanceof EatOutFragment) {
            return FeatureRegistry.EATOUT_HOME;
        } else if (fragment instanceof BeadInventoryFragment) {
            return FeatureRegistry.BEADS_HOME;
        }
        return currentFeatureId;
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyCurrentLayoutIdentity(false);
        handleNavigationIntent(intent);
        if (intent != null && intent.getStringExtra("username") != null) {
            DataRefreshBus.refreshAll();
            Fragment inventory = fragmentPool.get(TAG_INVENTORY);
            if (inventory instanceof InventoryFragment) {
                ((InventoryFragment) inventory).refreshInventoryData();
            }
            Fragment recipe = fragmentPool.get(TAG_RECIPE);
            if (recipe instanceof RecipeFragment) {
                ((RecipeFragment) recipe).refreshData();
            }
            Fragment todo = fragmentPool.get(TAG_TODO);
            if (todo instanceof TodoFragment) {
                ((TodoFragment) todo).refreshData();
            }
        }
        resumePendingFeatureAfterLogin();
    }

    private void handleNavigationIntent(Intent intent) {
        if (intent == null) return;
        String quickAction = com.example.couplecredit.utils.DialogHelper.parseQuickAction(
                intent.getStringExtra(EXTRA_QUICK_ACTION), intent.getData());
        if (quickAction != null) {
            intent.removeExtra(EXTRA_QUICK_ACTION);
            intent.setData(null);
            executeQuickAction(quickAction);
            return;
        }
        String featureId = intent.getStringExtra("feature_id");
        if (featureId == null) {
            featureId = FeatureRegistry.featureIdForLegacyNavigation(intent.getStringExtra("navigate_to"));
        }
        if (!FeatureRegistry.contains(featureId)) return;
        intent.removeExtra("feature_id");
        intent.removeExtra("navigate_to");
        openFeature(featureId);
    }

    /** 处理桌面长按快捷方式（快速记账 / 饮食识热 / 账号保险箱 / 经期记录）。 */
    private void executeQuickAction(@NonNull String action) {
        if (fragmentManager != null && fragmentManager.isStateSaved()) {
            pendingQuickAction = action;
            return;
        }
        closeFeatureSpaceForNavigation();
        switch (action) {
            case QUICK_ACTION_BILL:
                openFeature(FeatureRegistry.BILLS_CREATE);
                break;
            case QUICK_ACTION_FOOD:
                if (!isFeatureSessionLoggedIn()) {
                    pendingQuickAction = QUICK_ACTION_FOOD;
                    startActivityForResult(new Intent(this, LoginActivity.class), REQUEST_FEATURE_LOGIN);
                } else {
                    startActivity(new Intent(this, FoodAiActivity.class));
                }
                break;
            case QUICK_ACTION_VAULT:
                openFeature(FeatureRegistry.VAULT_HOME);
                break;
            case QUICK_ACTION_PERIOD:
                openFeature(FeatureRegistry.PERIOD_HOME);
                break;
            default:
                break;
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyCurrentLayoutIdentity(false);
        configurePollingForFragment(currentFragment);
        if (hasResumedOnce) {
            refreshFragmentData(currentFragment);
        }
        hasResumedOnce = true;
        PollingManager.getInstance().start();
        // 回到前台时静默续期临期 token，避免首个请求先吃 401
        AuthApiClient.warmupSession(this);
    }

    @Override
    protected void onPostResume() {
        super.onPostResume();
        resumePendingFeatureAfterLogin();
    }

    @Override
    protected void onPause() {
        super.onPause();
        PollingManager.getInstance().stop();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (currentFragment != null) {
            String tag = getFragmentTag(currentFragment);
            if (tag != null) outState.putString(KEY_CURRENT_FRAGMENT_TAG, tag);
        }
        if (lastTabFragment != null) {
            String tag = getFragmentTag(lastTabFragment);
            if (tag != null) outState.putString(KEY_LAST_TAB_FRAGMENT_TAG, tag);
        }
        outState.putString(KEY_CURRENT_FEATURE_ID, currentFeatureId);
        outState.putString(KEY_HEAD_FEATURE_ID, currentHeadFeatureId);
        outState.putString(KEY_LAST_TAB_FEATURE_ID, lastTabFeatureId);
        outState.putString(KEY_PENDING_FEATURE_ID, pendingFeatureId);
        outState.putString(KEY_PENDING_QUICK_ACTION, pendingQuickAction);
    }

    private String getFragmentTag(Fragment fragment) {
        if (fragment == headFragment) return TAG_HEAD;
        if (fragment instanceof InventoryFragment) return TAG_INVENTORY;
        if (fragment instanceof RecipeFragment) return TAG_RECIPE;
        if (fragment instanceof EatOutFragment) return TAG_EATOUT;
        if (fragment instanceof BeadInventoryFragment) return TAG_BEADS;
        if (fragment instanceof TodoFragment) return TAG_TODO;
        if (fragment instanceof MyFragment) return TAG_MY;
        return null;
    }

    @Override
    protected void onDestroy() {
        cancelFeatureSpaceAnimation();
        LocalBroadcastManager.getInstance(this).unregisterReceiver(loginStateReceiver);
        // 接管 ChatRepository 生命周期：共享实例随 Activity 销毁时清理
        if (chatRepository != null) {
            try {
                chatRepository.cleanup();
            } catch (Exception e) {
                Log.e("MainActivity", "ChatRepository cleanup failed", e);
            }
            chatRepository = null;
        }
        super.onDestroy();
    }

    public ChatRepository getChatRepository() {
        return chatRepository;
    }
}
