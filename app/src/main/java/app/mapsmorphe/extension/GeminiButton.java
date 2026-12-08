package app.mapsmorphe.extension;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.Intent;
import android.util.Log;
import android.view.View;

/**
 * The "Ask" (Gemini) button in the navigation footer. Maps shows it only when the Google app accepts the connection,
 * and the Google app refuses a patched Maps, so the patch shows it anyway. Tapping it opens Ask Maps, Maps' own Gemini
 * chat, which works in the patched app, instead of the Google app's voice assistant.
 */
@SuppressWarnings("unused")
public final class GeminiButton {
    private static final String TAG = "MapsMorphe";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String OPEN_ASK_MAPS = "com.google.android.apps.gmm.mapsguide.OPEN_ASKMAPS_MODE";

    private GeminiButton() {}

    /** Injection point: whether the button is shown. Not while Ask Maps is hidden (Morphe → Ads, popups and promos). */
    public static boolean show() {
        return AskMaps.navigationButton();
    }

    /** Injection point: what tapping the button does. */
    public static View.OnClickListener listener() {
        return view -> open(view.getContext());
    }

    private static void open(Context context) {
        try {
            Activity activity = null;
            for (Context c = context; c != null; c = c instanceof ContextWrapper ? ((ContextWrapper) c).getBaseContext() : null) {
                if (c instanceof Activity) {
                    activity = (Activity) c;
                    break;
                }
            }
            if (activity == null) return;
            // The way Maps opens Ask Maps itself: its own screen, asked to show the chat.
            activity.startActivity(new Intent()
                    .setComponent(new ComponentName(activity, MAPS_ACTIVITY))
                    .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    .putExtra(OPEN_ASK_MAPS, true));
        } catch (Throwable t) {
            Log.e(TAG, "Gemini button: could not open Ask Maps", t);
        }
    }
}
