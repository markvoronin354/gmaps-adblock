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
    /** A heading inside the page, for related switches. */
    val group: String = "",
    /** The switch this one only matters under: shown dimmed while that one is off. */
    val parent: String? = null,
    /** "text" or "number" for a field instead of a switch. */
    val input: String? = null,
)

object Catalog {
    const val PREFS = "settings"
    const val MAPS = "com.google.android.apps.maps"

    /** The master switch for every Ask Maps / Gemini button; the hooks and the extension both read it. */
    const val REMOVE_GEMINI = "remove_gemini"

    const val ADS = "Ads"
    const val CLUTTER = "Popups and clutter"
    const val SEARCH = "Search"
    const val DISPLAY = "Display"
    const val PROFILE = "Profile popup"
    const val TABS = "Bottom navigation bar"
    const val NAVIGATION = "Navigation and driving"
    const val BADGES = "Search badges"

    private val hiddenBadges = setOf(
        "More", "Restaurants", "Bars", "Coffee", "Brunch", "Dessert", "Delivery", "Gyms", "Art", "Nightlife",
        "Live music", "Movies", "Museums", "Beauty supplies", "Electronics", "Car dealers", "Home & garden", "Apparel",
        "Sporting goods", "Convenience stores", "Beauty salons", "Car rental", "Car repair", "Dry cleaning",
        "Charging stations", "Mail & shipping", "Pharmacies",
    )

    val WAZE_KINDS = listOf("Police", "Crashes", "Hazards", "Traffic jams", "Road closures and construction",
        "Speed cameras", "Everything else")

