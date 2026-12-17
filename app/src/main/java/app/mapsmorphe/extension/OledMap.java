package app.mapsmorphe.extension;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.RenderEffect;
import android.graphics.RuntimeShader;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The OLED map: the black map of Maps' power saving screen, as a layer of the normal map. A tile in the Layers menu
 * turns it on and off.
 * <p>
 * Each map has a style chooser with a flag the power saving screen sets, which picks the black style. While OLED is
 * on, the chooser reads that flag as set. Satellite and terrain still come first, as they do there.
 * <p>
 * The style's colors are Google's own, out of reach: the finished picture of the map is recolored instead. The map
 * is drawn in a SurfaceView, whose picture no color change reaches, so with OLED on the renderer is given a
 * TextureView over it to draw into. The route turns white and the roads
 * lose their lighter edges. Navigation's turn card turns black.
 * <p>
 * The black style takes hold at once; the surface and navigation's 3D view once Maps has started again, which is
 * offered when the setting changes.
 */
@SuppressWarnings("unused")
public final class OledMap {
    private static final String TAG = "MapsMorphe";

    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    /**
     * The recoloring, a pixel at a time. The roads are two grays, a fill of 46 and an edge of 95 out of 255: what lies
     * between becomes the fill.
     * <p>
     * The route is purple, which nothing else on this map is: a fill of (131, 90, 235) inside a darker border of
     * (108, 38, 200). Its fill becomes white and its border black, which keeps an outline around the white turn arrow
     * drawn on the route. Anti-aliased edges are blends of those two colors and the gray under them, so each pixel is
     * taken apart: red, green and blue give how much of it is route (from blue minus green), how much of that is
     * fill rather than border (from the ratio of red minus green to blue minus green) and what gray lies under it.
     * They are put together again as a gray, so the edge fades smoothly instead of leaving purple or dark pixels
     * wherever a threshold was crossed.
     * <p>
     * The location puck is a blue disc, (46, 80, 194), drawn see-through over roads and the route, which show through
     * it. Blue pixels (blue clearly above green, green above red) become that one color, scaled by how bright they are so the disc's
     * edge still fades out; only the bright white dot in its middle is left as it is.
     */
    private static final String SHADER = ""
            + "uniform shader content;\n"
            + "half4 main(float2 at) {\n"
            + "    half4 c = content.eval(at);\n"
            + "    float r = c.r, g = c.g, b = c.b;\n"
            + "    float top = max(r, max(g, b));\n"
            + "    float low = min(r, min(g, b));\n"
            + "    if (g - r > 0.03 && b - g > 0.12) {\n"
            + "        float v = min(1.0, top / 0.76);\n"
            + "        float keep = smoothstep(0.88, 0.97, top);\n"
            + "        float3 disc = float3(0.1804, 0.3137, 0.7608) * v;\n"
            + "        return half4(half3(mix(disc, float3(r, g, b), keep)), c.a);\n"
            + "    }\n"
            + "    float p = b - g;\n"
            + "    if (p < 0.02 || r - g < -0.01) {\n"
            + "        if (top - low < 0.02 && top > 0.19 && top < 0.40) return half4(half3(0.1804), c.a);\n"
            + "        return c;\n"
            + "    }\n"
            + "    float rho = clamp((r - g) / p, 0.0, 0.6);\n"
            + "    float white = clamp((0.275 - 0.635 * rho) / (0.114 - 0.066 * rho), 0.0, 1.0);\n"
            + "    float t = clamp(p / (0.635 - 0.066 * white), 0.0, 1.0);\n"
            + "    float under = clamp((g - t * (0.149 + 0.204 * white)) / max(1.0 - t, 0.05), 0.0, 1.0);\n"
            + "    if (under > 0.19 && under < 0.40) under = 0.1804;\n"
            + "    return half4(half3(mix(under, white, t)), c.a);\n"
            + "}\n";

