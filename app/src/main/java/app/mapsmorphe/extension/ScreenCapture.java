package app.mapsmorphe.extension;

import android.app.Activity;
import android.os.Build;

import java.util.concurrent.Executor;

/**
 * Maps registers screen capture callbacks (Android 14 and up) that open its share sheet the moment a screenshot is
 * taken, which also breaks the system's scrolling screenshot. Each registration comes here instead and is left out
 * while the sheet is hidden, so Maps never hears of screenshots. Ported from bearinmindcat's morphe-patches (GPLv3).
 * <p>
 * Its own class: the callback type is Android 14's.
 */
@SuppressWarnings("unused")
public final class ScreenCapture {
    private ScreenCapture() {
    }

    /** In place of {@code activity.registerScreenCaptureCallback(executor, callback)}. */
    public static void register(Activity activity, Executor executor, Object callback) {
        if (MorpheSettings.hideScreenshotShare() || Build.VERSION.SDK_INT < 34) return;
        activity.registerScreenCaptureCallback(executor, (Activity.ScreenCaptureCallback) callback);
    }
}
