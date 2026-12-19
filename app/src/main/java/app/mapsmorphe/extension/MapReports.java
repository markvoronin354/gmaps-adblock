package app.mapsmorphe.extension;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.Application;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Outline;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.location.LocationManager;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * A report button on the map, like in Waze: adds a report (crash, police, congestion, ...) at your location without
 * starting navigation.
 * <p>
 * Maps only offers reports during navigation, but its report sender needs no route: Android Auto sends reports
 * through it while driving without one. The patch hands the sender to {@link #setReporter}, and the button calls it
 * with the phone's location, the way the navigation's report menu does.
 */
@SuppressWarnings("unused")
public final class MapReports {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    /** The source of a report made from navigation's report button. */
    private static final int SOURCE_REPORT_BUTTON = 2;
    /** A location older than this is looked up again. */
    private static final long LOCATION_MAX_AGE_MS = 60_000;

    /** The report types this button offers, in the order of Maps' report menu. */
    private static final Category[] CATEGORIES = {
            new Category("INCIDENT_CRASH", "crash", 0xFFD93025, "Crash",
                    "SHERPA_INCIDENT_CRASH_SHORT", "REPORTED_CRASH"),
            new Category("INCIDENT_POLICE_PRESENCE", "police", 0xFF1A73E8, "Police",
                    "REPORT_INCIDENT_PROMPT_POLICE", "REPORTED_POLICE"),
            new Category("INCIDENT_MOBILE_CAMERA", "mobile_speed_camera", 0xFF1A73E8, "Speed trap",
                    "REPORT_INCIDENT_PROMPT_SPEED_TRAP", "REPORTED_SPEED_TRAP"),
            new Category("INCIDENT_MOBILE_SPEED_CAMERA", "mobile_speed_camera", 0xFF1A73E8, "Mobile speed camera",
                    "REPORT_INCIDENT_PROMPT_MOBILE_SPEED_CAMERA", "REPORTED_MOBILE_SPEED_CAMERA"),
            new Category("INCIDENT_SUSPECTED_JAM", "jam_v2", 0xFFE37400, "Slowdown",
                    "REPORT_INCIDENT_PROMPT_JAM", "REPORTED_JAM"),
            new Category("INCIDENT_CONSTRUCTION", "construction", 0xFFE37400, "Construction",
                    "REPORT_INCIDENT_PROMPT_CONSTRUCTION", "REPORTED_CONSTRUCTION"),
            new Category("INCIDENT_LANE_CLOSURE", "lane_closure", 0xFFE37400, "Lane closure",
                    "REPORT_INCIDENT_PROMPT_LANE_CLOSURE", "REPORTED_LANE_CLOSURE"),
            new Category("INCIDENT_STALLED_VEHICLE", "stalled_vehicle", 0xFFE37400, "Stalled vehicle",
                    "REPORT_INCIDENT_PROMPT_STALLED_VEHICLE", "REPORTED_STALLED_VEHICLE"),
            new Category("INCIDENT_OBJECT_ON_ROAD", "object_on_road", 0xFFE37400, "Object on road",
                    "REPORT_INCIDENT_PROMPT_OBJECT_ON_ROAD", "REPORTED_OBJECT_ON_ROAD"),
    };

    private static final class Category {
        final String type;
        final String icon;
        final int color;
        final String fallbackLabel;
        final String labelName;
        final String reportedName;

        Category(String type, String icon, int color, String fallbackLabel, String labelName, String reportedName) {
            this.type = type;
            this.icon = icon;
            this.color = color;
            this.fallbackLabel = fallbackLabel;
            this.labelName = labelName;
            this.reportedName = reportedName;
        }

        String label(Context context) {
            return mapsString(context, labelName, fallbackLabel);
        }
    }

    private static final Handler main = new Handler(Looper.getMainLooper());
    private static volatile WeakReference<Object> reporter = new WeakReference<>(null);
    private static boolean registered;
    private static WeakReference<Activity> current = new WeakReference<>(null);
    private static ViewTreeObserver observer;
    private static ViewTreeObserver.OnPreDrawListener frameListener;
    private static WeakReference<View> button = new WeakReference<>(null);
    /** Set while a report is being sent from the button: whether Maps sent it, and the category. */
    private static volatile boolean sent;
    private static volatile Category pending;
    private static volatile Context pendingContext;

    // ---- Injection points ---------------------------------------------------------------------------------------

    /**
     * Whether this build has the report button patch: the patch makes this answer true.
     */
    public static boolean patched() { return MorpheSettings.patched("MapReports"); }

    /**
     * Injection point: end of the report sender's constructor.
     */
    public static void setReporter(Object sender) {
        reporter = new WeakReference<>(sender);
        Log.d(TAG, "Map reports: sender ready");
    }

    /**
     * The id of the provider that makes the report sender. The patch makes this answer it.
     */
    public static volatile int providerIdValue = -1;

    private static int providerId() {
        return providerIdValue;
    }

    private static volatile Object provider;

    /**
     * Injection point: end of the constructor of Maps' provider class, new Provider(component, id).
     */
    public static void setProvider(Object maker, int id) {
        if (id == providerId()) provider = maker;
    }

    /**
     * @return The report sender, made now if nothing made it yet. Maps keeps one sender, cached by a wrapper
     * around the provider in its component; asking the wrapper keeps it to that one.
     */
    private static Object reporter() {
        Object sender = reporter.get();
        if (sender != null) return sender;
        Object maker = provider;
        if (maker == null) return null;
        try {
            Object cached = cachedProvider(maker);
            Object made = get(cached != null ? cached : maker);
            if (made != null && reporter.get() == null) setReporter(made);
            Log.d(TAG, "Map reports: made the sender" + (cached != null ? "" : " without its cache"));
        } catch (Throwable t) {
            Log.e(TAG, "Map reports: could not make the sender", t);
        }
        return reporter.get();
    }

    /** The wrapper in the component that holds the provider and caches what it makes. */
    static Object cachedProvider(Object maker) throws IllegalAccessException {
        for (Field componentField : maker.getClass().getDeclaredFields()) {
            if (Modifier.isStatic(componentField.getModifiers()) || componentField.getType().isPrimitive()) continue;
            componentField.setAccessible(true);
            Object component = componentField.get(maker);
            if (component == null) continue;
            for (Class<?> c = component.getClass(); c != null && c != Object.class; c = c.getSuperclass()) {
                for (Field field : c.getDeclaredFields()) {
                    if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                    field.setAccessible(true);
                    Object value = field.get(component);
                    if (value == null || value == maker) continue;
                    Field[] inner = value.getClass().getDeclaredFields();
                    if (inner.length > 3) continue;
                    for (Field wrapped : inner) {
                        if (Modifier.isStatic(wrapped.getModifiers())) continue;
                        wrapped.setAccessible(true);
                        if (wrapped.get(value) == maker) return value;
                    }
                }
            }
        }
        return null;
    }

    /** Calls the provider's get(): its public method without parameters that returns an Object. */
    static Object get(Object holder) throws Exception {
        for (Method method : holder.getClass().getMethods()) {
            if (method.getParameterTypes().length == 0 && method.getReturnType() == Object.class
                    && !Modifier.isStatic(method.getModifiers()) && method.getDeclaringClass() != Object.class) {
                return method.invoke(holder);
            }
        }
        return null;
    }

    /**
     * Injection point: start of the method that sends a report request.
     */
    public static void sending() {
        sent = true;
    }

    /**
     * Injection point: Maps got the id of a report the server created.
     */
    public static void created(String id) {
        Category category = pending;
        Context context = pendingContext;
        if (category == null || context == null) return;
        pending = null;
        main.post(() -> toast(context, mapsString(context, category.reportedName, category.label(context) + " reported")));
    }

    // ---- The button ---------------------------------------------------------------------------------------------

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
                        if (activity == current.get()) stop();
                    }

                    @Override
                    public void onActivityCreated(Activity activity, Bundle savedInstanceState) {
                    }

                    @Override
                    public void onActivityStarted(Activity activity) {
                    }

                    @Override
                    public void onActivityStopped(Activity activity) {
                    }

                    @Override
                    public void onActivitySaveInstanceState(Activity activity, Bundle outState) {
                    }

                    @Override
                    public void onActivityDestroyed(Activity activity) {
                    }
                });
    }

    private static void start(Activity activity) {
        stop();
        current = new WeakReference<>(activity);
        observer = activity.getWindow().getDecorView().getViewTreeObserver();
        frameListener = () -> {
            try {
                update(activity);
            } catch (Throwable t) {
                Log.e(TAG, "Map reports: could not place the button", t);
                stop();
            }
            return true;
        };
        observer.addOnPreDrawListener(frameListener);
    }

    private static void stop() {
        if (observer != null && observer.isAlive()) observer.removeOnPreDrawListener(frameListener);
        observer = null;
        frameListener = null;
        current = new WeakReference<>(null);
    }

    /**
     * Shows the button above the Layers button while the home screen is shown, and hides it everywhere else. While
     * the map is rotated the compass is above the Layers button, and the report button goes above the compass.
     */
    private static void update(Activity activity) {
        View controlsView = find(activity, "map_controls_container");
        if (!(controlsView instanceof FrameLayout)) return;
        FrameLayout controls = (FrameLayout) controlsView;
        View view = button.get();
        if (view == null || view.getParent() != controls) {
            if (view != null && view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
            view = createButton(activity, isMapDark(activity));
            controls.addView(view, new FrameLayout.LayoutParams(dp(activity, 40), dp(activity, 40), Gravity.TOP | Gravity.START));
            button = new WeakReference<>(view);
        }

        boolean show = MorpheSettings.mapReportButton() && isHome(activity) && controls.isShown();
        int visibility = show ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
        if (!show) return;

        // Maps lays its buttons out from the lowest visible point of the map: above the system's navigation bar
        // and Maps' own tabs. The bottom search bar moves the whole container up, which getTop() includes.
        View decor = activity.getWindow().getDecorView();
        WindowInsets insets = decor.getRootWindowInsets();
        if (insets == null) return;
        int[] location = new int[2];
        controls.getLocationInWindow(location);
        int naturalTop = location[1] - controls.getTop();
        int bottom = decor.getHeight() - insets.getStableInsetBottom() - naturalTop;
        View footer = find(activity, "footer_container");
        if (footer != null && footer.isShown() && footer.getHeight() > 0) {
            int[] footerLocation = new int[2];
            footer.getLocationInWindow(footerLocation);
            bottom = Math.min(bottom, footerLocation[1] - naturalTop);
        }
        // The locate button is the spacing above that point and from the side, and Layers the spacing above it. Both
        // are 40dp.
        int space = SearchBarPosition.SPACING_DP;
        int locateBottom = bottom - dp(activity, space);
        // Stock Maps keeps the Layers button at the top (the module can't move it down): right above the locate button.
        int top = locateBottom - dp(activity, 40 + space + 40);
        if (SearchBarPosition.compassVisible()) top -= dp(activity, 40 + space);
        // The bottom search bar raises the buttons from the bottom of this container.
        top -= SearchBarPosition.controlsLift();
        int left = controls.getWidth() - dp(activity, space) - dp(activity, 40);
        if (LayersButton.active()) {
            // The Layers button above the locate button is a square of its own (see LayersButton): this is above
            // it, a circle in the middle of its width.
            int edge = LayersButton.edgeDp();
            int square = LayersButton.sizeDp();
            int gap = LayersButton.gapDp();
            top = bottom - SearchBarPosition.controlsLift() - dp(activity, edge + square + gap + square + gap + 40);
            left = controls.getWidth() - controls.getPaddingRight() - dp(activity, edge) - dp(activity, (square - 40) / 2)
                    - dp(activity, 40) - controls.getPaddingLeft();
        }

        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
        if (params.topMargin != top || params.leftMargin != left) {
            params.topMargin = top;
            params.leftMargin = left;
            view.setLayoutParams(params);
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    static View createButton(Activity activity, boolean dark) {
        FrameLayout circle = new FrameLayout(activity);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        // The colors of Maps' small round buttons, such as Layers: their outline only while Maps draws one (in the
        // light theme it doesn't show).
        background.setColor(dark ? 0xFF393939 : 0xFFFFFFFF);
        if (!StockBugFixes.hideOutlines()) background.setStroke(dp(activity, 1), dark ? 0xFF131314 : 0xFFFFFFFF);
        circle.setBackground(background);
        circle.setElevation(dp(activity, 3));
        circle.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setOval(0, 0, view.getWidth(), view.getHeight());
            }
        });
        circle.setClipToOutline(true);
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            circle.setForeground(activity.getDrawable(ripple.resourceId));
        }
        circle.setContentDescription(mapsString(activity, "MENU_SHOW_REPORT_INCIDENT", "Add a report"));
        circle.setOnClickListener(v -> showMenu(activity, dark));

        ImageView icon = new ImageView(activity);
        // One color, like the icons of the other buttons.
        icon.setImageDrawable(SettingsStyle.icon(activity, "add_triangle_rond100", dark ? 0xFFE3E3E3 : 0xFF1F1F1F));
        icon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconSize = dp(activity, 24);
        circle.addView(icon, new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER));
        return circle;
    }

    // ---- The menu -----------------------------------------------------------------------------------------------

    private static void showMenu(Activity activity, boolean dark) {
        if (reporter() == null) {
            toast(activity, "Reports aren't ready yet. Try again in a moment.");
            return;
        }
        int primary = dark ? 0xFFE3E3E3 : 0xFF1F1F1F;

        Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 16));
        GradientDrawable background = new GradientDrawable();
        background.setColor(dark ? 0xFF1E1F20 : 0xFFFFFFFF);
        float radius = dp(activity, 28);
        background.setCornerRadii(new float[]{radius, radius, radius, radius, 0, 0, 0, 0});
        sheet.setBackground(background);

        View handle = new View(activity);
        GradientDrawable handleShape = new GradientDrawable();
        handleShape.setColor(dark ? 0x66FFFFFF : 0x33000000);
        handleShape.setCornerRadius(dp(activity, 2));
        handle.setBackground(handleShape);
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(activity, SettingsStyle.HANDLE_WIDTH_DP), dp(activity, SettingsStyle.HANDLE_HEIGHT_DP));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(activity, 16);
        sheet.addView(handle, handleParams);

        TextView title = new TextView(activity);
        SettingsStyle.text(title, SettingsStyle.FONT_BRAND, 22, primary);
        title.setText(mapsString(activity, "MENU_SHOW_REPORT_INCIDENT", "Add a report"));
        title.setPadding(dp(activity, 8), 0, dp(activity, 8), dp(activity, 16));
        sheet.addView(title);

        List<Category> categories = available(activity);
        LinearLayout row = null;
        for (int i = 0; i < categories.size(); i++) {
            if (i % 3 == 0) {
                row = new LinearLayout(activity);
                row.setOrientation(LinearLayout.HORIZONTAL);
                sheet.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT));
            }
            Category category = categories.get(i);
            row.addView(tile(activity, category, primary, () -> {
                dialog.dismiss();
                report(activity, category);
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        // Keep the last row's tiles the same width as the others.
        while (row != null && row.getChildCount() < 3) {
            row.addView(new View(activity), new LinearLayout.LayoutParams(0, 1, 1));
        }

        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                // Clear of the gesture bar, like Maps' own sheets.
                sheet.setOnApplyWindowInsetsListener((v, windowInsets) -> {
                    int bottomInset = windowInsets.getInsets(WindowInsets.Type.navigationBars()).bottom;
                    v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), dp(activity, 16) + bottomInset);
                    return windowInsets;
                });
            }
        }
        dialog.show();
    }

    private static View tile(Activity activity, Category category, int textColor, Runnable onClick) {
        LinearLayout tile = new LinearLayout(activity);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER_HORIZONTAL);
        tile.setPadding(dp(activity, 4), dp(activity, 8), dp(activity, 4), dp(activity, 12));
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            tile.setBackgroundResource(ripple.resourceId);
        }
        tile.setOnClickListener(v -> onClick.run());

        FrameLayout circle = new FrameLayout(activity);
        circle.setBackground(SettingsStyle.circle(category.color));
        ImageView icon = new ImageView(activity);
        Drawable drawable = drawable(activity, "morphe_report_" + category.icon);
        if (drawable == null) drawable = SettingsStyle.icon(activity, "warning", Color.WHITE);
        icon.setImageDrawable(drawable);
        circle.addView(icon, new FrameLayout.LayoutParams(dp(activity, 52), dp(activity, 52), Gravity.CENTER));
        tile.addView(circle, new LinearLayout.LayoutParams(dp(activity, 60), dp(activity, 60)));

        TextView label = new TextView(activity);
        SettingsStyle.text(label, SettingsStyle.FONT_TEXT, 14, textColor);
        label.setText(category.label(activity));
        label.setGravity(Gravity.CENTER_HORIZONTAL);
        label.setMaxLines(2);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setPadding(0, dp(activity, 8), 0, 0);
        tile.addView(label);
        return tile;
    }

    // ---- Sending ------------------------------------------------------------------------------------------------

    private static void report(Activity activity, Category category) {
        Location location = lastLocation(activity);
        if (location != null) {
            send(activity, category, location);
            return;
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            toast(activity, "Couldn't find your location");
            return;
        }
        toast(activity, "Finding your location…");
        try {
            LocationManager manager = activity.getSystemService(LocationManager.class);
            String provider = manager.isProviderEnabled(LocationManager.GPS_PROVIDER)
                    ? LocationManager.GPS_PROVIDER : LocationManager.NETWORK_PROVIDER;
            CancellationSignal cancel = new CancellationSignal();
            main.postDelayed(cancel::cancel, 15_000);
            manager.getCurrentLocation(provider, cancel, activity.getMainExecutor(), found -> {
                if (found == null) toast(activity, "Couldn't find your location");
                else send(activity, category, found);
            });
        } catch (SecurityException | IllegalArgumentException e) {
            toast(activity, "Couldn't find your location");
        }
    }

    /**
     * @return The newest location a provider found in the last minute, or null.
     */
    private static Location lastLocation(Context context) {
        try {
            LocationManager manager = context.getSystemService(LocationManager.class);
            Location best = null;
            for (String provider : manager.getProviders(true)) {
                Location location = manager.getLastKnownLocation(provider);
                if (location == null) continue;
                if (best == null || location.getTime() > best.getTime()) best = location;
            }
            if (best == null || System.currentTimeMillis() - best.getTime() > LOCATION_MAX_AGE_MS) return null;
            return best;
        } catch (SecurityException e) {
            return null;
        }
    }

    private static void send(Activity activity, Category category, Location location) {
        Object sender = reporter();
        if (sender == null) {
            toast(activity, "Reports aren't ready yet. Try again in a moment.");
            return;
        }
        try {
            Method send = sendMethod(sender.getClass());
            Class<?>[] types = send.getParameterTypes();
            Object point = point(types[0], location.getLatitude(), location.getLongitude());
            Object type = enumConstant(types[1], category.type);
            if (point == null || type == null) throw new IllegalStateException("Report types not found");
            Float heading = location.hasBearing() ? location.getBearing() : Float.NaN;

            sent = false;
            pending = category;
            pendingContext = activity.getApplicationContext();
            send.setAccessible(true);
            send.invoke(sender, point, type, heading, null, false, SOURCE_REPORT_BUTTON, null, null);
            if (!sent) {
                pending = null;
                toast(activity, category.label(activity) + " reports aren't available here");
                return;
            }
            Log.d(TAG, "Map reports: sent " + category.type);
            Context context = activity.getApplicationContext();
            main.postDelayed(() -> {
                if (pending == category) {
                    pending = null;
                    toast(context, "Couldn't confirm the report. Check your connection.");
                }
            }, 20_000);
        } catch (Throwable t) {
            pending = null;
            Log.e(TAG, "Map reports: could not send", t);
            toast(activity, "Couldn't send the report");
        }
    }

    /**
     * @return The report types Maps offers here, or all of them if that can't be told.
     */
    private static List<Category> available(Context context) {
        List<Category> all = new ArrayList<>();
        for (Category category : CATEGORIES) all.add(category);
        Object sender = reporter.get();
        if (sender == null) return all;
        try {
            Class<?> typeClass = sendMethod(sender.getClass()).getParameterTypes()[1];
            // The sender checks a report type against Maps' list of report types with one of these lookups,
            // depending on how the list came from the server. Each answers null for a type that isn't offered.
            Object types = null;
            List<Method> lookups = new ArrayList<>();
            for (Field field : sender.getClass().getDeclaredFields()) {
                if (Modifier.isStatic(field.getModifiers()) || field.getType().isPrimitive()) continue;
                List<Method> found = lookups(field.getType(), typeClass);
                if (found.size() >= 2) {
                    field.setAccessible(true);
                    types = field.get(sender);
                    lookups = found;
                    break;
                }
            }
            if (types == null) return all;
            List<Category> offered = new ArrayList<>();
            for (Category category : CATEGORIES) {
                Object type = enumConstant(typeClass, category.type);
                if (type == null) continue;
                for (Method lookup : lookups) {
                    Object result;
                    try {
                        result = lookup.invoke(types, type);
                    } catch (Throwable ignored) {
                        continue;
                    }
                    if (result != null) {
                        offered.add(category);
                        break;
                    }
                }
            }
            Log.d(TAG, "Map reports: " + offered.size() + " report types offered");
            return offered.isEmpty() ? all : offered;
        } catch (Throwable t) {
            Log.e(TAG, "Map reports: could not read the report types", t);
            return all;
        }
    }

    private static List<Method> lookups(Class<?> owner, Class<?> typeClass) {
        List<Method> lookups = new ArrayList<>();
        for (Class<?> c = owner; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method method : c.getDeclaredMethods()) {
                Class<?>[] parameters = method.getParameterTypes();
                if (parameters.length == 1 && parameters[0] == typeClass && !method.getReturnType().isPrimitive()
                        && method.getReturnType() != Void.TYPE && !Modifier.isStatic(method.getModifiers())) {
                    method.setAccessible(true);
                    lookups.add(method);
                }
            }
        }
        return lookups;
    }

    private static Method sendMethod(Class<?> owner) throws NoSuchMethodException {
        for (Method method : owner.getDeclaredMethods()) {
            Class<?>[] p = method.getParameterTypes();
            if (p.length == 8 && p[2] == Float.class && p[3] == String.class && p[4] == boolean.class
                    && p[5] == int.class && p[6] == String.class && p[7] == String.class) {
                return method;
            }
        }
        throw new NoSuchMethodException("report sender");
    }

    /** Maps' point class, made by its static (latitude, longitude) factory. */
    private static Object point(Class<?> pointClass, double latitude, double longitude) throws Exception {
        for (Method method : pointClass.getDeclaredMethods()) {
            Class<?>[] p = method.getParameterTypes();
            if (Modifier.isStatic(method.getModifiers()) && method.getReturnType() == pointClass && p.length == 2
                    && p[0] == double.class && p[1] == double.class) {
                method.setAccessible(true);
                return method.invoke(null, latitude, longitude);
            }
        }
        return null;
    }

    private static Object enumConstant(Class<?> enumClass, String name) {
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) return null;
        for (Object constant : constants) {
            if (((Enum<?>) constant).name().equals(name)) return constant;
        }
        return null;
    }

    // ---- Quick report buttons -----------------------------------------------------------------------------------

    /** The report types a quick report button can be made for, as {type, label}, in the order Maps offers them. */
    static List<String[]> quickChoices() {
        List<String[]> choices = new ArrayList<>();
        for (Category category : CATEGORIES) choices.add(new String[]{category.type, category.fallbackLabel});
        return choices;
    }

    private static Category categoryOf(String type) {
        for (Category category : CATEGORIES) if (category.type.equals(type)) return category;
        return null;
    }

    /** Maps' name for the report type, in the phone's language. */
    static String quickLabel(Context context, String type) {
        Category category = categoryOf(type);
        return category == null ? type : category.label(context);
    }

    /** The report type's icon in its color, for a button on navigation's round buttons. */
    static Drawable quickIcon(Context context, String type) {
        Category category = categoryOf(type);
        if (category == null) return null;
        Drawable drawable = drawable(context, "morphe_report_" + category.icon);
        if (drawable == null) return null;
        drawable = drawable.mutate();
        drawable.setTint(category.color);
        return new SizedDrawable(drawable, dp(context, 48));
    }

    /** Reports the type at your location with one tap, as the report menu does. */
    static void quickReport(Activity activity, String type) {
        Category category = categoryOf(type);
        if (category == null) return;
        if (reporter() == null) {
            toast(activity, "Reports aren't ready yet. Try again in a moment.");
            return;
        }
        report(activity, category);
    }

    /** A drawable drawn at one size, whatever its own. */
    private static final class SizedDrawable extends Drawable {
        private final Drawable inner;
        private final int size;

        SizedDrawable(Drawable inner, int size) {
            this.inner = inner;
            this.size = size;
        }

        @Override
        public void draw(android.graphics.Canvas canvas) {
            android.graphics.Rect b = getBounds();
            int left = b.centerX() - size / 2, top = b.centerY() - size / 2;
            inner.setBounds(left, top, left + size, top + size);
            inner.draw(canvas);
        }

        @Override public int getIntrinsicWidth() { return size; }
        @Override public int getIntrinsicHeight() { return size; }
        @Override public void setAlpha(int alpha) { inner.setAlpha(alpha); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { inner.setColorFilter(filter); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    // ---- Helpers ------------------------------------------------------------------------------------------------

    /** The same test as the bottom search bar's: the search box shows its hint. */
    private static boolean isHome(Activity activity) {
        return SearchBarPosition.isHome(activity);
    }

    /** Maps' map buttons follow the map's colors, which are dark in the dark theme. */
    private static boolean isMapDark(Activity activity) {
        return SettingsStyle.isDark(activity);
    }

    private static View find(Activity activity, String name) {
        int id = activity.getResources().getIdentifier(name, "id", activity.getPackageName());
        return id == 0 ? null : activity.findViewById(id);
    }

    private static Drawable drawable(Context context, String name) {
        int id = context.getResources().getIdentifier(name, "drawable", context.getPackageName());
        if (id == 0) return null;
        try {
            return context.getDrawable(id);
        } catch (Throwable t) {
            return null;
        }
    }

    static String mapsString(Context context, String name, String fallback) {
        int id = context.getResources().getIdentifier(name, "string", context.getPackageName());
        if (id == 0) return fallback;
        try {
            return context.getString(id);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static void toast(Context context, String text) {
        main.post(() -> Toast.makeText(context, text, Toast.LENGTH_SHORT).show());
    }

    private static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }
}
