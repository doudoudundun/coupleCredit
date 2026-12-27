package com.example.couplecredit.featurehub;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;
import androidx.fragment.app.DialogFragment;
import androidx.lifecycle.Lifecycle;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.example.couplecredit.activity.MainActivity;
import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;
import com.google.android.material.tabs.TabLayout;

import java.util.ArrayList;
import java.util.List;

public final class FeatureSpaceDialogFragment extends DialogFragment implements FeatureSpaceAdapter.Listener {
    private static final String ARG_EDITING = "editing";
    private static final String STATE_SAVED = "saved_layout";
    private static final String STATE_DRAFT = "draft_layout";
    private static final String STATE_EDITING = "editing";
    private static final String STATE_MY_LAYOUT = "my_layout";
    private static final String STATE_QUERY = "query";
    private static final String STATE_GROUP_FILTER = "group_filter";
    private static final String STATE_CLOSING = "closing";
    private static final String STATE_PENDING_FEATURE = "pending_feature";

    private LayoutRepository repository;
    private LayoutIdentity identity;
    private LayoutEditor editor;
    private FeatureSpaceAdapter adapter;
    private boolean editing;
    private boolean showingMyLayout = true;
    private String query = "";
    @Nullable
    private String selectedGroupFilter = null;
    private String pendingLoadIssue;
    private boolean closing;
    private boolean exitAnimationFinished;
    private boolean removalStarted;
    private boolean finishDismissPosted;
    private String pendingOpenFeatureId;
    private android.app.Dialog exitConfirmation;
    private android.app.Dialog activePanel;

    private final Runnable finishDismissRunnable = () -> {
        finishDismissPosted = false;
        if (!closing || !exitAnimationFinished || removalStarted || !isAdded()
                || getParentFragmentManager().isStateSaved()) return;
        if (pendingOpenFeatureId != null
                && !getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
        MainActivity activity = getActivity() instanceof MainActivity
                ? (MainActivity) getActivity() : null;
        String featureId = pendingOpenFeatureId;
        pendingOpenFeatureId = null;
        removalStarted = true;
        FeatureSpaceDialogFragment.super.dismiss();
        if (featureId != null && activity != null && !activity.isFinishing()
                && !activity.isDestroyed()) {
            activity.openFeature(featureId);
        }
    };

    private TabLayout tabs;
    private EditText search;
    private TextView title;
    private TextView dragHint;
    private TextView empty;
    private RecyclerView recyclerView;
    private ItemTouchHelper touchHelper;
    private NavigationDragController navigationDrag;
    private boolean rowsRefreshPosted;
    private View manageNavigation;
    private Button undoButton;
    private LinearLayout slotEditor;
    private LinearLayout slotBody;
    private LinearLayout slotContainer;
    private TextView slotToggle;
    private boolean slotBodyExpanded;
    private Boolean renderedEditing;
    private View editActions;
    private Button editorTools;
    private View groupFilterScroll;
    private LinearLayout groupFilterContainer;

    public static FeatureSpaceDialogFragment newInstance(boolean startEditing) {
        FeatureSpaceDialogFragment fragment = new FeatureSpaceDialogFragment();
        Bundle arguments = new Bundle();
        arguments.putBoolean(ARG_EDITING, startEditing);
        fragment.setArguments(arguments);
        return fragment;
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Context context = requireContext();
        repository = new LayoutRepository(new SharedPreferencesLayoutStore(context));
        identity = AndroidLayoutIdentity.current(context);

        FeatureLayout savedLayout = null;
        FeatureLayout restoredDraft = null;
        if (savedInstanceState != null) {
            try {
                savedLayout = LayoutCodec.decode(savedInstanceState.getString(STATE_SAVED));
                restoredDraft = LayoutCodec.decode(savedInstanceState.getString(STATE_DRAFT));
            } catch (LayoutFormatException ignored) {
                savedLayout = null;
                restoredDraft = null;
            }
        }
        if (savedLayout == null) {
            savedLayout = repository.load(identity);
            pendingLoadIssue = repository.getLastLoadIssue();
        }
        editor = new LayoutEditor(savedLayout);
        if (restoredDraft != null) {
            try {
                editor.restoreDraft(restoredDraft);
            } catch (IllegalArgumentException ignored) {
            }
        }
        editing = savedInstanceState != null
                ? savedInstanceState.getBoolean(STATE_EDITING)
                : getArguments() != null && getArguments().getBoolean(ARG_EDITING);
        if (savedInstanceState != null) {
            showingMyLayout = savedInstanceState.getBoolean(STATE_MY_LAYOUT, true);
            query = savedInstanceState.getString(STATE_QUERY, "");
            selectedGroupFilter = savedInstanceState.getString(STATE_GROUP_FILTER);
            closing = savedInstanceState.getBoolean(STATE_CLOSING, false);
            pendingOpenFeatureId = savedInstanceState.getString(STATE_PENDING_FEATURE);
            // A recreated host has no exit animation to finish.
            exitAnimationFinished = closing;
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.dialog_feature_space, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        tabs = view.findViewById(R.id.feature_tabs);
        search = view.findViewById(R.id.et_feature_search);
        title = view.findViewById(R.id.tv_feature_title);
        dragHint = view.findViewById(R.id.tv_feature_drag_hint);
        empty = view.findViewById(R.id.tv_feature_empty);
        recyclerView = view.findViewById(R.id.rv_features);
        manageNavigation = view.findViewById(R.id.layout_manage_navigation);
        undoButton = view.findViewById(R.id.btn_undo_layout);
        slotEditor = view.findViewById(R.id.layout_slot_editor);
        slotBody = view.findViewById(R.id.layout_slot_body);
        slotContainer = view.findViewById(R.id.layout_bottom_slots);
        slotToggle = view.findViewById(R.id.tv_slot_toggle);
        slotBodyExpanded = editing;
        slotToggle.setClickable(false);
        slotToggle.setFocusable(false);
        editActions = view.findViewById(R.id.layout_edit_actions);
        editorTools = view.findViewById(R.id.btn_editor_tools);
        groupFilterScroll = view.findViewById(R.id.hs_feature_group_filters);
        groupFilterContainer = view.findViewById(R.id.layout_feature_group_filters);
        editorTools.setOnClickListener(v -> showEditorToolsDialog());
        manageNavigation.setOnClickListener(v -> setEditing(true));
        ViewCompat.setOnApplyWindowInsetsListener(view, (v, insets) -> {
            // This embedded sheet already ends above the inset-aware liquid bar.
            // Applying the system bottom inset again wastes space inside the half sheet.
            v.setPadding(0, 0, 0, 0);
            return insets;
        });

        adapter = new FeatureSpaceAdapter(this, getResources().getConfiguration().fontScale,
                getResources().getConfiguration().orientation
                        == android.content.res.Configuration.ORIENTATION_LANDSCAPE);
        int widthDp = (int) (getResources().getDisplayMetrics().widthPixels
                / getResources().getDisplayMetrics().density);
        int spanCount = widthDp >= 600 ? 4 : 3;
        GridLayoutManager layoutManager = new GridLayoutManager(requireContext(), spanCount);
        layoutManager.setSpanSizeLookup(new GridLayoutManager.SpanSizeLookup() {
            @Override
            public int getSpanSize(int position) {
                return adapter.getSpanSize(position, spanCount);
            }
        });
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setHasFixedSize(true);
        recyclerView.setItemViewCacheSize(20);
        recyclerView.setAdapter(adapter);
        androidx.recyclerview.widget.DefaultItemAnimator itemAnimator =
                new androidx.recyclerview.widget.DefaultItemAnimator();
        itemAnimator.setMoveDuration(280);
        itemAnimator.setAddDuration(220);
        itemAnimator.setRemoveDuration(180);
        itemAnimator.setSupportsChangeAnimations(false);
        recyclerView.setItemAnimator(itemAnimator);
        configureDragAndDrop();

        tabs.addTab(tabs.newTab().setText("我的布局"));
        tabs.addTab(tabs.newTab().setText("添加功能"));
        tabs.addOnTabSelectedListener(new TabLayout.OnTabSelectedListener() {
            @Override
            public void onTabSelected(TabLayout.Tab tab) {
                showingMyLayout = tab.getPosition() == 0;
                refreshRows();
            }

            @Override public void onTabUnselected(TabLayout.Tab tab) { }
            @Override public void onTabReselected(TabLayout.Tab tab) { }
        });
        TabLayout.Tab selectedTab = tabs.getTabAt(showingMyLayout ? 0 : 1);
        if (selectedTab != null && !selectedTab.isSelected()) selectedTab.select();

        search.setText(query);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) { }
            @Override
            public void afterTextChanged(Editable value) {
                query = value == null ? "" : value.toString();
                refreshRows();
            }
        });