    /** The views the maps are drawn in. */
    private static final Map<View, Boolean> mapViews = new WeakHashMap<>();
    /** The TextureViews renderers draw into instead. */
    private static final Map<TextureView, Boolean> overlays = new WeakHashMap<>();
    private static final Handler main = new Handler(Looper.getMainLooper());
    /** The parts of the turn card made black, with the tint they had. */
    private static final Map<View, ColorStateList> blackened = new WeakHashMap<>();
    private static boolean registered;
    private static Activity current;
    private static ViewTreeObserver.OnPreDrawListener frameListener;
    /** The turn card's id, -1 until looked up. */
    private static int pagerId = -1;

    /** The style choosers of the maps made so far. */
    private static final Map<Object, Boolean> choosers = new WeakHashMap<>();

    /**
     * The patch replaces this method to answer yes.
     */
    public static boolean patched() { return MorpheSettings.patched("OledMap"); }

    /**
     * The name of the chooser's method that answers whether it may choose a style now: not while satellite or terrain
     * show. The patch makes this answer it.
     */
    /** Set by the Xposed module. */
    public static volatile String mayStyle = "";
    public static volatile String restyle = "";

    private static String mayStyleName() {
        return mayStyle;
    }

    /**
     * The name of the chooser's method that chooses the style again and gives it to the map. The patch makes this
     * answer it.
     */
    private static String restyleName() {
        return restyle;
    }

    /**
     * Injection point: the constructor of a map's style chooser.
     */
    public static void chooser(Object chooser) {
        synchronized (choosers) {
            choosers.put(chooser, Boolean.TRUE);
        }
    }

    /**
     * Injection point: the power saving flag, as the chooser reads it to pick a style.
     */
    public static boolean powerSaving(boolean flag) {
        return flag || on();
    }

    /**
     * Injection point: whether navigation shows its 3D view. That view has daylight, sky, buildings and trees of its
     * own, drawn over the black map, so it is off while OLED is on. The user's choice is left as it is.
     */
    public static boolean navigation3d(boolean enabled) {
        return enabled && !on();
    }

    /**
     * Injection point: the constructor of a map's view.
     */
    public static void mapView(View view) {
        synchronized (mapViews) {
            mapViews.put(view, Boolean.TRUE);
        }
    }

