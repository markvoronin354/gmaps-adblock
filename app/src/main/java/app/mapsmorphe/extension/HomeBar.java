package app.mapsmorphe.extension;

import android.content.res.Configuration;
import android.content.res.Resources;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;

/**
 * The home bar at the bottom of the screen: the system's navigation bar, or with gesture navigation the strip the
 * gesture handle is drawn in.
 * <p>
 * Phones report that strip as the navigation bar's inset (15 dp). Samsung's tablets with gesture navigation and the
 * taskbar off draw the handle in the same strip but report a navigation bar 0 px tall, so anything placed above "the
 * bar" lands on the handle. The strip's height is then the system's own {@code navigation_bar_height}, which the
 * gesture navigation overlay sets: 15 dp, or 0 dp with the handle hidden.
 */
final class HomeBar {
    private static final int GESTURAL = 2;
    /** Samsung's own gesture navigation overlay. */
    private static final int SEC_GESTURAL = 3;
    /** The resource ids, looked up once: {interaction mode, height, height in landscape}, -1 before. */
    private static int modeId = -1, heightId, landscapeId;

    private HomeBar() {
    }

    /** The home bar's height in pixels: the navigation bar's inset, or the handle's strip when the inset leaves it out. */
    static int height(View view) {
        WindowInsets insets = view == null ? null : view.getRootWindowInsets();
        if (insets == null || Build.VERSION.SDK_INT < 30) return 0;
        int bar = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
        return bar > 0 ? bar : uncounted(view, insets);
    }

    /** The height of a gesture handle's strip the window insets leave out, in pixels, or 0. */
    static int uncounted(View view) {
        WindowInsets insets = view == null ? null : view.getRootWindowInsets();
        if (insets == null || Build.VERSION.SDK_INT < 30) return 0;
        return insets.getInsets(WindowInsets.Type.navigationBars()).bottom > 0 ? 0 : uncounted(view, insets);
    }

    private static int uncounted(View view, WindowInsets insets) {
        if (Build.VERSION.SDK_INT < 30) return 0;
        // Buttons to tap are a bar of buttons, which is always counted. A window that doesn't reach the bottom of the
        // screen (split screen) has no gesture strip at its bottom; a hidden bar (full screen) has no handle.
        if (insets.getInsets(WindowInsets.Type.tappableElement()).bottom > 0
                || insets.getInsets(WindowInsets.Type.mandatorySystemGestures()).bottom == 0
                || !insets.isVisible(WindowInsets.Type.navigationBars())) return 0;
        Resources res = view.getResources();
        if (modeId < 0) {
            heightId = res.getIdentifier("navigation_bar_height", "dimen", "android");
            landscapeId = res.getIdentifier("navigation_bar_height_landscape", "dimen", "android");
            modeId = res.getIdentifier("config_navBarInteractionMode", "integer", "android");
        }
        if (modeId == 0) return 0;
        int interaction = res.getInteger(modeId);
        if (interaction != GESTURAL && interaction != SEC_GESTURAL) return 0;
        boolean landscape = res.getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int id = landscape && landscapeId != 0 ? landscapeId : heightId;
        return id == 0 ? 0 : Math.max(0, res.getDimensionPixelSize(id));
    }
}
