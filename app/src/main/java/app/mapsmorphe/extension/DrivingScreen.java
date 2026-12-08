package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.app.UiModeManager;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Maps' Driving mode (navigation without a destination), reworked: its "Set Destination" bar becomes the home
 * screen's search bar, at the top or the bottom as the search bar is there, its buttons are left out, its controls
 * no longer hide themselves, and traffic, transit and bicycling show as the Layers menu has them. It has the report
 * and Layers buttons, and leaving it turns the map flat again.
 * <p>
 * The bar stays Maps' own view, so a tap still opens Driving mode's destination search. Maps lays it out again and
 * again, so it is put back right before every frame.
 */
@SuppressWarnings("unused")
public final class DrivingScreen {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final int BAR_HEIGHT_DP = 48;
    /** The home screen's search box sits this far under the status bar (Maps' own layout). */
    private static final int HOME_TOP_GAP_DP = 8;
    /** The start of the bar, which holds the icon: the hint begins where it does in the home screen's search box. */
    private static final int ICON_AREA_DP = 50;
    private static final int ICON_DP = 28;
    private static final int TAG_BAR = 0x4d4d0011;
    private static final int TAG_TOP = 0x4d4d0012;

    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;
    private static WeakReference<View> destinationBar = new WeakReference<>(null);
    private static WeakReference<LinearLayout> buttons = new WeakReference<>(null);
    /** Whether Driving mode showed on the last frame, and when it stopped showing, until the map is reset. */
    private static boolean driving;
    private static long leftAt;
    private static volatile WeakReference<Object> searcher = new WeakReference<>(null);
    private static volatile Object searchProvider;

    /** Views left out while Driving mode shows, with the visibility they had before. */
    private static final Map<View, Integer> hidden = new WeakHashMap<>();
    /** Views moved here: where Maps put them, and where they were moved to. */
    private static final Map<View, int[]> moved = new WeakHashMap<>();

    /**
     * The patch replaces this method to answer yes.
     */
    public static boolean patched() { return MorpheSettings.patched("DrivingScreen"); }

    // ---- Search -------------------------------------------------------------------------------------------------

    /**
     * Injection point: the constructor of the object that opens Maps' standard search.
     */
    public static void searcher(Object search) {
        searcher = new WeakReference<>(search);
    }

    /**
     * The id of the provider that makes that object. The patch makes this answer it.
     */
    public static volatile int searchProviderIdValue = -1;
    public static volatile String searchStartNameValue = "";
    public static volatile java.lang.reflect.Method layersFactory;
    public static volatile String layersShowNameValue = "";

    private static int searchProviderId() {
        return searchProviderIdValue;
    }

    /**
     * Injection point: end of the constructor of Maps' provider class, which makes the object for an id.
     */
    public static void searchProvider(Object maker, int id) {
        if (id == searchProviderId()) searchProvider = maker;
    }

    /**
     * The name of its method that opens the search page. The patch makes this answer it.
     */
    private static String searchStartName() {
        return searchStartNameValue;
    }

    // ---- Layers -------------------------------------------------------------------------------------------------

    /**
     * Injection point: the layers Driving mode's screen turns on and off, whatever the user chose: traffic on, transit
     * and bicycling off. Those are left out, so these layers are as the Layers menu has them, also as it is used.
     */
    public static List<Object> layerOverrides(List<Object> overrides) {
        try {
            List<Object> kept = new ArrayList<>(overrides.size());
            for (Object override : overrides) {
                boolean choice = false;
                for (Field field : override.getClass().getDeclaredFields()) {
                    field.setAccessible(true);
                    Object value = field.get(override);
                    if (value instanceof Enum<?>) {
                        String layer = ((Enum<?>) value).name();
                        choice = "TRAFFIC".equals(layer) || "TRANSIT".equals(layer) || "BICYCLING".equals(layer);
                    }
                }
                if (!choice) kept.add(override);
            }
            return kept;
        } catch (Throwable t) {
            Log.e(TAG, "Driving screen: could not leave the layers to the user", t);
            return overrides;
        }
    }

    // ---- The car ------------------------------------------------------------------------------------------------

