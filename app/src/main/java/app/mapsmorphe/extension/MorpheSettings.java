package app.mapsmorphe.extension;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Settings of the patches, shown in Maps settings under "Morphe".
 */
@SuppressWarnings("unused")
public final class MorpheSettings {
    static final String PREFERENCES_NAME = "morphe_prefs";

    static final String HIDE_SPONSORED_RESULTS = "morphe_hide_sponsored_results";
    static final String HIDE_PROMOTED_PINS = "morphe_hide_promoted_pins";
    static final String SORT_BY_DISTANCE = "morphe_sort_by_distance";
    static final String CONTACTS_FIRST = "morphe_contacts_first";
    static final String HIDE_SEARCH_SHORTCUTS = "morphe_hide_search_shortcuts";
    static final String FLOATING_SEARCH_BAR = "morphe_floating_search_bar";
    static final String HIDE_SUGGESTION_ARROWS = "morphe_hide_suggestion_arrows";
    static final String HIDE_VOICE_SEARCH_BUTTON = "morphe_hide_voice_search_button";
    static final String HIDE_LENS_BUTTON = "morphe_hide_lens_button";
    static final String SHOW_EXPLORE_TAB = "morphe_show_explore_tab";
    static final String SHOW_YOU_TAB = "morphe_show_you_tab";
    static final String SHOW_CONTRIBUTE_TAB = "morphe_show_contribute_tab";
    static final String SHOW_SEARCH_TAB = "morphe_show_search_tab";
    static final String SHOW_TAB_LABELS = "morphe_show_tab_labels";
    static final String POWER_SAVING_MODE = "morphe_power_saving_mode";
    static final String POWER_SAVING_BUTTON = "morphe_power_saving_button";
    /** The one switch for both, before there were two. Only read once, to carry its value over. */
    private static final String POWER_SAVING_SPEED_LIMIT = "morphe_power_saving_speed_limit";
    static final String POWER_SAVING_SHOW_SPEED = "morphe_power_saving_show_speed";
    static final String POWER_SAVING_SHOW_LIMIT = "morphe_power_saving_show_limit";
    /** No status or navigation bar over the power saving screen. */
    static final String POWER_SAVING_IMMERSIVE = "morphe_power_saving_immersive";
    /** Seconds without a touch before navigation switches to the power saving screen by itself; 0 is off. Not a switch. */
    static final String POWER_SAVING_IDLE_SECONDS = "morphe_power_saving_idle_seconds";
    /** Seconds the normal screen stays after coming back for a turn; 0 is off. Not a switch. */
    static final String POWER_SAVING_WAKE_SECONDS = "morphe_power_saving_wake_seconds";
    /** 0 off, 1 while navigating, 2 everywhere (see {@link PowerSavingOptions}). Not a switch. */
    static final String POWER_SAVING_FRAME_RATE = "morphe_power_saving_frame_rate";
    static final String SHOW_COMPASS_BUTTON = "morphe_show_compass_button";
    static final String SHOW_SEARCH_BUTTON = "morphe_show_search_button";
    static final String SHOW_SOUND_BUTTON = "morphe_show_sound_button";
    static final String SHOW_ROUTE_PREVIEW_BUTTON = "morphe_show_route_preview_button";
    static final String SHOW_REPORT_BUTTON = "morphe_show_report_button";
    /** The Floating theme (see {@link Themes}): its parts each have a switch of their own as well. */
    static final String THEME_FLOATING = "morphe_theme_floating";
    static final String FLOATING_NAV_DOCK = "morphe_floating_navigation_dock";
    static final String FLOATING_DIRECTIONS_PREVIEW = "morphe_floating_directions_preview";
    static final String FLOATING_SHEETS = "morphe_floating_sheets";
    static final String FLOATING_LAYERS_MENU = "morphe_floating_layers_menu";
    static final String FLOATING_TAB_BAR = "morphe_floating_tab_bar";
    /** Docks and the home screen's bottom search box rest on the home bar, the gap on every side being its height. */
    static final String DOCK_ABOVE_HOME_BAR = "morphe_dock_above_home_bar";
    /** The report types that get a button of their own during navigation: a set of report type names. Not a switch. */
    static final String QUICK_REPORTS = "morphe_quick_reports";
    /** Police first: it is what most drivers report. */
    static final Set<String> DEFAULT_QUICK_REPORTS = new HashSet<>(Arrays.asList("INCIDENT_POLICE_PRESENCE"));
    static final String HIDE_EXPLORE_PANEL = "morphe_hide_explore_panel";
    static final String SHOW_NAVIGATION_BAR = "morphe_show_navigation_bar";
    static final String HIDE_PROMO_POPUPS = "morphe_hide_promo_popups";
    static final String HIDE_DIRECTORY_ROW = "morphe_hide_directory_row";
    static final String KEEP_ACCOUNT_SHEET_OPEN = "morphe_keep_account_sheet_open";
    static final String HIDE_SCREENSHOT_SHARE = "morphe_hide_screenshot_share";
    static final String BETTER_OFFLINE_MAPS = "morphe_better_offline_maps";
    static final String MATCH_NAVIGATION_THEME = "morphe_match_navigation_theme";
    static final String SHOW_ASK_MAPS_BADGE = "morphe_show_ask_maps_badge";
    /** Ask Maps, Maps' Gemini chat, has no buttons: on place sheets, directions and navigation. */
    static final String HIDE_ASK_MAPS = "morphe_hide_ask_maps";
    /** Overrides every Ask Maps / Gemini switch: it has no button at all. Off by default. The module's own key. */
    static final String REMOVE_GEMINI = "remove_gemini";
    /** The "Google Maps" logo at the bottom left of the map is hidden. */
    static final String HIDE_MAPS_LOGO = "morphe_hide_maps_logo";
    /** Place sheets have no Order or Order online button (ordering food through Google). */
    static final String HIDE_ORDER_BUTTONS = "morphe_hide_order_buttons";
    /** Place sheets have no "Add a missing place" or "Add your business" row. */
    static final String HIDE_ADD_PLACE_ROWS = "morphe_hide_add_place_rows";
    static final String SEARCH_BAR_AT_BOTTOM = "morphe_search_bar_at_bottom";
    static final String LOCATE_IN_SEARCH_BAR = "morphe_locate_in_search_bar";
    static final String SHOW_SEARCH_BAR_ICON = "morphe_show_search_bar_icon";
    static final String ROUND_SEARCH_BAR_ICON = "morphe_round_search_bar_icon";
    /** The number of the image chosen for the search bar's icon, or 0 for the Maps pin. Not a switch. */
    static final String SEARCH_BAR_ICON_VERSION = "morphe_search_bar_icon_version";
    static final String FILL_CAMERA_CUTOUT = "morphe_fill_camera_cutout";
    static final String MAP_REPORT_BUTTON = "morphe_map_report_button";
    static final String DRIVING_MODE_BUTTON = "morphe_driving_mode_button";
    static final String STOCK_BUG_FIXES = "morphe_stock_bug_fixes";
    /**
     * The Expressive theme (see {@link Themes}): Material 3 Expressive for Maps' own screens. Its parts each have a
     * switch of their own as well. The key is the one of the switch it replaces, so its setting carries over.
     */
    static final String RESTYLE_MAPS_SETTINGS = "morphe_restyle_maps_settings";
    static final String EXPRESSIVE_SETTINGS_PAGES = "morphe_expressive_settings_pages";
    static final String EXPRESSIVE_LAYERS_MENU = "morphe_expressive_layers_menu";
    static final String HIGH_REFRESH_RATE = "morphe_high_refresh_rate";
    /** Maps, as the mock location app, sets the whole phone's location (see {@link LocationSpoof}). */
    static final String LOCATION_SPOOF = "morphe_location_spoof";
    /** A long press on the map moves the spoofed location there. */
    static final String LOCATION_SPOOF_LONG_PRESS = "morphe_location_spoof_long_press";
    /** Navigation's button that starts and stops the spoofed drive; without it the drive starts by itself. */
    static final String SHOW_DRIVE_BUTTON = "morphe_show_drive_button";
    // Waze & external data source (see ExternalData)
    static final String SPEED_CAMERAS = "morphe_speed_cameras";
    static final String SPEED_CAMERAS_ON_MAP = "morphe_speed_cameras_on_map";
    static final String FLOCK_CAMERAS = "morphe_flock_cameras";
    static final String FLOCK_CAMERAS_ON_MAP = "morphe_flock_cameras_on_map";
    /** The Labels tile in the Layers menu's Map details, which does not need Camera and Waze alerts. */
    static final String MAP_LABELS_TILE = "map_labels_tile";
    /** Maps' own custom labels (the blue flags) on the map, a tile of the Layers menu. */
    static final String LABELS_ON_MAP = "morphe_labels_on_map";
    /** The black map, a tile of the Layers menu. */
    static final String OLED_MAP = "morphe_oled_map";
    static final String FLOCK_CAMERAS_CHIME = "morphe_flock_cameras_chime";
    static final String AVOID_FLOCK_CAMERAS = "morphe_avoid_flock_cameras";
    static final String WAZE_ALERTS = "morphe_waze_alerts";
    static final String WAZE_ALERTS_ON_MAP = "morphe_waze_alerts_on_map";
    static final String WAZE_ALERTS_CHIME = "morphe_waze_alerts_chime";
    static final String START_WAZE_WITH_MAPS = "morphe_start_waze_with_maps";
    /** When the speeding chime sounds, one of {@link SpeedAlerts}' choices. Not a switch. */
    static final String SPEEDING_CHIME = "morphe_speeding_chime";
    /** Rings of map squares around yours that cameras are downloaded for, 0 to 3. Not a switch. */
    static final String CAMERA_DOWNLOAD_AREA = "morphe_camera_download_area";
    /** The kinds of Waze alert shown, a bit each (see {@link WazeAlerts}). Not a switch. */
    static final String WAZE_ALERT_TYPES = "morphe_waze_alert_types";
    /** One switch per badge under the search box: this prefix and the badge's name. */
    static final String SHOW_BADGE_PREFIX = "morphe_show_badge:";
    /** Names of the badges Maps has shown. */
    private static final String SEEN_BADGES = "morphe_seen_badges";

