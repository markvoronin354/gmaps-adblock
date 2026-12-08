package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Outline;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;

import java.lang.ref.WeakReference;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Navigation's bottom sheet as a floating dock, like the turn card at the top.
 * <p>
 * Maps' sheet ({@code nav_sheet}) has the ETA row on top (its header, 151 px tall) and the shelf of actions under it
 * (Add a report, Directions, Settings, ...). It is as wide as the screen with rounded top corners, and runs on under
 * the system's navigation bar, where the top of the shelf shows as a second, lighter strip under the ETA row.
 * <p>
 * Here the sheet gets the turn card's side margins and is clipped to a rounded rectangle that ends where the
 * navigation bar begins, so the map shows around it and under the bar, and both the ETA row alone and the shelf pulled
 * up are one floating card. The clip follows the sheet's position every frame. The "New" badges of the shelf are
 * hidden.
 */
public final class NavigationDock {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    /** The turn card's margin from the screen's edges is 8 dp (15 px at 1.875). */
    private static final int MARGIN_DP = 8;
    /** The Floating theme's gap: the home screen's spacing, so every floating piece is as far from the edges. */
    private static final int GAP_DP = SearchBarPosition.SPACING_DP;
    /** The corners of every floating card (the dock, the sheets, the Layers menu): 16 dp (30 px at 1.875). */
    static final int RADIUS_DP = 16;

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;

    private static WeakReference<View> sheetRef = new WeakReference<>(null);
    private static int navSheetId, newLabelString;
    private static boolean idsResolved;

    /** What the sheet had before it was changed here, so everything can be put back when the switch is turned off. */
    private static boolean changed;
    private static int originalLeft, originalRight, originalTop;
    /** How far the sheet was moved down, so the card ends the margin above the screen's bottom edge. */
    private static int sheetShift;
    private static final Map<View, Boolean> shiftedContent = new WeakHashMap<>();
    private static int headerId, timeLabelId;
    private static final Map<View, Boolean> hiddenBadges = new WeakHashMap<>();
    private static String newLabel;

    /** Where the card ends, in the sheet's own coordinates: the navigation bar's top, or the sheet's end if higher. */
    private static int cardBottom;

    public static synchronized void register(Context context) {
        if (registered || !(context instanceof Application)) return;
        registered = true;
        ((Application) context).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                start(activity);
            }