    /**
     * Injection point: the part of the map in view, as Maps' screen layout answers it. Driving mode's header fills the
     * screen, and Maps takes only what is under a header as in view: nothing, which makes the camera put the car in
     * the middle. The map above is then in view too, so the car goes near the bottom. With the search bar at the
     * bottom, the part in view ends the bar's height higher, and the car goes up with it.
     */
    public static void visibleArea(Rect area) {
        try {
            View bar = destinationBar.get();
            if (bar == null || !bar.isAttachedToWindow() || !bar.isShown()) return;
            if (area.height() <= 0) area.top = 0;
            if (SearchBarPosition.atBottom()) area.bottom -= dp(bar.getContext(), BAR_HEIGHT_DP);
        } catch (Throwable t) {
            Log.e(TAG, "Driving screen: could not keep the map in view", t);
        }
    }

    /** Where the bottom of the bar goes, as on the home screen. */
    private static int barBottom(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        WindowInsets insets = decor.getRootWindowInsets();
        // Nothing to tap in the system's bar means it is only the gesture handle, which the bar may go over.
        int system = insets == null || insets.getTappableElementInsets().bottom == 0 ? 0
                : insets.getStableInsetBottom();
        return decor.getHeight() - system - dp(activity, SearchBarPosition.SPACING_DP);
    }

    // ---- The screen ---------------------------------------------------------------------------------------------

    public static synchronized void register(Context context) {
        // Called from Application.attach, before getApplicationContext() is set: the Application itself counts.
        Context appContext = context instanceof Application ? context : context.getApplicationContext();
        if (registered || !(appContext instanceof Application)) return;
        registered = true;
        ((Application) appContext).registerActivityLifecycleCallbacks(
                new Application.ActivityLifecycleCallbacks() {
                    @Override
                    public void onActivityResumed(Activity activity) {
                        if (MAPS_ACTIVITY.equals(activity.getClass().getName())) start(activity);
                    }

                    @Override
                    public void onActivityPaused(Activity activity) {
                        if (activity == current) stop();
                    }

                    @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
                    @Override public void onActivityStarted(Activity activity) { }
                    @Override public void onActivityStopped(Activity activity) { }
                    @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
                    @Override public void onActivityDestroyed(Activity activity) { }
                });
    }

    private static void start(Activity activity) {
        stop();
        current = activity;
        observer = activity.getWindow().getDecorView().getViewTreeObserver();
        frameListener = () -> {
            try {
                update(activity);
            } catch (Throwable t) {
                Log.e(TAG, "Driving screen: could not update", t);
                stop();
                return true;
            }
            // The bar was just resized (its first frame, with Maps' own taller bar): that frame is skipped, so the bar
            // is drawn once laid out again. Never two frames in a row.
            boolean skip = resized && !skipped;
            resized = false;
            skipped = skip;
            return !skip;
        };
        observer.addOnPreDrawListener(frameListener);
    }

    /** Whether this frame's update resized the bar, and whether the last frame was skipped. */
    private static boolean resized, skipped;

    private static void stop() {
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(frameListener);
        observer = null;
        frameListener = null;
        current = null;
    }

    private static void update(Activity activity) {
        View bar = find(activity, "free_nav_destination_bar");
        if (!(bar instanceof ViewGroup) || !bar.isAttachedToWindow() || !bar.isShown()) {
            leave();
            if (driving) {
                driving = false;
                leftAt = SystemClock.uptimeMillis();
            }
            untilt(activity);
            return;
        }
        // Maps is laid out once more, so that visibleArea() is asked now that this screen is known.
        if (destinationBar.get() != bar) bar.requestLayout();
        destinationBar = new WeakReference<>(bar);
        if (OledMap.on()) lightStatusIcons(activity);
        // The compass's container is shared with other screens, so it is put back on leaving.
        hide(find(activity, "compass_container"));

        ViewGroup parts = (ViewGroup) bar;
        if (parts.getChildCount() < 2 || !(parts.getChildAt(0) instanceof ViewGroup)) return;
        ViewGroup card = (ViewGroup) parts.getChildAt(0);
        View controls = parts.getChildAt(1);
        style(activity, card);
        hideSoundButton(controls);
        place(activity, parts, card, controls);
        showButtons(activity);
        // Driving mode shows again, such as after its destination search: the map is not to be reset.
        leftAt = 0;
        driving = true;
    }