    private val raw = listOf(
        FeatureInfo("promoted_pins", "Hide promoted pins",
            "Removes the square ad pins from the map, and the \"Square pins are ads\" tip.", ADS),
        FeatureInfo("sponsored_results", "Hide sponsored results",
            "Removes sponsored places from search results.", ADS),
        FeatureInfo("place_sheet_ad", "Hide place sheet ad",
            "Removes the \"Sponsored · By ...\" line and its About this ad menu from place sheets.", ADS),

        FeatureInfo(REMOVE_GEMINI, "Remove Gemini everywhere",
            "One switch for every Ask Maps button: the Ask action and \"Know before you go\" card of place sheets, the " +
                "buttons in search results and directions, the Ask Maps badge under the search box and the sparkle " +
                "button of the navigation screen. Overrides Hide Ask Maps, Hide Gemini button and the Ask Maps badge. " +
                "Changes need Restart Maps.", CLUTTER, default = false),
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

        FeatureInfo("morphe_search_bar_at_bottom", "Search bar at the bottom (experimental)",
            "Moves the search bar and badges to the bottom of the map and hides the Directions button. " +
                "The compass and Layers button stay where Maps puts them.", SEARCH, default = false),
        FeatureInfo("voice_button", "Hide voice search button",
            "Removes the microphone from the search bar.", SEARCH),
        FeatureInfo("lens_button", "Hide Lens button",
            "Removes the Google Lens button from the search bar.", SEARCH),

        FeatureInfo("follow_phone_theme", "Follow phone theme",
            "Maps is light or dark with the phone until a theme is picked in Maps' own settings.", DISPLAY),
        FeatureInfo("high_refresh_rate", "Highest refresh rate",
            "Asks for the screen's fastest refresh rate, such as 120 Hz, instead of Maps' 60 Hz.",
            DISPLAY, default = false),
        FeatureInfo("nav_refresh_cap", "Own refresh rate in navigation",
            "Navigation ignores Highest refresh rate and runs at the rate below, to save battery on a long drive. " +
                "The black screens (power saving screen, OLED map) run at 30 Hz at most. " +
                "Rates your screen does not have are greyed out in the list. " +
                "The log (Share log) says what the screen ran at.", APPEARANCE),
        FeatureInfo("morphe_nav_refresh_rate", "Navigation refresh rate", "", APPEARANCE,
            // Saved as an index into this list, and into NavRefreshRate.CHOICES_HZ: new rates only go at the end.
            // The settings app shows them sorted, the ones the screen lacks greyed out.
            input = "choice:Same as everywhere|60 Hz|30 Hz|24 Hz|15 Hz|10 Hz|" +
                "144 Hz|120 Hz|90 Hz|80 Hz|72 Hz|48 Hz|40 Hz|20 Hz"),
        FeatureInfo("morphe_match_navigation_theme", "Match navigation to app theme",
            "Changing Maps' theme also sets navigation's day or night colors.", DISPLAY),
        FeatureInfo("search_box_clear", "Search box clear button only while typing",
            "Over search results and places, whose sheet has its own ✕, the search box leaves its ✕ out.", SEARCH),
        FeatureInfo("morphe_keep_account_sheet_open", "Keep account sheet open",
            "Returning from Settings leaves the account sheet open instead of dropping back to the map.", CLUTTER),

        FeatureInfo("profile_popup", "Customize profile popup",
            "Hides the parts of the popup from your profile picture that are switched off below.", PROFILE),
    ) + profileParts() + listOf(
        FeatureInfo("navigation_bar", "Customize navigation bar",
            "Applies the switches below to the bar with Explore, You and Contribute.", TABS),
        FeatureInfo("morphe_show_navigation_bar", "Show the navigation bar",
            "Off: the map runs to the bottom of the screen.", TABS, default = false),
        FeatureInfo("morphe_show_explore_tab", "Explore tab", "", TABS),
        FeatureInfo("morphe_show_you_tab", "You tab", "Saved lists live here.", TABS),
        FeatureInfo("morphe_show_contribute_tab", "Contribute tab", "", TABS),
        FeatureInfo("morphe_show_search_tab", "Search tab", "An extra tab that opens the search box.", TABS, default = false),
        FeatureInfo("morphe_show_tab_labels", "Tab labels", "Off: larger icons without names.", TABS),

        FeatureInfo("morphe_power_saving_mode", "Power saving mode",
            "Turning the screen off and on during navigation shows Maps' black power saving screen, as on Pixels.",
            NAVIGATION, default = false),
        FeatureInfo("morphe_power_saving_show_speed", "Show your speed on the power saving screen", "", NAVIGATION, default = false),
        FeatureInfo("morphe_power_saving_show_limit", "Show the speed limit on the power saving screen", "", NAVIGATION, default = false),
        FeatureInfo("morphe_power_saving_immersive", "Immersive mode on the power saving screen",
            "Hides the status and navigation bars. Swipe from an edge to see them.", NAVIGATION, default = false),
        FeatureInfo("morphe_oled_map", "OLED map",
            "The black map of the power saving screen on the normal map. Needs a Maps restart.", DISPLAY, default = false),
        FeatureInfo("morphe_driving_mode_button", "Driving mode button",
            "Once the map is centered on you, the locate button starts Driving mode instead of compass mode.",
            NAVIGATION, default = false),
        FeatureInfo("driving_screen", "Rework Driving mode's screen",
            "The search bar opens the standard search, the controls stay, and it gets the report and Layers buttons.",
            NAVIGATION),
        FeatureInfo("hide_nav_gemini", "Hide Gemini button",
            "Removes the blue sparkle (Gemini) button next to the trip summary at the bottom of the navigation screen. " +
                "Separate from Hide Ask Maps, which leaves the button alone; Remove Gemini everywhere turns it on too.",
            NAVIGATION),
        FeatureInfo("morphe_map_report_button", "Report button on the map",
            "Report a crash, police or a hazard without starting navigation, like in Waze.", NAVIGATION, default = false),
        FeatureInfo("navigation_buttons", "Choose navigation buttons",
            "Applies the switches below to the round buttons on the right of the navigation screen.", NAVIGATION, default = false),
        FeatureInfo("morphe_power_saving_button", "Power saving button",
            "A moon button that opens the power saving screen.", NAVIGATION, default = false),
        FeatureInfo("morphe_show_compass_button", "Compass", "", NAVIGATION),
        FeatureInfo("morphe_show_search_button", "Search along the route", "", NAVIGATION, default = false),
        FeatureInfo("morphe_show_sound_button", "Sound", "", NAVIGATION),
        FeatureInfo("morphe_show_route_preview_button", "Route preview", "", NAVIGATION, default = false),
        FeatureInfo("morphe_show_report_button", "Add a report", "", NAVIGATION, default = false),
        FeatureInfo("morphe_theme_floating", "Floating theme",
            "Maps' bars, sheets and menus float as rounded cards over the map. Turn on the parts below.", APPEARANCE, default = false),
        FeatureInfo("morphe_floating_search_bar", "Floating search bar",
            "On the search page the search box floats above the keyboard, over the suggestions.", APPEARANCE),
        FeatureInfo("morphe_floating_navigation_dock", "Floating navigation dock", "Navigation's bottom sheet as a floating card.", APPEARANCE),
        FeatureInfo("morphe_floating_sheets", "Floating sheets", "", APPEARANCE),
        FeatureInfo("morphe_floating_directions_preview", "Floating directions preview", "", APPEARANCE),
        FeatureInfo("morphe_floating_layers_menu", "Floating Layers menu", "", APPEARANCE),
        FeatureInfo("morphe_floating_tab_bar", "Floating tab bar",
            "Needs Customize navigation bar on, with the bar shown.", APPEARANCE),
        FeatureInfo("morphe_dock_above_home_bar", "Rest on the home bar",
            "The bottom card sits right on the gesture bar instead of a gap above it.", APPEARANCE),
        FeatureInfo("morphe_fill_camera_cutout", "Fill the camera cutout",
            "In landscape, Maps fills the strip beside the front camera, as it does in portrait.", APPEARANCE, default = false),
        FeatureInfo("morphe_restyle_maps_settings", "Restyle Maps' settings",
            "Maps' own settings pages in the Expressive style.", APPEARANCE, default = false),
        FeatureInfo("morphe_expressive_settings_pages", "Expressive settings pages", "", APPEARANCE),
        FeatureInfo("morphe_expressive_layers_menu", "Expressive Layers menu", "", APPEARANCE),
        FeatureInfo("map_labels_tile", "Labels tile in Map details",
            "Adds a Labels tile to the Layers menu's Map details, to show or hide your custom labels, the blue flags, " +
                "on the map. Works without Camera and Waze alerts.", APPEARANCE),
        FeatureInfo("morphe_labels_on_map", "Show custom labels on the map",
            "What the Labels tile turns on and off.", APPEARANCE),
        FeatureInfo("search_suggestions", "Tidy search suggestions",
            "Applies the switches below to the suggestions page.", SEARCH, default = false),
        FeatureInfo("morphe_hide_search_shortcuts", "Hide search shortcuts", "", SEARCH),
        FeatureInfo("morphe_hide_suggestion_arrows", "Hide the ↖ arrows", "", SEARCH),
        FeatureInfo("morphe_show_search_bar_icon", "Search bar icon",
            "Shows an icon at the start of the search bar.", SEARCH, default = false),
        FeatureInfo("morphe_round_search_bar_icon", "Round icon", "", SEARCH, default = false),
        FeatureInfo("morphe_proxy_on", "Send Maps through a proxy",
            "Maps' own traffic, map data included, goes through this HTTP proxy, for example Orbot's 127.0.0.1:8118 " +
                "for Tor. Map data never falls back to a direct connection: if the proxy stops, Maps stops loading.",
            PRIVACY, default = false),
        FeatureInfo("morphe_proxy_host", "Proxy host", "For example 127.0.0.1", PRIVACY, input = "text"),
        FeatureInfo("morphe_proxy_port", "Proxy port", "For example 8118", PRIVACY, input = "number"),
        FeatureInfo("speeding_chime", "Speeding chime",
            "A chime when your speed passes the limit during navigation, as in Waze. Quiet while navigation is muted.",
            WAZE, default = false),
        FeatureInfo("morphe_speeding_chime", "When to chime", "", WAZE,
            input = "choice:Off|At the limit|When the speedometer turns red|Well over the limit"),
        FeatureInfo("external_data", "Camera and Waze alerts",
            "Lets the switches below work: alerts and pins on Maps' own map. Changes here need Restart Maps.", WAZE),
        FeatureInfo("morphe_speed_cameras", "Speed cameras",
            "Chimes and shows a note for a speed or red light camera ahead. Downloads the cameras near you from " +
                "OpenStreetMap.", WAZE, default = false),
        FeatureInfo("morphe_speed_cameras_on_map", "Speed cameras on the map", "", WAZE),
        FeatureInfo("morphe_flock_cameras", "Flock cameras",
            "Flock and other license plate readers, as DeFlock maps them. Downloads the ones near you from " +
                "OpenStreetMap.", WAZE, default = false),
        FeatureInfo("morphe_flock_cameras_on_map", "Flock cameras on the map",
            "Also a tile in the Layers menu's Map details.", WAZE),
        FeatureInfo("morphe_flock_cameras_chime", "Chime for a Flock camera ahead", "", WAZE),
        FeatureInfo("morphe_avoid_flock_cameras", "Avoid Flock cameras",
            "Steers driving directions around them: a camera-free way is worked out with BRouter, an OpenStreetMap " +
                "router, and Maps asks Google again for a route through it. Your route's start and end go to brouter.de. " +
                "A detour more than half again as long is dropped.", WAZE, default = false),
        FeatureInfo("morphe_camera_download_area", "Camera download area", "", WAZE,
            input = "choice:About 25 km|About 75 km|About 125 km|About 175 km"),
        FeatureInfo("morphe_waze_alerts", "Alerts from Waze",
            "Police and other reports from Waze on this phone, shown as pins with a chime as one comes up ahead. " +
                "Needs a Waze patched with Share alerts with Maps, signed in and open (the background is enough).",
            WAZE, default = false),
        FeatureInfo("morphe_waze_alerts_on_map", "Waze alerts on the map", "", WAZE),
        FeatureInfo("morphe_waze_alerts_chime", "Chime for a Waze alert ahead", "", WAZE),
        FeatureInfo("morphe_start_waze_with_maps", "Start Waze with Maps",
            "Runs Waze in the background while Maps is open.", WAZE, default = false),
    ) + wazeKinds() + listOf(
        FeatureInfo("round_map_buttons", "Round locate button",
            "Draws the locate button as a small round button, like Layers and the compass.", APPEARANCE),
        FeatureInfo("morphe_stock_bug_fixes", "Fix the search badges",
            "Pulling the row of search badges past its end no longer cuts the first badge off in a straight line, " +
                "and the badges lose the thin outline the search box does not have.",
            APPEARANCE),
        FeatureInfo("remove_telemetry", "Remove telemetry",
            "Stops ad impression and click pings and turns Firebase Analytics off.", PRIVACY),
        FeatureInfo("driving_shortcut", "Driving mode shortcut",
            "Adds Driving to Maps' icon menu (touch and hold the icon): navigation without a destination.",
            NAVIGATION, default = false),
        FeatureInfo(APPLE_LINKS, "Open Apple Maps links",
            "Opens maps.apple.com links in Maps. Turning it on opens Android's Open by default page for this app: " +
                "add the links there.", PRIVACY, default = false),
        FeatureInfo("morphe_sort_by_distance", "Sort search results by distance",
            "Nearest places first, unless you pick another order.", SEARCH, default = false),

        FeatureInfo("search_badges", "Customize search badges",
            "Leaves out the badges under the search box that are switched off below.", BADGES),
        FeatureInfo("morphe_show_ask_maps_badge", "Ask Maps", "", BADGES, default = false),
    ) + badges()


