package app.mapsmorphe.extension;

import android.content.Context;
import android.util.Log;
import android.widget.Toast;

/**
 * The driving mode button: once the map is centered on you, the locate button shows a car arrow instead of the
 * compass, and a tap on it starts driving mode instead of compass mode.
 */
@SuppressWarnings("unused")
public final class DrivingMode {
    private static final String TAG = "MapsMorphe";
    /** The locate button's state in which a tap would turn on compass mode. */
    private static final String COMPASS_STATE = "EnterFollowMe";
    /** The car arrow, which the patch adds. */
    private static final String ICON = "morphe_ic_driving_mode";
    private static final String DESCRIPTION = "Driving mode";

    private static Boolean enabled;

    /**
     * Whether this build has the driving mode button patch: the patch makes this answer true.
     */
    public static boolean patched() { return MorpheSettings.patched("DrivingMode"); }

    /**
     * Read once, as the button is only drawn again when its state changes. The setting needs a restart.
     */
    private static synchronized boolean enabled() {
        if (enabled == null) {
            if (MorpheSettings.context() == null) return false;
            enabled = patched() && MorpheSettings.drivingModeButton();
        }
        return enabled;
    }

    /** Whether the locate button in this state is the driving mode button. */
    static boolean replaces(String state) {
        return COMPASS_STATE.equals(state) && enabled();
    }

    static int iconId() {
        Context context = MorpheSettings.context();
        if (context == null) return 0;
        // The Morphe build adds its own car arrow; without it, one of Maps' own navigation arrows.
        for (String name : new String[] {ICON, "quantum_gm_ic_navigation_vd_theme_24", "quantum_ic_navigation_vd_theme_24",
                "quantum_gm_ic_navigation_black_24", "quantum_ic_navigation_black_24", "quantum_gm_ic_directions_car_vd_theme_24"}) {
            int id = context.getResources().getIdentifier(name, "drawable", context.getPackageName());
            if (id != 0) return id;
        }
        return 0;
    }

    static String description() {
        return DESCRIPTION;
    }

    /**
     * Injection point: the id of each image the map's locate button is about to draw.
     */
    public static int icon(int id) {
        try {
            if (!enabled()) return id;
            Context context = MorpheSettings.context();
            if (id != context.getResources().getIdentifier("follow_me", "drawable", context.getPackageName())) {
                return id;
            }
            int arrow = iconId();
            return arrow == 0 ? id : arrow;
        } catch (Throwable t) {
            Log.e(TAG, "Driving mode: could not change the icon", t);
            return id;
        }
    }

    /**
     * Injection point: each description the map's locate button reads out.
     */
    public static String label(String label) {
        try {
            if (!enabled()) return label;
            Context context = MorpheSettings.context();
            int compass = context.getResources()
                    .getIdentifier("ACCESSIBILITY_ENTER_COMPASS_MODE", "string", context.getPackageName());
            return compass != 0 && context.getString(compass).equals(label) ? DESCRIPTION : label;
        } catch (Throwable t) {
            Log.e(TAG, "Driving mode: could not change the description", t);
            return label;
        }
    }

    /**
     * Injection point: a tap on the locate button, in the state it is in.
     *
     * @return If the tap was handled here, so Maps must not turn on compass mode.
     */
    public static boolean tapped(Enum<?> state) {
        try {
            if (state == null || !replaces(state.name())) return false;
            enter(MorpheSettings.context());
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Driving mode: could not handle the tap", t);
            return false;
        }
    }

    /**
     * Starts Maps' Driving mode: the phone version of Android Auto's navigation without a destination. Google only
     * offers it through a shortcut it turns off in many regions, but the link that shortcut opens starts it anywhere.
     */
    static final String LINK = "google.navigation:/?free=1&mode=d";

    static void enter(Context context) {
        try {
            context.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(LINK))
                    .setPackage(context.getPackageName())
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.e(TAG, "Driving mode: could not start", t);
            Toast.makeText(context, "Couldn't start Driving mode", Toast.LENGTH_SHORT).show();
        }
    }
}
