package app.mapsmorphe.extension;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.IntentSender;
import android.os.Bundle;
import android.util.Log;

/**
 * Prompts that Google Play services asks Maps to open, such as the one to turn on accurate location.
 */
@SuppressWarnings("unused")
public final class ResolutionPrompts {
    private static final String TAG = "MapsMorphe";

    /**
     * Injection point: replaces Activity.startIntentSenderForResult().
     * <p>
     * MicroG-RE can hand out a prompt that no screen answers, and Android then throws
     * ActivityNotFoundException, which Maps does not catch. It is reported as a prompt that could not be sent,
     * which every caller of the replaced method already has to handle.
     */
    public static void start(Activity activity, IntentSender intent, int requestCode, Intent fillInIntent,
                             int flagsMask, int flagsValues, int extraFlags, Bundle options)
            throws IntentSender.SendIntentException {
        try {
            activity.startIntentSenderForResult(
                    intent, requestCode, fillInIntent, flagsMask, flagsValues, extraFlags, options);
        } catch (ActivityNotFoundException e) {
            Log.w(TAG, "Nothing can open a Google Play services prompt, skipping it", e);
            throw new IntentSender.SendIntentException(e);
        }
    }
}
