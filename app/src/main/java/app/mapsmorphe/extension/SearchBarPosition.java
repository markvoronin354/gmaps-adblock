package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;
import android.view.TouchDelegate;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.view.WindowInsetsAnimation;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The map's buttons, and optionally the search box and the badges at the bottom of the map, within reach of a thumb.
 * <p>
 * Wherever the search box is, the Directions button is left out, and the Layers button moves above the locate button,
 * which takes its look.
 * <p>
 * A setting moves the search box to the bottom. The Google Maps logo is then left out to make room, and the buttons
 * of the map move up above the badges. The badges go above the search box, or stay beside it where Maps puts them
 * there, as in landscape.
 * <p>
 * A separate setting turns the Maps icon at the start of the search box into the locate button. The map's own locate
 * button is then left out on the home screen, which is the one that adds the Directions button; other screens keep it.
 * <p>
 * The home screen and the search page change. On the search page the box is the spacing above the keyboard, and moves
 * with it. Search results and places put their own sheet at the bottom, so there the search box stays at the top. The
 * home screen is the one where the search box shows its hint.
 * <p>
 * The home screen has one spacing, {@link #SPACING_DP}: from the edges of the screen to the search box, the badges
 * and the buttons, and between them. With gesture navigation and Rest on the home bar off it is measured from the
 * bottom of the screen itself, not from above the gesture handle. When the badges end short of the buttons, the buttons come down beside them.
 * <p>
 * Views are moved with {@link View#offsetTopAndBottom(int)} after Maps lays them out, not with their translation,
 * which Maps animates itself.
 * <p>
 * Maps counts everything above the bottom of the search box as covered, so the map and its buttons would be left
 * with no room. The layout code that does this is given a top and bottom of zero for the moved search box and badges.
 */
@SuppressWarnings("unused")
public final class SearchBarPosition {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    /** The space between the home screen's search box, badges, buttons and edges. The patch gives Maps' buttons it. */
    static final int SPACING_DP = 12;
    /** The height of a badge as drawn: its touch target is taller. */
    private static final int BADGE_DP = 36;
    private static final int BUTTON_DP = 40;
    /** The space around the search box's icon that taps still count in. */
    private static final int ICON_TOUCH_DP = 8;

    private static boolean registered;
    private static volatile boolean compassVisible;
    private static volatile int controlsLift;
    /** Where Maps lays the locate button out from, while it is known to be on the home screen, else -1. */
    private static volatile int layersAnchor = -1;
    private static Boolean atBottom;
    private static Boolean inSearchBar;

    /** What the map's locate button last said: its model, whether it shows, and the name of its state. */
    private static WeakReference<Object> locateButton = new WeakReference<>(null);
    private static boolean locateAvailable;
    private static String locateState;

    /** The "whether it shows" functions of Directions button entries, to know the home screen by. */
    private static final Map<Object, Boolean> directionsEntries = new WeakHashMap<>();

    /** The Maps icons of search boxes that stand in for the locate button. */
    private static final Map<ImageView, Replaced> replaced = new WeakHashMap<>();

    /** What an icon was before, and what it was turned into. */
    private static final class Replaced {
        Drawable original;
        CharSequence originalDescription;
        ColorStateList originalTint;
        Drawable applied;
        String key;
    }

    /** The keyboard's height while it slides, else -1. */
    private static int animatedKeyboard = -1;
    /** The search box told about the keyboard's animation. */
    private static WeakReference<View> followed = new WeakReference<>(null);

    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;
    /** The views moved here: where Maps put them, and where they were moved to. */
    private static final Map<View, int[]> moved = new WeakHashMap<>();

    /** The moved views Maps is to treat as taking no room at the top. */
    private static final Map<View, Boolean> outOfTheWay = new WeakHashMap<>();
    /**
     * Views around the search box that no longer clip it, with their clipChildren and clipToPadding before. The
     * search box is a card taller than the views holding it, so they cut its shadow off in a hard line. At the top
     * of the screen that line is hidden under the badges; at the bottom it shows over the map.
     */
    private static final Map<ViewGroup, boolean[]> unclipped = new WeakHashMap<>();

    /**
     * The patch replaces this method to answer yes.
     */
    public static boolean patched() { return MorpheSettings.patched("SearchBarPosition"); }

    /**
     * Injection point: instead of {@link View#getTop()}.
     */
    /** For the Xposed module, which hooks getTop()/getBottom() themselves. */
    public static boolean isOutOfTheWay(View view) {
        return outOfTheWay.containsKey(view);
    }

    /**
     * How far the bottom of the buttons' container is raised, to put the locate button above the search box. The
     * container is shortened from the bottom, not moved up, so the Layers button at its top stays where Maps puts it,
     * under the status bar. 0 where the buttons are not raised.
     */
    static int controlsLift() {
        return controlsLift;
    }

    /** Keeps the Layers button that stands in for Maps' own above the locate button (see {@link LayersButton}). */
    private static void syncLayersButton(Activity activity) {
        View controls = find(activity, "map_controls_container");
        if (controls instanceof FrameLayout) LayersButton.update(activity, (FrameLayout) controls, layersAnchor);
    }

    /** The container's bottom padding before the lift was added, and the lift that is added now. */
    private static final Map<View, int[]> liftPadding = new WeakHashMap<>();

    /** Gives the buttons' container the bottom padding that raises the buttons by {@link #controlsLift}. */
    private static void syncControlsLift(Activity activity) {
        View controls = find(activity, "map_controls_container");
        if (controls == null) return;
        int wanted = atBottom() ? controlsLift : 0;
        int[] state = liftPadding.get(controls);
        int current = controls.getPaddingBottom();
        // Someone else set the padding since: that is the padding without the lift.
        if (state != null && current != state[0] + state[1]) {
            state[0] = current;
            state[1] = 0;
        }
        if (state == null) {
            if (wanted == 0) return;
            state = new int[]{current, 0};
            liftPadding.put(controls, state);
        }
        if (state[1] == wanted) return;
        state[1] = wanted;
        controls.setPadding(controls.getPaddingLeft(), controls.getPaddingTop(), controls.getPaddingRight(), state[0] + wanted);
    }

    public static int top(View view) {
        return outOfTheWay.containsKey(view) ? 0 : view.getTop();
    }

    /**
     * Injection point: instead of {@link View#getBottom()}.
     */
    public static int bottom(View view) {
        return outOfTheWay.containsKey(view) ? 0 : view.getBottom();
    }

    /**
     * Read once, as the logo can't come back while its screen is showing. The setting needs a restart.
     */
    static synchronized boolean atBottom() {
        if (atBottom == null) {
            if (MorpheSettings.context() == null) return false;
            atBottom = MorpheSettings.searchBarAtBottom();
        }
        return atBottom;
    }

    /**
     * Injection point: the function that answers whether the Directions button shows.
     *
     * @return One that is remembered here, and answers no.
     */
    public static Object directionsShown(Object shown) {
        try {
            Object function = Proxy.newProxyInstance(shown.getClass().getClassLoader(), shown.getClass().getInterfaces(),
                    (proxy, method, arguments) -> method.getDeclaringClass() == Object.class
                            ? objectMethod(proxy, method, arguments) : Boolean.FALSE);
            synchronized (directionsEntries) {
                directionsEntries.put(function, Boolean.TRUE);
            }
            return function;
        } catch (Throwable t) {
            Log.e(TAG, "Search bar position: could not hide the Directions button", t);
            return shown;
        }
    }

    /**
     * Injection point: the transit directions are built without the map's Compose buttons, which leaves them Maps'
     * older Layers and locate buttons. They are given a supplier of the activity's buttons, like the other screens.
     *
     * @param supplierType The supplier interface of the screen's properties, with one method that gives its value.
     * @param buttons      The activity's buttons, which Maps makes once for every screen.
     * @return A supplier of the buttons, or null if none could be made.
     */
    public static Object buttonsSupplier(Class<?> supplierType, Object buttons) {
        if (buttons == null) return null;
        try {
            return Proxy.newProxyInstance(supplierType.getClassLoader(), new Class<?>[]{supplierType},
                    // The interface declares equals() again, so Object's methods are told apart by what they return.
                    (proxy, method, arguments) -> method.getReturnType() == Object.class
                            && (arguments == null || arguments.length == 0)
                            ? buttons : objectMethod(proxy, method, arguments));
        } catch (Throwable t) {
            Log.e(TAG, "Search bar position: could not give the transit directions the map's buttons", t);
            return null;
        }
    }

    private static Object objectMethod(Object proxy, Method method, Object[] arguments) {
        switch (method.getName()) {
            case "equals": return proxy == arguments[0];
            case "hashCode": return System.identityHashCode(proxy);
            default: return "MorpheFunction";
        }
    }

    /**
     * Injection point.
     */
    public static boolean logoVisible(boolean visible) {
        return visible && !atBottom();
    }

    /**
     * Injection point: Compose asks whether the compass above the Layers button shows, again whenever that changes.
     */
    public static void compassShown(Boolean shown) {
        compassVisible = shown;
        // The report button makes room for it right before the next frame.
        Activity activity = current;
        if (activity != null) activity.getWindow().getDecorView().postInvalidate();
    }

    /** Whether the compass takes the place above the Layers button. */
    static boolean compassVisible() {
        return compassVisible;
    }

    private static synchronized boolean locateInSearchBar() {
        if (inSearchBar == null) {
            if (MorpheSettings.context() == null) return false;
            inSearchBar = MorpheSettings.locateInSearchBar();
        }
        return inSearchBar;
    }

    /**
     * Injection point: Compose asks whether the locate button shows, again whenever it, its state or the button the
     * screen adds below it changes.
     *
     * @param button The button's model: it has one method returning its state (an enum) and one for a tap.
     * @param entry  The button the screen adds, or null.
     * @return False when the search box's icon stands in for the button.
     */
    public static boolean locateShown(Object button, boolean shown, Object entry) {
        try {
            // Reading the state here makes Compose call again when it changes.
            for (Method method : button.getClass().getDeclaredMethods()) {
                if (method.getParameterTypes().length == 0 && method.getReturnType().isEnum()) {
                    Object state = method.invoke(button);
                    locateState = state == null ? null : ((Enum<?>) state).name();
                    locateButton = new WeakReference<>(button);
                    locateAvailable = shown;
                    // Remembered for recenter() either way; the rest is for the search box's icon.
                    if (!locateInSearchBar()) return shown;
                    // The icon is updated right before the next frame.
                    if (current != null) current.getWindow().getDecorView().postInvalidate();
                    return shown && !isDirections(entry);
                }
            }
            Log.e(TAG, "Search bar position: the locate button has no state");
        } catch (Throwable t) {
            Log.e(TAG, "Search bar position: could not read the locate button", t);
        }
        return shown;
    }

    private static boolean isDirections(Object entry) throws IllegalAccessException {
        if (entry == null) return false;
        for (Field field : entry.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
            field.setAccessible(true);
            Object value = field.get(entry);
            synchronized (directionsEntries) {
                if (value != null && Proxy.isProxyClass(value.getClass()) && directionsEntries.containsKey(value)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Centers the map on you with the locate button, if a tap on it would do that now: in its other states a tap
     * starts compass or Driving mode, or asks for the location permission.
     */
    static void recenter() {
        String state = locateState;
        if (state != null && !state.endsWith("FollowMe") && !state.endsWith("NotGranted")) tapLocate();
    }

    private static void tapLocate() {
        Object button = locateButton.get();
        if (button == null) return;
        try {
            for (Method method : button.getClass().getDeclaredMethods()) {
                if (method.getParameterTypes().length == 0 && method.getReturnType() == void.class) {
                    method.invoke(button);
                    return;
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Search bar position: could not tap the locate button", t);
        }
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
        if (!MAPS_ACTIVITY.equals(activity.getClass().getName())
                || !(patched() || atBottom() || locateInSearchBar())) return;
        stop(current);
        View content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        current = activity;
        // Maps lays the views out again and again, so they are moved back right before every frame.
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

    private static void update(Activity activity) {
        try {
            controlsLift = 0;
            layersAnchor = -1;
            if (atBottom()) moveViews(activity);
            else if (patched()) {
                lowerButtons(activity);
                View bar = find(activity, "mod_search_omnibox_layout");
                int sheets = sheetsExtra(activity, bar);
                insetSides(activity, sheets > 0 ? bar : null, sheets);
            }
            if (patched()) syncControlsLift(activity);
            syncLayersButton(activity);
            shadeBar(activity);
            if (patched()) evenBadgeEnds(activity);
            if (locateInSearchBar()) updateLocateIcon(activity);
        } catch (Throwable t) {
            Log.e(TAG, "Search bar position: could not update", t);
            stop(activity);
        }
    }

    private static void moveViews(Activity activity) {
        View omnibox = find(activity, "search_omnibox_container");
        if (omnibox == null) return;
        View badges = find(activity, "below_search_omnibox_container");
        View controls = find(activity, "map_controls_container");
        View compass = find(activity, "compass_container");
        View bar = find(activity, "mod_search_omnibox_layout");
        ViewParent parent = omnibox.getParent();

        // The search page follows the setting too, with the box over the list (see FloatingSearchBar).
        if (bar != null && bar.getHeight() > 0 && parent instanceof View && isSearching(activity)) {
            moveAboveKeyboard(activity, omnibox, bar, (View) parent);
            outOfTheWay.remove(badges);
            move(badges, 0);
            move(controls, 0);
            move(compass, 0);
            insetSides(activity, null, 0);
            return;
        }

        if (bar == null || bar.getHeight() == 0 || !(parent instanceof View) || !isHome(activity)) {
            int sheets = sheetsExtra(activity, bar);
            insetSides(activity, sheets > 0 ? bar : null, sheets);
            outOfTheWay.clear();
            restoreClipping();
            move(omnibox, 0);
            move(badges, 0);
            move(controls, 0);
            move(compass, 0);
            return;
        }

        View screen = (View) parent;
        int[] bottoms = bottoms(activity, screen);
        if (bottoms == null) return;
        int mapsBottom = bottoms[0];
        int bottom = bottoms[1];
        int gap = dp(activity, SPACING_DP);

        // Where the visible search box is inside its container.
        int barOffset = 0;
        int barLeft = 0;
        for (View view = bar; view != screen; view = (View) view.getParent()) {
            if (!(view.getParent() instanceof View)) return;
            if (view != omnibox) barOffset += view.getTop();
            barLeft += view.getLeft();
        }
        // In landscape and on wide screens the search box is narrow, and Maps puts the badges beside it.
        boolean badgesBeside = barLeft + bar.getWidth() < screen.getWidth() * 3 / 4;
        // Resting on the home bar, the bar's height is the gap below the search box, and the same at the sides.
        boolean resting = MorpheSettings.dockAboveHomeBar();
        int homeBar = homeBarHeight(activity);
        boolean gestureBar = resting && homeBar > 0 && homeBar <= dp(activity, 32);
        int bottomGap = gestureBar ? 0 : gap;
        insetSides(activity, bar, gestureBar ? Math.max(0, homeBar - gap) : 0);
        int barTop = bottom - bottomGap - bar.getHeight();
        move(omnibox, barTop - (naturalTop(omnibox) + barOffset));
        unclipShadow(bar, omnibox);
        outOfTheWay.put(omnibox, Boolean.TRUE);
        if (badges != null) outOfTheWay.put(badges, Boolean.TRUE);

        // The buttons stay the spacing above this.
        int buttonsBottom = barTop;
        if (badges != null && badges.isShown() && badges.getHeight() > 0
                && badges.getHeight() < screen.getHeight() / 4) {
            // The room above and below a badge in its row.
            int inset = Math.max(0, (badges.getHeight() - dp(activity, BADGE_DP)) / 2);
            // Centered on the search box when beside it, otherwise above it.
            int badgesTop = badgesBeside
                    ? barTop + (bar.getHeight() - badges.getHeight()) / 2
                    : barTop - gap - badges.getHeight() + inset;
            move(badges, badgesTop - naturalTop(badges));
            if (badgesBeside) buttonsBottom = Math.min(barTop, badgesTop);
            // A Street View picture takes the other corner of the buttons, where the badges would cover it.
            else if (streetViewShows(activity) || !roomBesideBadges(activity, badges, screen)) {
                buttonsBottom = badgesTop + inset;
            }
        } else {
            move(badges, 0);
        }
        // Maps lays the buttons out above its lowest point: they are raised by as much as that point is to be.
        controlsLift = Math.max(0, mapsBottom - buttonsBottom);
        layersAnchor = mapsBottom;
        move(controls, 0);
        // The compass moves up into the space the search box left.
        // In stock Maps it sits right below the search box, which is out of the way here: it would go up into the
        // status bar, so it is kept just below the status bar and the camera cutout.
        if (compass != null) {
            int[] location = new int[2];
            compass.getLocationInWindow(location);
            int naturalWindowTop = location[1] - (compass.getTop() - naturalTop(compass));
            android.view.WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
            int top = insets == null ? 0 : insets.getInsets(android.view.WindowInsets.Type.statusBars()
                    | android.view.WindowInsets.Type.displayCutout()).top;
            move(compass, top + gap - naturalWindowTop);
        }
    }

    /**
     * Over a place's or the search results' sheet, and on the home screen over the floating tab bar, the search box at
     * the top, the badges and the buttons line up with the Floating theme's cards: how much further in than Maps' own
     * 12 dp they go, or 0.
     */
    private static int sheetsExtra(Activity activity, View bar) {
        if (bar == null || bar.getHeight() == 0 || !bar.isShown()) return 0;
        // The search page is a page of its own, not over the map.
        View field = find(activity, "search_omnibox_edit_text");
        if (field != null && field.isShown()) return 0;
        // A place tapped on the map keeps the home screen's hint in the box: its sheet on screen tells it apart.
        boolean home = isHome(activity);
        boolean sheet = MorpheSettings.floatingSheets() && (!home || DirectionsDock.sheetOnScreen());
        if (!sheet && !(home && NavigationBar.floats(activity))) return 0;
        return Math.max(0, NavigationDock.gaps(bar)[0] - dp(activity, SPACING_DP));
    }

    /** The gesture handle's or navigation bar's height at the bottom of the screen. */
    private static int homeBarHeight(Activity activity) {
        return HomeBar.height(activity.getWindow().getDecorView());
    }

    /** What the views inset at the sides had before: paddings of a list or container, margins of the search box's card. */
    private static final Map<View, int[]> insetPaddings = new WeakHashMap<>();
    private static final Map<View, int[]> insetMargins = new WeakHashMap<>();

    /**
     * Makes the gap from the screen's edges to the search box, the badges and the buttons {@code extra} more than
     * Maps' own (12 dp), or puts it back for 0. They are separate views in the same layout, so each is inset on its
     * own: the search box's card by its margins, the badge list by its padding (which {@link #evenBadgeEnds} mirrors
     * at the end), and the buttons' container by its padding.
     */
    private static void insetSides(Activity activity, View bar, int extra) {
        if (extra <= 0) {
            for (Map.Entry<View, int[]> entry : new java.util.ArrayList<>(insetPaddings.entrySet())) {
                int[] o = entry.getValue();
                ListPadding.set(entry.getKey(), o[0], o[1], o[2], o[3]);
            }
            insetPaddings.clear();
            for (Map.Entry<View, int[]> entry : new java.util.ArrayList<>(insetMargins.entrySet())) {
                ViewGroup.LayoutParams params = entry.getKey().getLayoutParams();
                if (!(params instanceof ViewGroup.MarginLayoutParams)) continue;
                ((ViewGroup.MarginLayoutParams) params).leftMargin = entry.getValue()[0];
                ((ViewGroup.MarginLayoutParams) params).rightMargin = entry.getValue()[1];
                entry.getKey().setLayoutParams(params);
            }
            insetMargins.clear();
            return;
        }
        // The search box: the card around it.
        for (ViewParent up = bar == null ? null : bar.getParent(); up instanceof View; up = up.getParent()) {
            View view = (View) up;
            if (view.getClass().getName().endsWith("CardView") && view.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
                ViewGroup.MarginLayoutParams params = (ViewGroup.MarginLayoutParams) view.getLayoutParams();
                int[] original = insetMargins.get(view);
                if (original == null) {
                    original = new int[]{params.leftMargin, params.rightMargin};
                    insetMargins.put(view, original);
                }
                if (params.leftMargin != original[0] + extra || params.rightMargin != original[1] + extra) {
                    params.leftMargin = original[0] + extra;
                    params.rightMargin = original[1] + extra;
                    view.setLayoutParams(params);
                }
                break;
            }
        }
        // The badges: the start of their list.
        ViewGroup list = badgeList(find(activity, "below_search_omnibox_container"));
        if (list != null) {
            int[] original = insetPaddings.get(list);
            if (original == null) {
                original = new int[]{list.getPaddingLeft(), list.getPaddingTop(), list.getPaddingRight(), list.getPaddingBottom()};
                insetPaddings.put(list, original);
            }
            if (list.getPaddingLeft() != original[0] + extra) {
                list.setClipToPadding(false);
                ListPadding.set(list, original[0] + extra, original[1], list.getPaddingRight(), original[3]);
            }
        }
        // The buttons.
        View controls = find(activity, "map_controls_container");
        if (controls != null) {
            int[] original = insetPaddings.get(controls);
            if (original == null) {
                original = new int[]{controls.getPaddingLeft(), controls.getPaddingTop(), controls.getPaddingRight(),
                        controls.getPaddingBottom()};
                insetPaddings.put(controls, original);
            }
            if (controls.getPaddingLeft() != original[0] + extra || controls.getPaddingRight() != original[2] + extra) {
                controls.setPadding(original[0] + extra, original[1], original[2] + extra, original[3]);
            }
        }
    }

    /** Whether the search page shows, in the layout where its box floats over the list. */
    private static boolean isSearching(Activity activity) {
        View field = find(activity, "search_omnibox_edit_text");
        return field != null && field.isShown() && MorpheSettings.floatingSearchBar();
    }

    /** Puts the search box the spacing above the keyboard, or above the bottom of the screen while that is hidden. */
    private static void moveAboveKeyboard(Activity activity, View omnibox, View bar, View screen) {
        followKeyboard(omnibox);
        int[] bottoms = bottoms(activity, screen);
        if (bottoms == null) return;
        int lowest = bottoms[1];
        int keyboard = keyboardHeight(activity);
        if (keyboard > 0) {
            int[] location = new int[2];
            screen.getLocationInWindow(location);
            lowest = Math.min(lowest, activity.getWindow().getDecorView().getHeight() - keyboard - location[1]);
        }
        int barOffset = 0;
        for (View view = bar; view != omnibox; view = (View) view.getParent()) {
            if (!(view.getParent() instanceof View)) return;
            barOffset += view.getTop();
        }
        int barTop = lowest - dp(activity, SPACING_DP) - bar.getHeight();
        move(omnibox, barTop - barOffset - naturalTop(omnibox));
        unclipShadow(bar, omnibox);
        outOfTheWay.put(omnibox, Boolean.TRUE);
    }

    private static int keyboardHeight(Activity activity) {
        if (animatedKeyboard >= 0) return animatedKeyboard;
        if (Build.VERSION.SDK_INT < 30) return 0;
        WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
        return insets == null ? 0 : insets.getInsets(WindowInsets.Type.ime()).bottom;
    }

    /** The insets only say where the keyboard ends up: while it slides, its height is told by its animation. */
    private static void followKeyboard(View omnibox) {
        if (Build.VERSION.SDK_INT < 30 || followed.get() == omnibox) return;
        followed = new WeakReference<>(omnibox);
        omnibox.setWindowInsetsAnimationCallback(
                new WindowInsetsAnimation.Callback(WindowInsetsAnimation.Callback.DISPATCH_MODE_CONTINUE_ON_SUBTREE) {
                    @Override
                    public void onPrepare(WindowInsetsAnimation animation) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) == 0) return;
                        // The insets are still those from before the keyboard starts to move.
                        WindowInsets insets = omnibox.getRootWindowInsets();
                        if (insets != null) animatedKeyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                    }

                    @Override
                    public WindowInsets onProgress(WindowInsets insets, List<WindowInsetsAnimation> running) {
                        for (WindowInsetsAnimation animation : running) {
                            if ((animation.getTypeMask() & WindowInsets.Type.ime()) == 0) continue;
                            animatedKeyboard = insets.getInsets(WindowInsets.Type.ime()).bottom;
                            // The box is moved right before the next frame.
                            omnibox.invalidate();
                        }
                        return insets;
                    }

                    @Override
                    public void onEnd(WindowInsetsAnimation animation) {
                        if ((animation.getTypeMask() & WindowInsets.Type.ime()) == 0) return;
                        animatedKeyboard = -1;
                        omnibox.invalidate();
                    }
                });
    }

    /**
     * @return In the screen's coordinates, the lowest point Maps lays its buttons out from, then the lowest point of
     * our spacing, or null before the window has insets. Both are above Maps' own tabs. Maps also stays above the
     * system's navigation bar or gesture handle; our spacing only stays above navigation buttons.
     */
    private static int[] bottoms(Activity activity, View screen) {
        View decor = activity.getWindow().getDecorView();
        WindowInsets insets = decor.getRootWindowInsets();
        if (insets == null) return null;
        int[] location = new int[2];
        screen.getLocationInWindow(location);
        int maps = Math.min(screen.getHeight(), decor.getHeight() - insets.getStableInsetBottom() - location[1]);
        // Nothing to tap in the system's bar means it is only the gesture handle.
        boolean gestures = insets.getTappableElementInsets().bottom == 0;
        // "Rest on the home bar": our spacing stays above the gesture handle as well, also where the insets leave the
        // handle out (see HomeBar).
        int ours = !gestures ? maps : !MorpheSettings.dockAboveHomeBar()
                ? Math.min(screen.getHeight(), decor.getHeight() - location[1])
                : Math.min(maps, decor.getHeight() - HomeBar.height(decor) - location[1]);
        View footer = find(activity, "footer_container");
        if (footer != null && footer.isShown() && footer.getHeight() > 0) {
            int[] footerLocation = new int[2];
            footer.getLocationInWindow(footerLocation);
            int footerTop = footerLocation[1] - location[1];
            maps = Math.min(maps, footerTop);
            ours = Math.min(ours, footerTop);
        }
        return new int[]{maps, ours};
    }

    /**
     * With the search box at the top, the buttons of the home screen come down to the spacing from the bottom.
     */
    private static void lowerButtons(Activity activity) {
        View controls = find(activity, "map_controls_container");
        if (controls == null || !(controls.getParent() instanceof View)) return;
        int[] bottoms = isHome(activity) ? bottoms(activity, (View) controls.getParent()) : null;
        move(controls, bottoms == null ? 0 : bottoms[1] - bottoms[0]);
    }

    private static ViewGroup badgeList(View badges) {
        if (badges == null) return null;
        int id = badges.getResources().getIdentifier("recycler_view", "id", badges.getContext().getPackageName());
        View list = id == 0 ? null : badges.findViewById(id);
        return list instanceof ViewGroup ? (ViewGroup) list : null;
    }

    private static boolean streetViewShows(Activity activity) {
        View picture = find(activity, "street_view_thumbnail");
        return picture != null && picture.isShown() && picture.getWidth() > 0;
    }

    /**
     * @return Whether all the badges are on screen and end before the column of buttons, with the spacing between.
     */
    private static boolean roomBesideBadges(Activity activity, View badges, View screen) {
        ViewGroup list = badgeList(badges);
        // The buttons are on the right, where a right-to-left row starts.
        if (list == null || list.getChildCount() == 0 || list.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL
                || list.canScrollHorizontally(-1) || list.canScrollHorizontally(1)) return false;
        int[] location = new int[2];
        screen.getLocationInWindow(location);
        int left = location[0];
        int right = 0;
        for (int i = 0; i < list.getChildCount(); i++) {
            View badge = list.getChildAt(i);
            badge.getLocationInWindow(location);
            right = Math.max(right, location[0] + badge.getWidth() - left);
        }
        int buttons = screen.getWidth() - dp(activity, SPACING_DP + BUTTON_DP);
        return right + dp(activity, SPACING_DP) <= buttons;
    }

    /**
     * The list is padded at its start, and Maps adds a space after each badge, the last one too. Padding the end by
     * the difference makes the row end as far from the edge as it starts. On a tablet the list starts beside the
     * search box, not at the screen's edge: its start padding is then the gap to the box, and the row ends as far
     * from the edge as the box starts.
     */
    private static void evenBadgeEnds(Activity activity) {
        ViewGroup list = badgeList(find(activity, "below_search_omnibox_container"));
        if (list == null || list.getChildCount() == 0 || list.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL) return;
        View first = list.getChildAt(0);
        // The space after a badge. A badge on its own ends its list, which is then no wider than it needs to be.
        int space = list.getChildCount() > 1
                ? list.getChildAt(1).getLeft() - first.getRight()
                : list.getWidth() - first.getRight() - list.getPaddingRight();
        if (space < 0 || space > dp(activity, SPACING_DP)) return;
        int right = Math.max(0, edgeInset(activity, list) - space);
        if (list.getPaddingRight() != right) {
            list.setClipToPadding(false);
            list.setPadding(list.getPaddingLeft(), list.getPaddingTop(), right, list.getPaddingBottom());
        }
    }

    /** How far the badges start from the screen's edge: the list's padding, or beside the box the box's own inset. */
    private static int edgeInset(Activity activity, View list) {
        int[] at = new int[2];
        list.getLocationOnScreen(at);
        if (at[0] <= 0) return list.getPaddingLeft();
        // The bar is what shows; on a tablet its card reaches the screen's edge.
        View box = find(activity, "mod_search_omnibox_layout");
        if (box == null) return list.getPaddingLeft();
        int[] boxAt = new int[2];
        box.getLocationOnScreen(boxAt);
        return boxAt[0];
    }

    private static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    /** The search box's card while it is kept at the badges' elevation, and Maps' elevation and clip from before. */
    private static View shadedCard;
    private static float shadedCardElevation;
    private static boolean shadedCardClips;

    /**
     * Maps draws the search box's pill inside a card whose outline is the pill's shape, and the card casts the box's
     * shadow. On the home screen Maps changes the card's elevation between 0 and 6 dp: there it is kept at the badges'
     * 3 dp, as FloatingSearchBar does on the search page. Elsewhere Maps' own elevation is put back.
     * <p>
     * Casting that shadow while clipping its content to its outline, the card draws a dark ring 2 px wide just
     * inside the pill's edge in the dark theme, and dims the pill. The pill's own background is already rounded to
     * the same shape, so the card stops clipping while it is kept at 3 dp.
     */
    private static void shadeBar(Activity activity) {
        View box = find(activity, "mod_search_omnibox_layout");
        View card = box == null ? null : card(box);
        boolean shade = card != null && box.isShown() && box.getHeight() > 0 && isHome(activity);
        if (shadedCard != null && (shadedCard != card || !shade)) {
            shadedCard.setElevation(shadedCardElevation);
            shadedCard.setClipToOutline(shadedCardClips);
            shadedCard = null;
        }
        if (!shade) return;
        if (shadedCard == null) {
            shadedCard = card;
            shadedCardElevation = card.getElevation();
            shadedCardClips = card.getClipToOutline();
        }
        float elevation = NavigationButtons.ELEVATION_DP * activity.getResources().getDisplayMetrics().density;
        if (card.getElevation() != elevation) card.setElevation(elevation);
        if (card.getClipToOutline()) card.setClipToOutline(false);
    }

    /** @return The card that holds the search box, or null. */
    private static View card(View box) {
        for (ViewParent parent = box.getParent(); parent instanceof View; parent = parent.getParent()) {
            if (parent.getClass().getName().endsWith("CardView")) return (View) parent;
        }
        return null;
    }

    /**
     * Lets the search box's shadow fade out under it, instead of being cut off by the views around it.
     */
    private static void unclipShadow(View bar, View omnibox) {
        for (ViewParent parent = bar.getParent(); parent instanceof ViewGroup; parent = parent.getParent()) {
            ViewGroup group = (ViewGroup) parent;
            if (!unclipped.containsKey(group)) {
                unclipped.put(group, new boolean[]{group.getClipChildren(), group.getClipToPadding()});
                group.setClipChildren(false);
                group.setClipToPadding(false);
                group.invalidate();
            }
            if (group == omnibox) break;
        }
    }

    private static void restoreClipping() {
        if (unclipped.isEmpty()) return;
        for (Map.Entry<ViewGroup, boolean[]> entry : unclipped.entrySet()) {
            entry.getKey().setClipChildren(entry.getValue()[0]);
            entry.getKey().setClipToPadding(entry.getValue()[1]);
            entry.getKey().invalidate();
        }
        unclipped.clear();
    }

    /** Turns the Maps icon at the start of the search box into the locate button, and back. */
    private static void updateLocateIcon(Activity activity) {
        View view = find(activity, "search_omnibox_text_box");
        if (!(view instanceof ViewGroup)) return;
        ViewGroup box = (ViewGroup) view;
        ImageView icon = null;
        for (int i = 0; i < box.getChildCount() && icon == null; i++) {
            if (box.getChildAt(i) instanceof ImageView) icon = (ImageView) box.getChildAt(i);
        }
        if (icon == null) return;

        Replaced state = replaced.get(icon);
        if (locateButton.get() == null || !locateAvailable || locateState == null || !isHome(activity)) {
            if (state != null) restore(box, icon, state);
            return;
        }
        if (state == null) {
            state = new Replaced();
            state.originalDescription = icon.getContentDescription();
            state.originalTint = icon.getImageTintList();
            replaced.put(icon, state);
            icon.setOnClickListener(v -> tapLocate());
        }

        // Light text in the box means the dark theme.
        int color = textColor(box);
        boolean dark = Color.luminance(color) > 0.25f;
        String key = locateState + dark;
        if (!key.equals(state.key) || icon.getDrawable() != state.applied) {
            if (icon.getDrawable() != state.applied) state.original = icon.getDrawable();
            boolean driving = DrivingMode.replaces(locateState);
            Drawable drawable = driving && DrivingMode.iconId() != 0
                    ? activity.getDrawable(DrivingMode.iconId())
                    : locateDrawable(activity, locateState, dark);
            if (drawable == null) {
                restore(box, icon, state);
                return;
            }
            // The compass mode icons are plain shapes, the others come in their colors.
            boolean plain = locateState.endsWith("FollowMe");
            icon.setImageTintList(plain ? ColorStateList.valueOf(color) : null);
            icon.setImageDrawable(drawable);
            icon.setContentDescription(driving ? DrivingMode.description() : activity.getString(activity.getResources()
                    .getIdentifier("ACCESSIBILITY_MOVE_TO_MY_LOCATION", "string", activity.getPackageName())));
            state.applied = icon.getDrawable();
            state.key = key;
        }

        // The icon is small: taps anywhere at the start of the box count.
        if (box.getTouchDelegate() == null && icon.getWidth() > 0) {
            int extra = dp(activity, ICON_TOUCH_DP);
            box.setTouchDelegate(new TouchDelegate(
                    new Rect(0, 0, icon.getRight() + extra, box.getHeight()), icon));
        }
    }

    private static void restore(ViewGroup box, ImageView icon, Replaced state) {
        icon.setImageTintList(state.originalTint);
        icon.setImageDrawable(state.original);
        icon.setContentDescription(state.originalDescription);
        icon.setOnClickListener(null);
        icon.setClickable(false);
        box.setTouchDelegate(null);
        replaced.remove(icon);
    }

    /** The images Maps draws in its locate button for each of its states. */
    private static Drawable locateDrawable(Activity activity, String state, boolean dark) {
        String name;
        switch (state) {
            case "IncognitoCenterLocation": name = dark ? "incognito_location_dark" : "incognito_location"; break;
            case "EnterFollowMe": name = "follow_me"; break;
            case "ExitFollowMe": name = "exit_follow_me"; break;
            case "LocationNotGranted": name = "location_not_granted"; break;
            case "PreciseLocationNotGranted":
                name = dark ? "precise_location_not_granted_dark" : "precise_location_not_granted";
                break;
            default: name = dark ? "center_location_dark" : "center_location"; break;
        }
        int id = activity.getResources().getIdentifier(name, "drawable", activity.getPackageName());
        return id == 0 ? null : activity.getDrawable(id);
    }

    /** The color of the search box's hint. */
    private static int textColor(ViewGroup box) {
        for (int i = 0; i < box.getChildCount(); i++) {
            if (box.getChildAt(i) instanceof TextView) return ((TextView) box.getChildAt(i)).getCurrentTextColor();
        }
        return Color.GRAY;
    }

    /**
     * The home screen is the one where the search box shows a hint instead of a query.
     * <p>
     * The hint can't be matched against one string: Maps rotates it ("Search here", "Try gas stations, ATMs", ...).
     * What tells the screens apart is the clear button, which only shows next to a query. With a query the box's
     * description is the query itself. While the box is being typed in, it is not the home screen either.
     */
    static boolean isHome(Activity activity) {
        View box = find(activity, "search_omnibox_text_box");
        if (box == null || !box.isShown()) return false;
        // Tapping the box opens the search screen, which has no query yet and so no clear button either. Its field
        // has to stay at the top, where the screen draws its results: at the bottom it sits under the keyboard.
        // The field is only there (visible) on that screen, also once the keyboard is hidden and it lost focus.
        View field = find(activity, "search_omnibox_edit_text");
        if (field != null && field.isShown()) return false;
        View clear = find(activity, "search_omnibox_text_clear");
        if (clear != null) return !clear.isShown();
        CharSequence description = box.getContentDescription();
        int hint = activity.getResources().getIdentifier("SEARCH_HINT", "string", activity.getPackageName());
        return hint != 0 && description != null && activity.getString(hint).contentEquals(description);
    }

    private static View find(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    /** Where Maps put the view. */
    private static int naturalTop(View view) {
        int[] state = moved.get(view);
        // Anywhere else than where it was moved to: Maps has laid it out again since.
        return state != null && state[1] == view.getTop() ? state[0] : view.getTop();
    }

    /** Moves a view down from where Maps put it, or up if negative. */
    private static void move(View view, int distance) {
        if (view == null || (distance == 0 && !moved.containsKey(view))) return;
        int natural = naturalTop(view);
        int target = natural + distance;
        if (view.getTop() != target) view.offsetTopAndBottom(target - view.getTop());
        if (distance == 0) moved.remove(view);
        else moved.put(view, new int[]{natural, target});
    }
}
