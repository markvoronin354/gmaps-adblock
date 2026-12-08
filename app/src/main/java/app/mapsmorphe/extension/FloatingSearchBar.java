package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.PixelCopy;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;

/**
 * Makes the search box of the search page a pill that floats over the list, which scrolls behind and above it.
 * <p>
 * Maps puts the box on a solid strip, and starts the page under that. Here the strip is cleared to a fade behind the
 * status bar, the box is drawn above the page, and the page's content is pulled up to the top of the screen. The list
 * is padded, so that its first row is still under the box until it is scrolled.
 * <p>
 * With the search box at the bottom ({@link SearchBarPosition} moves it there), the strip is cleared entirely, the list
 * is padded for the box at its end instead, and the fade behind the status bar is drawn over the page.
 * <p>
 * Either way there is room to scroll past the end of the list: Maps' lists are often too short to scroll otherwise.
 * <p>
 * The page rises and fades in when it opens. When it closes, a picture of it fades away over the next screen.
 */
public final class FloatingSearchBar {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final int ELEVATION_DP = 6;
    /** How far the page rises as it opens, and how long opening and closing take. */
    private static final int RISE_DP = 32;
    private static final int OPEN_MS = 350;
    private static final int CLOSE_MS = 280;
    /** How long a list new on screen is held at its first row, while Maps fills it and the keyboard comes up. */
    private static final int PIN_MS = 700;
    /** Frames that may be held back in a row, so a change Maps keeps undoing never stops the screen. */
    private static final int MAX_SKIPPED = 3;

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;
    private static int skipped;

    /** The search box's strip and card, with what they looked like. Null while nothing is changed. */
    private static View strip;
    private static Drawable stripBackground;
    private static Drawable fade;
    private static View card;
    private static float cardElevation;
    private static View container;

    /** What is pulled up in the page, with its top margin before, and the views around it that no longer clip it. */
    private static View content;
    private static int contentMargin;
    private static ViewGroup column;
    private static boolean columnClipsChildren;
    private static boolean columnClipsPadding;
    private static ViewGroup pages;
    private static boolean pagesClipChildren;
    /** The view with the fade behind the status bar drawn over it, with what was drawn over it before. */
    private static View faded;
    private static Drawable fadedForeground;
    /** The page's list, and its padding before. */
    private static ViewGroup list;
    private static int listPadding;
    private static int listPaddingBottom;
    private static boolean listClips;
    /** Until when the list is held at its first row. */
    private static long pinnedUntil;

    /** Whether the search page is open, for its animations. */
    private static boolean open;
    /** The column that rose in, and whether a picture of the closing page is still being taken. */
    private static View risen;
    private static boolean covering;

