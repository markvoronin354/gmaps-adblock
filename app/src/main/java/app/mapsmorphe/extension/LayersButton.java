package app.mapsmorphe.extension;

import android.app.Activity;
import android.graphics.Outline;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.lang.ref.WeakReference;

/**
 * With the search bar at the bottom, Maps' own Layers button is left out (it sits at the top of the map's buttons, in a
 * Compose column of its own, apart from the locate button), and this button takes its place: the same size, shape,
 * color and distance from the screen's edge as the locate button, right above it.
 * <p>
 * Where Maps puts the locate button is known on the home screen: 16 dp above and from the side of the lowest point
 * its buttons are laid out from, which is raised above the search bar (see {@link SearchBarPosition}). Over a place's
 * sheet or anywhere else that is not known, so the button stays at the top, where Maps put its own.
 */
public final class LayersButton {
    private static final String TAG = "MapsMorphe";
    /** The locate button: a rounded square of 48 dp with 16 dp corners, 16 dp from the screen's edge. */
    private static final int SIZE_DP = 48;
    private static final int RADIUS_DP = 16;
    private static final int EDGE_DP = 16;
    /** Between Maps' own buttons in a column. */
    private static final int GAP_DP = 8;

    private static volatile boolean hooked;
    private static volatile boolean visible = true;
    private static WeakReference<View> button = new WeakReference<>(null);

    private LayersButton() {}

    /** The patch has Maps' own Layers button left out, so this one has to show. */
    public static void hooked() {
        hooked = true;
    }

    /** Whether this button stands in for Maps' own. */
    static boolean active() {
        return hooked && SearchBarPosition.atBottom();
    }

    /**
     * Injection point: Maps' Layers button is about to be composed.
     *
     * @param shown Whether Maps shows it now.
     * @return Whether to leave it out.
     */
    public static boolean skip(boolean shown) {
        visible = shown;
        return active();
    }

    static int sizeDp() {
        return SIZE_DP;
    }

    static int edgeDp() {
        return EDGE_DP;
    }

    static int gapDp() {
        return GAP_DP;
    }

    /**
     * Keeps the button in the map's buttons, where it belongs.
     *
     * @param mapsBottom The lowest point Maps lays its buttons out from, in the screen's coordinates, or -1 where
     *                   that is not where the locate button is.
     */
    static void update(Activity activity, FrameLayout controls, int mapsBottom) {
        if (!active()) {
            remove();
            return;
        }
        boolean dark = SettingsStyle.isDark(activity);
        View view = button.get();
        if (view == null || view.getParent() != controls || !Boolean.valueOf(dark).equals(view.getTag(TAG_KEY))) {
            remove();
            view = create(activity, dark);
            view.setTag(TAG_KEY, dark);
            controls.addView(view, new FrameLayout.LayoutParams(dp(activity, SIZE_DP), dp(activity, SIZE_DP)));
            button = new WeakReference<>(view);
        }
        boolean show = visible && controls.isShown();
        int visibility = show ? View.VISIBLE : View.GONE;
        if (view.getVisibility() != visibility) view.setVisibility(visibility);
        if (!show) return;

        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) view.getLayoutParams();
        int edge = dp(activity, EDGE_DP);
        int gravity;
        int top = 0;
        int bottom = 0;
        if (mapsBottom >= 0) {
            // The container ends where its padding says, which already includes the raise: the locate button is
            // laid out from the container's natural bottom, so the same distance from it puts this one above it.
            gravity = Gravity.BOTTOM | Gravity.END;
            bottom = controls.getHeight() - mapsBottom + edge + dp(activity, SIZE_DP + GAP_DP);
        } else {
            gravity = Gravity.TOP | Gravity.END;
            WindowInsets insets = controls.getRootWindowInsets();
            int bar = insets == null ? 0 : insets.getInsets(WindowInsets.Type.statusBars()
                    | WindowInsets.Type.displayCutout()).top;
            top = bar + dp(activity, GAP_DP) - controls.getPaddingTop();
        }
        if (params.gravity != gravity || params.topMargin != top || params.bottomMargin != bottom
                || params.rightMargin != edge) {
            params.gravity = gravity;
            params.topMargin = top;
            params.bottomMargin = bottom;
            params.rightMargin = edge;
            view.setLayoutParams(params);
        }
    }

    private static final int TAG_KEY = 0x6d6c6179;

    private static void remove() {
        View view = button.get();
        if (view != null && view.getParent() instanceof ViewGroup) ((ViewGroup) view.getParent()).removeView(view);
        button = new WeakReference<>(null);
    }

    private static View create(Activity activity, boolean dark) {
        FrameLayout square = new FrameLayout(activity);
        int radius = dp(activity, RADIUS_DP);
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.RECTANGLE);
        background.setCornerRadius(radius);
        // The locate button's colors.
        background.setColor(dark ? 0xFF393939 : 0xFFFFFFFF);
        square.setBackground(background);
        square.setElevation(dp(activity, 2));
        square.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), radius);
            }
        });
        square.setClipToOutline(true);
        TypedValue ripple = new TypedValue();
        if (activity.getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            square.setForeground(activity.getDrawable(ripple.resourceId));
        }
        square.setContentDescription(MapReports.mapsString(activity, "LAYERS_BUTTON_CONTENT_DESCRIPTION", "Layers"));
        square.setOnClickListener(v -> DrivingScreen.openLayers(activity));

        ImageView icon = new ImageView(activity);
        int id = activity.getResources().getIdentifier("layers_plus", "drawable", activity.getPackageName());
        if (id != 0) {
            try {
                Drawable drawable = activity.getDrawable(id).mutate();
                drawable.setTint(dark ? 0xFFE3E3E3 : 0xFF1F1F1F);
                icon.setImageDrawable(drawable);
            } catch (Throwable t) {
                Log.w(TAG, "Layers button: no icon", t);
            }
        }
        int size = dp(activity, 24);
        square.addView(icon, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
        return square;
    }

    private static int dp(Activity activity, int dp) {
        return Math.round(dp * activity.getResources().getDisplayMetrics().density);
    }
}