    /** Driving mode's own buttons, over Maps' screen: Report above Layers, above the search bar's place. */
    private static void showButtons(Activity activity) {
        View content = activity.findViewById(android.R.id.content);
        if (!(content instanceof FrameLayout)) return;
        boolean dark = dark(activity);
        LinearLayout column = buttons.get();
        if (column == null || column.getParent() != content || !Boolean.valueOf(dark).equals(column.getTag())) {
            removeButtons();
            column = new LinearLayout(activity);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setTag(dark);
            column.setClipChildren(false);
            column.setClipToPadding(false);
            if (MapReports.patched()) addButton(activity, column, MapReports.createButton(activity, dark));
            addButton(activity, column, layersButton(activity, dark));
            ((FrameLayout) content).addView(column, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    Gravity.BOTTOM | Gravity.END));
            buttons = new WeakReference<>(column);
        }
        int gap = dp(activity, SearchBarPosition.SPACING_DP);
        View decor = activity.getWindow().getDecorView();
        int below;
        if (SearchBarPosition.atBottom()) {
            below = decor.getHeight() - barBottom(activity) + dp(activity, BAR_HEIGHT_DP) + gap;
        } else {
            // As the home screen's buttons: above the system's bar, gesture handle included (see HomeBar).
            WindowInsets insets = decor.getRootWindowInsets();
            below = Math.max(insets == null ? 0 : insets.getStableInsetBottom(), HomeBar.height(decor)) + gap;
        }
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) column.getLayoutParams();
        if (params.bottomMargin != below || params.rightMargin != gap) {
            params.bottomMargin = below;
            params.rightMargin = gap;
            column.setLayoutParams(params);
        }
    }

    private static void addButton(Activity activity, LinearLayout column, View button) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(activity, 40), dp(activity, 40));
        if (column.getChildCount() > 0) params.topMargin = dp(activity, SearchBarPosition.SPACING_DP);
        column.addView(button, params);
    }

    private static void removeButtons() {
        LinearLayout column = buttons.get();
        if (column != null && column.getParent() instanceof ViewGroup) ((ViewGroup) column.getParent()).removeView(column);
        buttons = new WeakReference<>(null);
    }

    private static View layersButton(Activity activity, boolean dark) {
        FrameLayout circle = new FrameLayout(activity);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(dark ? 0xFF393939 : 0xFFFFFFFF);
        if (!StockBugFixes.hideOutlines()) background.setStroke(dp(activity, 1), dark ? 0xFF131314 : 0xFFFFFFFF);
        circle.setBackground(background);
        circle.setElevation(dp(activity, 3));
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            circle.setForeground(activity.getDrawable(ripple.resourceId));
        }
        circle.setContentDescription(MapReports.mapsString(activity, "LAYERS_BUTTON_CONTENT_DESCRIPTION", "Layers"));
        circle.setOnClickListener(v -> openLayers(activity));
        ImageView icon = new ImageView(activity);
        int id = activity.getResources().getIdentifier("layers_plus", "drawable", activity.getPackageName());
        if (id != 0) {
            Drawable drawable = activity.getDrawable(id).mutate();
            drawable.setTint(dark ? 0xFFE3E3E3 : 0xFF1F1F1F);
            icon.setImageDrawable(drawable);
        }
        int size = dp(activity, 24);
        circle.addView(icon, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        return circle;
    }

    /**
     * Maps' Layers menu, as a dialog of its own. The patch makes this answer a new one.
     */
    private static Object layersMenu() {
        try {
            return layersFactory == null ? null : layersFactory.invoke(null, false);
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * The name of the menu's method that shows it over a screen. The patch makes this answer it.
     */
    private static String layersShowName() {
        return layersShowNameValue;
    }

    private static void openLayers(Activity activity) {
        try {
            Object menu = layersMenu();
            if (menu == null) return;
            for (Method method : menu.getClass().getMethods()) {
                if (method.getName().equals(layersShowName()) && method.getParameterTypes().length == 1
                        && method.getParameterTypes()[0].isInstance(activity)) {
                    method.invoke(menu, activity);
                    return;
                }
            }
            Log.e(TAG, "Driving screen: the Layers menu has no way to show");
        } catch (Throwable t) {
            Log.e(TAG, "Driving screen: could not open the Layers menu", t);
        }
    }

    /**
     * Driving mode leaves the map tilted. Once the home screen shows after it, the map is turned flat and north up
     * again, the way a tap on the compass does, and then centered on you.
     */
    private static void untilt(Activity activity) {
        if (leftAt == 0) return;
        if (SystemClock.uptimeMillis() - leftAt > 10_000) {
            leftAt = 0;
            return;
        }
        if (!SearchBarPosition.isHome(activity)) return;
        View compass = find(activity, "base_compass_button");
        if (compass == null) return;
        leftAt = 0;
        compass.postDelayed(() -> {
            compass.performClick();
            // The map also keeps you where the car was, near the bottom, until it is centered on you again.
            compass.postDelayed(() -> {
                if (SearchBarPosition.isHome(activity)) SearchBarPosition.recenter();
            }, 800);
        }, 400);
    }

    /**
     * By day Driving mode asks for dark status bar icons, which the black map hides. Maps sets the bar again on the
     * next screen.
     */
    @SuppressWarnings("deprecation")
    private static void lightStatusIcons(Activity activity) {
        View decor = activity.getWindow().getDecorView();
        int flags = decor.getSystemUiVisibility();
        if ((flags & View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR) != 0) {
            decor.setSystemUiVisibility(flags & ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR);
        }
    }

    private static void leave() {
        removeButtons();
        // Containers shared with other screens go back where Maps has them.
        if (!moved.isEmpty()) {
            for (View view : new ArrayList<>(moved.keySet())) move(view, 0);
        }
        if (hidden.isEmpty()) return;
        for (Map.Entry<View, Integer> entry : hidden.entrySet()) entry.getKey().setVisibility(entry.getValue());
        hidden.clear();
    }

    private static void hide(View view) {
        if (view == null || view.getVisibility() == View.GONE) return;
        if (!hidden.containsKey(view)) hidden.put(view, view.getVisibility());
        view.setVisibility(View.GONE);
    }

    /**
     * The sound button is a frame of its own class holding a button and one choice per sound setting. Its class has
     * no name that survives an update, so it is known by that shape.
     */
    private static void hideSoundButton(View view) {
        if (!(view instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) view;
        if (group.getClass().getSuperclass() == FrameLayout.class && group.getChildCount() == 4
                && group.getChildAt(1).getClass() == group.getChildAt(2).getClass()
                && group.getChildAt(2).getClass() == group.getChildAt(3).getClass()) {
            hide(group);
            return;
        }
        for (int i = 0; i < group.getChildCount(); i++) hideSoundButton(group.getChildAt(i));
    }

    /**
     * Whether the home screen's search box is dark. Driving mode switches the app to a day or night look of its own,
     * so for "same as the phone" the phone is asked, not the app.
     */
    private static boolean dark(Context context) {
        Object theme = context.getSharedPreferences("settings_preference", Context.MODE_PRIVATE)
                .getAll().get("dark_mode");
        if ("ON".equals(theme)) return true;
        if ("OFF".equals(theme)) return false;
        UiModeManager phone = context.getSystemService(UiModeManager.class);
        if (phone != null && phone.getNightMode() == UiModeManager.MODE_NIGHT_YES) return true;
        if (phone != null && phone.getNightMode() == UiModeManager.MODE_NIGHT_NO) return false;
        return SettingsStyle.isDark(context);
    }

    /** Makes the destination bar look like the home screen's search box. */
    private static void style(Activity activity, ViewGroup card) {
        boolean dark = dark(activity);
        int height = dp(activity, BAR_HEIGHT_DP);

        ViewGroup.LayoutParams params = card.getLayoutParams();
        if (params instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams layout = (ViewGroup.MarginLayoutParams) params;
            Object top = card.getTag(TAG_TOP);
            if (top == null) {
                top = layout.topMargin;
                card.setTag(TAG_TOP, top);
            }
            int side = dp(activity, SearchBarPosition.SPACING_DP);
            int topMargin = (Integer) top + dp(activity, 6);
            // As the home screen's search box: 8 dp under the status bar. The card is the bar's first part.
            View bar = (View) card.getParent();
            WindowInsets insets = activity.getWindow().getDecorView().getRootWindowInsets();
            if (insets != null && bar != null && bar.isLaidOut()) {
                int[] location = new int[2];
                bar.getLocationInWindow(location);
                topMargin = insets.getStableInsetTop() + dp(activity, HOME_TOP_GAP_DP) - location[1] - bar.getPaddingTop();
            }
            if (layout.height != height || layout.getMarginStart() != side || layout.getMarginEnd() != side
                    || layout.topMargin != topMargin) {
                layout.height = height;
                layout.setMargins(side, topMargin, side, 0);
                layout.setMarginStart(side);
                layout.setMarginEnd(side);
                card.setLayoutParams(layout);
                resized = true;
            }
        }

        Object applied = card.getTag(TAG_BAR);
        String key = dark ? "dark" : "light";
        if (!(applied instanceof Object[]) || !key.equals(((Object[]) applied)[0])
                || card.getBackground() != ((Object[]) applied)[1]) {
            GradientDrawable background = new GradientDrawable();
            background.setColor(dark ? 0xFF393939 : 0xFFFFFFFF);
            background.setCornerRadius(height / 2f);
            card.setBackground(background);
            card.setClipToOutline(true);
            card.setElevation(dp(activity, 3));
            card.setTag(TAG_BAR, new Object[]{key, background});
        }

        if (card.getChildCount() == 0 || !(card.getChildAt(0) instanceof ViewGroup)) return;
        ViewGroup content = (ViewGroup) card.getChildAt(0);
        // The content sits inside the card's padding: it fills the whole card instead.
        card.setClipToPadding(false);
        if (content.getLayoutParams() instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams margins = (ViewGroup.MarginLayoutParams) content.getLayoutParams();
            int left = -card.getPaddingLeft();
            int top = -card.getPaddingTop();
            int right = -card.getPaddingRight();
            int bottom = -card.getPaddingBottom();
            if (margins.leftMargin != left || margins.topMargin != top || margins.rightMargin != right
                    || margins.bottomMargin != bottom) {
                margins.setMargins(left, top, right, bottom);
                content.setLayoutParams(margins);
            }
        }
        if (content.getBackground() != null) content.setBackground(null);

        // In order: the back arrow, "Set Destination" and the menu button, then what Maps may add after them.
        if (content.getChildCount() < 3 || !(content.getChildAt(0) instanceof ViewGroup)
                || !(content.getChildAt(1) instanceof TextView)) return;
        ViewGroup start = (ViewGroup) content.getChildAt(0);
        TextView hint = (TextView) content.getChildAt(1);
        for (int i = 2; i < content.getChildCount(); i++) {
            View button = content.getChildAt(i);
            if (button.getVisibility() != View.GONE) button.setVisibility(View.GONE);
        }
        styleIcon(activity, start, hint);
        styleHint(activity, hint, dark);
        // A tap opens the standard search, not Driving mode's destination search. Maps sets its own listener again
        // when it binds the bar, so it is set every time. Without the search, Maps' listener is left to do its own.
        if (searcher.get() != null || searchProvider != null) hint.setOnClickListener(v -> search());
    }

    private static void search() {
        try {
            Object search = searcher.get();
            if (search == null) {
                // Maps makes it only when something needs it: ask the wrapper that keeps it to the one object.
                Object maker = searchProvider;
                Object cached = MapReports.cachedProvider(maker);
                search = MapReports.get(cached != null ? cached : maker);
            }
            search.getClass().getMethod(searchStartName(), String.class).invoke(search, "");
        } catch (Throwable t) {
            Log.e(TAG, "Driving screen: could not open the search", t);
        }
    }

    /** The search box's icon takes the back arrow's place. A tap on it searches, like one on the hint. */
    private static void styleIcon(Activity activity, ViewGroup start, TextView hint) {
        if (start.getChildCount() == 0 || !(start.getChildAt(0) instanceof ImageView)) return;
        ImageView icon = (ImageView) start.getChildAt(0);
        boolean shown = MorpheSettings.showSearchBarIcon();
        // Without the icon the hint keeps some room before it.
        int width = dp(activity, shown ? ICON_AREA_DP : 20);
        ViewGroup.LayoutParams params = start.getLayoutParams();
        if (params.width != width) {
            params.width = width;
            start.setLayoutParams(params);
        }
        int visibility = shown ? View.VISIBLE : View.GONE;
        if (icon.getVisibility() != visibility) icon.setVisibility(visibility);

        Object applied = icon.getTag(TAG_BAR);
        if (applied == null || applied != icon.getDrawable()) {
            Drawable drawable = searchIcon(activity);
            if (drawable != null) {
                icon.setImageTintList(null);
                icon.clearColorFilter();
                icon.setImageDrawable(drawable);
                icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
                FrameLayout.LayoutParams size = new FrameLayout.LayoutParams(dp(activity, ICON_DP),
                        dp(activity, ICON_DP), android.view.Gravity.CENTER);
                icon.setLayoutParams(size);
                icon.setTag(TAG_BAR, drawable);
            }
        }
        if (start.getTag(TAG_BAR) == null) {
            start.setTag(TAG_BAR, Boolean.TRUE);
            start.setOnClickListener(v -> hint.performClick());
            start.setContentDescription(hintText(activity));
        }
    }

    /** The user's own picture for the search box, the app icon's pin, or a copy of the icon the home screen's box has. */
    private static Drawable searchIcon(Activity activity) {
        if (SearchBarIcon.isCustom(activity)) {
            Bitmap picture = SearchBarIcon.picture(activity);
            if (picture != null) return new BitmapDrawable(activity.getResources(), picture);
        }
        int pin = AppIcon.searchPin(activity);
        if (pin != 0) return activity.getDrawable(pin);
        View box = find(activity, "search_omnibox_text_box");
        if (!(box instanceof ViewGroup)) return null;
        ViewGroup group = (ViewGroup) box;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (!(group.getChildAt(i) instanceof ImageView)) continue;
            Drawable drawable = ((ImageView) group.getChildAt(i)).getDrawable();
            if (drawable == null || drawable.getConstantState() == null) return null;
            return drawable.getConstantState().newDrawable(activity.getResources()).mutate();
        }
        return null;
    }

    private static String hintText(Context context) {
        return MapReports.mapsString(context, "SEARCH_HINT", "Search here");
    }

    private static void styleHint(Activity activity, TextView hint, boolean dark) {
        String text = hintText(activity);
        if (!text.contentEquals(hint.getText())) hint.setText(text);
        int color = dark ? 0xFFABABAB : 0xFF5E5E5E;
        if (hint.getCurrentTextColor() != color) hint.setTextColor(color);
        float size = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 18,
                activity.getResources().getDisplayMetrics());
        if (Math.abs(hint.getTextSize() - size) > 0.5f) {
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
            hint.setTypeface(SettingsStyle.font(activity, "GoogleSansTextRegular"));
        }
    }

    /**
     * At the bottom the bar moves down from the top of Driving mode's screen, and what is under it moves up: by the
     * room the bar leaves above, so the speed and the re-center button stay above the bar.
     */
    private static void place(Activity activity, ViewGroup parts, ViewGroup card, View controls) {
        // The re-center button, which shows after the map is moved, has a container of its own at the bottom.
        View recenter = find(activity, "bottommapoverlay_container");
        if (!SearchBarPosition.atBottom() || card.getHeight() == 0) {
            move(card, 0);
            move(controls, 0);
            if (recenter != null) move(recenter, 0);
            return;
        }
        for (View view = parts; view.getParent() instanceof ViewGroup; view = (View) view.getParent()) {
            ViewGroup parent = (ViewGroup) view.getParent();
            if (parts.getClipChildren()) parts.setClipChildren(false);
            if (parent.getClipChildren()) parent.setClipChildren(false);
        }
        int[] location = new int[2];
        parts.getLocationInWindow(location);
        int top = barBottom(activity) - card.getHeight() - location[1];
        move(card, top - naturalTop(card));
        // The controls end where the screen did; they now end the spacing above the bar.
        int controlsBottom = naturalTop(controls) + controls.getHeight();
        int above = top - dp(activity, SearchBarPosition.SPACING_DP);
        move(controls, Math.min(0, above - controlsBottom));
        if (recenter != null && recenter.getParent() instanceof View) {
            int[] screen = new int[2];
            ((View) recenter.getParent()).getLocationInWindow(screen);
            int recenterBottom = screen[1] + naturalTop(recenter) + recenter.getHeight();
            move(recenter, Math.min(0, above + location[1] - recenterBottom));
        }
    }

    private static int naturalTop(View view) {
        int[] state = moved.get(view);
        // Anywhere else than where it was moved to: Maps has laid it out again since.
        return state != null && state[1] == view.getTop() ? state[0] : view.getTop();
    }

    /** Moves a view down from where Maps put it, or up if negative. */
    private static void move(View view, int distance) {
        if (distance == 0 && !moved.containsKey(view)) return;
        int natural = naturalTop(view);
        int target = natural + distance;
        if (view.getTop() != target) view.offsetTopAndBottom(target - view.getTop());
        if (distance == 0) moved.remove(view);
        else moved.put(view, new int[]{natural, target});
    }

    private static View find(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    private static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }
}