    /** One switch per kind of Waze alert, folded into Morphe's bit mask by the hooks. */
    const val WAZE_KIND = "morphe_waze_kind:"

    private fun wazeKinds() = WAZE_KINDS.mapIndexed { i, label -> FeatureInfo("$WAZE_KIND$i", label, "", WAZE, default = i == 0) }

    private fun badges() = (listOf(
        "Home", "Work", "Gas", "Groceries", "Hotels", "Parks", "Things to do", "Shopping", "Hospitals & clinics",
        "ATMs", "Takeout", "Transit",
    ) + hiddenBadges).map { FeatureInfo("morphe_show_badge:$it", it, "", BADGES, default = it !in hiddenBadges) }

    private fun profileParts() = listOf(
        "email" to "Email address", "avatar" to "Profile picture", "greeting" to "Greeting",
        "manage_account" to "Manage your Google Account", "switch_account" to "Switch account",
        "incognito" to "Incognito mode", "profile" to "Your profile", "timeline" to "Your Timeline",
        "location_sharing" to "Location sharing", "offline_maps" to "Offline maps", "add_business" to "Add your business",
        "your_data" to "Your data in Maps", "personalization" to "Personalization",
        "connected_content" to "Connected Content Apps", "help" to "Help & feedback",
        "more_from_app" to "\"More from this app\" heading", "privacy_policy" to "Privacy Policy", "terms" to "Terms of Service",
    ).map { (id, title) -> FeatureInfo("morphe_show_profile:$id", title, "", PROFILE) }

