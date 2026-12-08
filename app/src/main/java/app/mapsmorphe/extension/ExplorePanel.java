package app.mapsmorphe.extension;

import android.util.Log;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

/**
 * The panel at the bottom of the Explore tab ("Local vibe", "Latest in ...").
 */
@SuppressWarnings("unused")
public final class ExplorePanel {
    private static final String TAG = "MapsMorphe";

    /**
     * Injection point: the state Maps is about to start the Explore panel in.
     *
     * @return The hidden state if the panel is turned off, otherwise the state Maps chose.
     */
    public static Enum<?> state(Enum<?> state) {
        try {
            if (state == null) return state;
            // With the search bar at the bottom there is no room for the panel.
            if (MorpheSettings.showExplorePanel() && !SearchBarPosition.atBottom()) return state;
            // The constants are looked up through the fields, as the enum's methods can be renamed or removed.
            for (Field field : state.getDeclaringClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) || field.getType() != state.getDeclaringClass()) continue;
                field.setAccessible(true);
                Enum<?> constant = (Enum<?>) field.get(null);
                if (constant != null && "HIDDEN".equals(constant.name())) return constant;
            }
            Log.e(TAG, "Explore panel: no hidden state");
        } catch (Throwable t) {
            Log.e(TAG, "Explore panel: could not hide", t);
        }
        return state;
    }
}
