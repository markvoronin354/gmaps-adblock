package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Map;
import java.util.WeakHashMap;

/**
 * Hides what the search page has around the searches: the row of Home, Work and saved lists, the "Recent" heading, and
 * "Choose on map" at the end. The recent searches then start right under the search box. A switch of its own hides the
 * arrow beside each typed suggestion, which puts it in the search box.
 * <p>
 * All are rows of the page's lists, found by what they hold, or by Maps' own translated text.
 */
public final class SearchShortcuts {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;

    /** The rows made flat, with the heights and bottom margins they had. */
    private static final Map<View, int[]> hidden = new WeakHashMap<>();

    /** The suggestions' arrows hidden, with the visibility they had. */
    private static final Map<View, Integer> arrows = new WeakHashMap<>();

    private SearchShortcuts() {
    }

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
        // A frame in which a row changed is not drawn, so the rows are never seen before they go.
        frameListener = () -> current != activity || !update(activity);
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

    /** @return Whether a row was hidden or shown again. */
    private static boolean update(Activity activity) {
        try {
            int pageId = id(activity, "fullscreens_group");
            View page = pageId == 0 ? null : activity.findViewById(pageId);
            if (page == null) return false;
            boolean hide = MorpheSettings.hideSearchShortcuts();
            boolean changed = false;
            boolean hideArrows = MorpheSettings.hideSuggestionArrows();
            String[] label = arrowLabel(activity);
            for (String name : new String[] {"recycler_view", "typed_suggest_container"}) {
                View list = page.findViewById(id(activity, name));
                if (!(list instanceof ViewGroup)) continue;
                changed |= update(activity, (ViewGroup) list, hide);
                changed |= updateArrows(list, label, hideArrows);
            }
            return changed;
        } catch (Throwable t) {
            Log.e(TAG, "Search shortcuts: could not update", t);
            stop(activity);
            return false;
        }
    }

    private static boolean update(Activity activity, ViewGroup rows, boolean hide) {
        boolean changed = false;
        for (int i = 0; i < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            boolean unwanted = hide
                    && (isShortcuts(activity, row) || isHeading(activity, row) || isChooseOnMap(activity, row));
            // Rows are reused, so one that was hidden may now be a recent search. Contacts first hides rows too.
            if (unwanted || hidden.containsKey(row)) changed |= setHidden(row, unwanted);
        }
        // The list keeps a space under the row of shortcuts even when that is flat. A margin takes it back.
        for (int i = 0; i + 1 < rows.getChildCount(); i++) {
            View row = rows.getChildAt(i);
            if (hidden.containsKey(row) && !row.isLayoutRequested()) changed |= closeGap(row, rows.getChildAt(i + 1));
        }
        return changed;
    }

    /**
     * @return What Maps' description of a suggestion's arrow starts and ends with, around the suggestion's name, or null.
     */
    private static String[] arrowLabel(Activity activity) {
        int string = activity.getResources().getIdentifier("ACCESSIBILITY_SUGGESTION_EDIT_BUTTON", "string",
                activity.getPackageName());
        if (string == 0) return null;
        String[] label = activity.getResources().getText(string).toString().split("%1\\$s", -1);
        return label.length == 2 && label[0].length() + label[1].length() > 0 ? label : null;
    }

    /** Hides the arrows that put a suggestion in the search box, or shows them again. */
    private static boolean updateArrows(View view, String[] label, boolean hide) {
        CharSequence description = view.getContentDescription();
        boolean arrow = label != null && description != null && description.toString().startsWith(label[0])
                && description.toString().endsWith(label[1]);
        boolean changed = false;
        if (arrow && hide) {
            if (view.getVisibility() != View.GONE) {
                arrows.put(view, view.getVisibility());
                view.setVisibility(View.GONE);
                changed = true;
            }
        } else {
            Integer was = arrows.remove(view);
            if (was != null) {
                view.setVisibility(was);
                changed = true;
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) changed |= updateArrows(group.getChildAt(i), label, hide);
        }
        return changed;
    }

    /** The last row offers to choose a place on the map, found by Maps' text for that. */
    private static boolean isChooseOnMap(Activity activity, View row) {
        if (row instanceof TextView) return isChooseOnMapText(activity, ((TextView) row).getText());
        if (!(row instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) row;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (isChooseOnMap(activity, group.getChildAt(i))) return true;
        }
        return false;
    }

    private static boolean isChooseOnMapText(Activity activity, CharSequence text) {
        for (String name : new String[] {"DIRECTIONS_CHOOSE_ON_MAP_SUGGEST_TEXT", "CHOOSE_ON_MAP_TITLE"}) {
            int string = activity.getResources().getIdentifier(name, "string", activity.getPackageName());
            if (string != 0 && activity.getString(string).contentEquals(text)) return true;
        }
        return false;
    }

    /** The row of Home, Work and lists is a list of its own, of entries with a suggestion's icon. */
    private static boolean isShortcuts(Activity activity, View row) {
        View inner = row.findViewById(id(activity, "recycler_view"));
        return inner != null && inner.findViewById(id(activity, "suggestion_layout_icon")) != null;
    }

    /** The "Recent" heading is a text with the button that tells where the suggestions come from. */
    private static boolean isHeading(Activity activity, View row) {
        if (!(row instanceof ViewGroup)) return false;
        ViewGroup group = (ViewGroup) row;
        int textbox = id(activity, "textbox");
        boolean title = false;
        boolean button = false;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getId() == textbox) title = true;
            else if (child instanceof ViewGroup && ((ViewGroup) child).getChildCount() == 1
                    && ((ViewGroup) child).getChildAt(0) instanceof ImageView) button = true;
        }
        return title && button;
    }

    /** @return Whether the row's bottom margin was changed so that the next row starts where it ends. */
    private static boolean closeGap(View row, View next) {
        if (!(row.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return false;
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) row.getLayoutParams();
        int gap = next.getTop() - row.getBottom();
        if (gap == 0) return false;
        params.bottomMargin -= gap;
        row.setLayoutParams(params);
        return true;
    }

    /** A list keeps room for a row that is gone, so the row is made flat instead. */
    private static boolean setHidden(View row, boolean hide) {
        ViewGroup.LayoutParams params = row.getLayoutParams();
        ViewGroup.MarginLayoutParams margins = params instanceof ViewGroup.MarginLayoutParams
                ? (ViewGroup.MarginLayoutParams) params : null;
        if (hide) {
            if (params.height == 0) return false;
            hidden.put(row, new int[] {params.height, margins == null ? 0 : margins.bottomMargin});
            params.height = 0;
        } else {
            int[] was = hidden.remove(row);
            if (was == null) return false;
            params.height = was[0];
            if (margins != null) margins.bottomMargin = was[1];
        }
        row.setVisibility(hide ? View.INVISIBLE : View.VISIBLE);
        // The list draws its space under a row where the row is, so the row is taken off the screen with it.
        row.setTranslationY(hide ? -row.getResources().getDisplayMetrics().heightPixels : 0);
        row.setLayoutParams(params);
        return true;
    }

    private static int id(Context context, String name) {
        return context.getResources().getIdentifier(name, "id", context.getPackageName());
    }
}
