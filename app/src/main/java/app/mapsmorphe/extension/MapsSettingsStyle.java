package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Gives Maps' own settings pages the Material 3 Expressive look of the Morphe screens: rows grouped in rounded cards
 * on a tinted page, with the new switch.
 * <p>
 * Every settings page is a list (a RecyclerView inside android:id/list_container). The rows of the pages are plain
 * views, and the rows of the landing page are views that each hold a small Compose view, so everything is done from
 * outside, on the views, with no change to Maps' code. Maps lays the rows out and binds them again and again as the
 * list scrolls, so they are checked right before every frame while the map screen shows, and anything Maps set back
 * is set again. When the setting is turned off everything is put back.
 * <p>
 * The press animation (see {@link Expressive.RowShape}) only works on the rows of the pages: on the landing page
 * Compose handles the touches, so those rows get the card without it.
 */
@SuppressWarnings("unused")
public final class MapsSettingsStyle {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;

    private static int groupId;
    private static int recyclerId;
    private static int listContainerId;
    private static int landingRowId;
    private static int switchId;
    private static int terraCloseId;
    private static boolean idsResolved;

    /** Rows changed here, and what they were. */
    private static final Map<View, RowState> rows = new WeakHashMap<>();
    /** Views behind the list whose background was made the page color, and what it was. */
    private static final Map<View, Drawable> pages = new HashMap<>();
    private static boolean pagesStyled;

    private static final class RowState {
        Drawable originalBackground;
        int paddingStart;
        int paddingTop;
        int paddingEnd;
        int paddingBottom;
        /** What was set last, to notice when Maps sets its own again. */
        Drawable applied;
        int position;
        boolean dark;
        /** The Compose view of a landing page row, when it is tinted to the card's color. */
        View compose;
        Paint composePaint;
        int outlinePosition;
        /** Padding added above and below the content of a row that has none, to give it room. */
        int extraTop;
        int extraBottom;
        /** What the neighbours were when last seen: whether they are cards, and which row this view held. */
        String key = "";
        boolean before;
        boolean after;
        boolean neighbours;
        Drawable originalThumb;
        Drawable originalTrack;
        CompoundButton styledSwitch;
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
            if (current == activity) update(activity);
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
    }

    private static void resolveIds(Activity activity) {
        if (idsResolved) return;
        idsResolved = true;
        String pkg = activity.getPackageName();
        groupId = activity.getResources().getIdentifier("fullscreens_group", "id", pkg);
        recyclerId = activity.getResources().getIdentifier("recycler_view", "id", pkg);
        landingRowId = activity.getResources().getIdentifier("settings_custom_preference_container_layout", "id", pkg);
        switchId = activity.getResources().getIdentifier("switchWidget", "id", pkg);
        terraCloseId = activity.getResources().getIdentifier("terra_navigation_header_close_button", "id", pkg);
        listContainerId = activity.getResources().getIdentifier("list_container", "id", "android");
        searchFieldId = activity.getResources().getIdentifier("search_omnibox_edit_text", "id", pkg);
        suggestionsId = activity.getResources().getIdentifier("typed_suggest_container", "id", pkg);
    }

    private static int searchFieldId;
    private static int suggestionsId;

    /**
     * Whether the search box is being typed in. Its suggestions are shown in the pages' container too, but they are
     * not a settings page: the container must stay see-through, or it covers the search box, which is below it.
     */
    private static boolean typingSearch(Activity activity, View group) {
        View field = searchFieldId == 0 ? null : activity.findViewById(searchFieldId);
        // Shown only on the search screen, also once the keyboard is hidden and the field lost focus.
        if (field != null && field.isShown()) return true;
        View suggestions = suggestionsId == 0 || group == null ? null : group.findViewById(suggestionsId);
        return suggestions != null && suggestions.isShown();
    }

    private static void update(Activity activity) {
        try {
            resolveIds(activity);
            if (groupId == 0 || recyclerId == 0) return;
            View group = activity.findViewById(groupId);
            boolean restyle = MorpheSettings.expressiveSettingsPages() && !typingSearch(activity, group);
            List<ViewGroup> lists = new ArrayList<>();
            if (restyle && group instanceof ViewGroup) {
                collectLists((ViewGroup) group, lists, 0);
            }
            // The page's own look: its theme can differ from the app's (navigation's color scheme).
            Boolean pageDark = null;
            for (ViewGroup list : lists) {
                pageDark = pageIsDark(list);
                if (pageDark != null) break;
            }
            if (!lists.isEmpty() && pageDark == null) pageDark = lastPageDark;
            if (pageDark != null) lastPageDark = pageDark;
            SettingsStyle.darkOverride = pageDark;
            try {
                styleAll(activity, group, restyle, lists);
            } finally {
                SettingsStyle.darkOverride = null;
            }
        } catch (Throwable t) {
            Log.e(TAG, "Maps settings style: could not update", t);
            stop(activity);
        }
    }

    private static void styleAll(Activity activity, View group, boolean restyle, List<ViewGroup> lists) {
        fillWidth(group, restyle && pageShown(group));
        styleTerraHeader(group, activity, restyle);
        boolean scrollPage = false;
        if (lists.isEmpty() && restyle) scrollPage = styleScrollPage(group, activity);
        if (lists.isEmpty()) {
            if (!scrollPage && (!rows.isEmpty() || pagesStyled || !dividers.isEmpty() || !lines.isEmpty()
                    || scrolling != null)) {
                restoreAll();
            }
            return;
        }
        boolean dark = SettingsStyle.isDark(activity);
        for (ViewGroup list : lists) {
            stylePage(list, group, activity);
            styleHeader(list, group, activity);
            hideDividers(list);
            styleRows(list, activity, dark);
            hideLines(list, group);
        }
    }

    /** What the last page that could be told was. */
    static Boolean lastPageDark;

    /**
     * Whether the page is dark, from the text Maps colored it with: light gray text for a dark page, dark gray for
     * a light one. Texts Morphe restyled, and colored ones (links, selected buttons), are left out. Null while the
     * page has too few rows to tell.
     */
    private static Boolean pageIsDark(ViewGroup list) {
        List<Float> lights = new ArrayList<>();
        collectTextLights(list, lights, 0);
        if (lights.size() < 2) return null;
        java.util.Collections.sort(lights);
        return lights.get(lights.size() / 2) > 0.5f;
    }