    private FloatingSearchBar() {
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
        frameListener = () -> {
            if (current != activity || !update(activity)) {
                skipped = 0;
                return true;
            }
            if (++skipped <= MAX_SKIPPED) return false;
            skipped = 0;
            return true;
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
        open = false;
        covering = false;
    }

    /** @return Whether the layout was changed, so this frame is not to be drawn. */
    private static boolean update(Activity activity) {
        try {
            View field = MorpheSettings.floatingSearchBar() ? find(activity, "search_omnibox_edit_text") : null;
            View omnibox = find(activity, "search_omnibox_container");
            boolean searching = field != null && field.isShown();
            if (!searching && open) {
                open = false;
                fadeAway(activity);
            }
            View fullscreens = searching ? find(activity, "fullscreens_group") : null;
            ViewGroup shownList = fullscreens instanceof ViewGroup ? list(activity, fullscreens) : null;
            if (shownList == null || omnibox == null || omnibox.getHeight() == 0) {
                // The frame is held back until the closing page's picture is there to cover the next screen.
                return restoreAll() | covering;
            }
            // The page's column starts under the search box, which Maps keeps. What is in the column is moved instead.
            View inner = shownList;
            while (inner.getParent() instanceof View && ((View) inner.getParent()).getParent() != fullscreens) {
                inner = (View) inner.getParent();
            }
            if (!(inner.getParent() instanceof ViewGroup)) return restoreAll();
            if (!open) {
                open = true;
                riseIn(inner);
            }
            if (raise(inner)) return true;
            boolean atBottom = SearchBarPosition.atBottom();
            boolean changed = floatBar(activity, omnibox, atBottom);
            int statusBar = activity.getWindow().getDecorView().getRootWindowInsets().getStableInsetTop();
            View bar = find(activity, "mod_search_omnibox_layout");
            int top = omnibox.getHeight();
            int bottom = shownList.getHeight() / 2;
            if (atBottom && bar != null) {
                fadeStatusBar(inner, statusBar);
                top = statusBar;
                bottom += bar.getHeight() + 2 * Math.round(SearchBarPosition.SPACING_DP
                        * activity.getResources().getDisplayMetrics().density);
            }
            changed |= padList(shownList, top, bottom);
            View shadow = find(activity, "zero_suggest_drop_shadow");
            if (shadow != null) shadow.setAlpha(0);
            return changed;
        } catch (Throwable t) {
            Log.e(TAG, "Floating search bar: could not update", t);
            stop(activity);
            return false;
        }
    }

    /** @return The list of typed suggestions or, before anything is typed, of recent searches. */
    private static ViewGroup list(Activity activity, View fullscreens) {
        for (String name : new String[] {"typed_suggest_container", "recycler_view"}) {
            View found = fullscreens.findViewById(id(activity, name));
            if (found instanceof ViewGroup && found.isShown()) return (ViewGroup) found;
        }
        return null;
    }

    /** Clears the strip behind the search box, and draws the box above the page. */
    private static boolean floatBar(Activity activity, View omnibox, boolean atBottom) {
        boolean changed = false;
        // Maps changes the strip's color between screens: a new one is taken as the one to put back.
        if (strip != null && strip.getBackground() != fade) strip = null;
        if (strip == null) {
            View found = solid(omnibox, omnibox.getWidth(), 3);
            if (found != null) {
                strip = found;
                stripBackground = found.getBackground();
                int color = ((ColorDrawable) stripBackground).getColor() & 0xFFFFFF;
                // At the top, enough of the page's color behind the status bar to keep the clock readable.
                fade = atBottom ? new ColorDrawable(0) : new GradientDrawable(
                        GradientDrawable.Orientation.TOP_BOTTOM,
                        new int[] {0xE6000000 | color, 0xA0000000 | color, color, color, color});
                found.setBackground(fade);
                changed = true;
            }
        }
        if (container != omnibox) {
            container = omnibox;
            omnibox.setTranslationZ(1);
            changed = true;
        }
        View bar = find(activity, "mod_search_omnibox_layout");
        if (card == null && bar != null) {
            for (ViewParent parent = bar.getParent(); parent instanceof View && parent != omnibox;
                 parent = parent.getParent()) {
                if (!parent.getClass().getName().endsWith("CardView")) continue;
                card = (View) parent;
                cardElevation = card.getElevation();
                card.setElevation(ELEVATION_DP * activity.getResources().getDisplayMetrics().density);
                break;
            }
        }
        return changed;
    }

    /** Draws the page's color over the status bar's part of the view, fading out downwards. */
    private static void fadeStatusBar(View view, int height) {
        if (faded == view || !(stripBackground instanceof ColorDrawable)) return;
        restoreFade();
        int color = ((ColorDrawable) stripBackground).getColor() & 0xFFFFFF;
        LayerDrawable over = new LayerDrawable(new Drawable[] {new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[] {0xE6000000 | color, 0xA0000000 | color, color})});
        over.setLayerGravity(0, Gravity.TOP | Gravity.FILL_HORIZONTAL);
        over.setLayerHeight(0, height * 3 / 2);
        faded = view;
        fadedForeground = view.getForeground();
        view.setForeground(over);
    }

    private static void restoreFade() {
        if (faded == null) return;
        faded.setForeground(fadedForeground);
        faded = null;
        fadedForeground = null;
    }