            @Override
            public void onActivityPaused(Activity activity) {
                stop(activity);
            }

            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
            @Override public void onActivityStarted(Activity activity) { }
            @Override public void onActivityStopped(Activity activity) { }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
            @Override public void onActivityDestroyed(Activity activity) { }
        });
    }

    private static void start(Activity activity) {
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName())) return;
        stop(current);
        View content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        current = activity;
        frameListener = () -> {
            if (current != activity) return true;
            // A floating sheet moved in this frame is drawn after the layout that puts it in place, not before it as
            // wide as the screen; never two frames in a row, so nothing can hold the screen still.
            boolean relaid = update(activity);
            boolean skip = relaid && !skipped;
            skipped = skip;
            return !skip;
        };
        observer = content.getViewTreeObserver();
        observer.addOnPreDrawListener(frameListener);
        content.invalidate();
    }

    private static void stop(Activity activity) {
        if (activity == null || activity != current) return;
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(frameListener);
        observer = null;
        frameListener = null;
        current = null;
    }

    /** Whether the last frame was not drawn. */
    private static boolean skipped;

    /** Returns whether a floating sheet's layout changed, so the frame is better drawn after the next layout. */
    private static boolean update(Activity activity) {
        boolean relaid = false;
        try {
            if (!idsResolved) {
                idsResolved = true;
                String pkg = activity.getPackageName();
                navSheetId = activity.getResources().getIdentifier("nav_sheet", "id", pkg);
                newLabelString = activity.getResources().getIdentifier("NEW_BADGE_LABEL", "string", pkg);
                headerId = activity.getResources().getIdentifier("header", "id", pkg);
                timeLabelId = activity.getResources().getIdentifier("navigation_time_remaining_label", "id", pkg);
            }
            relaid = DirectionsDock.update(activity);
            relaid |= DirectionsDock.floatPrompt(activity);
            relaid |= NavigationBar.floatBar(activity);
            if (navSheetId == 0) return relaid;
            View sheet = sheetRef.get();
            if (sheet == null || !sheet.isAttachedToWindow()) {
                sheet = activity.findViewById(navSheetId);
                sheetRef = new WeakReference<>(sheet);
            }
            if (sheet == null) return relaid;
            if (MorpheSettings.floatingNavigationDock()) {
                float density = sheet.getResources().getDisplayMetrics().density;
                int bar = navigationBar(sheet);
                int[] gaps = gaps(sheet);
                int margin = gaps[0], bottomGap = gaps[1];
                // Maps' sheet rests with its ETA row on the navigation bar: it moves down (or up) to the gap.
                sheetShift = bar - bottomGap;
                setMargins(sheet, margin, sheetShift);
                clip(sheet, Math.round(RADIUS_DP * density), bottomGap);
                centerHeader(sheet, density);
                hideNewBadges(sheet, activity, true);
                // The turn card's own gap to the screen is 8 dp (a padding of the view around it): the margin adds the rest.
                turnCardSides(activity, Math.max(0, margin - Math.round(MARGIN_DP * density)));
            } else if (changed) {
                restore(sheet, activity);
                turnCardSides(activity, -1);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Navigation dock: could not update", t);
            stop(activity);
        }
        return relaid;
    }

    private static void setMargins(View sheet, int margin, int top) {
        ViewGroup.LayoutParams params = sheet.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
        if (!changed) {
            originalLeft = layout.leftMargin;
            originalRight = layout.rightMargin;
            originalTop = layout.topMargin;
        }
        changed = true;
        int wantedTop = originalTop + top;
        if (layout.leftMargin != margin || layout.rightMargin != margin || layout.topMargin != wantedTop) {
            layout.leftMargin = margin;
            layout.rightMargin = margin;
            layout.topMargin = wantedTop;
            sheet.setLayoutParams(layout);
        }
    }

    /**
     * The gaps of every floating piece in pixels: {side, bottom}. By default the home screen's 12 dp from the screen's
     * edges all round, under a gesture bar; with "rest on the home bar" the dock sits above the bar and the gap on every side is the
     * bar's height. Above a bar of buttons the dock always sits on the bar, with the gap above it.
     */
    static int[] gaps(View view) {
        float density = view.getResources().getDisplayMetrics().density;
        int margin = Math.round(GAP_DP * density);
        int bar = HomeBar.height(view);
        boolean gestures = bar <= Math.round(32 * density);
        if (MorpheSettings.dockAboveHomeBar()) {
            int gap = gestures && bar >= margin ? bar : Math.round(15 * density);
            return new int[]{gap, gestures ? gap : bar + gap};
        }
        return new int[]{margin, gestures ? margin : bar + margin};
    }

    private static boolean cardChanged;
    private static int cardLeft, cardRight;

    /** The turn card's side margins grow by {@code extra} (a negative number puts them back), to match the dock's gap. */
    private static void turnCardSides(Activity activity, int extra) {
        int id = activity.getResources().getIdentifier("trip_pager_container", "id", activity.getPackageName());
        View pager = id == 0 ? null : activity.findViewById(id);
        if (pager == null || !(pager.getParent() instanceof View)) return;
        View card = (View) pager.getParent();
        ViewGroup.LayoutParams params = card.getLayoutParams();
        if (!(params instanceof ViewGroup.MarginLayoutParams)) return;
        ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
        if (extra >= 0) {
            if (!cardChanged) {
                cardLeft = layout.leftMargin;
                cardRight = layout.rightMargin;
                cardChanged = true;
            }
            if (layout.leftMargin != cardLeft + extra || layout.rightMargin != cardRight + extra) {
                layout.leftMargin = cardLeft + extra;
                layout.rightMargin = cardRight + extra;
                card.setLayoutParams(layout);
            }
        } else if (cardChanged) {
            cardChanged = false;
            layout.leftMargin = cardLeft;
            layout.rightMargin = cardRight;
            card.setLayoutParams(layout);
        }
    }

    /** The system navigation bar's height at the bottom of the screen. */
    private static int navigationBar(View view) {
        WindowInsets insets = view.getRootWindowInsets();
        if (insets == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return 0;
        return insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
    }

    /**
     * The ETA row's content sits in the lower part of the 151 px header: the drag handle takes the top, and the row
     * rests on the bar. With the card ending where the header does, the buttons and the time are moved up to the
     * middle of it.
     */
    private static void centerHeader(View sheet, float density) {
        View header = headerId == 0 ? null : sheet.findViewById(headerId);
        if (!(header instanceof ViewGroup) || header.getHeight() == 0) return;
        ViewGroup content = rowOfContent((ViewGroup) header, 0);
        if (content == null) return;
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        View handle = null;
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (child.getVisibility() == View.GONE) continue;
            if (child.getHeight() < 24 * density) {
                // The drag handle: a small picture a few dp tall.
                if (child.getHeight() > 0 && child.getHeight() <= 16 * density && child.getWidth() >= 16 * density) handle = child;
                continue;
            }
            min = Math.min(min, child.getTop());
            max = Math.max(max, child.getBottom());
        }
        if (max < min) return;
        float up = (min + max) / 2f - header.getHeight() / 2f;
        for (int i = 0; i < content.getChildCount(); i++) {
            View child = content.getChildAt(i);
            if (child.getHeight() < 24 * density) continue;
            if (child.getTranslationY() != -up) child.setTranslationY(-up);
            shiftedContent.put(child, Boolean.TRUE);
        }
        if (handle != null) standardHandle(handle, header, content, density, up);
    }

    /**
     * The drag handle at the app's standard size, in the middle between the top of the card and the top of the time
     * under it. Maps draws it smaller here than on its other sheets.
     */
    private static void standardHandle(View handle, View header, ViewGroup content, float density, float up) {
        int width = Math.round(SettingsStyle.HANDLE_WIDTH_DP * density);
        int height = Math.round(SettingsStyle.HANDLE_HEIGHT_DP * density);
        ViewGroup.LayoutParams params = handle.getLayoutParams();
        if (params != null && (params.width != width || params.height != height)) {
            params.width = width;
            params.height = height;
            if (handle instanceof android.widget.ImageView) {
                ((android.widget.ImageView) handle).setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
            }
            handle.setLayoutParams(params);
        }
        // The top of the time's digits, in the header's coordinates (the time is moved up with the rest).
        View label = timeLabelId == 0 ? null : header.findViewById(timeLabelId);
        if (!(label instanceof android.widget.TextView) || label.getHeight() == 0) return;
        android.widget.TextView text = (android.widget.TextView) label;
        float glyphTop = label.getTop() + text.getBaseline();
        android.graphics.Rect bounds = new android.graphics.Rect();
        String shown = String.valueOf(text.getText());
        if (shown.isEmpty()) return;
        text.getPaint().getTextBounds(shown, 0, shown.length(), bounds);
        glyphTop += bounds.top;
        for (android.view.ViewParent p = label.getParent(); p instanceof View && p != header; p = p.getParent()) {
            View v = (View) p;
            glyphTop += v.getTop() + v.getTranslationY();
        }
        // The label's own parents above the content row were added; the handle sits in the content row itself.
        float handleTop = glyphTop / 2f - height / 2f;
        float shift = handleTop - handle.getTop();
        if (handle.getTranslationY() != shift) handle.setTranslationY(shift);
        shiftedContent.put(handle, Boolean.TRUE);
    }

    /** The first view under {@code view} that holds the ETA row's parts: the one with many children. */
    private static ViewGroup rowOfContent(ViewGroup view, int depth) {
        if (view.getChildCount() >= 6) return view;
        if (depth > 4) return null;
        for (int i = 0; i < view.getChildCount(); i++) {
            View child = view.getChildAt(i);
            if (child instanceof ViewGroup) {
                ViewGroup found = rowOfContent((ViewGroup) child, depth + 1);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** How far the buttons beside the sheet move down with it. */
    static int columnShift() {
        return changed ? sheetShift : 0;
    }

    /**
     * Maps' sheets slide in views that scroll them by a scroller, which moves them in {@code computeScroll()} as they
     * are drawn, after this frame's listeners have run: a clip worked out from where a sheet is would be a frame late.
     * The scrollers of the views around it are brought up to this frame's time first, as drawing would; drawing then
     * finds them there already.
     */
    static void settleScroll(View view) {
        for (android.view.ViewParent up = view.getParent(); up instanceof View; up = up.getParent()) ((View) up).computeScroll();
    }

    /** Clips the sheet to a rounded rectangle that ends above the navigation bar, wherever the sheet is. */
    private static void clip(View sheet, int radius, int bottomGap) {
        if (!sheet.getClipToOutline() || sheet.getOutlineProvider() != PROVIDER) {
            sheet.setOutlineProvider(PROVIDER);
            sheet.setClipToOutline(true);
        }
        providerRadius = radius;
        settleScroll(sheet);
        int[] at = new int[2];
        sheet.getLocationOnScreen(at);
        int limit = sheet.getRootView().getHeight() - bottomGap;
        int bottom = Math.max(0, Math.min(limit - at[1], sheet.getHeight()));
        if (bottom != cardBottom || providerWidth != sheet.getWidth()) {
            cardBottom = bottom;
            providerWidth = sheet.getWidth();
            sheet.invalidateOutline();
        }
    }

    private static int providerRadius, providerWidth;

    private static final ViewOutlineProvider PROVIDER = new ViewOutlineProvider() {
        @Override
        public void getOutline(View view, Outline outline) {
            int bottom = cardBottom > 0 ? cardBottom : view.getHeight();
            outline.setRoundRect(0, 0, view.getWidth(), bottom, providerRadius);
        }
    };

    /** The "New" badges on the shelf's rows. Maps binds the rows again as they scroll, so this runs every frame. */
    private static void hideNewBadges(View view, Activity activity, boolean hide) {
        if (newLabel == null && newLabelString != 0) newLabel = activity.getString(newLabelString);
        if (newLabel == null) return;
        walkBadges(view, hide);
    }

    private static void walkBadges(View view, boolean hide) {
        if (view.getClass().getName().endsWith(".TextBadgeView")) {
            if (hide) {
                if (view.getVisibility() == View.VISIBLE && labelOf(view).equals(newLabel)) {
                    view.setVisibility(View.GONE);
                    hiddenBadges.put(view, Boolean.TRUE);
                }
            } else if (hiddenBadges.remove(view) != null) {
                view.setVisibility(View.VISIBLE);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) walkBadges(group.getChildAt(i), hide);
        }
    }

    private static String labelOf(View badge) {
        if (badge instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) badge;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                if (child instanceof android.widget.TextView) return String.valueOf(((android.widget.TextView) child).getText());
            }
        }
        return "";
    }

    private static void restore(View sheet, Activity activity) {
        changed = false;
        ViewGroup.LayoutParams params = sheet.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
            layout.leftMargin = originalLeft;
            layout.rightMargin = originalRight;
            layout.topMargin = originalTop;
            sheet.setLayoutParams(layout);
        }
        for (View child : new java.util.ArrayList<>(shiftedContent.keySet())) child.setTranslationY(0);
        shiftedContent.clear();
        sheetShift = 0;
        sheet.setClipToOutline(false);
        sheet.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        cardBottom = 0;
        walkBadges(sheet, false);
    }
}