    private static void collectTextLights(View view, List<Float> lights, int depth) {
        if (depth > 12 || lights.size() >= 16) return;
        if (view instanceof TextView && !texts.containsKey(view) && view.getVisibility() == View.VISIBLE
                && ((TextView) view).getText().length() > 0) {
            int color = ((TextView) view).getCurrentTextColor();
            int top = Math.max(Color.red(color), Math.max(Color.green(color), Color.blue(color)));
            int low = Math.min(Color.red(color), Math.min(Color.green(color), Color.blue(color)));
            if (top - low < 32 && Color.alpha(color) > 100) lights.add(Color.luminance(color));
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) collectTextLights(group.getChildAt(i), lights, depth + 1);
        }
    }

    // region Full width

    /** Whether the pages' container has a page showing. Idle, its children are invisible. */
    private static boolean pageShown(View group) {
        if (!(group instanceof ViewGroup)) return false;
        ViewGroup pages = (ViewGroup) group;
        for (int i = 0; i < pages.getChildCount(); i++) {
            View child = pages.getChildAt(i);
            if (child.getVisibility() == View.VISIBLE && child.getWidth() > 0 && child.getHeight() > 0) return true;
        }
        return false;
    }

    private static boolean widening;
    private static View widenedGroup;
    private static final int TAG_WIDTH_LISTENER = 0x4d4f0002;

    /**
     * In landscape Maps shows its pages in a panel over the left half of the screen, with the map dimmed beside it.
     * While a page shows, the container is made as wide as the screen, as Morphe's own screens are.
     * Maps lays the container out itself (a custom layout), so it is laid out again here right after each of
     * those passes.
     */
    private static void fillWidth(View group, boolean on) {
        if (group == null) return;
        widening = on;
        if (on) {
            if (group.getTag(TAG_WIDTH_LISTENER) == null) {
                group.setTag(TAG_WIDTH_LISTENER, Boolean.TRUE);
                group.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> stretch(v));
            }
            widenedGroup = group;
            keepClearOfCamera(group);
            stretch(group);
        } else if (widenedGroup != null) {
            View was = widenedGroup;
            widenedGroup = null;
            restoreCameraRoom(was);
            // Maps lays it out the way it wants again.
            if (was.getParent() instanceof View) ((View) was.getParent()).requestLayout();
        }
    }

    /** What the pages' container had before room was made for the camera: its padding and background. */
    private static int[] groupPadding;
    private static Drawable groupBackground;
    private static boolean groupBackgroundKept;

    /**
     * The map fills the strips beside the front camera, but a page must not: its rows would sit behind the camera
     * hole. The container is padded by the cutout's width on each side, and given the page color, so the strips are
     * the page color too, as on Morphe's screens.
     */
    private static void keepClearOfCamera(View group) {
        int left = 0;
        int right = 0;
        android.view.WindowInsets insets = group.getRootWindowInsets();
        if (insets != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            android.graphics.Insets cutout = insets.getInsets(android.view.WindowInsets.Type.displayCutout());
            left = cutout.left;
            right = cutout.right;
        }
        if (groupPadding == null) {
            groupPadding = new int[]{group.getPaddingLeft(), group.getPaddingTop(), group.getPaddingRight(),
                    group.getPaddingBottom()};
        }
        if (group.getPaddingLeft() != groupPadding[0] + left || group.getPaddingRight() != groupPadding[2] + right) {
            group.setPadding(groupPadding[0] + left, groupPadding[1], groupPadding[2] + right, groupPadding[3]);
        }
        int color = SettingsStyle.colorSurface(group.getContext());
        // Pages with a header and close button of their own (Your vehicles, Offline maps) keep their own page color.
        View terra = terraCloseId == 0 ? null : group.findViewById(terraCloseId);
        for (View up = terra; up != null && up != group; up = up.getParent() instanceof View ? (View) up.getParent() : null) {
            if (up.getBackground() instanceof ColorDrawable) {
                color = ((ColorDrawable) up.getBackground()).getColor();
                break;
            }
        }
        Drawable background = group.getBackground();
        if (!(background instanceof ColorDrawable) || ((ColorDrawable) background).getColor() != color) {
            if (!groupBackgroundKept) {
                groupBackground = background;
                groupBackgroundKept = true;
            }
            group.setBackgroundColor(color);
        }
    }

    private static void restoreCameraRoom(View group) {
        if (groupPadding != null) {
            group.setPadding(groupPadding[0], groupPadding[1], groupPadding[2], groupPadding[3]);
            groupPadding = null;
        }
        if (groupBackgroundKept) {
            group.setBackground(groupBackground);
            groupBackground = null;
            groupBackgroundKept = false;
        }
    }

    private static void stretch(View group) {
        try {
            if (!widening || !(group.getParent() instanceof View)) return;
            View parent = (View) group.getParent();
            int width = parent.getWidth() - parent.getPaddingLeft() - parent.getPaddingRight();
            if (width <= 0 || group.getWidth() >= width || group.getHeight() <= 0) return;
            group.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(group.getHeight(), View.MeasureSpec.EXACTLY));
            group.layout(group.getLeft(), group.getTop(), group.getLeft() + width, group.getBottom());
        } catch (Throwable t) {
            Log.e(TAG, "Maps settings style: could not widen the pages", t);
        }
    }

    // endregion

    /** Finds the lists of settings pages: the RecyclerView with Maps' list id inside Android's list container. */
    private static void collectLists(ViewGroup parent, List<ViewGroup> lists, int depth) {
        if (depth > 14) return;
        for (int i = 0; i < parent.getChildCount(); i++) {
            View child = parent.getChildAt(i);
            if (!(child instanceof ViewGroup)) continue;
            if (child.getId() == recyclerId && parent.getId() == listContainerId && listContainerId != 0) {
                lists.add((ViewGroup) child);
                continue;
            }
            collectLists((ViewGroup) child, lists, depth + 1);
        }
    }

    // region The page

    /** Makes everything behind the list, up to the screens' container, the page color. */
    private static void stylePage(ViewGroup list, View group, Context context) {
        int color = SettingsStyle.colorSurface(context);
        View view = list;
        while (view != null && view != group) {
            Drawable background = view.getBackground();
            if (!(background instanceof ColorDrawable) || ((ColorDrawable) background).getColor() != color) {
                if (!pages.containsKey(view)) pages.put(view, background);
                view.setBackgroundColor(color);
            }
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        pagesStyled = true;
    }

    // endregion

    // region The header

    private static final class PageHeader {
        View header;
        FrameLayout body;
        TextView mapsTitle;
        float mapsTitleAlpha;
        float mapsTitleShift;
        ImageView arrow;
        android.graphics.ColorFilter arrowFilter;
        TextView large;
        int[] listPadding;
        boolean listClips;
        /** Whether the list has been scrolled back to its top after the padding was added. */
        boolean placed;
        /** Views of the header with a plain color background, and what it was. */
        final Map<View, Drawable> backgrounds = new HashMap<>();
    }

    private static final Map<ViewGroup, PageHeader> pageHeaders = new WeakHashMap<>();
    private static final int HEADLINE_BLOCK_DP = 8 + 40 + 24;
    /** Room below the last row, like Morphe's pages. */
    private static final int BOTTOM_ROOM_DP = 24;

    /**
     * Gives a page the header of Morphe's pages: the page color behind the top bar, a dark back arrow, and the page's
     * title in large type at the top of the list. The large title scrolls away with the list, and Maps' own title
     * in the bar fades in as it goes.
     */
    private static void styleHeader(ViewGroup list, View group, Context context) {
        PageHeader state = pageHeaders.get(list);
        float density = context.getResources().getDisplayMetrics().density;
        if (state == null) {
            // The list is inside the page's body; the header is the view before the body in the page's column.
            View body = list;
            View header = null;
            while (body.getParent() instanceof ViewGroup && body.getParent() != group) {
                ViewGroup parent = (ViewGroup) body.getParent();
                if (parent instanceof LinearLayout && ((LinearLayout) parent).getOrientation() == LinearLayout.VERTICAL
                        && parent.indexOfChild(body) > 0) {
                    header = parent.getChildAt(parent.indexOfChild(body) - 1);
                    break;
                }
                body = parent;
            }
            if (header == null || !(body instanceof FrameLayout)) return;
            state = new PageHeader();
            state.header = header;
            state.body = (FrameLayout) body;
            View title = firstText(header);
            if (title instanceof TextView) state.mapsTitle = (TextView) title;
            state.mapsTitleAlpha = state.mapsTitle == null ? 1f : state.mapsTitle.getAlpha();
            state.arrow = firstImage(header);
            if (state.arrow != null) state.arrowFilter = state.arrow.getColorFilter();
            state.listPadding = new int[]{list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(),
                    list.getPaddingBottom()};
            state.listClips = list.getClipToPadding();
            pageHeaders.put(list, state);
        }
        int page = SettingsStyle.colorSurface(context);
        int primary = SettingsStyle.primary(context);
        paintHeader(state, state.header, page);
        if (state.arrow != null) state.arrow.setColorFilter(primary, android.graphics.PorterDuff.Mode.SRC_IN);

        // The room for the large title above the first row.
        int block = Math.round(HEADLINE_BLOCK_DP * density);
        int bottom = Math.round(BOTTOM_ROOM_DP * density);
        if (list.getPaddingTop() != state.listPadding[1] + block || list.getPaddingBottom() != state.listPadding[3] + bottom
                || list.getClipToPadding()) {
            // The rows stay where they are on the screen when the padding grows, which scrolls the list by that much:
            // a list that was at its top is scrolled back once it has been laid out with the padding.
            boolean atTop = !list.canScrollVertically(-1);
            list.setClipToPadding(false);
            list.setPadding(state.listPadding[0], state.listPadding[1] + block, state.listPadding[2],
                    state.listPadding[3] + bottom);
            if (atTop && !state.placed) {
                state.placed = true;
                list.post(() -> list.scrollBy(0, -block));
            }
        }
        if (state.large == null) {
            TextView large = new TextView(context);
            SettingsStyle.text(large, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_HEADLINE_LARGE, primary, 40);
            large.setSingleLine(true);
            large.setEllipsize(android.text.TextUtils.TruncateAt.END);
            large.setPaddingRelative(Math.round((Expressive.MARGIN_DP + 16) * density), Math.round(8 * density),
                    Math.round((Expressive.MARGIN_DP + 16) * density), 0);
            state.body.addView(large, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, block,
                    android.view.Gravity.TOP));
            state.large = large;
        }
        state.large.setTextColor(primary);
        if (state.mapsTitle != null && !state.mapsTitle.getText().toString().contentEquals(state.large.getText())) {
            state.large.setText(state.mapsTitle.getText());
        }
        int scroll = Math.max(0, scrolled(list));
        state.large.setTranslationY(-scroll);
        // Once scrolled away it is hidden, so no part of it (a descender) shows under the bar.
        state.large.setVisibility(scroll >= block ? View.INVISIBLE : View.VISIBLE);
        if (state.mapsTitle != null) {
            // Gone while the large title shows, in as it scrolls under the bar.
            state.mapsTitle.setAlpha(Math.max(0f, Math.min((scroll - 8 * density) / (40 * density), 1f)));
            SettingsStyle.text(state.mapsTitle, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_TITLE_LARGE, primary);
            alignTitle(state, density);
        }
    }

    private static java.lang.reflect.Method scrollOffset;

    /** How far the list has scrolled, in pixels (View's computeVerticalScrollOffset is protected). */
    private static int scrolled(View list) {
        try {
            if (scrollOffset == null) {
                scrollOffset = View.class.getDeclaredMethod("computeVerticalScrollOffset");
                scrollOffset.setAccessible(true);
            }
            return (Integer) scrollOffset.invoke(list);
        } catch (Throwable t) {
            return 0;
        }
    }

    /** Puts the bar's title 64dp from the page's edge, like Morphe's top bar. */
    private static void alignTitle(PageHeader state, float density) {
        TextView title = state.mapsTitle;
        if (state.header.isLayoutRequested() || title.getWidth() == 0) return;
        int[] at = new int[2];
        title.getLocationOnScreen(at);
        int[] headerAt = new int[2];
        state.header.getLocationOnScreen(headerAt);
        float off = (at[0] + title.getPaddingStart() - headerAt[0]) - 64 * density;
        if (Math.abs(off) > 1) {
            state.mapsTitleShift -= off;
            title.setTranslationX(state.mapsTitleShift);
        }
    }

    /** The page color behind the header: on the header itself and on any view in it that paints a plain color. */
    private static void paintHeader(PageHeader state, View view, int color) {
        Drawable background = view.getBackground();
        boolean plain = background instanceof ColorDrawable;
        if (view == state.header || plain) {
            if (!(plain && ((ColorDrawable) background).getColor() == color)) {
                if (!state.backgrounds.containsKey(view)) state.backgrounds.put(view, background);
                view.setBackgroundColor(color);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) paintHeader(state, group.getChildAt(i), color);
        }
    }

    private static ImageView firstImage(View view) {
        if (view instanceof ImageView) return (ImageView) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                ImageView image = firstImage(group.getChildAt(i));
                if (image != null) return image;
            }
        }
        return null;
    }

    private static void restorePageHeaders() {
        for (Map.Entry<ViewGroup, PageHeader> entry : new ArrayList<>(pageHeaders.entrySet())) {
            ViewGroup list = entry.getKey();
            PageHeader state = entry.getValue();
            if (list == null) continue;
            if (state.large != null) state.body.removeView(state.large);
            list.setPadding(state.listPadding[0], state.listPadding[1], state.listPadding[2], state.listPadding[3]);
            list.setClipToPadding(state.listClips);
            for (Map.Entry<View, Drawable> background : state.backgrounds.entrySet()) {
                if (background.getKey() != null) background.getKey().setBackground(background.getValue());
            }
            if (state.mapsTitle != null) {
                state.mapsTitle.setAlpha(state.mapsTitleAlpha);
                state.mapsTitle.setTranslationX(0);
            }
            if (state.arrow != null) state.arrow.setColorFilter(state.arrowFilter);
        }
        pageHeaders.clear();
    }

    // endregion

    // region Pages that are not lists

    /** A page of Maps' own (Your vehicles) made of plain views in a scroll view, and what it was. */
    private static final class ScrollPage {
        View scroll;
        LinearLayout content;
        PageHeader header = new PageHeader();
        TextView large;
        final Map<View, Drawable> backgrounds = new HashMap<>();
        final Map<View, int[]> margins = new HashMap<>();
        final Map<View, int[]> paddings = new HashMap<>();
        final java.util.Set<View> hidden = new java.util.HashSet<>();
        int contentBottom = -1;
    }

    private static ScrollPage scrolling;

    private static View findScrollView(View view) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view.getClass().getName().endsWith("NestedScrollView") && view.getHeight() > 0) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findScrollView(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /**
     * Gives a page that is a scroll view (Your vehicles) what the list pages have: the page color, the large title
     * that scrolls with the content, and its sections as cards.
     *
     * @return Whether the page is one of these.
     */
    private static boolean styleScrollPage(View group, Context context) {
        if (!(group instanceof ViewGroup) || terraCloseId == 0 || group.findViewById(terraCloseId) == null) return false;
        View scroll = findScrollView(group);
        if (scroll == null || !(scroll instanceof ViewGroup) || ((ViewGroup) scroll).getChildCount() == 0
                || !(((ViewGroup) scroll).getChildAt(0) instanceof LinearLayout)
                || !(scroll.getParent() instanceof LinearLayout)) {
            return false;
        }
        ScrollPage state = scrolling;
        if (state == null || state.scroll != scroll) {
            if (state != null) restoreScrollPage();
            state = new ScrollPage();
            state.scroll = scroll;
            state.content = (LinearLayout) ((ViewGroup) scroll).getChildAt(0);
            ViewGroup column = (ViewGroup) scroll.getParent();
            // The header is the first view above the scroll view that has a size.
            for (int i = 0; i < column.indexOfChild(scroll); i++) {
                if (column.getChildAt(i).getHeight() > 0) {
                    state.header.header = column.getChildAt(i);
                    break;
                }
            }
            if (state.header.header == null) return false;
            View title = firstText(state.header.header);
            if (title instanceof TextView) state.header.mapsTitle = (TextView) title;
            state.header.mapsTitleAlpha = state.header.mapsTitle == null ? 1f : state.header.mapsTitle.getAlpha();
            scrolling = state;
        }
        float density = context.getResources().getDisplayMetrics().density;
        int page = SettingsStyle.colorSurface(context);
        int primary = SettingsStyle.primary(context);
        int card = SettingsStyle.colorSurfaceContainer(context);

        // The page color behind everything, from the scroll view up to the container and in the header.
        for (View view = scroll; view != null && view != group; ) {
            Drawable background = view.getBackground();
            if (!(background instanceof ColorDrawable) || ((ColorDrawable) background).getColor() != page) {
                if (!state.backgrounds.containsKey(view)) state.backgrounds.put(view, background);
                view.setBackgroundColor(page);
            }
            ViewParent parent = view.getParent();
            view = parent instanceof View ? (View) parent : null;
        }
        paintHeader(state.header, state.header.header, page);
        pagesStyled = true;

        // The large title, first in the content, so it scrolls with it.
        int block = Math.round(HEADLINE_BLOCK_DP * density);
        if (state.large == null) {
            TextView large = new TextView(context);
            SettingsStyle.text(large, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_HEADLINE_LARGE, primary, 40);
            large.setSingleLine(true);
            large.setEllipsize(android.text.TextUtils.TruncateAt.END);
            large.setPaddingRelative(Math.round((Expressive.MARGIN_DP + 16) * density), Math.round(8 * density),
                    Math.round((Expressive.MARGIN_DP + 16) * density), 0);
            state.content.addView(large, 0, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, block));
            state.large = large;
        }
        state.large.setTextColor(primary);
        TextView mapsTitle = state.header.mapsTitle;
        if (mapsTitle != null && !mapsTitle.getText().toString().contentEquals(state.large.getText())) {
            state.large.setText(mapsTitle.getText());
        }
        if (mapsTitle != null) {
            int scrolled = scroll.getScrollY();
            mapsTitle.setAlpha(Math.max(0f, Math.min((scrolled - 8 * density) / (40 * density), 1f)));
            SettingsStyle.text(mapsTitle, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_TITLE_LARGE, primary);
            alignTitle(state.header, density);
        }

        int room = Math.round(BOTTOM_ROOM_DP * density);
        if (state.contentBottom < 0) state.contentBottom = state.content.getPaddingBottom();
        if (state.content.getPaddingBottom() != state.contentBottom + room) {
            state.content.setPadding(state.content.getPaddingLeft(), state.content.getPaddingTop(),
                    state.content.getPaddingRight(), state.contentBottom + room);
        }

        // Each section is a card, as on the list pages. A section that already holds a card of Maps' (a
        // MaterialCardView) keeps it, lined up with the others; the rest are given one.
        for (int i = 0; i < state.content.getChildCount(); i++) {
            View section = state.content.getChildAt(i);
            if (section == state.large || section.getVisibility() != View.VISIBLE || section.getHeight() == 0) continue;
            clearColors(state, section);
            View own = findCard(section);
            if (own != null) {
                // A card with nothing in it (it was white on white before) would show as an empty card.
                boolean empty = firstText(section) == null && firstImage(section) == null;
                own.setAlpha(empty ? 0f : 1f);
                state.hidden.add(own);
                alignCard(state, own, density);
            } else {
                if (!state.backgrounds.containsKey(section)) state.backgrounds.put(section, section.getBackground());
                if (!(section.getBackground() instanceof Expressive.RowShape)) {
                    section.setBackground(new Expressive.RowShape(context, Expressive.ONLY));
                    // The text sits 16dp inside the card, as on the list pages.
                    int inner = Math.round(12 * density);
                    state.paddings.put(section, new int[]{section.getPaddingStart(), section.getPaddingEnd()});
                    section.setPaddingRelative(section.getPaddingStart() + inner, section.getPaddingTop(),
                            section.getPaddingEnd() + inner, section.getPaddingBottom());
                }
            }
        }
        hideLines((ViewGroup) scroll, group);
        return true;
    }

    /** Takes the plain color backgrounds out of a section's views: they would cover the card behind. */
    private static void clearColors(ScrollPage state, View view) {
        if (view.getBackground() instanceof ColorDrawable) {
            if (!state.backgrounds.containsKey(view)) state.backgrounds.put(view, view.getBackground());
            view.setBackground(null);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) clearColors(state, group.getChildAt(i));
        }
    }

    private static View findCard(View view) {
        if (view.getClass().getName().endsWith("MaterialCardView")) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View found = findCard(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Lines Maps' own card up with the Expressive cards: the same side margins and corner radius. */
    private static void alignCard(ScrollPage state, View card, float density) {
        if (card.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
            int side = Math.round(Expressive.MARGIN_DP * density);
            if (margins.getMarginStart() != side || margins.getMarginEnd() != side) {
                if (!state.margins.containsKey(card)) {
                    state.margins.put(card, new int[]{margins.getMarginStart(), margins.getMarginEnd()});
                }
                margins.setMarginStart(side);
                margins.setMarginEnd(side);
                card.setLayoutParams(margins);
            }
        }
        try {
            java.lang.reflect.Method radius = card.getClass().getMethod("setRadius", float.class);
            radius.invoke(card, 20 * density);
            java.lang.reflect.Method color = card.getClass().getMethod("setCardBackgroundColor", int.class);
            color.invoke(card, SettingsStyle.colorSurfaceContainer(card.getContext()));
        } catch (Throwable t) {
            // Maps' build may have renamed them: the card keeps its own corners and color.
            Log.w(TAG, "Maps settings style: could not restyle Maps' card: " + t);
        }
    }

    private static void restoreScrollPage() {
        ScrollPage state = scrolling;
        if (state == null) return;
        scrolling = null;
        if (state.large != null) state.content.removeView(state.large);
        for (Map.Entry<View, Drawable> entry : state.backgrounds.entrySet()) {
            if (entry.getKey() != null) entry.getKey().setBackground(entry.getValue());
        }
        for (Map.Entry<View, Drawable> entry : state.header.backgrounds.entrySet()) {
            if (entry.getKey() != null) entry.getKey().setBackground(entry.getValue());
        }
        if (state.contentBottom >= 0) {
            state.content.setPadding(state.content.getPaddingLeft(), state.content.getPaddingTop(),
                    state.content.getPaddingRight(), state.contentBottom);
        }
        for (View card : state.hidden) card.setAlpha(1f);
        for (Map.Entry<View, int[]> entry : state.paddings.entrySet()) {
            View section = entry.getKey();
            if (section != null) {
                section.setPaddingRelative(entry.getValue()[0], section.getPaddingTop(), entry.getValue()[1],
                        section.getPaddingBottom());
            }
        }
        for (Map.Entry<View, int[]> entry : state.margins.entrySet()) {
            View card = entry.getKey();
            if (card != null && card.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) card.getLayoutParams();
                margins.setMarginStart(entry.getValue()[0]);
                margins.setMarginEnd(entry.getValue()[1]);
                card.setLayoutParams(margins);
            }
        }
        if (state.header.mapsTitle != null) {
            state.header.mapsTitle.setAlpha(state.header.mapsTitleAlpha);
            state.header.mapsTitle.setTranslationX(0);
        }
    }

    // endregion

    // region The rows

    private static void styleRows(ViewGroup list, Context context, boolean dark) {
        int count = list.getChildCount();
        List<View> children = new ArrayList<>();
        for (int i = 0; i < count; i++) children.add(list.getChildAt(i));
        java.util.Collections.sort(children, (x, y) -> Integer.compare(x.getTop(), y.getTop()));
        boolean[] card = new boolean[children.size()];
        for (int i = 0; i < card.length; i++) card[i] = isLanding(children.get(i)) || children.get(i).isClickable();
        int touching = Math.round(8 * context.getResources().getDisplayMetrics().density);
        boolean scrolledUp = list.canScrollVertically(-1);
        boolean scrolledDown = list.canScrollVertically(1);

        for (int i = 0; i < card.length; i++) {
            View row = children.get(i);
            if (!card[i]) {
                RowState state = rows.get(row);
                if (isHeading(row)) {
                    indent(row, context);
                    styleHeadingText(row);
                } else if (state != null) {
                    restore(row, state);
                }
                continue;
            }
            RowState state = rows.get(row);
            String key = contentKey(row);
            if (state != null && !key.equals(state.key)) {
                // Maps gave this view to another row: what was known about the neighbours is no longer true.
                state.key = key;
                state.neighbours = false;
            }
            // A neighbour that is on screen says what it is. One that isn't: the list's end if it can't scroll that
            // way, else what was seen of it before.
            boolean before;
            if (i > 0) {
                // A neighbour that is on screen says what it is: a card only if it touches this one. A heading
                // between groups has space around it, and it is not a card either way.
                before = row.getTop() - children.get(i - 1).getBottom() <= touching && card[i - 1];
            } else if (i == 0 && !scrolledUp) {
                before = false;
            } else {
                before = state == null || !state.neighbours || state.before;
            }
            boolean after;
            if (i < card.length - 1) {
                after = children.get(i + 1).getTop() - row.getBottom() <= touching && card[i + 1];
            } else if (i == card.length - 1 && !scrolledDown) {
                after = false;
            } else {
                after = state == null || !state.neighbours || state.after;
            }
            int shape = !before && !after ? Expressive.ONLY : !before ? Expressive.FIRST
                    : !after ? Expressive.LAST : Expressive.MIDDLE;
            applyCard(row, shape, context, dark);
            styleRowTexts(row);
            state = rows.get(row);
            if (state != null) {
                state.key = key;
                state.before = before;
                state.after = after;
                state.neighbours = true;
            }
        }
    }

    /** Text views restyled here, and what they were. */
    private static final Map<TextView, Object[]> texts = new WeakHashMap<>();

    /** A row's title and summary in Morphe's type. (The landing page's rows are Compose and keep Maps' own.) */
    private static void styleRowTexts(View row) {
        View title = row.findViewById(android.R.id.title);
        if (title instanceof TextView) {
            styleText((TextView) title, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_LARGE,
                    SettingsStyle.primary(row.getContext()), 24);
        }
        View summary = row.findViewById(android.R.id.summary);
        if (summary instanceof TextView) {
            styleText((TextView) summary, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_MEDIUM,
                    SettingsStyle.secondary(row.getContext()), 20);
        }
    }

    /** A section heading's label in Morphe's type: small, medium weight, in the accent color. */
    private static void styleHeadingText(View row) {
        View text = firstText(row);
        if (text instanceof TextView) {
            ((TextView) text).setAllCaps(false);
            styleText((TextView) text, SettingsStyle.FONT_TEXT_MEDIUM, SettingsStyle.TYPE_LABEL_LARGE,
                    SettingsStyle.heading(row.getContext()), 20);
        }
    }

    private static void styleText(TextView view, String font, float sp, int color, float lineDp) {
        float size = sp * view.getResources().getDisplayMetrics().scaledDensity;
        if (view.getTypeface() == SettingsStyle.font(view.getContext(), font)
                && Math.abs(view.getTextSize() - size) < 0.5f && view.getCurrentTextColor() == color) {
            return;
        }
        if (!texts.containsKey(view)) {
            texts.put(view, new Object[]{view.getTypeface(), view.getTextSize(), view.getTextColors(),
                    view.getIncludeFontPadding(), android.os.Build.VERSION.SDK_INT >= 28 ? view.getLineHeight() : 0});
        }
        SettingsStyle.text(view, font, sp, color, lineDp);
    }

    private static void restoreTexts() {
        for (Map.Entry<TextView, Object[]> entry : new ArrayList<>(texts.entrySet())) {
            TextView view = entry.getKey();
            Object[] was = entry.getValue();
            if (view == null) continue;
            view.setTypeface((android.graphics.Typeface) was[0]);
            view.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, (Float) was[1]);
            view.setTextColor((android.content.res.ColorStateList) was[2]);
            view.setIncludeFontPadding((Boolean) was[3]);
            if (android.os.Build.VERSION.SDK_INT >= 28 && (Integer) was[4] > 0) view.setLineHeight((Integer) was[4]);
        }
        texts.clear();
    }

    /** Tells one row from another: its first line of text. */
    private static String contentKey(View row) {
        if (row instanceof TextView) return String.valueOf(((TextView) row).getText());
        if (row instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) row;
            for (int i = 0; i < group.getChildCount(); i++) {
                String key = contentKey(group.getChildAt(i));
                if (!key.isEmpty()) return key;
            }
        }
        return "";
    }

    private static boolean isLanding(View row) {
        return landingRowId != 0 && row.findViewById(landingRowId) != null;
    }

    private static void applyCard(View row, int shape, Context context, boolean dark) {
        RowState state = rows.get(row);
        if (state == null) {
            state = new RowState();
            state.originalBackground = row.getBackground();
            state.paddingStart = row.getPaddingStart();
            state.paddingTop = row.getPaddingTop();
            state.paddingEnd = row.getPaddingEnd();
            state.paddingBottom = row.getPaddingBottom();
            rows.put(row, state);
        }
        int margin = Math.round(Expressive.MARGIN_DP * context.getResources().getDisplayMetrics().density);
        if (row.getBackground() != state.applied || state.position != shape || state.dark != dark) {
            // Maps' own background (a ripple) is only kept to give back.
            if (row.getBackground() != state.applied) state.originalBackground = row.getBackground();
            state.applied = new Expressive.RowShape(context, shape);
            row.setBackground(state.applied);
            state.position = shape;
            state.dark = dark;
        }
        // Maps sets the padding again when it binds the row: take the new one as the original.
        if (!isLanding(row)) giveRoom(row, state, context);
        int expectedStart = state.paddingStart + margin;
        int expectedEnd = state.paddingEnd + margin;
        int expectedTop = state.paddingTop + state.extraTop;
        int expectedBottom = state.paddingBottom + state.extraBottom;
        if (row.getPaddingStart() != expectedStart || row.getPaddingEnd() != expectedEnd
                || row.getPaddingTop() != expectedTop || row.getPaddingBottom() != expectedBottom) {
            // Maps sets the padding again when it binds the row: take the new one as the original.
            if (row.getPaddingStart() != expectedStart) state.paddingStart = row.getPaddingStart();
            if (row.getPaddingEnd() != expectedEnd) state.paddingEnd = row.getPaddingEnd();
            if (row.getPaddingTop() != expectedTop) state.paddingTop = row.getPaddingTop();
            if (row.getPaddingBottom() != expectedBottom) state.paddingBottom = row.getPaddingBottom();
            row.setPaddingRelative(state.paddingStart + margin, state.paddingTop + state.extraTop,
                    state.paddingEnd + margin, state.paddingBottom + state.extraBottom);
        }
        styleSwitch(row, state);
        ConnectedButtons.style(row, context);
        if (isLanding(row)) tintCompose(row, state, context, dark, shape);
    }

    /** The least space between a card's edge and its content, in dp. */
    private static final int MIN_INSET_DP = 16;

    /**
     * Some rows (the ones with a row of buttons, or only a line of text) have their content right against the card's
     * edge. Gives them the padding they lack. The room is worked out from where the content was before it was added,
     * so it doesn't change the next time.
     */
    private static void giveRoom(View row, RowState state, Context context) {
        // The positions are those of the last layout: wait for the one after a change of padding.
        if (row.isLayoutRequested() || row.getHeight() == 0) return;
        int[] content = contentBounds(row, 0, 0);
        if (content == null) return;
        int min = Math.round(MIN_INSET_DP * context.getResources().getDisplayMetrics().density);
        // What is between the card's edge and the content without the room added here.
        int appliedTop = row.getPaddingTop() - state.paddingTop;
        int appliedBottom = row.getPaddingBottom() - state.paddingBottom;
        int topInset = content[0] - appliedTop;
        int bottomInset = row.getHeight() - content[1] - appliedBottom;
        state.extraTop = Math.max(0, min - topInset);
        state.extraBottom = Math.max(0, min - bottomInset);
    }

    /** @return The top and bottom of the text, buttons and icons in the view, in the row's coordinates, or null. */
    private static int[] contentBounds(View view, int left, int top) {
        if (view.getVisibility() != View.VISIBLE) return null;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            int[] result = null;
            for (int i = 0; i < group.getChildCount(); i++) {
                View child = group.getChildAt(i);
                int[] bounds = contentBounds(child, left + child.getLeft(), top + child.getTop());
                if (bounds == null) continue;
                result = result == null ? bounds : new int[]{Math.min(result[0], bounds[0]), Math.max(result[1], bounds[1])};
            }
            return result;
        }
        if (view instanceof TextView && ((TextView) view).getText().length() == 0) return null;
        if (view.getHeight() == 0) return null;
        return new int[]{top, top + view.getHeight()};
    }

    /** Whether the row is a section heading or a note: text that isn't a button. */
    private static boolean isHeading(View row) {
        if (row.isClickable() || isLanding(row)) return false;
        return contentBounds(row, 0, 0) != null;
    }

    /** Moves a heading or note in to line up with the text in the cards. */
    private static void indent(View row, Context context) {
        RowState state = rows.get(row);
        int margin = Math.round(Expressive.MARGIN_DP * context.getResources().getDisplayMetrics().density);
        if (state == null) {
            state = new RowState();
            state.originalBackground = row.getBackground();
            state.paddingStart = row.getPaddingStart();
            state.paddingTop = row.getPaddingTop();
            state.paddingEnd = row.getPaddingEnd();
            state.paddingBottom = row.getPaddingBottom();
            rows.put(row, state);
        }
        if (row.getPaddingStart() != state.paddingStart + margin) {
            row.setPaddingRelative(state.paddingStart + margin, row.getPaddingTop(), row.getPaddingEnd(),
                    row.getPaddingBottom());
        }
    }

    /** Thin lines across the page (Maps' MaterialDivider under the header), and their opacity before. */
    private static final Map<View, Float> lines = new WeakHashMap<>();

    /**
     * Hides the line Maps draws under the header of a page: a thin view as wide as the screen, in the page but not in
     * the list. Maps shows and hides it as the list scrolls, so it is made see-through, not hidden.
     */
    private static void hideLines(ViewGroup list, View group) {
        View top = list;
        while (top.getParent() instanceof View && top.getParent() != group) top = (View) top.getParent();
        hideLines(top, list);
    }

    private static void hideLines(View view, View list) {
        if (view == list) return;
        if (view.getHeight() > 0 && view.getHeight() <= 8 && view.getWidth() >= 400 && view.getAlpha() != 0f
                && !(view instanceof ViewGroup)) {
            lines.put(view, view.getAlpha());
            view.setAlpha(0f);
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) hideLines(group.getChildAt(i), list);
        }
    }

    // region The header with a close button

    /** What a header was before its close button was moved to the left as a back arrow. */
    private static final class HeaderState {
        ViewGroup row;
        View container;
        int index;
        ViewGroup.LayoutParams layout;
        /**
         * Set when the close button shares its container with other buttons (Offline maps has a Settings button
         * beside it): then only the close button moves to the left, and the container stays where it was.
         */
        boolean moveButton;
        int buttonIndex;
        ViewGroup.LayoutParams buttonLayout;
        /** How far down in its container the close button was, which it keeps when it moves alone. */
        int buttonTop;
        float titleShiftY;
        /** The chip that draws the circle and the X, and its opacity before. */
        View mark;
        float markAlpha;
        /** The arrow drawn over it, and the button it was added to. */
        View arrow;
        ViewGroup button;
        CharSequence buttonDescription;
        View title;
        float titleShift;
    }

    private static final Map<View, HeaderState> headers = new WeakHashMap<>();

    /**
     * Some pages (Your vehicles, Offline maps) have a header with an X in a circle on the right, where the settings
     * pages have a back arrow on the left. This moves that button to the left, draws an arrow in it, and moves the
     * title in beside it, where the other pages have theirs. The button still does what it did: it closes the page.
     */
    private static void styleTerraHeader(View group, Context context, boolean enabled) {
        View button = enabled && terraCloseId != 0 && group != null ? group.findViewById(terraCloseId) : null;
        if (button == null || !(button.getParent() instanceof ViewGroup)) {
            if (!headers.isEmpty()) restoreHeaders();
            return;
        }
        float density = context.getResources().getDisplayMetrics().density;
        HeaderState state = headers.get(button);
        if (state == null) {
            ViewGroup container = (ViewGroup) button.getParent();
            if (!(container.getParent() instanceof ViewGroup)) return;
            state = new HeaderState();
            state.container = container;
            state.row = (ViewGroup) container.getParent();
            state.index = state.row.indexOfChild(container);
            state.layout = container.getLayoutParams();
            state.buttonDescription = button.getContentDescription();
            state.moveButton = container.getChildCount() > 1;
            state.buttonIndex = container.indexOfChild(button);
            state.buttonLayout = button.getLayoutParams();
            state.buttonTop = button.getTop();
            if (button instanceof ViewGroup && ((ViewGroup) button).getChildCount() > 0) {
                state.button = (ViewGroup) button;
                state.mark = state.button.getChildAt(0);
                state.markAlpha = state.mark.getAlpha();
            }
            for (int i = 0; i < state.row.getChildCount(); i++) {
                if (state.row.getChildAt(i) != container) state.title = state.row.getChildAt(i);
            }
            headers.put(button, state);
        }
        // To the left of the title, 8dp in like the back arrow of the other pages.
        View moved = state.moveButton ? button : state.container;
        if (state.row.indexOfChild(moved) != 0) {
            ((ViewGroup) moved.getParent()).removeView(moved);
            ViewGroup.LayoutParams params = moved.getLayoutParams();
            if (state.moveButton) {
                // New parameters, so the old ones stay as they were for putting the button back; it keeps its own
                // height above the row's top, so it lines up with the buttons it was beside.
                ViewGroup.MarginLayoutParams own = new ViewGroup.MarginLayoutParams(params.width, params.height);
                own.setMargins(0, state.buttonTop, 0, 0);
                params = own;
            }
            if (params instanceof ViewGroup.MarginLayoutParams) {
                ((ViewGroup.MarginLayoutParams) params).setMarginStart(Math.round(8 * density));
                ((ViewGroup.MarginLayoutParams) params).setMarginEnd(0);
            }
            state.row.addView(moved, 0, params);
        }
        if (state.arrow == null && state.mark != null && state.button instanceof android.widget.FrameLayout) {
            // The chip draws the circle and the X and won't take another background: it is made see-through, and still
            // takes the taps, and an arrow is drawn over it.
            Drawable icon = SettingsStyle.icon(context, "arrow_back", SettingsStyle.colorOnSurfaceVariant(context));
            if (icon != null) {
                android.widget.ImageView arrow = new android.widget.ImageView(context);
                arrow.setImageDrawable(icon);
                arrow.setClickable(false);
                arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                int size = Math.round(24 * density);
                state.button.addView(arrow, new android.widget.FrameLayout.LayoutParams(size, size,
                        android.view.Gravity.CENTER));
                state.arrow = arrow;
            }
        }
        if (state.arrow != null && state.mark != null && state.mark.getAlpha() != 0f) state.mark.setAlpha(0f);
        button.setContentDescription("Back");
        // The title starts 52dp from the edge, as on the other pages: move it by what it is off, once laid out.
        if (state.title != null && !state.row.isLayoutRequested() && state.title.getWidth() > 0) {
            View text = firstText(state.title);
            if (text != null) {
                int[] at = new int[2];
                text.getLocationOnScreen(at);
                int[] rowAt = new int[2];
                state.row.getLocationOnScreen(rowAt);
                // The text starts after its view's own padding.
                float off = (at[0] + ((TextView) text).getPaddingStart() - rowAt[0]) - 64 * density;
                if (Math.abs(off) > 1) {
                    state.titleShift -= off;
                    state.title.setTranslationX(state.titleShift);
                }
                // Beside other buttons, the title is centred on the arrow's height too.
                if (state.moveButton && state.arrow != null && state.arrow.getHeight() > 0) {
                    int[] arrowAt = new int[2];
                    state.arrow.getLocationOnScreen(arrowAt);
                    float offY = (at[1] + text.getHeight() / 2f) - (arrowAt[1] + state.arrow.getHeight() / 2f);
                    if (Math.abs(offY) > 1) {
                        state.titleShiftY -= offY;
                        state.title.setTranslationY(state.titleShiftY);
                    }
                }
            }
        }
    }

    private static View firstText(View view) {
        if (view instanceof TextView && ((TextView) view).getText().length() > 0) return view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                View text = firstText(group.getChildAt(i));
                if (text != null) return text;
            }
        }
        return null;
    }

    private static void restoreHeaders() {
        for (Map.Entry<View, HeaderState> entry : new ArrayList<>(headers.entrySet())) {
            View button = entry.getKey();
            HeaderState state = entry.getValue();
            if (button == null) continue;
            if (state.moveButton) {
                if (button.getParent() == state.row) {
                    state.row.removeView(button);
                    ViewGroup home = (ViewGroup) state.container;
                    home.addView(button, Math.min(state.buttonIndex, home.getChildCount()), state.buttonLayout);
                }
            } else if (state.row.indexOfChild(state.container) != state.index) {
                state.row.removeView(state.container);
                state.row.addView(state.container, Math.min(state.index, state.row.getChildCount()), state.layout);
            }
            if (state.mark != null) state.mark.setAlpha(state.markAlpha);
            if (state.arrow != null && state.button != null) state.button.removeView(state.arrow);
            button.setContentDescription(state.buttonDescription);
            if (state.title != null) {
                state.title.setTranslationX(0);
                state.title.setTranslationY(0);
            }
        }
        headers.clear();
    }

    // endregion

    // region Dividers

    /** The divider decorations of lists, and the drawable each had. */
    private static final Map<Object, Object[]> dividers = new WeakHashMap<>();

    /**
     * Maps' lists draw a thin line across the screen between sections. The line is a Drawable in the list's divider
     * decoration; with none the decoration draws nothing. The decorations are in a list field of the RecyclerView,
     * and the divider is the one with a Drawable field: both are found by type, as Maps' build has renamed them.
     */
    private static void hideDividers(ViewGroup list) {
        try {
            for (Class<?> type = list.getClass(); type != null && type != ViewGroup.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (!java.util.List.class.isAssignableFrom(field.getType())) continue;
                    field.setAccessible(true);
                    Object value = field.get(list);
                    if (!(value instanceof java.util.List)) continue;
                    for (Object decoration : new ArrayList<>((java.util.List<?>) value)) {
                        hideDivider(decoration, list);
                    }
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Maps settings style: could not hide the dividers", t);
        }
    }

    private static void hideDivider(Object decoration, ViewGroup list) throws Exception {
        if (decoration == null) return;
        Object[] known = dividers.get(decoration);
        if (known != null) {
            // Maps sets the line again when a page comes back (after another page was opened and closed): look
            // each time, and hide it again if it is not hidden.
            Field field = (Field) known[0];
            if (!(field.get(decoration) instanceof Invisible)) {
                Drawable current = (Drawable) field.get(decoration);
                if (current != null) {
                    field.set(decoration, new Invisible(current));
                    list.invalidate();
                }
            }
            return;
        }
        for (Field field : decoration.getClass().getDeclaredFields()) {
            if (field.getType() != Drawable.class || java.lang.reflect.Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            Drawable original = (Drawable) field.get(decoration);
            if (original == null || original instanceof Invisible) continue;
            dividers.put(decoration, new Object[]{field, original, list});
            // Some decorations read the divider's size without checking for none: give them one that draws nothing.
            field.set(decoration, new Invisible(original));
            list.invalidate();
        }
    }

    /** A divider that is not drawn, of the size the one it replaces had. */
    private static final class Invisible extends Drawable {
        private final int width;
        private final int height;

        Invisible(Drawable original) {
            width = original.getIntrinsicWidth();
            height = original.getIntrinsicHeight();
        }

        @Override public void draw(android.graphics.Canvas canvas) { }
        @Override public void setAlpha(int alpha) { }
        @Override public void setColorFilter(android.graphics.ColorFilter colorFilter) { }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSPARENT; }
        @Override public int getIntrinsicWidth() { return width; }
        @Override public int getIntrinsicHeight() { return height; }
    }

    // endregion

    /** What Compose paints behind a landing page row, by the page color it was measured at (0 if not yet). */
    private static int composeBackground;
    private static boolean composeBackgroundDark;
    private static Paint composePaint;
    private static int composePaintFor;

    /**
     * The landing page's rows are Compose views that paint their own opaque background over the card, in Maps' page
     * color. A color filter on the view moves that color to the card's: it only shifts the colors a little, so the
     * text and icons look the same.
     */
    private static void tintCompose(View row, RowState state, Context context, boolean dark, int shape) {
        View container = row.findViewById(landingRowId);
        if (!(container instanceof ViewGroup) || ((ViewGroup) container).getChildCount() == 0) return;
        View compose = ((ViewGroup) container).getChildAt(0);
        int card = SettingsStyle.colorSurfaceContainer(context);
        if (composeBackground == 0 || composeBackgroundDark != dark) {
            int measured = measureBackground(compose);
            if (measured == 0) return;
            composeBackground = measured;
            composeBackgroundDark = dark;
            composePaint = null;
        }
        boolean shaded = android.os.Build.VERSION.SDK_INT >= 33 && applyCircleShader(compose, state, card, dark);
        if (shaded) {
            // The shader does what the color filter does, and recolors the icon's circle.
            if (compose.getLayerType() != View.LAYER_TYPE_NONE) compose.setLayerType(View.LAYER_TYPE_NONE, null);
            state.compose = compose;
            state.composePaint = null;
        } else if (composePaint == null || composePaintFor != card) {
            int dr = ((card >> 16) & 0xFF) - ((composeBackground >> 16) & 0xFF);
            int dg = ((card >> 8) & 0xFF) - ((composeBackground >> 8) & 0xFF);
            int db = (card & 0xFF) - (composeBackground & 0xFF);
            composePaint = new Paint();
            composePaint.setColorFilter(new ColorMatrixColorFilter(new ColorMatrix(new float[]{
                    1, 0, 0, 0, dr,
                    0, 1, 0, 0, dg,
                    0, 0, 1, 0, db,
                    0, 0, 0, 1, 0})));
            composePaintFor = card;
        }
        if (!shaded && (state.compose != compose || state.composePaint != composePaint
                || compose.getLayerType() != View.LAYER_TYPE_HARDWARE)) {
            if (android.os.Build.VERSION.SDK_INT >= 33) {
                compose.setRenderEffect(null);
                shaders.remove(compose);
            }
            compose.setLayerType(View.LAYER_TYPE_HARDWARE, composePaint);
            state.compose = compose;
            state.composePaint = composePaint;
        }
        // The view is a rectangle: cut it to the card's corners, and the gap above and below it.
        if (state.outlinePosition != shape || !compose.getClipToOutline()) {
            float[] radii = Expressive.corners(context, shape);
            float gap = Expressive.gap(context) / 2;
            compose.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    Path path = new Path();
                    path.addRoundRect(0, gap, view.getWidth(), view.getHeight() - gap, radii, Path.Direction.CW);
                    outline.setPath(path);
                }
            });
            compose.setClipToOutline(true);
            state.outlinePosition = shape;
        }
    }

    private static int circleGrey;
    /** Where the icon's circle ends, in pixels from the left of the Compose view. */
    private static float circleLimit;
    private static boolean circleGreyDark;
    private static final Map<View, Object[]> shaders = new WeakHashMap<>();

    /**
     * Compose draws each icon in a grey circle on the page color. A shader recolors the page color to the card's and
     * the circle to the tonal circle of Morphe's menu, leaving the icon and the text as they are. The colors it looks
     * for are read from what Compose paints, so it works in both themes.
     *
     * @return Whether the shader is on the view.
     */
    @android.annotation.SuppressLint("NewApi")
    private static boolean applyCircleShader(View compose, RowState state, int card, boolean dark) {
        try {
            if (circleGrey == 0 || circleGreyDark != dark) {
                int measured = measureCircle(compose, composeBackground);
                if (measured == 0) return false;
                circleGrey = measured;
                circleGreyDark = dark;
            }
            int tonal = SettingsStyle.iconCircle(compose.getContext());
            Object[] key = {composeBackground, circleGrey, card, tonal, circleLimit};
            Object[] was = shaders.get(compose);
            if (was != null && java.util.Arrays.equals(was, key)) return true;
            android.graphics.RuntimeShader shader = new android.graphics.RuntimeShader(
                    "uniform shader image;"
                            + "layout(color) uniform half4 bgC; layout(color) uniform half4 greyC;"
                            + "layout(color) uniform half4 cardC; layout(color) uniform half4 tonalC; uniform float limit;"
                            + "half4 main(float2 xy) {"
                            + "  half3 bg = bgC.rgb; half3 grey = greyC.rgb; half3 card = cardC.rgb; half3 tonal = tonalC.rgb;"
                            + "  half4 c = image.eval(xy);"
                            + "  half3 d = grey - bg;"
                            + "  half dd = dot(d, d);"
                            + "  half t = dd > 0.00005 ? clamp(dot(c.rgb - bg, d) / dd, 0.0, 1.0) : 0.0;"
                            + "  if (xy.x < limit && length(c.rgb - (bg + t * d)) < 0.012) return half4(mix(card, tonal, t), c.a);"
                            + "  return half4(c.rgb + (card - bg), c.a);"
                            + "}");
            shader.setColorUniform("bgC", composeBackground);
            shader.setColorUniform("greyC", circleGrey);
            shader.setColorUniform("cardC", card);
            shader.setColorUniform("tonalC", tonal);
            shader.setFloatUniform("limit", circleLimit);
            compose.setRenderEffect(android.graphics.RenderEffect.createRuntimeShaderEffect(shader, "image"));
            shaders.put(compose, key);
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Maps settings style: no icon shader", t);
            return false;
        }
    }

    /** @return The color of the icon's circle (read just inside its left edge, away from the icon), or 0. */
    private static int measureCircle(View compose, int background) {
        try {
            int width = compose.getWidth();
            int height = compose.getHeight();
            if (width < 8 || height < 8 || background == 0) return 0;
            float scale = 0.25f;
            int w = Math.max(1, Math.round(Math.min(width, 800) * scale));
            int h = Math.max(1, Math.round(height * scale));
            Bitmap bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            canvas.scale(scale, scale);
            compose.draw(canvas);
            int y = h / 2;
            int result = 0;
            for (int x = 0; x < w - 3; x++) {
                int pixel = bitmap.getPixel(x, y);
                int diff = Math.abs(Color.red(pixel) - Color.red(background))
                        + Math.abs(Color.green(pixel) - Color.green(background))
                        + Math.abs(Color.blue(pixel) - Color.blue(background));
                if (diff > 6) {
                    result = bitmap.getPixel(x + 2, y);
                    // The circle is 40dp wide; a little more is allowed for its soft edge.
                    circleLimit = x / scale + 42 * compose.getResources().getDisplayMetrics().density;
                    break;
                }
            }
            bitmap.recycle();
            return (result >>> 24) == 0xFF ? result : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    /** @return The color Compose paints at the top left corner of the view, or 0 if it couldn't be read. */
    private static int measureBackground(View compose) {
        try {
            if (compose.getWidth() < 8 || compose.getHeight() < 8) return 0;
            Bitmap bitmap = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            // The filter, if any, is part of what is read: take the view as it is without it.
            compose.draw(canvas);
            int color = bitmap.getPixel(1, 1);
            bitmap.recycle();
            return (color >>> 24) == 0xFF ? color : 0;
        } catch (Throwable t) {
            return 0;
        }
    }

    private static void styleSwitch(View row, RowState state) {
        View view = switchId != 0 ? row.findViewById(switchId) : null;
        if (!(view instanceof CompoundButton)) return;
        CompoundButton toggle = (CompoundButton) view;
        if (state.styledSwitch != toggle) {
            state.originalThumb = Expressive.switchDrawable(toggle, true);
            state.originalTrack = Expressive.switchDrawable(toggle, false);
            state.styledSwitch = toggle;
        }
        Expressive.styleAnySwitch(toggle);
    }

    private static void restore(View row, RowState state) {
        rows.remove(row);
        if (row.getBackground() == state.applied) row.setBackground(state.originalBackground);
        row.setPaddingRelative(state.paddingStart, state.paddingTop, state.paddingEnd, state.paddingBottom);
        if (state.compose != null) {
            state.compose.setLayerType(View.LAYER_TYPE_NONE, null);
            if (android.os.Build.VERSION.SDK_INT >= 33) state.compose.setRenderEffect(null);
            shaders.remove(state.compose);
            state.compose.setClipToOutline(false);
            state.compose.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        }
        ConnectedButtons.restore(row);
        CompoundButton toggle = state.styledSwitch;
        if (toggle != null && state.originalThumb != null && state.originalTrack != null) {
            Expressive.restoreAnySwitch(toggle, state.originalThumb, state.originalTrack);
        }
    }

    private static void restoreLines() {
        for (Map.Entry<View, Float> entry : lines.entrySet()) {
            if (entry.getKey() != null) entry.getKey().setAlpha(entry.getValue());
        }
        lines.clear();
    }

    private static void restoreDividers() {
        for (Map.Entry<Object, Object[]> entry : dividers.entrySet()) {
            try {
                ((Field) entry.getValue()[0]).set(entry.getKey(), entry.getValue()[1]);
                ((View) entry.getValue()[2]).invalidate();
            } catch (Throwable ignored) {
            }
        }
        dividers.clear();
    }

    private static void restoreAll() {
        restoreScrollPage();
        restoreTexts();
        restorePageHeaders();
        restoreHeaders();
        restoreDividers();
        restoreLines();
        for (Map.Entry<View, RowState> entry : new ArrayList<>(rows.entrySet())) {
            if (entry.getKey() != null) restore(entry.getKey(), entry.getValue());
        }
        rows.clear();
        for (Map.Entry<View, Drawable> entry : pages.entrySet()) {
            entry.getKey().setBackground(entry.getValue());
        }
        pages.clear();
        pagesStyled = false;
    }

    // endregion
}
