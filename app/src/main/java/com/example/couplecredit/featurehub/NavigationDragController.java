package com.example.couplecredit.featurehub;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.view.DragEvent;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.ItemTouchHelper;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.navigation.FeatureDef;
import com.example.couplecredit.navigation.FeatureRegistry;

/** Connects the grid's existing ItemTouchHelper and the four shortcut drop targets. */
public final class NavigationDragController {
    public interface Callbacks {
        boolean isDragEnabled();
        @Nullable String featureIdFor(@NonNull RecyclerView.ViewHolder holder);
        void onDraftChanged();
    }

    private static final int NO_SLOT = -1;

    private final LayoutEditor editor;
    private final RecyclerView recyclerView;
    private final Callbacks callbacks;
    private final TrackingFrame gridSurface;
    private final View[] slots = new View[FeatureLayout.BOTTOM_SLOT_COUNT];

    private boolean pointerDown;
    private boolean invalidPointer;
    private float pointerX;
    private float pointerY;
    private String gridFeatureId;
    private View lastGridMoveTarget;
    private View highlighted;
    private Drawable previousForeground;
    private Drawable gridShadow;
    private View overlayRoot;
    private float shadowAnchorX;
    private float shadowAnchorY;
    private boolean shadowShown;

    /** Install before attaching ItemTouchHelper. The RecyclerView keeps its original parent layout. */
    public NavigationDragController(@NonNull LayoutEditor editor,
                                    @NonNull RecyclerView recyclerView,
                                    @NonNull Callbacks callbacks) {
        this.editor = editor;
        this.recyclerView = recyclerView;
        this.callbacks = callbacks;
        if (!(recyclerView.getParent() instanceof ViewGroup)) {
            throw new IllegalArgumentException("RecyclerView must already have a parent");
        }
        ViewGroup parent = (ViewGroup) recyclerView.getParent();
        int index = parent.indexOfChild(recyclerView);
        ViewGroup.LayoutParams oldParams = recyclerView.getLayoutParams();
        parent.removeViewAt(index);
        gridSurface = new TrackingFrame(recyclerView.getContext());
        parent.addView(gridSurface, index, oldParams);
        gridSurface.addView(recyclerView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        gridSurface.setOnDragListener(this::onGridNativeDrag);
    }

    /** Call before removing/rebuilding the four slot views. */
    public void clearSlots() {
        clearHighlight();
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null) {
                slots[i].setOnDragListener(null);
                slots[i].setOnLongClickListener(null);
                slots[i] = null;
            }
        }
    }

    /** Retains the slot's ordinary click action and adds long-press drag and drop. */
    public void bindSlot(@NonNull View slot, int index) {
        if (index < 0 || index >= slots.length) throw new IllegalArgumentException("slot index");
        slots[index] = slot;
        slot.setOnLongClickListener(view -> startSlotDrag(view, index));
        slot.setOnDragListener((view, event) -> onSlotNativeDrag(view, index, event));
    }

    /** Forward ItemTouchHelper.Callback.onSelectedChanged here. */
    public void onGridSelectedChanged(@Nullable RecyclerView.ViewHolder holder, int actionState) {
        if (actionState != ItemTouchHelper.ACTION_STATE_DRAG || holder == null || gridFeatureId != null
                || !pointerDown || invalidPointer || !callbacks.isDragEnabled()) return;
        String featureId = callbacks.featureIdFor(holder);
        if (featureId == null || !editor.beginCardDrag()) return;
        gridFeatureId = featureId;
        prepareGridShadow(holder.itemView);
        updateGridPointer();
    }

    /** Check this before applying a grid onMove while the pointer is over the shortcut row. */
    public boolean canReorderGrid() {
        return gridFeatureId != null && !invalidPointer && callbacks.isDragEnabled()
                && slotAt(pointerX, pointerY) == NO_SLOT;
    }

    /** Call after ItemTouchHelper has actually moved to another grid target. */
    public void onGridReordered(@NonNull View target) {
        if (gridFeatureId != null && target != lastGridMoveTarget) {
            lastGridMoveTarget = target;
            target.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        }
    }

    /** The catalog has no ItemTouchHelper ordering; its cards use native drag and drop. */
    public boolean startCatalogDrag(@NonNull RecyclerView.ViewHolder holder) {
        String featureId = callbacks.featureIdFor(holder);
        if (!callbacks.isDragEnabled() || !isPinnable(featureId)) return false;
        return holder.itemView.startDragAndDrop(null, new View.DragShadowBuilder(holder.itemView),
                new Payload(NO_SLOT, featureId), 0);
    }

    /** Call when the fragment view is destroyed. */
    public void dispose() {
        cancelActiveDrag();
        clearSlots();
        gridSurface.setOnDragListener(null);
    }

    /** Discard an unfinished preview before persisting instance state. */
    public void cancelActiveDrag() {
        if (gridFeatureId != null) editor.finishCardDrag(false);
        gridFeatureId = null;
        lastGridMoveTarget = null;
        pointerDown = false;
        invalidPointer = true;
        clearHighlight();
        clearGridShadow();
    }

    private boolean startSlotDrag(View view, int index) {
        if (!callbacks.isDragEnabled()) return false;
        String featureId = editor.getDraft().getBottomSlots().get(index);
        return view.startDragAndDrop(null, new View.DragShadowBuilder(view),
                new Payload(index, featureId), 0);
    }

    private boolean onSlotNativeDrag(View view, int index, DragEvent event) {
        Payload payload = payload(event);
        if (payload == null) return false;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return callbacks.isDragEnabled();
            case DragEvent.ACTION_DRAG_ENTERED:
            case DragEvent.ACTION_DRAG_LOCATION:
                if (canDropOnSlot(payload, index)) highlight(view);
                else clearHighlight();
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
                if (highlighted == view) clearHighlight();
                return true;
            case DragEvent.ACTION_DROP:
                clearHighlight();
                if (!canDropOnSlot(payload, index)) return false;
                boolean changed = payload.slotIndex == NO_SLOT
                        ? editor.setBottomSlot(index, payload.featureId)
                        : editor.swapBottomSlots(payload.slotIndex, index);
                if (changed) {
                    confirm(view);
                    callbacks.onDraftChanged();
                }
                return true;
            case DragEvent.ACTION_DRAG_ENDED:
                clearHighlight();
                return true;
            default:
                return true;
        }
    }

    private boolean onGridNativeDrag(View view, DragEvent event) {
        Payload payload = payload(event);
        if (payload == null || payload.slotIndex == NO_SLOT) return false;
        switch (event.getAction()) {
            case DragEvent.ACTION_DRAG_STARTED:
                return callbacks.isDragEnabled();
            case DragEvent.ACTION_DRAG_ENTERED:
            case DragEvent.ACTION_DRAG_LOCATION:
                View card = cardAt(event);
                if (isValidGridTarget(payload, card)) highlight(card);
                else clearHighlight();
                return true;
            case DragEvent.ACTION_DRAG_EXITED:
                clearHighlight();
                return true;
            case DragEvent.ACTION_DROP:
                View destination = cardAt(event);
                String featureId = featureIdForCard(destination);
                clearHighlight();
                if (!isValidGridTarget(payload, destination)) return false;
                if (editor.setBottomSlot(payload.slotIndex, featureId)) {
                    confirm(destination);
                    callbacks.onDraftChanged();
                }
                return true;
            case DragEvent.ACTION_DRAG_ENDED:
                clearHighlight();
                return true;
            default:
                return true;
        }
    }

    @Nullable
    private View cardAt(DragEvent event) {
        int[] surfaceLocation = new int[2];
        int[] recyclerLocation = new int[2];
        gridSurface.getLocationOnScreen(surfaceLocation);
        recyclerView.getLocationOnScreen(recyclerLocation);
        float screenX = event.getX() + surfaceLocation[0];
        float screenY = event.getY() + surfaceLocation[1];
        if (!containsScreenPoint(recyclerView, screenX, screenY)) return null;
        View child = recyclerView.findChildViewUnder(screenX - recyclerLocation[0],
                screenY - recyclerLocation[1]);
        return isPinnable(featureIdForCard(child)) ? child : null;
    }

    @Nullable
    private String featureIdForCard(@Nullable View child) {
        if (child == null) return null;
        return callbacks.featureIdFor(recyclerView.getChildViewHolder(child));
    }

    private boolean canDropOnSlot(Payload payload, int target) {
        if (!callbacks.isDragEnabled()) return false;
        String current = editor.getDraft().getBottomSlots().get(target);
        if (payload.slotIndex == NO_SLOT) {
            return isPinnable(payload.featureId) && !payload.featureId.equals(current);
        }
        return payload.slotIndex != target && sourceSlotStillValid(payload)
                && (payload.featureId == null ? current != null : !payload.featureId.equals(current));
    }

    private boolean isValidGridTarget(Payload payload, @Nullable View card) {
        if (!callbacks.isDragEnabled() || !sourceSlotStillValid(payload)) return false;
        String featureId = featureIdForCard(card);
        return isPinnable(featureId) && !featureId.equals(payload.featureId);
    }

    private boolean sourceSlotStillValid(Payload payload) {
        if (payload.slotIndex < 0 || payload.slotIndex >= FeatureLayout.BOTTOM_SLOT_COUNT) return false;
        String current = editor.getDraft().getBottomSlots().get(payload.slotIndex);
        return current == null ? payload.featureId == null : current.equals(payload.featureId);
    }

    private static boolean isPinnable(@Nullable String featureId) {
        FeatureDef feature = FeatureRegistry.get(featureId);
        return feature != null && feature.isPinnable();
    }

    @Nullable
    private Payload payload(DragEvent event) {
        Object state = event.getLocalState();
        if (!(state instanceof NavigationDragController.Payload)) return null;
        Payload payload = (Payload) state;
        return payload.owner == this ? payload : null;
    }

    private final class Payload {
        final NavigationDragController owner = NavigationDragController.this;
        final int slotIndex;
        final String featureId;

        Payload(int slotIndex, @Nullable String featureId) {
            this.slotIndex = slotIndex;
            this.featureId = featureId;
        }
    }

    private final class TrackingFrame extends FrameLayout {
        TrackingFrame(Context context) { super(context); }

        @Override
        public boolean dispatchTouchEvent(MotionEvent event) {
            beforeGridTouch(event);
            boolean handled = super.dispatchTouchEvent(event);
            afterGridTouch(event);
            return handled;
        }
    }

    private void beforeGridTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                pointerDown = true;
                invalidPointer = false;
                pointerX = event.getRawX();
                pointerY = event.getRawY();
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_POINTER_UP:
                // Do not guess a different finger's drop coordinate.
                invalidPointer = true;
                clearHighlight();
                hideGridShadow();
                break;
            case MotionEvent.ACTION_MOVE:
            case MotionEvent.ACTION_UP:
                pointerX = event.getRawX();
                pointerY = event.getRawY();
                if (gridFeatureId != null && !invalidPointer) updateGridPointer();
                break;
            case MotionEvent.ACTION_CANCEL:
                invalidPointer = true;
                clearHighlight();
                hideGridShadow();
                break;
            default:
                break;
        }
    }

    private void afterGridTouch(MotionEvent event) {
        int action = event.getActionMasked();
        if (action != MotionEvent.ACTION_UP && action != MotionEvent.ACTION_CANCEL) return;
        if (gridFeatureId != null) {
            int target = slotAt(pointerX, pointerY);
            boolean released = action == MotionEvent.ACTION_UP && !invalidPointer
                    && callbacks.isDragEnabled();
            boolean keepReorder = released && target == NO_SLOT
                    && containsScreenPoint(recyclerView, pointerX, pointerY);
            boolean changed = editor.finishCardDrag(keepReorder);
            boolean dropped = keepReorder && changed;
            if (released && target != NO_SLOT) {
                boolean pinned = editor.setBottomSlot(target, gridFeatureId);
                changed |= pinned;
                dropped = pinned;
            }
            if (dropped) confirm(target == NO_SLOT ? recyclerView : slots[target]);
            gridFeatureId = null;
            lastGridMoveTarget = null;
            clearHighlight();
            clearGridShadow();
            if (changed) callbacks.onDraftChanged();
        }
        pointerDown = false;
    }

    private void updateGridPointer() {
        int index = slotAt(pointerX, pointerY);
        if (index != NO_SLOT && isPinnable(gridFeatureId) && callbacks.isDragEnabled()
                && !gridFeatureId.equals(editor.getDraft().getBottomSlots().get(index))) {
            highlight(slots[index]);
        } else {
            clearHighlight();
        }
        if (containsScreenPoint(recyclerView, pointerX, pointerY)) {
            hideGridShadow();
        } else {
            lastGridMoveTarget = null;
            showGridShadow(pointerX, pointerY);
        }
    }

    private int slotAt(float x, float y) {
        for (int i = 0; i < slots.length; i++) {
            if (slots[i] != null && containsScreenPoint(slots[i], x, y)) return i;
        }
        return NO_SLOT;
    }

    private static boolean containsScreenPoint(View view, float x, float y) {
        if (!view.isShown()) return false;
        Rect visible = new Rect();
        if (!view.getGlobalVisibleRect(visible)) return false;
        int[] rootLocation = new int[2];
        view.getRootView().getLocationOnScreen(rootLocation);
        visible.offset(rootLocation[0], rootLocation[1]);
        return visible.contains((int) x, (int) y);
    }

    private void highlight(@Nullable View view) {
        if (view == highlighted) return;
        clearHighlight();
        if (view == null) return;
        highlighted = view;
        previousForeground = view.getForeground();
        float density = view.getResources().getDisplayMetrics().density;
        GradientDrawable preview = new GradientDrawable();
        preview.setColor(Color.parseColor("#2607C160"));
        preview.setStroke(Math.max(1, Math.round(2 * density)), Color.parseColor("#07C160"));
        preview.setCornerRadius(12 * density);
        view.setForeground(preview);
        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
    }

    private static void confirm(View view) {
        if (view == null) return;
        int feedback = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? HapticFeedbackConstants.CONFIRM : HapticFeedbackConstants.KEYBOARD_TAP;
        view.performHapticFeedback(feedback);
    }

    private void clearHighlight() {
        if (highlighted != null) highlighted.setForeground(previousForeground);
        highlighted = null;
        previousForeground = null;
    }

    private void prepareGridShadow(View source) {
        clearGridShadow();
        if (source.getWidth() <= 0 || source.getHeight() <= 0) return;
        Bitmap bitmap = Bitmap.createBitmap(source.getWidth(), source.getHeight(),
                Bitmap.Config.ARGB_8888);
        bitmap.setDensity(source.getResources().getDisplayMetrics().densityDpi);
        source.draw(new Canvas(bitmap));
        BitmapDrawable shadow = new BitmapDrawable(source.getResources(), bitmap);
        shadow.setAlpha(210);
        gridShadow = shadow;
        overlayRoot = source.getRootView();
        int[] sourceLocation = new int[2];
        source.getLocationOnScreen(sourceLocation);
        shadowAnchorX = pointerX - sourceLocation[0];
        shadowAnchorY = pointerY - sourceLocation[1];
    }

    private void showGridShadow(float x, float y) {
        if (gridShadow == null || overlayRoot == null) return;
        int[] rootLocation = new int[2];
        overlayRoot.getLocationOnScreen(rootLocation);
        int left = Math.round(x - rootLocation[0] - shadowAnchorX);
        int top = Math.round(y - rootLocation[1] - shadowAnchorY);
        gridShadow.setBounds(left, top, left + gridShadow.getIntrinsicWidth(),
                top + gridShadow.getIntrinsicHeight());
        if (!shadowShown) {
            overlayRoot.getOverlay().add(gridShadow);
            shadowShown = true;
        }
    }

    private void hideGridShadow() {
        if (shadowShown && overlayRoot != null && gridShadow != null) {
            overlayRoot.getOverlay().remove(gridShadow);
        }
        shadowShown = false;
    }

    private void clearGridShadow() {
        hideGridShadow();
        gridShadow = null;
        overlayRoot = null;
    }
}