        view.findViewById(R.id.btn_feature_close).setOnClickListener(v -> requestClose());
        com.example.couplecredit.widget.liquid.LiquidPressHelper.attach(manageNavigation);
        view.findViewById(R.id.btn_cancel_layout).setOnClickListener(v -> cancelEditing());
        undoButton.setOnClickListener(v -> {
            if (editor.undo()) refreshRows();
        });
        view.findViewById(R.id.btn_reset_layout).setOnClickListener(v -> {
            editor.restoreDefaultPreview();
            refreshRows();
            Toast.makeText(requireContext(), "正在预览默认布局，保存后才会生效", Toast.LENGTH_SHORT).show();
        });
        view.findViewById(R.id.btn_save_layout).setOnClickListener(v -> saveLayout());
        view.findViewById(R.id.btn_add_group).setOnClickListener(v -> showAddGroupDialog());

        refreshRows();
        if (pendingLoadIssue != null) {
            Toast.makeText(requireContext(), pendingLoadIssue, Toast.LENGTH_LONG).show();
            pendingLoadIssue = null;
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        if (!closing && getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).onFeatureSpaceVisibilityChanged(true);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        scheduleDismissIfReady();
    }

    @Override
    public void onDestroyView() {
        View view = getView();
        if (view != null) view.removeCallbacks(finishDismissRunnable);
        finishDismissPosted = false;
        rowsRefreshPosted = false;
        if (exitConfirmation != null) {
            exitConfirmation.dismiss();
            exitConfirmation = null;
        }
        if (activePanel != null) {
            activePanel.dismiss();
            activePanel = null;
        }
        if (navigationDrag != null) navigationDrag.dispose();
        renderedEditing = null;
        if (touchHelper != null) touchHelper.attachToRecyclerView(null);
        if (recyclerView != null) recyclerView.setAdapter(null);
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).onFeatureSpaceVisibilityChanged(false);
        }
        super.onDestroyView();
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle outState) {
        if (navigationDrag != null) navigationDrag.cancelActiveDrag();
        super.onSaveInstanceState(outState);
        try {
            outState.putString(STATE_SAVED, LayoutCodec.encode(editor.getSavedLayout()));
            outState.putString(STATE_DRAFT, LayoutCodec.encode(editor.getDraft()));
        } catch (LayoutFormatException ignored) {
        }
        outState.putBoolean(STATE_EDITING, editing);
        outState.putBoolean(STATE_MY_LAYOUT, showingMyLayout);
        outState.putString(STATE_QUERY, query);
        outState.putString(STATE_GROUP_FILTER, selectedGroupFilter);
        outState.putBoolean(STATE_CLOSING, closing);
        outState.putString(STATE_PENDING_FEATURE, pendingOpenFeatureId);
    }

    @Override
    public void dismiss() {
        dismissWithAnimation(false);
    }

    @Override
    public void dismissAllowingStateLoss() {
        dismissWithAnimation(true);
    }

    private void dismissWithAnimation(boolean allowStateLoss) {
        if (!isAdded()) return;
        if (getShowsDialog() || !(getActivity() instanceof MainActivity)) {
            if (allowStateLoss) super.dismissAllowingStateLoss();
            else super.dismiss();
            return;
        }
        if (closing) return;
        closing = true;
        exitAnimationFinished = false;
        ((MainActivity) getActivity()).animateFeatureSpaceClosed(() -> {
            if (!closing) return;
            exitAnimationFinished = true;
            scheduleDismissIfReady();
        });
    }

    private void scheduleDismissIfReady() {
        if (!closing || !exitAnimationFinished || removalStarted || finishDismissPosted
                || !isAdded() || getParentFragmentManager().isStateSaved()) return;
        View view = getView();
        if (view == null) return;
        finishDismissPosted = true;
        view.post(finishDismissRunnable);
    }

    public boolean isClosing() {
        return closing;
    }

    /** Reverses an exit that has not yet committed fragment removal. */
    public boolean cancelPendingDismiss() {
        if (!closing || removalStarted || !(getActivity() instanceof MainActivity)) return false;
        View view = getView();
        if (view != null) view.removeCallbacks(finishDismissRunnable);
        finishDismissPosted = false;
        closing = false;
        exitAnimationFinished = false;
        pendingOpenFeatureId = null;
        ((MainActivity) getActivity()).onFeatureSpaceVisibilityChanged(true);
        return true;
    }

    private void configureDragAndDrop() {
        navigationDrag = new NavigationDragController(editor, recyclerView,
                new NavigationDragController.Callbacks() {
                    @Override public boolean isDragEnabled() { return editing && !closing; }
                    @Override public String featureIdFor(RecyclerView.ViewHolder holder) {
                        FeatureSpaceAdapter.Row row = adapter.getRow(holder.getAdapterPosition());
                        return row == null || row.header ? null : row.feature.getFeatureId();
                    }
                    @Override public void onDraftChanged() { if (getView() != null) refreshRows(); }
                });
        touchHelper = new ItemTouchHelper(new ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP | ItemTouchHelper.DOWN | ItemTouchHelper.LEFT | ItemTouchHelper.RIGHT, 0) {
            @Override
            public boolean isLongPressDragEnabled() {
                return editing && showingMyLayout && editor.canDrag(query);
            }

            @Override
            public int getMovementFlags(@NonNull RecyclerView recyclerView,
                                        @NonNull RecyclerView.ViewHolder viewHolder) {
                if (!editing || !showingMyLayout || !editor.canDrag(query)
                        || !(viewHolder instanceof FeatureSpaceAdapter.CardViewHolder)) {
                    return makeMovementFlags(0, 0);
                }
                return super.getMovementFlags(recyclerView, viewHolder);
            }

            @Override
            public boolean onMove(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder,
                                  @NonNull RecyclerView.ViewHolder target) {
                if (!navigationDrag.canReorderGrid()) return false;
                int oldPosition = viewHolder.getAdapterPosition();
                FeatureSpaceAdapter.Row source = adapter.getRow(oldPosition);
                FeatureSpaceAdapter.Row destination = adapter.getRow(target.getAdapterPosition());
                if (source == null || source.header || destination == null) return false;
                String featureId = source.feature.getFeatureId();
                boolean moved = destination.header
                        ? editor.moveCard(featureId, destination.groupId, 0)
                        : editor.moveCardBefore(featureId, destination.feature.getFeatureId());
                if (moved) {
                    navigationDrag.onGridReordered(target.itemView);
                    adapter.submitAfterMove(buildRows(), oldPosition, featureId);
                }
                return moved;
            }

            @Override
            public void onSelectedChanged(@Nullable RecyclerView.ViewHolder viewHolder, int actionState) {
                super.onSelectedChanged(viewHolder, actionState);
                navigationDrag.onGridSelectedChanged(viewHolder, actionState);
                if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                    dragHint.setText("拖到上方常用位可替换；松手放置，移出编辑区可取消");
                    dragHint.setVisibility(View.VISIBLE);
                }
            }

            @Override
            public void clearView(@NonNull RecyclerView recyclerView,
                                  @NonNull RecyclerView.ViewHolder viewHolder) {
                super.clearView(recyclerView, viewHolder);
                postRowsRefresh();
            }

            @Override
            public void onSwiped(@NonNull RecyclerView.ViewHolder viewHolder, int direction) {
            }
        });
        touchHelper.attachToRecyclerView(recyclerView);
    }

    private void refreshRows() {
        if (adapter == null) return;
        if (recyclerView.isComputingLayout()) {
            postRowsRefresh();
            return;
        }
        animateEditingBoundsIfNeeded();
        List<FeatureSpaceAdapter.Row> rows = buildRows();
        adapter.submit(rows, editing, editing && (!showingMyLayout || editor.canDrag(query)),
                new java.util.HashSet<>(editor.getDraft().getBottomSlots()));
        empty.setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
        empty.setText(query.trim().isEmpty() ? "暂无可见功能" : "没有匹配的功能");
        title.setText(editing ? "管理导航" : "所有功能");
        TextView subtitle = requireView().findViewById(R.id.tv_feature_subtitle);
        subtitle.setText("拖动换位，按你的习惯安排常用功能");
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        subtitle.setVisibility(editing && !landscape ? View.VISIBLE : View.GONE);
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).onFeatureSpaceEditingChanged(editing);
        }
        tabs.setVisibility(editing ? View.VISIBLE : View.GONE);
        manageNavigation.setVisibility(editing ? View.GONE : View.VISIBLE);
        requireView().findViewById(R.id.btn_cancel_layout)
                .setVisibility(editing ? View.VISIBLE : View.GONE);
        editActions.setVisibility(editing ? View.VISIBLE : View.GONE);
        requireView().findViewById(R.id.btn_add_group)
                .setVisibility(editing && showingMyLayout ? View.VISIBLE : View.GONE);
        if (editing) {
            TabLayout.Tab selectedTab = tabs.getTabAt(showingMyLayout ? 0 : 1);
            if (selectedTab != null && !selectedTab.isSelected()) selectedTab.select();
        }
        slotEditor.setVisibility(editing ? View.VISIBLE : View.GONE);
        slotToggle.setVisibility(landscape ? View.GONE : View.VISIBLE);
        requireView().findViewById(R.id.tv_navigation_slot_hint)
                .setVisibility(landscape ? View.GONE : View.VISIBLE);
        editorTools.setVisibility(View.GONE);
        slotBody.setVisibility(editing ? View.VISIBLE : View.GONE);
        StringBuilder slotLabels = new StringBuilder();
        for (String featureId : editor.getDraft().getBottomSlots()) {
            FeatureDef feature = FeatureRegistry.get(featureId);
            if (slotLabels.length() > 0) slotLabels.append(" · ");
            slotLabels.append(feature == null ? "空位" : feature.getShortLabel());
        }
        slotToggle.setText("常用导航 · 四个位置");
        slotToggle.setContentDescription("常用导航，" + slotLabels + "，长按可拖动换位，也可点击选择功能");
        undoButton.setEnabled(editor.canUndo());
        if (!editing || landscape) {
            dragHint.setVisibility(View.GONE);
        } else if (!showingMyLayout) {
            dragHint.setText("长按功能拖入常用位，点击卡片查看更多设置");
            dragHint.setVisibility(View.VISIBLE);
        } else if (!editor.canDrag(query)) {
            dragHint.setText("搜索中可移到分组，清空搜索后可排序");
            dragHint.setVisibility(View.VISIBLE);
        } else {
            dragHint.setText("长按拖动：调整顺序，或放入上方常用位");
            dragHint.setVisibility(View.VISIBLE);
        }
        if (editing) renderBottomSlots();
        renderGroupFilters(landscape);
    }

    private void renderGroupFilters(boolean landscape) {
        if (groupFilterScroll == null || groupFilterContainer == null) return;
        boolean show = !editing && query.trim().isEmpty() && !landscape;
        groupFilterScroll.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) return;

        FeatureLayout layout = editor.getDraft();
        List<LayoutGroup> nonEmptyGroups = new ArrayList<>();
        boolean filterStillValid = selectedGroupFilter == null;
        for (LayoutGroup group : layout.getGroups()) {
            boolean hasVisible = false;
            for (LayoutCard card : layout.getCards()) {
                if (group.getId().equals(card.getGroupId()) && card.isVisible()
                        && FeatureRegistry.get(card.getFeatureId()) != null) {
                    hasVisible = true;
                    break;
                }
            }
            if (hasVisible) {
                nonEmptyGroups.add(group);
                if (group.getId().equals(selectedGroupFilter)) filterStillValid = true;
            }
        }
        if (!filterStillValid) {
            selectedGroupFilter = null;
        }

        groupFilterContainer.removeAllViews();
        addGroupFilterChip(null, "全部", 0xFF1B1F1C, 0xFF1B1F1C, 0xFF1B1F1C);
        for (LayoutGroup group : nonEmptyGroups) {
            int tint = groupFilterTint(group.getId());
            int chipBg = groupFilterBg(group.getId());
            int border = groupFilterBorder(group.getId());
            addGroupFilterChip(group.getId(), group.getTitle(), tint, chipBg, border);
        }
    }

    private void addGroupFilterChip(@Nullable String groupId, @NonNull String label,
                                    int tintColor, int activeBg, int activeBorder) {
        boolean active = (groupId == null && selectedGroupFilter == null)
                || (groupId != null && groupId.equals(selectedGroupFilter));
        TextView chip = new TextView(requireContext());
        chip.setText(label);
        chip.setTextSize(12f);
        chip.setTypeface(android.graphics.Typeface.create("sans-serif-medium",
                active ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL));
        chip.setTextColor(active ? (groupId == null ? Color.WHITE : tintColor) : 0xFF6B726D);
        chip.setGravity(android.view.Gravity.CENTER);
        chip.setPadding(dp(11), dp(5), dp(11), dp(5));
        chip.setMinHeight(dp(30));

        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(15));
        if (active) {
            bg.setColor(activeBg);
            bg.setStroke(Math.max(1, Math.round(0.85f * getResources().getDisplayMetrics().density)),
                    activeBorder);
        } else {
            bg.setColor(0xB8FFFFFF);
            bg.setStroke(Math.max(1, Math.round(0.85f * getResources().getDisplayMetrics().density)),
                    0xFFE2DFD7);
        }
        chip.setBackground(bg);

        if (groupId != null) {
            GradientDrawable dot = new GradientDrawable();
            dot.setShape(GradientDrawable.OVAL);
            dot.setColor(tintColor);
            dot.setAlpha(active ? 255 : 165);
            int dotSize = dp(6);
            dot.setBounds(0, 0, dotSize, dotSize);
            chip.setCompoundDrawables(dot, null, null, null);
            chip.setCompoundDrawablePadding(dp(5));
        }

        chip.setClickable(true);
        chip.setFocusable(true);
        chip.setOnClickListener(v -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK);
            selectedGroupFilter = groupId;
            refreshRows();
            if (recyclerView != null) recyclerView.scrollToPosition(0);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(6));
        groupFilterContainer.addView(chip, lp);
    }

    private static int groupFilterTint(String groupId) {
        if ("inventory".equals(groupId)) return 0xFF0D9488;
        if ("food".equals(groupId)) return 0xFFD97706;
        if ("together".equals(groupId)) return 0xFFE05282;
        if ("life".equals(groupId)) return 0xFF4F5FD5;
        if ("manage".equals(groupId)) return 0xFF2F6FED;
        return 0xFF067A43;
    }

    private static int groupFilterBg(String groupId) {
        if ("inventory".equals(groupId)) return 0xFFE6F6F4;
        if ("food".equals(groupId)) return 0xFFFEF4E7;
        if ("together".equals(groupId)) return 0xFFFCEBF1;
        if ("life".equals(groupId)) return 0xFFEEF0FC;
        if ("manage".equals(groupId)) return 0xFFEBF3FE;
        return 0xFFE6F6EE;
    }

    private static int groupFilterBorder(String groupId) {
        if ("inventory".equals(groupId)) return 0xFFC6E9E3;
        if ("food".equals(groupId)) return 0xFFF6DFC2;
        if ("together".equals(groupId)) return 0xFFF4D3DF;
        if ("life".equals(groupId)) return 0xFFD4D9F7;
        if ("manage".equals(groupId)) return 0xFFCFE0FC;
        return 0xFFC7E7D6;
    }

    private void postRowsRefresh() {
        if (rowsRefreshPosted || recyclerView == null) return;
        rowsRefreshPosted = true;
        recyclerView.post(() -> {
            rowsRefreshPosted = false;
            if (getView() != null && isAdded()) refreshRows();
        });
    }

    private void animateEditingBoundsIfNeeded() {
        boolean changed = renderedEditing != null && renderedEditing != editing;
        renderedEditing = editing;
        if (!changed || !android.animation.ValueAnimator.areAnimatorsEnabled()
                || getActivity() == null) return;
        View layer = requireActivity().findViewById(R.id.feature_space_layer);
        View host = requireActivity().findViewById(R.id.feature_space_host);
        if (!(layer instanceof ViewGroup) || host == null || !host.isLaidOut()) return;
        android.transition.ChangeBounds bounds = new android.transition.ChangeBounds();
        bounds.addTarget(host);
        bounds.setDuration(420);
        bounds.setInterpolator(new android.view.animation.PathInterpolator(0.22f, 0f, 0.18f, 1f));
        android.transition.TransitionManager.beginDelayedTransition((ViewGroup) layer, bounds);
    }

    private List<FeatureSpaceAdapter.Row> buildRows() {
        if (!editing && !query.trim().isEmpty()) return buildCatalogRows();
        List<FeatureSpaceAdapter.Row> rows = new ArrayList<>();
        FeatureLayout layout = editor.getDraft();
        if (!editing || showingMyLayout) {
            boolean applyFilter = !editing && query.trim().isEmpty() && selectedGroupFilter != null;
            for (LayoutGroup group : layout.getGroups()) {
                if (applyFilter && !selectedGroupFilter.equals(group.getId())) continue;
                List<LayoutCard> matchingCards = new ArrayList<>();
                for (LayoutCard card : layout.getCards()) {
                    if (!group.getId().equals(card.getGroupId())) continue;
                    if (!editing && !card.isVisible()) continue;
                    FeatureDef feature = FeatureRegistry.get(card.getFeatureId());
                    if (feature != null && FeatureRegistry.matches(feature, query)) matchingCards.add(card);
                }
                boolean keepEmptyGroup = editing && query.trim().isEmpty();
                if (matchingCards.isEmpty() && !keepEmptyGroup) continue;
                rows.add(FeatureSpaceAdapter.Row.header(group.getId(), group.getTitle(), false, true));
                for (LayoutCard card : matchingCards) {
                    rows.add(FeatureSpaceAdapter.Row.card(group.getId(),
                            FeatureRegistry.get(card.getFeatureId()), card, false));
                }
            }
        } else {
            return buildCatalogRows();
        }
        return rows;
    }

    private List<FeatureSpaceAdapter.Row> buildCatalogRows() {
        List<FeatureSpaceAdapter.Row> rows = new ArrayList<>();
        for (FeatureRegistry.Group group : FeatureRegistry.groups()) {
            List<FeatureDef> matchingFeatures = new ArrayList<>();
            for (FeatureDef feature : FeatureRegistry.all()) {
                if (group.getId().equals(feature.getGroup())
                        && FeatureRegistry.matches(feature, query)) {
                    matchingFeatures.add(feature);
                }
            }
            if (matchingFeatures.isEmpty()) continue;
            rows.add(FeatureSpaceAdapter.Row.header(group.getId(), group.getTitle(), true, false));
            for (FeatureDef feature : matchingFeatures) {
                rows.add(FeatureSpaceAdapter.Row.card(group.getId(), feature,
                        editor.getCard(feature.getFeatureId()), true));
            }
        }
        return rows;
    }

    private void setEditing(boolean value) {
        if (value && !identity.equals(AndroidLayoutIdentity.current(requireContext()))) {
            Toast.makeText(requireContext(), "账号或服务器已切换，请重新打开功能空间", Toast.LENGTH_LONG).show();
            dismiss();
            return;
        }
        editing = value;
        if (editing) {
            slotBodyExpanded = true;
            selectedGroupFilter = null;
        }
        if (!editing) showingMyLayout = true;
        refreshRows();
    }

    private void cancelEditing() {
        editor.cancel();
        editing = false;
        showingMyLayout = true;
        refreshRows();
    }

    private boolean saveLayout() {
        if (!identity.equals(AndroidLayoutIdentity.current(requireContext()))) {
            Toast.makeText(requireContext(), "账号或服务器已切换，草稿未写入任何布局", Toast.LENGTH_LONG).show();
            return false;
        }
        if (!editor.isDirty()) {
            editing = false;
            showingMyLayout = true;
            refreshRows();
            return true;
        }
        FeatureLayout saved = repository.save(identity, editor.createSave());
        if (saved == null) {
            String issue = repository.getLastSaveIssue();
            Toast.makeText(requireContext(), issue == null ? "布局保存失败，请重试" : issue, Toast.LENGTH_LONG).show();
            return false;
        }
        editor.markSaved(saved);
        if (getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).onFeatureLayoutSaved(saved);
        }
        editing = false;
        showingMyLayout = true;
        refreshRows();
        Toast.makeText(requireContext(), "布局已保存", Toast.LENGTH_SHORT).show();
        return true;
    }

    public void handleBackPressed() {
        if (closing || exitConfirmation != null) return;
        if (search != null) {
            WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(search);
            if (search.hasFocus() || (insets != null
                    && insets.isVisible(WindowInsetsCompat.Type.ime()))) {
                WindowInsetsControllerCompat controller = ViewCompat.getWindowInsetsController(search);
                if (controller != null) controller.hide(WindowInsetsCompat.Type.ime());
                search.clearFocus();
                return;
            }
        }
        if (!editing) {
            dismiss();
        } else if (!editor.isDirty()) {
            cancelEditing();
        } else {
            showExitConfirmation(false);
        }
    }

    public boolean hasUnsavedChanges() {
        return editing && editor.isDirty();
    }

    public void requestClose() {
        if (closing || exitConfirmation != null) return;
        if (!editing || !editor.isDirty()) {
            dismiss();
            return;
        }
        showExitConfirmation(true);
    }

    private void showExitConfirmation(boolean closeAfter) {
        exitConfirmation = panel("保留这次调整吗？", "常用位置和卡片布局将在保存后一起生效")
                .action("保存布局", "保留本次所有调整", R.drawable.ic_save, false, false, () -> {
                    if (saveLayout() && closeAfter) dismiss();
                })
                .action("继续编辑", "回到当前草稿", R.drawable.ic_grid_view, false, false, null)
                .section("放弃草稿")
                .action("放弃修改", "恢复到上次保存的布局", R.drawable.ic_close, false, true, () -> {
                    if (closeAfter) { editor.cancel(); dismiss(); }
                    else cancelEditing();
                })
                .onDismiss(() -> exitConfirmation = null).show();
    }

    private void renderBottomSlots() {
        if (navigationDrag != null) navigationDrag.clearSlots();
        slotContainer.removeAllViews();
        boolean landscape = getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        List<String> slots = editor.getDraft().getBottomSlots();
        for (int i = 0; i < slots.size(); i++) {
            final int index = i;
            String featureId = slots.get(i);
            FeatureDef feature = FeatureRegistry.get(featureId);
            Button button = new Button(requireContext(), null, android.R.attr.borderlessButtonStyle);
            button.setText((i + 1) + " · " + (feature == null ? "空位" : feature.getShortLabel()));
            button.setContentDescription("常用槽位 " + (i + 1) + "，"
                    + (feature == null ? "空槽，点击设置" : feature.getTitle() + "，点击替换"));
            button.setTextSize(12);
            button.setAllCaps(false);
            button.setTextColor(Color.parseColor("#333333"));
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setMinHeight(dp(landscape ? 48 : 68));
            button.setMinimumHeight(dp(landscape ? 48 : 68));
            button.setPadding(dp(2), dp(6), dp(2), dp(4));
            GradientDrawable background = new GradientDrawable();
            background.setColor(Color.WHITE);
            background.setStroke(dp(1), Color.parseColor("#D5EBDD"));
            background.setCornerRadius(dp(12));
            button.setBackground(new android.graphics.drawable.RippleDrawable(
                    ColorStateList.valueOf(Color.parseColor("#1A07C160")), background, null));
            if (feature != null) {
                Drawable icon = androidx.appcompat.content.res.AppCompatResources
                        .getDrawable(requireContext(), feature.getIconResId());
                if (icon != null) {
                    icon = androidx.core.graphics.drawable.DrawableCompat.wrap(icon.mutate());
                    androidx.core.graphics.drawable.DrawableCompat.setTint(icon, Color.parseColor("#07C160"));
                    icon.setBounds(0, 0, dp(landscape ? 18 : 24), dp(landscape ? 18 : 24));
                    button.setCompoundDrawables(landscape ? icon : null, landscape ? null : icon, null, null);
                    button.setCompoundDrawablePadding(dp(4));
                }
            }
            button.setOnClickListener(view -> showSlotOptions(index));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            params.setMarginStart(dp(3));
            params.setMarginEnd(dp(3));
            slotContainer.addView(button, params);
            navigationDrag.bindSlot(button, index);
        }
    }

    private FeatureEditorPanel.Builder panel(String title, String subtitle) {
        return new FeatureEditorPanel.Builder(requireContext(), title).subtitle(subtitle);
    }

    private void showPanel(FeatureEditorPanel.Builder builder) {
        if (activePanel != null) activePanel.dismiss();
        activePanel = builder.onDismiss(() -> activePanel = null).show();
    }

    private void showEditorToolsDialog() {
        FeatureEditorPanel.Builder builder = panel("常用导航与分组", "四个常用位置，随时按习惯调整");
        List<String> slots = editor.getDraft().getBottomSlots();
        for (int i = 0; i < slots.size(); i++) {
            final int index = i;
            FeatureDef feature = FeatureRegistry.get(slots.get(i));
            builder.action("位置 " + (i + 1), feature == null ? "尚未设置" : feature.getTitle(),
                    feature == null ? R.drawable.ic_grid_view : feature.getIconResId(), false, false,
                    () -> showSlotOptions(index));
        }
        builder.section("功能分组").action("新建分组", "为功能建立新的收纳位置", R.drawable.ic_add,
                false, false, this::showAddGroupDialog);
        showPanel(builder);
    }

    private void showSlotOptions(int index) {
        List<String> slots = editor.getDraft().getBottomSlots();
        FeatureDef current = FeatureRegistry.get(slots.get(index));
        FeatureEditorPanel.Builder builder = panel("常用位置 " + (index + 1),
                "当前：" + (current == null ? "空位" : current.getTitle()) + " · 已在常用的功能会直接换位");
        builder.section("选择功能");
        for (FeatureDef feature : FeatureRegistry.pinnableFeatures()) {
            int existing = slots.indexOf(feature.getFeatureId());
            builder.action(feature.getTitle(), existing == index ? "正在使用"
                            : existing >= 0 ? "与位置 " + (existing + 1) + " 互换" : feature.getDescription(),
                    feature.getIconResId(), existing == index, false, () -> {
                        if (!isAdded()) return;
                        editor.setBottomSlot(index, feature.getFeatureId());
                        refreshRows();
                    });
        }
        builder.section("其他").action("留空这个位置", "功能仍保留在所有功能中", R.drawable.ic_close,
                slots.get(index) == null, false, () -> {
                    if (!isAdded()) return;
                    editor.setBottomSlot(index, null);
                    refreshRows();
                });
        showPanel(builder);
    }

    @Override
    public void onOpenFeature(String featureId) {
        if (editing || closing || !(getActivity() instanceof MainActivity)) return;
        pendingOpenFeatureId = featureId;
        dismiss();
    }

    @Override
    public void onStartDrag(RecyclerView.ViewHolder holder) {
        if (!editing || touchHelper == null || navigationDrag == null) return;
        if (!showingMyLayout) navigationDrag.startCatalogDrag(holder);
        else if (editor.canDrag(query)) touchHelper.startDrag(holder);
    }

    @Override
    public void onMoveEarlier(String featureId) {
        if (!showingMyLayout) return;
        if (!editor.canDrag(query)) {
            Toast.makeText(requireContext(), "搜索时可移到分组；清空搜索后可调整顺序", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!editor.moveEarlier(featureId)) {
            Toast.makeText(requireContext(), "已经在本组最前或顺序未变化", Toast.LENGTH_SHORT).show();
        }
        refreshRows();
    }

    @Override
    public void onMoveLater(String featureId) {
        if (!showingMyLayout) return;
        if (!editor.canDrag(query)) {
            Toast.makeText(requireContext(), "搜索时可移到分组；清空搜索后可调整顺序", Toast.LENGTH_SHORT).show();
            return;
        }
        if (!editor.moveLater(featureId)) {
            Toast.makeText(requireContext(), "已经在本组最后或顺序未变化", Toast.LENGTH_SHORT).show();
        }
        refreshRows();
    }

    @Override
    public void onCardActions(View anchor, String featureId) {
        FeatureDef feature = FeatureRegistry.get(featureId);
        if (feature == null) return;
        LayoutCard card = editor.getCard(featureId);
        List<String> slots = editor.getDraft().getBottomSlots();
        int currentSlot = slots.indexOf(featureId);
        FeatureEditorPanel.Builder builder = panel(feature.getTitle(), feature.getDescription())
                .icon(feature.getIconResId());
        if (feature.isPinnable()) {
            builder.section("常用导航");
            builder.action(currentSlot >= 0 ? "常用位置 " + (currentSlot + 1) + " · 调整位置" : "放入常用导航",
                    "选择上方四个位置，也可直接长按拖入", R.drawable.ic_grid_view,
                    currentSlot >= 0, false, () -> showPinChooser(featureId));
        }
        if (currentSlot >= 0) {
            builder.action("从常用导航移出", "保留此功能卡片", R.drawable.ic_close, false, false, () -> {
                editor.setBottomSlot(currentSlot, null);
                refreshRows();
            });
        }
        List<FeatureEditorPanel.Choice> sizes = new ArrayList<>();
        CardSize selectedSize = card == null ? CardSize.S : card.getSize();
        sizes.add(new FeatureEditorPanel.Choice("S", "单格", selectedSize == CardSize.S,
                () -> changeSize(featureId, CardSize.S)));
        sizes.add(new FeatureEditorPanel.Choice("M", "宽卡", selectedSize == CardSize.M,
                () -> changeSize(featureId, CardSize.M)));
        sizes.add(new FeatureEditorPanel.Choice("L", "扩展", selectedSize == CardSize.L,
                () -> changeSize(featureId, CardSize.L)));
        builder.choices("卡片大小", sizes);
        LayoutGroup currentGroup = null;
        if (card != null) for (LayoutGroup group : editor.getDraft().getGroups()) {
            if (group.getId().equals(card.getGroupId())) currentGroup = group;
        }
        builder.section("布局与分组").action("移到分组", currentGroup == null ? "选择收纳位置" : currentGroup.getTitle(),
                R.drawable.ic_grid_view, false, false, () -> showGroupChooser(featureId));
        if (showingMyLayout && card != null && editor.canDrag(query)) {
            builder.action("前移", "在当前分组中向前一个位置", 0, false, false, () -> onMoveEarlier(featureId));
            builder.action("后移", "在当前分组中向后一个位置", 0, false, false, () -> onMoveLater(featureId));
        }
        builder.section("显示设置").action(card == null ? "加入我的布局"
                        : card.isVisible() ? "隐藏卡片" : "重新显示卡片",
                "常用导航的设置独立保留", card == null ? R.drawable.ic_add : R.drawable.ic_grid_view,
                false, card != null && card.isVisible(), () -> {
                    LayoutCard current = editor.getCard(featureId);
                    if (current == null) editor.addFeature(featureId);
                    else editor.setVisible(featureId, !current.isVisible());
                    refreshRows();
                });
        showPanel(builder);
    }

    private void showPinChooser(String featureId) {
        FeatureDef incoming = FeatureRegistry.get(featureId);
        if (incoming == null) return;
        FeatureEditorPanel.Builder builder = panel("放入常用导航", incoming.getTitle() + " · 选择要放入的位置")
                .icon(incoming.getIconResId());
        List<String> slots = editor.getDraft().getBottomSlots();
        for (int i = 0; i < slots.size(); i++) {
            final int index = i;
            FeatureDef current = FeatureRegistry.get(slots.get(i));
            boolean selected = featureId.equals(slots.get(i));
            String detail = selected ? "当前已在这里" : current == null ? "空位，可直接放入"
                    : (slots.contains(featureId) ? "与" : "替换") + current.getTitle();
            builder.action("位置 " + (i + 1), detail,
                    current == null ? R.drawable.ic_grid_view : current.getIconResId(), selected, false, () -> {
                        editor.setBottomSlot(index, featureId);
                        refreshRows();
                    });
        }
        showPanel(builder);
    }

    private void changeSize(String featureId, CardSize size) {
        if (editor.getCard(featureId) == null) editor.addFeature(featureId);
        editor.setSize(featureId, size);
        refreshRows();
    }

    private void showGroupChooser(String featureId) {
        LayoutCard card = editor.getCard(featureId);
        FeatureEditorPanel.Builder builder = panel("移到分组", "卡片将放在所选分组的末尾");
        for (LayoutGroup group : editor.getDraft().getGroups()) {
            builder.action(group.getTitle(), null, R.drawable.ic_grid_view,
                    card != null && group.getId().equals(card.getGroupId()), false, () -> {
                        if (editor.getCard(featureId) == null) editor.addFeature(featureId);
                        editor.moveCardToEnd(featureId, group.getId());
                        refreshRows();
                    });
        }
        showPanel(builder);
    }

    @Override
    public void onGroupActions(View anchor, String groupId) {
        String name = "功能分组";
        for (LayoutGroup group : editor.getDraft().getGroups()) {
            if (group.getId().equals(groupId)) name = group.getTitle();
        }
        showPanel(panel(name, "整理这一组的名称和位置")
                .action("重命名分组", "起一个更好辨认的名字", 0, false, false,
                        () -> showRenameGroupDialog(groupId))
                .action("分组前移", "向前调整整个分组", 0, false, false, () -> {
                    editor.moveGroupEarlier(groupId); refreshRows();
                })
                .action("分组后移", "向后调整整个分组", 0, false, false, () -> {
                    editor.moveGroupLater(groupId); refreshRows();
                }));
    }

    private void showAddGroupDialog() {
        showPanel(panel("新建分组", "把经常一起使用的功能放在一起")
                .input("", "例如：家庭日常", "创建分组",
                        value -> value.trim().isEmpty() ? "请输入分组名称" : null,
                        value -> { editor.createGroup(value); refreshRows(); }));
    }

    private void showRenameGroupDialog(String groupId) {
        String currentTitle = "";
        for (LayoutGroup group : editor.getDraft().getGroups()) {
            if (group.getId().equals(groupId)) currentTitle = group.getTitle();
        }
        final String previous = currentTitle;
        showPanel(panel("重命名分组", "名称仅用于整理你的功能布局")
                .input(currentTitle, "分组名称", "确认名称", value -> {
                    if (value.trim().isEmpty()) return "请输入分组名称";
                    if (value.trim().equals(previous)) return "名称还没有变化";
                    return null;
                }, value -> { editor.renameGroup(groupId, value); refreshRows(); }));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
