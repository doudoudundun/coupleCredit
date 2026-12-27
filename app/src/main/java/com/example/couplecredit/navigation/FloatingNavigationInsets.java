package com.example.couplecredit.navigation;

import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ScrollView;

import androidx.annotation.NonNull;
import androidx.core.widget.NestedScrollView;
import androidx.recyclerview.widget.RecyclerView;

import com.example.couplecredit.R;
import com.google.android.material.floatingactionbutton.FloatingActionButton;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.WeakHashMap;

/** Lets page content scroll behind the floating navigation without hiding its last controls. */
public final class FloatingNavigationInsets {
    private static final WeakHashMap<View, WeakReference<Controller>> CONTROLLERS =
            new WeakHashMap<>();

    private FloatingNavigationInsets() { }

    /** Call for each page root after its view has been created. Calls for the same root are safe. */
    public static void attach(@NonNull View root, @NonNull View navigation) {
        WeakReference<Controller> reference = CONTROLLERS.get(root);
        Controller previous = reference == null ? null : reference.get();
        if (previous != null) {
            if (previous.navigation == navigation) return;
            previous.detach();
        }
        Controller controller = new Controller(root, navigation);
        CONTROLLERS.put(root, new WeakReference<>(controller));
        controller.attach();
    }

    /** Remove listeners and undo any inset owned by this helper. */
    public static void detach(@NonNull View root) {
        WeakReference<Controller> reference = CONTROLLERS.remove(root);
        Controller controller = reference == null ? null : reference.get();
        if (controller != null) controller.detach();
    }

    private static final class Controller implements ViewTreeObserver.OnGlobalLayoutListener,
            View.OnAttachStateChangeListener {
        final View root;
        final View navigation;
        final List<ScrollState> scrolls = new ArrayList<>();
        final List<MarginState> controls = new ArrayList<>();
        final int gap;
        final int[] location = new int[2];
        ViewTreeObserver observer;

        Controller(View root, View navigation) {
            this.root = root;
            this.navigation = navigation;
            gap = Math.round(root.getResources().getDisplayMetrics().density * 8f);
            collect(root);

            // The chat composer is anchored to the page bottom. Move it rather than its
            // message list, so the list stays constrained above the composer.
            addControl(root.findViewById(R.id.input_section));

            // The bill form has a weighted category list followed by a fixed keypad.
            // Its form container has no ID, so locate it from a stable keypad child.
            View billSave = root.findViewById(R.id.key_save);
            View billForm = billSave;
            while (billForm != null && billForm.getParent() instanceof View
                    && billForm.getParent() != root) {
                billForm = (View) billForm.getParent();
            }
            if (billForm != null && billForm.getParent() == root) addControl(billForm);

            // The category sidebar ends in a fixed action, below its weighted list.
            addControl(root.findViewById(R.id.btn_add_category));

            // Bead blueprint list floating pill CTA and detail fixed build CTA.
            addControl(root.findViewById(R.id.fab_add_bead_blueprint));
            addControl(root.findViewById(R.id.btn_build_blueprint));
        }

        void collect(View view) {
            if (view instanceof FloatingActionButton) addControl(view);
            if (view instanceof RecyclerView || view instanceof ScrollView
                    || view instanceof NestedScrollView) {
                scrolls.add(new ScrollState((ViewGroup) view));
                // Adapter contents can contain more scrolling widgets. Only the outer
                // page viewport needs this inset, and its children may be recycled.
                return;
            }
            if (view instanceof ViewGroup) {
                ViewGroup group = (ViewGroup) view;
                for (int i = 0; i < group.getChildCount(); i++) collect(group.getChildAt(i));
            }
        }

        void addControl(View view) {
            if (view == null || !(view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) {
                return;
            }
            for (MarginState control : controls) if (control.view == view) return;
            controls.add(new MarginState(view));
        }

        void attach() {
            root.addOnAttachStateChangeListener(this);
            if (root.isAttachedToWindow()) startObserving();
        }

        void startObserving() {
            ViewTreeObserver next = root.getViewTreeObserver();
            if (observer == next) return;
            stopObserving();
            observer = next;
            observer.addOnGlobalLayoutListener(this);
            root.requestLayout();
        }

        void stopObserving() {
            if (observer != null && observer.isAlive()) observer.removeOnGlobalLayoutListener(this);
            observer = null;
        }

        void detach() {
            stopObserving();
            root.removeOnAttachStateChangeListener(this);
            for (ScrollState scroll : scrolls) scroll.restore();
            for (MarginState control : controls) control.restore();
        }

        @Override public void onViewAttachedToWindow(View v) { startObserving(); }
        @Override public void onViewDetachedFromWindow(View v) { stopObserving(); }

        @Override public void onGlobalLayout() {
            if (!root.isShown() || !navigation.isShown() || navigation.getHeight() == 0) return;
            navigation.getLocationOnScreen(location);
            int safeBottom = location[1] - gap;
            root.getLocationOnScreen(location);
            int pageInset = Math.max(0, location[1] + root.getHeight() - safeBottom);

            for (MarginState control : controls) control.apply(pageInset);

            for (ScrollState scroll : scrolls) {
                ViewGroup view = scroll.view;
                if (!view.isShown() || view.getHeight() == 0) continue;
                if (view instanceof RecyclerView) {
                    RecyclerView.LayoutManager manager = ((RecyclerView) view).getLayoutManager();
                    if (manager != null && !manager.canScrollVertically()) continue;
                }
                view.getLocationOnScreen(location);
                int overlap = Math.max(0, location[1] + view.getHeight() - safeBottom);
                scroll.apply(overlap);
            }
        }
    }

    private static final class ScrollState {
        final ViewGroup view;
        final int originalBottom;
        final boolean originalClipToPadding;
        int extra;

        ScrollState(ViewGroup view) {
            this.view = view;
            originalBottom = view.getPaddingBottom();
            originalClipToPadding = view.getClipToPadding();
        }

        void apply(int inset) {
            if (inset > 0 && view.getClipToPadding()) view.setClipToPadding(false);
            if (extra == inset) return;
            extra = inset;
            view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(),
                    originalBottom + extra);
        }

        void restore() {
            if (view.getPaddingBottom() == originalBottom + extra) {
                view.setPadding(view.getPaddingLeft(), view.getPaddingTop(), view.getPaddingRight(),
                        originalBottom);
            }
            view.setClipToPadding(originalClipToPadding);
        }
    }

    private static final class MarginState {
        final View view;
        final int originalBottom;
        int extra;

        MarginState(View view) {
            this.view = view;
            originalBottom = ((ViewGroup.MarginLayoutParams) view.getLayoutParams()).bottomMargin;
        }

        void apply(int inset) {
            if (extra == inset || !(view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) {
                return;
            }
            extra = inset;
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            params.bottomMargin = originalBottom + extra;
            view.setLayoutParams(params);
        }

        void restore() {
            if (!(view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return;
            ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
            if (params.bottomMargin == originalBottom + extra) {
                params.bottomMargin = originalBottom;
                view.setLayoutParams(params);
            }
        }
    }
}
