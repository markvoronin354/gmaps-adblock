package app.mapsmorphe.extension;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.SharedPreferences;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * The bottom navigation bar (Explore, You, Contribute): which tabs it shows, an extra search tab, and labels.
 * <p>
 * Maps fills the bar's menu with one item per tab, using the tab button ids as item ids. The bar's public
 * Material setters keep their names, so labels and icon size are changed through them.
 * <p>
 * With the Floating theme's "Tab bar" switch the bar is a card over the map, like the other floating pieces: Maps'
 * bar has the gap as side margins inside the view around it, its padding for the system's bar at the bottom becomes
 * the gap, and it is clipped to a rounded rectangle that ends there, with the badges' 3 dp shadow.
 */
@SuppressWarnings("unused")
public final class NavigationBar {
    private static final String TAG = "MapsMorphe";

    private static final String EXPLORE = "explore_tab_strip_button";
    private static final String YOU = "saved_tab_strip_button";
    private static final String CONTRIBUTE = "contribute_tab_strip_button";

    /** Material's label visibility modes. */
    private static final int LABELS_UNLABELED = 2;
    /** Icon and selection pill size without labels, in dp. Material's defaults are 24 and 64 x 32. */
    private static final int LARGE_ICON_DP = 32;
    private static final int LARGE_INDICATOR_WIDTH_DP = 72;
    private static final int LARGE_INDICATOR_HEIGHT_DP = 44;
    /** Order of the search tab: after Maps' tabs. */
    private static final int SEARCH_ORDER = 1000;
    private static final long OPEN_SEARCH_DELAY_MS = 400;

    private static final int SEARCH_ITEM_ID = View.generateViewId();
    private static final Handler handler = new Handler(Looper.getMainLooper());
    /** Tabs this class hid, so only those are shown again. Maps hides some tabs itself. */
    private static final Set<Integer> hiddenItems = new HashSet<>();

    private static WeakReference<View> currentBar = new WeakReference<>(null);
    private static SharedPreferences.OnSharedPreferenceChangeListener preferencesListener;
    private static boolean applyPosted;

    /** Maps' own label mode, icon size and pill size, to put back when labels are turned on again. */
    private static int originalLabelMode = Integer.MIN_VALUE;
    private static int originalIconSize, originalIndicatorWidth, originalIndicatorHeight;

    /**
     * Injection point: start of BottomNavigationView.onMeasure().
     *
     * @return If the bar should take no space, because it or every tab is turned off.
     */
    public static boolean hide(View bar) {
        try {
            if (currentBar.get() != bar) {
                currentBar = new WeakReference<>(bar);
                listenForSettings(bar.getContext());
            }
            if (!MorpheSettings.showNavigationBar() || !anyTabShown()) return true;
            // Changing the menu rebuilds the bar's buttons: not while it is being measured.
            if (!applyPosted && needsChanges(bar)) {
                applyPosted = true;
                handler.post(() -> {
                    applyPosted = false;
                    apply(bar);
                });
            }
        } catch (Throwable t) {
            Log.e(TAG, "Navigation bar: could not update", t);
        }
        return false;
    }

    private static boolean anyTabShown() {
        return MorpheSettings.showExploreTab() || MorpheSettings.showYouTab() || MorpheSettings.showContributeTab()
                || MorpheSettings.showSearchTab();
    }

    /** Settings change in Maps' own process: update the bar when the user comes back to it. */
    private static void listenForSettings(Context context) {
        if (preferencesListener != null) return;
        SharedPreferences preferences = MorpheSettings.preferences(context);
        if (preferences == null) return;
        preferencesListener = (p, key) -> {
            View bar = currentBar.get();
            if (bar != null) handler.post(bar::requestLayout);
        };
        preferences.registerOnSharedPreferenceChangeListener(preferencesListener);
    }

