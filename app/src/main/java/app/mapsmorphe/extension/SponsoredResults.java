package app.mapsmorphe.extension;

/**
 * Detects sponsored rows in the search results list, and drops the ad of a place sheet.
 * <p>
 * Search results are server-rendered Elements rows. Each row carries its logging parameters, whose
 * toString() is "UserEvent3Params{..., dataElement=&lt;visual element type&gt;, ...}". The visual element
 * type comes from the server and is 239189 for a sponsored result, 216933 for a regular one.
 */
@SuppressWarnings("unused")
public final class SponsoredResults {
    private static final String SPONSORED_RESULT = "dataElement=239189";

    /**
     * Ad label type of a place that is not sponsored.
     */
    private static final int AD_LABEL_TYPE_NONE = 1;

    /**
     * Injection point.
     *
     * @param item A view model in the search results list.
     * @return If the row is a sponsored result and should be hidden.
     */
    public static boolean isSponsored(Object item) {
        if (item == null || !MorpheSettings.hideSponsoredResults()) return false;
        try {
            String text = String.valueOf(item);
            int index = text.indexOf(SPONSORED_RESULT);
            if (index < 0) return false;
            int end = index + SPONSORED_RESULT.length();
            // Do not match a longer number that starts with the same digits.
            return end >= text.length() || !Character.isDigit(text.charAt(end));
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Injection point for place rows drawn by the app.
     *
     * @param adLabelType Ad label type of the place in the row.
     * @return If the row is a sponsored place and should be hidden.
     */
    public static boolean isSponsoredPlace(int adLabelType) {
        return adLabelType != AD_LABEL_TYPE_NONE && MorpheSettings.hideSponsoredResults();
    }

    /**
     * Injection point: a place sheet asks the place for its advertiser, the name its "Sponsored · By ..." line shows.
     * Without one the line and its "About this ad" menu are not shown.
     *
     * @param advertiser The advertiser, or null when the place is not an ad.
     * @return null while the switch is on.
     */
    public static String placeSheetAd(String advertiser) {
        return MorpheSettings.hideSponsoredResults() ? null : advertiser;
    }
}