    /**
     * Injection point: the view a map's renderer is about to draw into. With OLED on, a map of Maps gets a
     * TextureView over its view to draw into instead. It is decided here, once for each map: swapping a running
     * renderer's surface froze Maps. With OLED off nothing is changed, as navigation's 3D view needs the view as it is.
     */
    public static View surface(View view) {
        try {
            boolean map;
            synchronized (mapViews) {
                map = mapViews.containsKey(view);
            }
            if (!map || !on() || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return view;
            TextureView texture = new TextureView(view.getContext());
            synchronized (mapViews) {
                overlays.put(texture, Boolean.TRUE);
            }
            recolor(texture);
            // Right over the map's view, which still takes the touches, wherever Maps puts that.
            WeakReference<View> under = new WeakReference<>(view);
            view.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View attached) {
                    attached.post(() -> cover(under.get(), texture));
                }

                @Override public void onViewDetachedFromWindow(View detached) { }
            });
            view.addOnLayoutChangeListener((changed, l, t, r, b, ol, ot, or, ob) -> cover(changed, texture));
            main.post(() -> cover(under.get(), texture));
            return texture;
        } catch (Throwable t) {
            Log.e(TAG, "OLED map: could not change the map's surface", t);
            return view;
        }
    }

    /**
     * Lays the TextureView over the map's view. It goes in the parent's overlay, not among its children: Maps'
     * container for a map insists on having one child, and stops short of opening navigation when it has two.
     */
    private static void cover(View view, TextureView texture) {
        if (view == null || !(view.getParent() instanceof ViewGroup) || view.getWidth() == 0) return;
        ((ViewGroup) view.getParent()).getOverlay().add(texture);
        texture.measure(View.MeasureSpec.makeMeasureSpec(view.getWidth(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(view.getHeight(), View.MeasureSpec.EXACTLY));
        texture.layout(view.getLeft(), view.getTop(), view.getRight(), view.getBottom());
    }

    /** The recoloring goes with the setting; it takes hold of a map only where {@link #surface} gave it one. */
    private static void recolor(TextureView texture) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        texture.setRenderEffect(on()
                ? RenderEffect.createRuntimeShaderEffect(new RuntimeShader(SHADER), "content") : null);
    }

    /** The surfaces and 3D navigation are as they were chosen at the start until Maps starts again. */
    private static void offerRestart() {
        Activity activity = current;
        if (activity == null) return;
        new SettingsStyle.DialogBuilder(activity)
                .setTitle("Restart required")
                .setMessage("Restart Maps to finish changing the map")
                .setPositiveButton("Restart", (dialog, which) -> MorpheSettingsActivity.restartApp(activity))
                .setNegativeButton("Not now", null)
                .show();
    }

    public static synchronized void register(Context context) {
        // Called from Application.attach, before getApplicationContext() is set: the Application itself counts.
        Context appContext = context instanceof Application ? context : context.getApplicationContext();
        if (registered || !(appContext instanceof Application)) return;
        registered = true;
        ((Application) appContext).registerActivityLifecycleCallbacks(
                new Application.ActivityLifecycleCallbacks() {
                    @Override
                    public void onActivityResumed(Activity activity) {
                        if (MAPS_ACTIVITY.equals(activity.getClass().getName())) watch(activity);
                    }

                    @Override
                    public void onActivityPaused(Activity activity) {
                        if (activity == current) unwatch();
                    }

                    @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) { }
                    @Override public void onActivityStarted(Activity activity) { }
                    @Override public void onActivityStopped(Activity activity) { }
                    @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) { }
                    @Override public void onActivityDestroyed(Activity activity) { }
                });
    }

    private static void watch(Activity activity) {
        unwatch();
        current = activity;
        frameListener = () -> {
            try {
                updateTurnCard(activity);
            } catch (Throwable t) {
                Log.e(TAG, "OLED map: could not color the turn card", t);
                unwatch();
            }
            return true;
        };
        activity.getWindow().getDecorView().getViewTreeObserver().addOnPreDrawListener(frameListener);
    }

    private static void unwatch() {
        if (current != null && frameListener != null) {
            current.getWindow().getDecorView().getViewTreeObserver().removeOnPreDrawListener(frameListener);
        }
        current = null;
        frameListener = null;
    }

    /** Navigation's turn card, teal as Maps draws it, is black while OLED is on. */
    private static void updateTurnCard(Activity activity) {
        if (!on()) {
            if (blackened.isEmpty()) return;
            for (Map.Entry<View, ColorStateList> entry : blackened.entrySet()) {
                entry.getKey().setBackgroundTintList(entry.getValue());
            }
            blackened.clear();
            return;
        }
        // Before every frame: the id is looked up once.
        if (pagerId < 0) pagerId = activity.getResources().getIdentifier("trip_pager_container", "id", activity.getPackageName());
        View pager = pagerId == 0 ? null : activity.findViewById(pagerId);
        if (pager != null && pager.getParent() instanceof View) blacken((View) pager.getParent());
    }

    private static void blacken(View view) {
        ColorStateList black = ColorStateList.valueOf(0xFF000000);
        if (view.getBackground() != null) {
            ColorStateList tint = view.getBackgroundTintList();
            if (tint == null || tint.getDefaultColor() != 0xFF000000 || !blackened.containsKey(view)) {
                if (!blackened.containsKey(view)) blackened.put(view, tint);
                view.setBackgroundTintList(black);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) blacken(group.getChildAt(i));
        }
    }

    static boolean on() {
        return patched() && MorpheSettings.get(MorpheSettings.OLED_MAP);
    }

    /** Has every map choose its style again, after the setting changed. */
    static void apply() {
        List<TextureView> textures;
        synchronized (mapViews) {
            textures = new ArrayList<>(overlays.keySet());
        }
        for (TextureView texture : textures) recolor(texture);
        offerRestart();
        List<Object> all;
        synchronized (choosers) {
            all = new ArrayList<>(choosers.keySet());
        }
        for (Object chooser : all) {
            try {
                Class<?> type = chooser.getClass();
                if (Boolean.TRUE.equals(type.getMethod(mayStyleName()).invoke(chooser))) {
                    type.getMethod(restyleName()).invoke(chooser);
                }
            } catch (Throwable t) {
                Log.e(TAG, "OLED map: could not restyle the map", t);
            }
        }
    }
}
