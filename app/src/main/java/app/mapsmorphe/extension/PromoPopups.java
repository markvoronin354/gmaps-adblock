package app.mapsmorphe.extension;

import android.util.Log;

import java.util.Arrays;
import java.util.List;

/**
 * Promotional sheets, dialogs and tooltips.
 */
@SuppressWarnings("unused")
public final class PromoPopups {
    private static final String TAG = "MapsMorphe";

    /**
     * Notices turned down whatever their priority, by the id Maps gives them: "Welcome to Google Maps navigation"
     * and "How navigation data makes Maps better", both shown when navigation first starts, and the "New! Maps in
     * dark theme" dialog with its tips, which ask for a theme (the Follow phone theme patch makes that unneeded).
     */
    private static final List<String> BLOCKED_IDS = Arrays.asList("NAVIGATION_WELCOME", "NAVIGATION_PRIVACY_DISCLOSURE",
            "DARK_MODE_FIRST_RUN_DIALOG", "DARK_MODE_USER_EDUCATION_TUTORIAL", "DARK_MODE_USER_EDUCATION_TOOLTIP");

    /**
     * Injection point: Maps is about to build the feedback card of the arrival sheet.
     *
     * @return If the card is left out.
     */
    public static boolean hideTripSurvey() {
        try {
            if (!MorpheSettings.hidePromoPopups()) return false;
            Log.d(TAG, "Left out the trip feedback card");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Promo popups: could not check the trip feedback card", t);
            return false;
        }
    }

    /**
     * Injection point: Maps is about to consider showing a promo.
     *
     * @return If this promo is one of {@link #BLOCKED_IDS}.
     */
    public static boolean blockById(Enum<?> id) {
        try {
            if (id == null || !BLOCKED_IDS.contains(id.name()) || !MorpheSettings.hidePromoPopups()) return false;
            Log.d(TAG, "Blocked a popup (" + id.name() + ")");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Promo popups: could not check a promo", t);
            return false;
        }
    }

    /**
     * Injection point: Maps is about to consider showing a promo.
     *
     * @return If the promo is turned down. Apart from the above, legally required and critical ones are allowed.
     */
    public static boolean block(Enum<?> priority) {
        try {
            if (priority == null || !MorpheSettings.hidePromoPopups()) return false;
            String name = priority.name();
            if (!"HIGH".equals(name) && !"LOW".equals(name)) return false;
            Log.d(TAG, "Blocked a promo popup (" + name + ")");
            return true;
        } catch (Throwable t) {
            Log.e(TAG, "Promo popups: could not check a promo", t);
            return false;
        }
    }
}