    private static boolean needsChanges(View bar) throws ReflectiveOperationException {
        Menu menu = menu(bar);
        if (menu == null) return false;
        if (tabNeedsChange(bar, menu, EXPLORE, MorpheSettings.showExploreTab())) return true;
        if (tabNeedsChange(bar, menu, YOU, MorpheSettings.showYouTab())) return true;
        if (tabNeedsChange(bar, menu, CONTRIBUTE, MorpheSettings.showContributeTab())) return true;
        if ((menu.findItem(SEARCH_ITEM_ID) != null) != MorpheSettings.showSearchTab()) return true;
        int labelMode = (int) call(bar, "getLabelVisibilityMode");
        return MorpheSettings.showTabLabels() ? labelMode == LABELS_UNLABELED && originalLabelMode != Integer.MIN_VALUE
                : labelMode != LABELS_UNLABELED;
    }

    private static boolean tabNeedsChange(View bar, Menu menu, String name, boolean show) {
        MenuItem item = menu.findItem(id(bar, name));
        if (item == null) return false;
        return show ? hiddenItems.contains(item.getItemId()) : item.isVisible();
    }

    private static void apply(View bar) {
        try {
            Menu menu = menu(bar);
            if (menu == null) return;
            setTab(bar, menu, EXPLORE, MorpheSettings.showExploreTab());
            setTab(bar, menu, YOU, MorpheSettings.showYouTab());
            setTab(bar, menu, CONTRIBUTE, MorpheSettings.showContributeTab());
            setSearchTab(bar, menu, MorpheSettings.showSearchTab());
            setLabels(bar, MorpheSettings.showTabLabels());
        } catch (Throwable t) {
            Log.e(TAG, "Navigation bar: could not update", t);
        }
    }

    private static void setTab(View bar, Menu menu, String name, boolean show) {
        MenuItem item = menu.findItem(id(bar, name));
        if (item == null) return;
        if (!show && item.isVisible()) {
            item.setVisible(false);
            hiddenItems.add(item.getItemId());
        } else if (show && hiddenItems.remove(item.getItemId())) {
            item.setVisible(true);
        }
    }

    private static void setSearchTab(View bar, Menu menu, boolean show) {
        MenuItem item = menu.findItem(SEARCH_ITEM_ID);
        if (!show) {
            if (item != null) menu.removeItem(SEARCH_ITEM_ID);
            return;
        }
        if (item != null) return;
        Context context = bar.getContext();
        item = menu.add(Menu.NONE, SEARCH_ITEM_ID, SEARCH_ORDER, "Search");
        int icon = context.getResources().getIdentifier("quantum_gm_ic_search_black_24", "drawable", context.getPackageName());
        if (icon != 0) {
            Drawable drawable = context.getDrawable(icon);
            item.setIcon(drawable);
        }
        // Handled here, so Maps never sees a tab it doesn't know and the search tab never stays selected.
        item.setOnMenuItemClickListener(clicked -> {
            openSearch(bar);
            return true;
        });
    }

    private static void setLabels(View bar, boolean show) throws ReflectiveOperationException {
        int mode = (int) call(bar, "getLabelVisibilityMode");
        if (!show && mode != LABELS_UNLABELED) {
            originalLabelMode = mode;
            originalIconSize = (int) call(bar, "getItemIconSize");
            originalIndicatorWidth = (int) call(bar, "getItemActiveIndicatorWidth");
            originalIndicatorHeight = (int) call(bar, "getItemActiveIndicatorHeight");
            set(bar, "setLabelVisibilityMode", LABELS_UNLABELED);
            set(bar, "setItemIconSize", dp(bar, LARGE_ICON_DP));
            set(bar, "setItemActiveIndicatorWidth", dp(bar, LARGE_INDICATOR_WIDTH_DP));
            set(bar, "setItemActiveIndicatorHeight", dp(bar, LARGE_INDICATOR_HEIGHT_DP));
        } else if (show && mode == LABELS_UNLABELED && originalLabelMode != Integer.MIN_VALUE) {
            set(bar, "setLabelVisibilityMode", originalLabelMode);
            set(bar, "setItemIconSize", originalIconSize);
            set(bar, "setItemActiveIndicatorWidth", originalIndicatorWidth);
            set(bar, "setItemActiveIndicatorHeight", originalIndicatorHeight);
            originalLabelMode = Integer.MIN_VALUE;
        }
    }