    /** The badges under the search box that start hidden, as well as Ask Maps. */
    private static final Set<String> HIDDEN_BADGES = new HashSet<>(Arrays.asList(
            "More",
            "Restaurants", "Bars", "Coffee", "Brunch", "Dessert", "Delivery",
            "Gyms", "Art", "Nightlife", "Live music", "Movies", "Museums",
            "Beauty supplies", "Electronics", "Car dealers", "Home & garden", "Apparel", "Sporting goods",
            "Convenience stores",
            "Beauty salons", "Car rental", "Car repair", "Dry cleaning", "Charging stations", "Mail & shipping",
            "Pharmacies"));

    private static volatile Context context;

    /**
     * Injection point: called at the start of Application.onCreate().
     */
    /**
     * The Xposed module sets the context and calls each feature's register() itself, for the features that are on,
     * instead of every feature registering here.
     */
    public static void setContext(Context appContext) {
        if (context == null && appContext != null) {
            context = appContext.getApplicationContext() != null ? appContext.getApplicationContext() : appContext;
            migrateSpeedSwitches(context);
        }
    }

    /** Switches and numbers from the module's settings app, which win over the local copy. Set by the module. */
    public static volatile java.util.Map<String, ?> module = java.util.Collections.emptyMap();

    /** The features whose hooks the module installed: what the Morphe patches did by rewriting patched(). */
    private static final Set<String> PATCHED = java.util.Collections.synchronizedSet(new HashSet<>());

