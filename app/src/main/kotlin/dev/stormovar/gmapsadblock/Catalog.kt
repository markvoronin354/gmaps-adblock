package dev.stormovar.gmapsadblock

/**
 * Every feature of the module, shown as a switch in the settings app and read by the hooks in Maps.
 * Kept free of Xposed classes, so the settings app can load it.
 */
data class FeatureInfo(
    val key: String,
    val title: String,
    val summary: String,
    val category: String,
    val default: Boolean = true,
)

object Catalog {
    const val PREFS = "settings"
    const val MAPS = "com.google.android.apps.maps"

    const val ADS = "Ads"
    const val CLUTTER = "Popups and clutter"
    const val SEARCH = "Search bar"
    const val DISPLAY = "Display"

    val features = listOf(
        FeatureInfo("promoted_pins", "Hide promoted pins",
            "Removes the square ad pins from the map, and the \"Square pins are ads\" tip.", ADS),
        FeatureInfo("sponsored_results", "Hide sponsored results",
            "Removes sponsored places from search results.", ADS),
        FeatureInfo("place_sheet_ad", "Hide place sheet ad",
            "Removes the \"Sponsored · By ...\" line and its About this ad menu from place sheets.", ADS),

        FeatureInfo("ask_maps", "Hide Ask Maps",
            "Removes Maps' Gemini chat: the Ask action of place sheets and the Ask Maps buttons Maps turns on itself.", CLUTTER),
        FeatureInfo("order_buttons", "Hide order buttons",
            "Removes the Order chip and button for ordering food through Google from place sheets.", CLUTTER),
        FeatureInfo("add_place_rows", "Hide add place rows",
            "Removes \"Add a missing place\" and \"Add your business\" from place sheets.", CLUTTER),
        FeatureInfo("business_row", "Hide business row",
            "Hides the preview row of businesses at an address on its place sheet. The Directory button still lists them.",
            CLUTTER, default = false),
        FeatureInfo("promo_popups", "Hide promo popups",
            "Stops promotional popups and tips, the first-navigation notices and the arrival feedback card. " +
                "Legally required and critical notices still show.", CLUTTER),
        FeatureInfo("screenshot_share", "Hide screenshot share sheet",
            "Maps no longer opens its share sheet when you take a screenshot, so scrolling screenshots work.", CLUTTER),
        FeatureInfo("local_vibe", "Hide Local vibe panel",
            "Hides the panel of local places and news at the bottom of the Explore tab.", CLUTTER),
        FeatureInfo("maps_logo", "Hide Google Maps logo",
            "Removes the \"Google Maps\" logo from the bottom left of the map.", CLUTTER),

        FeatureInfo("voice_button", "Hide voice search button",
            "Removes the microphone from the search bar.", SEARCH),
        FeatureInfo("lens_button", "Hide Lens button",
            "Removes the Google Lens button from the search bar.", SEARCH),

        FeatureInfo("follow_phone_theme", "Follow phone theme",
            "Maps is light or dark with the phone until a theme is picked in Maps' own settings.", DISPLAY),
        FeatureInfo("high_refresh_rate", "Highest refresh rate",
            "Asks for the screen's fastest refresh rate, such as 120 Hz, instead of Maps' 60 Hz.",
            DISPLAY, default = false),
    )

    val categories get() = features.map { it.category }.distinct()
}