    /** @return The view with a plain color across the whole width, or null. */
    private static View solid(View view, int width, int depth) {
        if (view.getBackground() instanceof ColorDrawable && view.getWidth() == width) return view;
        if (depth == 0 || !(view instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            View found = solid(group.getChildAt(i), width, depth - 1);
            if (found != null) return found;
        }
        return null;
    }

    /** Pulls the page's content up to the top of the screen. */
    private static boolean raise(View inner) {
        ViewGroup around = (ViewGroup) inner.getParent();
        if (content != null && content != inner) restorePage();
        if (!(inner.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return false;
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) inner.getLayoutParams();
        if (content == null) {
            if (around.getTop() <= 0) return false;
            content = inner;
            contentMargin = params.topMargin;
            column = around;
            columnClipsChildren = around.getClipChildren();
            columnClipsPadding = around.getClipToPadding();
            around.setClipChildren(false);
            around.setClipToPadding(false);
            // The column is itself cut off at its edges by the view around it.
            if (around.getParent() instanceof ViewGroup) {
                pages = (ViewGroup) around.getParent();
                pagesClipChildren = pages.getClipChildren();
                pages.setClipChildren(false);
                forwardTouches(pages, around);
            }
        }
        int margin = contentMargin - around.getTop();
        if (params.topMargin == margin) return false;
        params.topMargin = margin;
        inner.setLayoutParams(params);
        return true;
    }

    /**
     * What is pulled up above the column shows there, but Android gives the column no touches from outside it. Those
     * reach the view around it, which hands them on.
     */
    private static void forwardTouches(View around, ViewGroup to) {
        boolean[] forwarding = new boolean[1];
        around.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) forwarding[0] = event.getY() < to.getTop();
            if (!forwarding[0]) return false;
            MotionEvent moved = MotionEvent.obtain(event);
            moved.offsetLocation(-to.getLeft(), -to.getTop());
            to.dispatchTouchEvent(moved);
            moved.recycle();
            return true;
        });
    }

    /** Adds the room for the search box, and the room to scroll into, to the list's padding. */
    private static boolean padList(ViewGroup shown, int extraTop, int extraBottom) {
        if (list != null && list != shown) restoreList();
        if (list == null) {
            list = shown;
            listPadding = shown.getPaddingTop();
            listPaddingBottom = shown.getPaddingBottom();
            listClips = shown.getClipToPadding();
            pinnedUntil = SystemClock.uptimeMillis() + PIN_MS;
        }
        int top = listPadding + extraTop;
        int bottom = listPaddingBottom + extraBottom;
        if (shown.getPaddingTop() != top || shown.getPaddingBottom() != bottom) {
            shown.setClipToPadding(false);
            shown.setPadding(shown.getPaddingLeft(), top, shown.getPaddingRight(), bottom);
            return true;
        }
        if (shown.isLayoutRequested() || shown.getChildCount() == 0 || SystemClock.uptimeMillis() > pinnedUntil) {
            return false;
        }
        // A list keeps its rows where they were as its padding grows, which would leave the first ones under the
        // search box. Scrolling back stops at the first row.
        View row = shown.getChildAt(0);
        int before = row.getTop();
        shown.scrollBy(0, -shown.getHeight() * 10);
        return shown.getChildAt(0) != row || row.getTop() != before;
    }

    private static void riseIn(View view) {
        risen = view;
        view.setAlpha(0);
        view.setTranslationY(RISE_DP * view.getResources().getDisplayMetrics().density);
        view.animate().alpha(1).translationY(0).setDuration(OPEN_MS)
                .setInterpolator(new DecelerateInterpolator(1.5f)).start();
    }

    /**
     * Maps takes the search page away at once. What was last on screen is copied before the next frame is drawn, and
     * that picture is faded away over it.
     */
    private static void fadeAway(Activity activity) {
        if (Build.VERSION.SDK_INT < 26) return;
        Window window = activity.getWindow();
        ViewGroup decor = (ViewGroup) window.getDecorView();
        if (decor.getWidth() == 0 || decor.getHeight() == 0) return;
        Bitmap picture = Bitmap.createBitmap(decor.getWidth(), decor.getHeight(), Bitmap.Config.ARGB_8888);
        covering = true;
        PixelCopy.request(window, picture, result -> {
            covering = false;
            if (result == PixelCopy.SUCCESS && current == activity) {
                // Not clickable, so touches already reach the screen under it.
                ImageView cover = new ImageView(activity);
                cover.setImageBitmap(picture);
                cover.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                decor.addView(cover, new ViewGroup.LayoutParams(picture.getWidth(), picture.getHeight()));
                cover.animate().alpha(0).setDuration(CLOSE_MS).withEndAction(() -> decor.removeView(cover)).start();
            }
            decor.invalidate();
        }, new Handler(Looper.getMainLooper()));
    }

    private static void restoreList() {
        if (list == null) return;
        list.setClipToPadding(listClips);
        list.setPadding(list.getPaddingLeft(), listPadding, list.getPaddingRight(), listPaddingBottom);
        list = null;
    }

    private static void restorePage() {
        if (content == null) return;
        ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) content.getLayoutParams();
        params.topMargin = contentMargin;
        content.setLayoutParams(params);
        column.setClipChildren(columnClipsChildren);
        column.setClipToPadding(columnClipsPadding);
        if (pages != null) {
            pages.setClipChildren(pagesClipChildren);
            pages.setOnTouchListener(null);
            pages.setClickable(false);
        }
        pages = null;
        content = null;
        column = null;
    }

    /** Puts everything back, as the search box is used by the other screens too. */
    private static boolean restoreAll() {
        boolean changed = strip != null || container != null || content != null || list != null;
        if (!changed) return false;
        // A background Maps has set since is for the screen now shown, and stays.
        if (strip != null && strip.getBackground() == fade) strip.setBackground(stripBackground);
        strip = null;
        stripBackground = null;
        if (container != null) container.setTranslationZ(0);
        container = null;
        if (card != null) card.setElevation(cardElevation);
        card = null;
        if (risen != null) {
            risen.animate().cancel();
            risen.setAlpha(1);
            risen.setTranslationY(0);
            risen = null;
        }
        restoreFade();
        restoreList();
        restorePage();
        return true;
    }

    private static int id(Context context, String name) {
        return context.getResources().getIdentifier(name, "id", context.getPackageName());
    }

    private static View find(Activity activity, String name) {
        int id = id(activity, name);
        return id == 0 ? null : activity.findViewById(id);
    }
}