    public static void markPatched(String feature) {
        PATCHED.add(feature);
    }

    public static boolean patched(String feature) {
        return PATCHED.contains(feature);
    }

    static Context context() {
        return context;
    }

    static SharedPreferences preferences(Context fallback) {
        Context c = context != null ? context : fallback;
        return c == null ? null : c.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE);
    }

    /**
     * Every switch is on by default (so the Local vibe panel starts hidden) except those in {@link #OFF_BY_DEFAULT},
     * and many of the badges, which start hidden.
     */
    static boolean defaultValue(String key) {
        if (key.startsWith(SHOW_BADGE_PREFIX)) return !HIDDEN_BADGES.contains(key.substring(SHOW_BADGE_PREFIX.length()));
        return !OFF_BY_DEFAULT.contains(key);
    }

    /** The switches that start off. */
    private static final Set<String> OFF_BY_DEFAULT = new HashSet<>(Arrays.asList(
            SHOW_ASK_MAPS_BADGE,
            POWER_SAVING_IMMERSIVE,
            // Opt-in: it overrides the finer Ask Maps switches, which stay as the user left them.
            REMOVE_GEMINI,
            // The business row under an address is useful to many, so it shows until the switch is turned on.
            HIDE_DIRECTORY_ROW,
            // Sends all of Maps' own traffic through a proxy, so nothing loads if it is wrong.
            ProxySettings.KEY_ON,
            SHOW_SEARCH_TAB,
            // The map reaches the bottom of the screen; the You tab's saved lists stay a switch away.
            SHOW_NAVIGATION_BAR,
            SEARCH_BAR_AT_BOTTOM,
            LOCATE_IN_SEARCH_BAR,
            ROUND_SEARCH_BAR_ICON,
            MAP_REPORT_BUTTON,
            // Navigation shows the compass and the sound button, and nothing else, until more are turned on.
            SHOW_SEARCH_BUTTON,
            SHOW_ROUTE_PREVIEW_BUTTON,
            SHOW_REPORT_BUTTON,
            POWER_SAVING_BUTTON,
            DRIVING_MODE_BUTTON,
            OLED_MAP,
            SORT_BY_DISTANCE,
            HIDE_VOICE_SEARCH_BUTTON,
            POWER_SAVING_MODE,
            POWER_SAVING_SHOW_SPEED,
            POWER_SAVING_SHOW_LIMIT,
            RESTYLE_MAPS_SETTINGS,
            HIGH_REFRESH_RATE,
            // Needs the contacts permission, and has the phone look up the shown address online for its distance.
            CONTACTS_FIRST,
            // These go online: OpenStreetMap for the cameras, brouter.de for the way around Flock cameras.
            SPEED_CAMERAS,
            FLOCK_CAMERAS,
            AVOID_FLOCK_CAMERAS,
            WAZE_ALERTS,
            START_WAZE_WITH_MAPS,
            // For testing: every app gets a made-up location while it is on.
            LOCATION_SPOOF));

    /**
     * The switches a tile of the Layers menu turns on and off. The module's settings app sets them too, and its value
     * wins over Maps' own copy, so a tap is kept next to the value it was made against (see {@link #setFromTile}).
     */
    private static final Set<String> TILE_KEYS = new HashSet<>(Arrays.asList(
            OLED_MAP, FLOCK_CAMERAS_ON_MAP, LABELS_ON_MAP));
    private static final String TILE_BASE_SUFFIX = ":base";

    /**
     * A tap on a tile of the Layers menu. It is kept in Maps' own settings with the settings app's value at that time,
     * and holds until the app's value changes: then the app wins again, as it does for every other switch.
     */
    static void setFromTile(Context context, String key, boolean value) {
        SharedPreferences preferences = preferences(context);
        if (preferences == null) return;
        Object fromModule = module.get(key);
        boolean base = fromModule instanceof Boolean ? (Boolean) fromModule : defaultValue(key);
        // The base goes first: the listeners that see the switch change read both.
        preferences.edit().putBoolean(key + TILE_BASE_SUFFIX, base).putBoolean(key, value).apply();
    }

    /** What a tap on the tile of [key] chose, while the settings app's value [fromModule] is the one it was made against. */
    private static Boolean tileChoice(String key, boolean fromModule) {
        try {
            SharedPreferences preferences = preferences(null);
            if (preferences == null || !preferences.contains(key) || !preferences.contains(key + TILE_BASE_SUFFIX)) return null;
            if (preferences.getBoolean(key + TILE_BASE_SUFFIX, fromModule) != fromModule) return null;
            return preferences.getBoolean(key, fromModule);
        } catch (Throwable ignored) {
            return null;
        }
    }

    static boolean get(String key) {
        Object fromModule = module.get(key);
        if (fromModule instanceof Boolean) {
            Boolean tapped = TILE_KEYS.contains(key) ? tileChoice(key, (Boolean) fromModule) : null;
            return tapped != null ? tapped : (Boolean) fromModule;
        }
        try {
            SharedPreferences preferences = preferences(null);
            // The default also applies before the context is set.
            return preferences == null ? defaultValue(key) : preferences.getBoolean(key, defaultValue(key));
        } catch (Throwable ignored) {
            return defaultValue(key);
        }
    }

    public static boolean hideSponsoredResults() {
        return get(HIDE_SPONSORED_RESULTS);
    }

    /** Called from the client parameter lookup, for the promoted places group only. */
    public static boolean hidePromotedPins() {
        return get(HIDE_PROMOTED_PINS);
    }

    static boolean sortByDistance() {
        return get(SORT_BY_DISTANCE);
    }

    static boolean contactsFirst() {
        return get(CONTACTS_FIRST);
    }

    static boolean hideSearchShortcuts() {
        return get(HIDE_SEARCH_SHORTCUTS);
    }

    static boolean hideSuggestionArrows() {
        return get(HIDE_SUGGESTION_ARROWS);
    }

    static boolean floatingSearchBar() {
        return get(FLOATING_SEARCH_BAR);
    }

    public static boolean hideVoiceSearchButton() {
        return get(HIDE_VOICE_SEARCH_BUTTON);
    }

    public static boolean hideLensButton() {
        return get(HIDE_LENS_BUTTON);
    }

    static boolean showExplorePanel() {
        return !get(HIDE_EXPLORE_PANEL);
    }

    static boolean showNavigationBar() {
        return get(SHOW_NAVIGATION_BAR);
    }

    static boolean hidePromoPopups() {
        return get(HIDE_PROMO_POPUPS);
    }

    /** Called from the place sheet header's carousel getter. */
    public static boolean hideDirectoryRow() {
        return get(HIDE_DIRECTORY_ROW);
    }

    public static boolean hideScreenshotShare() {
        return get(HIDE_SCREENSHOT_SHARE);
    }

    static boolean keepAccountSheetOpen() {
        return get(KEEP_ACCOUNT_SHEET_OPEN);
    }

    static boolean betterOfflineMaps() {
        return get(BETTER_OFFLINE_MAPS);
    }

    static boolean matchNavigationTheme() {
        return get(MATCH_NAVIGATION_THEME);
    }

    static boolean searchBarAtBottom() {
        return get(SEARCH_BAR_AT_BOTTOM);
    }

    static boolean locateInSearchBar() {
        return get(LOCATE_IN_SEARCH_BAR);
    }

    /** Maps' own settings pages in the Expressive theme. */
    static boolean expressiveSettingsPages() {
        return get(RESTYLE_MAPS_SETTINGS) && get(EXPRESSIVE_SETTINGS_PAGES);
    }

    /** Maps' Layers menu in the Expressive theme. */
    static boolean expressiveLayersMenu() {
        return get(RESTYLE_MAPS_SETTINGS) && get(EXPRESSIVE_LAYERS_MENU);
    }

    static boolean showSearchBarIcon() {
        return get(SHOW_SEARCH_BAR_ICON);
    }

    static boolean roundSearchBarIcon() {
        return get(ROUND_SEARCH_BAR_ICON);
    }

    static long searchBarIconVersion() {
        try {
            SharedPreferences preferences = preferences(null);
            return preferences == null ? 0 : preferences.getLong(SEARCH_BAR_ICON_VERSION, 0);
        } catch (Throwable ignored) {
            return 0;
        }
    }

    static void setSearchBarIconVersion(Context context, long version) {
        SharedPreferences preferences = preferences(context);
        if (preferences != null) preferences.edit().putLong(SEARCH_BAR_ICON_VERSION, version).apply();
    }

    static boolean highRefreshRate() {
        return get(HIGH_REFRESH_RATE);
    }

    static boolean fillCameraCutout() {
        return get(FILL_CAMERA_CUTOUT);
    }

    static boolean mapReportButton() {
        return get(MAP_REPORT_BUTTON);
    }

    static boolean drivingModeButton() {
        return get(DRIVING_MODE_BUTTON);
    }

    static boolean stockBugFixes() {
        return get(STOCK_BUG_FIXES);
    }

    /**
     * The one switch for Gemini: no Ask Maps button anywhere (place sheets, search results, directions, the search
     * badge, the navigation footer), whatever the switches of the parts below say.
     */
    public static boolean removeGemini() {
        return get(REMOVE_GEMINI);
    }

    static boolean showAskMapsBadge() {
        return get(SHOW_ASK_MAPS_BADGE) && !removeGemini();
    }

    public static boolean hideAskMaps() {
        return get(HIDE_ASK_MAPS) || removeGemini();
    }

    /** The Gemini button of the navigation footer: its own switch, read from the module's settings. */
    static boolean hideNavGemini() {
        return get("hide_nav_gemini") || removeGemini();
    }

    /**
     * Whether the user's own choice of badges applies. Off, the search badges hook only runs for {@link #removeGemini},
     * and leaves every badge but Ask Maps alone.
     */
    static boolean customizeBadges() {
        return get("search_badges");
    }

    static boolean hideOrderButtons() {
        return get(HIDE_ORDER_BUTTONS);
    }

    static boolean hideAddPlaceRows() {
        return get(HIDE_ADD_PLACE_ROWS);
    }

    /** Called by Maps' watermark overlay each time it decides whether the logo shows. */
    public static boolean hideMapsLogo() {
        return get(HIDE_MAPS_LOGO);
    }

    /**
     * Injection point: a state of the Compose map buttons' logo is being made.
     *
     * @return Whether the logo is visible: never while it is hidden.
     */
    public static boolean mapsLogoVisible(boolean visible) {
        return visible && !hideMapsLogo();
    }

    /** Whether the map's copyright line shows on a tablet: hidden with the logo. */
    public static boolean mapsCopyrightVisible(boolean visible) {
        return visible && !hideMapsLogo();
    }

    /** The visibility the map renderer gives the copyright line when it takes it: gone with the logo. */
    public static int mapsCopyrightVisibility(int visibility) {
        return hideMapsLogo() ? android.view.View.GONE : visibility;
    }

    static boolean showBadge(String name) {
        return get(SHOW_BADGE_PREFIX + name);
    }

    /**
     * Saves the badge names not seen before, so the badge editor can list them.
     */
    static void rememberBadges(List<String> names) {
        SharedPreferences preferences = preferences(null);
        if (preferences == null) return;
        // The returned set must not be changed.
        Set<String> seen = new HashSet<>(preferences.getStringSet(SEEN_BADGES, Collections.emptySet()));
        if (seen.addAll(names)) preferences.edit().putStringSet(SEEN_BADGES, seen).apply();
    }

    static Set<String> seenBadges(Context fallback) {
        SharedPreferences preferences = preferences(fallback);
        return preferences == null ? Collections.emptySet()
                : preferences.getStringSet(SEEN_BADGES, Collections.emptySet());
    }

    static boolean showExploreTab() {
        return get(SHOW_EXPLORE_TAB);
    }

    static boolean showYouTab() {
        return get(SHOW_YOU_TAB);
    }

    static boolean showContributeTab() {
        return get(SHOW_CONTRIBUTE_TAB);
    }

    static boolean showSearchTab() {
        return get(SHOW_SEARCH_TAB);
    }

    static boolean showTabLabels() {
        return get(SHOW_TAB_LABELS);
    }

    public static boolean powerSavingMode() {
        return get(POWER_SAVING_MODE);
    }

    /** The lower frame rate starts on while navigating, and the normal screen stays 30 seconds after a turn. */
    static int intDefault(String key) {
        if (POWER_SAVING_FRAME_RATE.equals(key)) return PowerSavingOptions.FRAME_RATE_NAVIGATING;
        if (POWER_SAVING_WAKE_SECONDS.equals(key)) return 30;
        if (CAMERA_DOWNLOAD_AREA.equals(key)) return SpeedCameras.AREA_DEFAULT;
        if (WAZE_ALERT_TYPES.equals(key)) return WazeAlerts.DEFAULT_KINDS;
        // Navigation's refresh rate: 60 Hz, the second choice of the settings app.
        if ("morphe_nav_refresh_rate".equals(key)) return 1;
        if (SPEEDING_CHIME.equals(key)) return SpeedAlerts.AT_LIMIT;
        return 0;
    }

    static int getInt(String key) {
        Object fromModule = module.get(key);
        if (fromModule instanceof Integer) return (Integer) fromModule;
        try {
            SharedPreferences preferences = preferences(null);
            return preferences == null ? intDefault(key) : preferences.getInt(key, intDefault(key));
        } catch (Throwable ignored) {
            return intDefault(key);
        }
    }

    static void setInt(Context context, String key, int value) {
        SharedPreferences preferences = preferences(context);
        if (preferences != null) preferences.edit().putInt(key, value).apply();
    }

    public static boolean powerSavingButton() {
        return get(POWER_SAVING_BUTTON);
    }

    public static boolean powerSavingShowSpeed() {
        return get(POWER_SAVING_SHOW_SPEED);
    }

    public static boolean powerSavingShowLimit() {
        return get(POWER_SAVING_SHOW_LIMIT);
    }

    static boolean powerSavingImmersive() {
        return get(POWER_SAVING_IMMERSIVE);
    }

    /** Whoever turned the old single switch off wanted neither: keep it that way. */
    private static void migrateSpeedSwitches(Context context) {
        SharedPreferences preferences = preferences(context);
        if (preferences == null || !preferences.contains(POWER_SAVING_SPEED_LIMIT)
                || preferences.contains(POWER_SAVING_SHOW_SPEED) || preferences.contains(POWER_SAVING_SHOW_LIMIT)) {
            return;
        }
        boolean on = preferences.getBoolean(POWER_SAVING_SPEED_LIMIT, true);
        preferences.edit().putBoolean(POWER_SAVING_SHOW_SPEED, on).putBoolean(POWER_SAVING_SHOW_LIMIT, on).apply();
    }

    static boolean showCompassButton() {
        return get(SHOW_COMPASS_BUTTON);
    }

    static boolean showSearchButton() {
        return get(SHOW_SEARCH_BUTTON);
    }

    static boolean showSoundButton() {
        return get(SHOW_SOUND_BUTTON);
    }

    static boolean showDriveButton() {
        return get(SHOW_DRIVE_BUTTON);
    }

    static boolean showRoutePreviewButton() {
        return get(SHOW_ROUTE_PREVIEW_BUTTON);
    }

    static boolean showReportButton() {
        return get(SHOW_REPORT_BUTTON);
    }

    static boolean floatingNavigationDock() {
        return get(THEME_FLOATING) && get(FLOATING_NAV_DOCK);
    }

    static boolean floatingDirectionsPreview() {
        return get(THEME_FLOATING) && get(FLOATING_DIRECTIONS_PREVIEW);
    }

    /** The sheets of places, dropped pins and search results. */
    static boolean floatingSheets() {
        return get(THEME_FLOATING) && get(FLOATING_SHEETS);
    }

    static boolean floatingLayersMenu() {
        return get(THEME_FLOATING) && get(FLOATING_LAYERS_MENU);
    }

    static boolean floatingTabBar() {
        return get(THEME_FLOATING) && get(FLOATING_TAB_BAR);
    }

    static boolean dockAboveHomeBar() {
        return get(DOCK_ABOVE_HOME_BAR);
    }

    /** The report types that get a quick report button, by the names Maps uses for them. */
    static Set<String> quickReportTypes() {
        try {
            SharedPreferences preferences = preferences(null);
            Set<String> types = preferences == null ? null : preferences.getStringSet(QUICK_REPORTS, null);
            return types == null ? DEFAULT_QUICK_REPORTS : new HashSet<>(types);
        } catch (Throwable ignored) {
            return DEFAULT_QUICK_REPORTS;
        }
    }

    /**
     * Key of the "Morphe" row in Maps settings.
     */
    static final String SETTINGS_ROW_KEY = "morphe_settings";

    /**
     * Injection point: called when a row in Maps settings is tapped.
     *
     * @return If the tap was handled, because it was the "Morphe" row.
     */
    public static boolean openSettingsIfMorpheRow(String key) {
        if (!SETTINGS_ROW_KEY.equals(key) || context == null) return false;
        try {
            Intent intent = new Intent(context, MorpheSettingsActivity.class)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            context.startActivity(intent);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * When the APK was patched. The patch replaces this method.
     */
    public static String patchedOn() {
        return "unknown";
    }
}