    const val PLACES = "Place sheets"
    const val APPEARANCE = "Appearance"
    const val PRIVACY = "Privacy and location"
    const val WAZE = "Waze and cameras"
    const val APPLE_LINKS = "apple_maps_links"

    /** Which page, heading and parent switch each feature goes under. */
    private fun arrange(f: FeatureInfo): FeatureInfo {
        val k = f.key
        return when {
            k in setOf("ask_maps", "order_buttons", "add_place_rows", "business_row") -> f.copy(category = PLACES)
            k in setOf("morphe_search_bar_at_bottom", "voice_button", "lens_button", "search_box_clear") -> f.copy(category = SEARCH, group = "Search bar")
            k == "morphe_sort_by_distance" -> f.copy(category = SEARCH, group = "Results")
            k == "search_badges" -> f.copy(category = SEARCH, group = "Badges under the search bar")
            k == "morphe_show_ask_maps_badge" || k.startsWith("morphe_show_badge:") ->
                f.copy(category = SEARCH, group = "Badges under the search bar", parent = "search_badges")
            k == "morphe_keep_account_sheet_open" -> f.copy(category = CLUTTER)
            k == "high_refresh_rate" || k == "nav_refresh_cap" -> f.copy(category = APPEARANCE, group = "Refresh rate")
            k == "morphe_nav_refresh_rate" -> f.copy(category = APPEARANCE, group = "Refresh rate", parent = "nav_refresh_cap")
            k in setOf("follow_phone_theme", "morphe_match_navigation_theme", "morphe_oled_map") ->
                f.copy(category = APPEARANCE)
            k.startsWith("morphe_show_profile:") -> f.copy(parent = "profile_popup")
            f.category == TABS && k != "navigation_bar" -> f.copy(parent = "navigation_bar")
            k == "morphe_power_saving_mode" -> f.copy(category = NAVIGATION, group = "Power saving screen")
            k.startsWith("morphe_power_saving_show") || k == "morphe_power_saving_immersive" ->
                f.copy(category = NAVIGATION, group = "Power saving screen", parent = "morphe_power_saving_mode")
            k in setOf("morphe_driving_mode_button", "driving_screen") -> f.copy(category = NAVIGATION, group = "Driving mode")
            k == "navigation_buttons" -> f.copy(group = "Navigation buttons")
            k == "morphe_power_saving_button" || k in setOf("morphe_show_compass_button", "morphe_show_search_button",
                "morphe_show_sound_button", "morphe_show_route_preview_button", "morphe_show_report_button") ->
                f.copy(group = "Navigation buttons", parent = "navigation_buttons")
            k == "morphe_theme_floating" -> f.copy(group = "Floating theme")
            k.startsWith("morphe_floating_") && k != "morphe_floating_search_bar" || k == "morphe_dock_above_home_bar" ->
                f.copy(group = "Floating theme", parent = "morphe_theme_floating")
            k == "morphe_floating_search_bar" -> f.copy(group = "Floating theme", parent = "morphe_theme_floating")
            k == "morphe_restyle_maps_settings" || k == "morphe_fill_camera_cutout" -> f.copy(group = "More")
            k.startsWith("morphe_expressive_") -> f.copy(group = "More", parent = "morphe_restyle_maps_settings")
            k == "search_suggestions" -> f.copy(group = "Suggestions")
            k == "morphe_hide_search_shortcuts" || k == "morphe_hide_suggestion_arrows" ->
                f.copy(group = "Suggestions", parent = "search_suggestions")
            k == "morphe_show_search_bar_icon" -> f.copy(group = "Search bar")
            k == "morphe_round_search_bar_icon" -> f.copy(group = "Search bar", parent = "morphe_show_search_bar_icon")
            k == "morphe_proxy_host" || k == "morphe_proxy_port" -> f.copy(group = "Proxy", parent = "morphe_proxy_on")
            k == "morphe_proxy_on" -> f.copy(group = "Proxy")
            k == "remove_telemetry" -> f.copy(group = "Telemetry")
            k == "round_map_buttons" -> f.copy(group = "Map buttons")
            k == APPLE_LINKS -> f.copy(group = "Links")
            k == "driving_shortcut" -> f.copy(group = "Driving mode")
            k == "speeding_chime" -> f.copy(group = "Speeding chime")
            k == "morphe_speeding_chime" -> f.copy(group = "Speeding chime", parent = "speeding_chime")
            k == "external_data" -> f.copy(group = "Alerts")
            k in setOf("morphe_speed_cameras", "morphe_flock_cameras", "morphe_waze_alerts") ->
                f.copy(group = if (k == "morphe_waze_alerts") "Waze" else "Cameras", parent = "external_data")
            k == "morphe_speed_cameras_on_map" -> f.copy(group = "Cameras", parent = "morphe_speed_cameras")
            k.startsWith("morphe_flock_cameras_") || k == "morphe_avoid_flock_cameras" -> f.copy(group = "Cameras", parent = "morphe_flock_cameras")
            k == "morphe_camera_download_area" -> f.copy(group = "Cameras", parent = "external_data")
            k == "map_labels_tile" -> f.copy(group = "Map details")
            k == "morphe_labels_on_map" -> f.copy(group = "Map details", parent = "map_labels_tile")
            k.startsWith("morphe_waze_") || k == "morphe_start_waze_with_maps" ->
                f.copy(group = if (k.startsWith(WAZE_KIND)) "Waze alert types" else "Waze", parent = "morphe_waze_alerts")
            k == "hide_nav_gemini" -> f.copy(group = "Navigation footer")
            k == "morphe_map_report_button" -> f.copy(category = NAVIGATION, group = "Map buttons")
            else -> f
        }
    }

    val features: List<FeatureInfo> = raw.map(::arrange)

    /** The pages of the settings app, in order. */
    val categories = listOf(ADS, PLACES, SEARCH, CLUTTER, APPEARANCE, NAVIGATION, WAZE, TABS, PROFILE, PRIVACY)
        .filter { c -> features.any { it.category == c } }
}