    /**
     * Opens Maps' search box. It is on the Explore tab, so that tab is opened first when another one is showing.
     */
    private static void openSearch(View bar) {
        Activity activity = activity(bar);
        if (activity == null) return;
        if (clickSearchBox(activity)) return;
        try {
            set(bar, "setSelectedItemId", id(bar, EXPLORE));
        } catch (Throwable t) {
            Log.e(TAG, "Navigation bar: could not open Explore", t);
        }
        handler.postDelayed(() -> clickSearchBox(activity), OPEN_SEARCH_DELAY_MS);
    }

    private static boolean clickSearchBox(Activity activity) {
        View box = activity.findViewById(id(activity.getWindow().getDecorView(), "search_omnibox_text_box"));
        if (box == null || !box.isShown()) return false;
        return box.performClick();
    }

    /** The bar's menu: the field that holds an android.view.Menu (renamed in the bytecode). */
    private static Field menuField;

    private static Menu menu(View bar) throws IllegalAccessException {
        if (menuField == null) {
            for (Class<?> c = bar.getClass(); c != null && c != View.class && menuField == null; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Menu.class.isAssignableFrom(field.getType())) {
                        field.setAccessible(true);
                        menuField = field;
                        break;
                    }
                }
            }
            if (menuField == null) return null;
        }
        return (Menu) menuField.get(bar);
    }

    private static Object call(View bar, String name) throws ReflectiveOperationException {
        Method method = bar.getClass().getMethod(name);
        return method.invoke(bar);
    }

    private static void set(View bar, String name, int value) throws ReflectiveOperationException {
        Method method = bar.getClass().getMethod(name, int.class);
        method.invoke(bar, value);
    }

    private static final Map<String, Integer> ids = new HashMap<>();

    private static int id(View view, String name) {
        Integer id = ids.get(name);
        if (id == null) {
            Context context = view.getContext();
            id = context.getResources().getIdentifier(name, "id", context.getPackageName());
            ids.put(name, id);
        }
        return id;
    }

    private static int dp(View view, int dp) {
        return Math.round(dp * view.getResources().getDisplayMetrics().density);
    }

    private static Activity activity(View view) {
        Context context = view.getContext();
        while (context instanceof ContextWrapper) {
            if (context instanceof Activity) return (Activity) context;
            context = ((ContextWrapper) context).getBaseContext();
        }
        return null;
    }

    // region Floating

    /** The badges' shadow. */
    private static final int ELEVATION_DP = 3;
    private static final int SHADOW = 0xFF000000;

    /** The bar that floats, and what it had before. */
    private static WeakReference<View> floatedRef = new WeakReference<>(null);
    private static int originalLeft, originalRight, originalPaddingBottom;
    private static float originalElevation;
    private static int originalAmbient, originalSpot;
    private static ViewOutlineProvider originalProvider;
    private static boolean originalClips;

    /** A rounded rectangle above the bar's bottom padding: the gap under the card. */
    private static final class Card extends ViewOutlineProvider {
        int radius;

        @Override
        public void getOutline(View view, Outline outline) {
            outline.setRoundRect(0, 0, view.getWidth(), Math.max(1, view.getHeight() - view.getPaddingBottom()), radius);
        }
    }

    private static final Card CARD = new Card();

    /**
     * Called before every frame (from {@link NavigationDock}): floats the tab bar while its switch is on. Returns
     * whether the bar's layout was changed, so the frame is better drawn after the next layout.
     */
    static boolean floatBar(Activity activity) {
        View footer = activity.findViewById(id(activity.getWindow().getDecorView(), "footer_container"));
        View bar = footer == null ? null : footer.findViewById(id(footer, "bottom_nav"));
        View floated = floatedRef.get();
        boolean wanted = bar != null && MorpheSettings.floatingTabBar();
        if (floated != null && (!wanted || floated != bar)) unfloat(floated);
        if (!wanted || !(bar.getLayoutParams() instanceof ViewGroup.MarginLayoutParams)) return false;
        // A hidden bar stays a card, so it is one already when Maps shows it again; it is measured once it shows.
        if (!bar.isShown() || bar.getWidth() == 0) return false;

        ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) bar.getLayoutParams();
        if (floatedRef.get() != bar) {
            floatedRef = new WeakReference<>(bar);
            originalLeft = layout.leftMargin;
            originalRight = layout.rightMargin;
            originalPaddingBottom = bar.getPaddingBottom();
            originalElevation = bar.getElevation();
            if (android.os.Build.VERSION.SDK_INT >= 28) {
                originalAmbient = bar.getOutlineAmbientShadowColor();
                originalSpot = bar.getOutlineSpotShadowColor();
            }
            originalProvider = bar.getOutlineProvider();
            originalClips = bar.getClipToOutline();
        }
        float density = bar.getResources().getDisplayMetrics().density;
        int[] gaps = NavigationDock.gaps(bar);
        int side = gaps[0], bottomGap = gaps[1];
        boolean relaid = false;
        if (layout.leftMargin != side || layout.rightMargin != side) {
            layout.leftMargin = side;
            layout.rightMargin = side;
            bar.setLayoutParams(layout);
            relaid = true;
        }
        // Maps' bar runs on to the bottom of the screen, padded for the system's bar: the padding becomes the gap.
        int[] at = new int[2];
        bar.getLocationOnScreen(at);
        int below = Math.max(0, bar.getRootView().getHeight() - at[1] - bar.getHeight());
        int padding = Math.max(0, bottomGap - below);
        if (bar.getPaddingBottom() != padding) {
            bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(), bar.getPaddingRight(), padding);
            bar.invalidateOutline();
            relaid = true;
        }
        int radius = Math.round(NavigationDock.RADIUS_DP * density);
        if (CARD.radius != radius) {
            CARD.radius = radius;
            bar.invalidateOutline();
        }
        if (bar.getOutlineProvider() != CARD || !bar.getClipToOutline()) {
            bar.setOutlineProvider(CARD);
            bar.setClipToOutline(true);
        }
        float elevation = ELEVATION_DP * density;
        if (bar.getElevation() != elevation) bar.setElevation(elevation);
        // Material's bar casts no shadow (its shadow colors are see-through): the card casts the default black one.
        if (android.os.Build.VERSION.SDK_INT >= 28 && (bar.getOutlineAmbientShadowColor() != SHADOW || bar.getOutlineSpotShadowColor() != SHADOW)) {
            bar.setOutlineAmbientShadowColor(SHADOW);
            bar.setOutlineSpotShadowColor(SHADOW);
        }
        return relaid;
    }

    /** Whether the tab bar shows in {@code footer}, the container it shares with the bars under Maps' sheets. */
    static boolean holdsTabBar(View footer) {
        View bar = footer.findViewById(id(footer, "bottom_nav"));
        return bar != null && bar.isShown() && bar.getHeight() > 0;
    }

    /** Whether the tab bar shows as a floating card. */
    static boolean floats(Activity activity) {
        View bar = floatedRef.get();
        return bar != null && bar.isShown() && bar.getWidth() > 0 && MorpheSettings.floatingTabBar()
                && activity(bar) == activity;
    }

    private static void unfloat(View bar) {
        floatedRef = new WeakReference<>(null);
        ViewGroup.LayoutParams params = bar.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
            layout.leftMargin = originalLeft;
            layout.rightMargin = originalRight;
            bar.setLayoutParams(layout);
        }
        bar.setPadding(bar.getPaddingLeft(), bar.getPaddingTop(), bar.getPaddingRight(), originalPaddingBottom);
        bar.setOutlineProvider(originalProvider != null ? originalProvider : ViewOutlineProvider.BACKGROUND);
        bar.setClipToOutline(originalClips);
        bar.setElevation(originalElevation);
        if (android.os.Build.VERSION.SDK_INT >= 28) {
            bar.setOutlineAmbientShadowColor(originalAmbient);
            bar.setOutlineSpotShadowColor(originalSpot);
        }
        // Material pads the bar from the window's insets: let it work the padding out again.
        bar.requestApplyInsets();
    }

    // endregion
}
