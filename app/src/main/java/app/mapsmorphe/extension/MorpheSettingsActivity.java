package app.mapsmorphe.extension;

import android.Manifest;
import android.animation.Animator;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.Fragment;
import android.app.FragmentManager;
import android.app.FragmentTransaction;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceManager;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.BackgroundColorSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.AbsListView;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.ImageButton;
import android.window.OnBackInvokedDispatcher;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The "Morphe" screen opened from Maps settings, styled like Maps' own settings pages (see {@link SettingsStyle}):
 * a header with search, a main menu with an icon and a summary per section, and a submenu per section.
 */
@SuppressWarnings({"deprecation", "unused"})
public final class MorpheSettingsActivity extends Activity {
    private static final String MICROG_PACKAGE = "app.revanced.android.gms";
    private static final String MICROG_SETTINGS_ACTIVITY = "org.microg.gms.ui.SettingsActivity";
    private static final String SOURCE_URL = "https://github.com/markvoronin354/google-maps-morphe";
    private static final String MORPHE_URL = "https://morphe.software";

    /**
     * Id of the view holding the menus. Fixed, so the menus are restored after the screen rotates.
     */
    private static final int CONTAINER_ID = 0x0EFE0001;
    private static final String STATE_RESTART_VALUES = "morphe_restart_values";
    private static final int CONTACTS_REQUEST = 1;

    // region Menus

    /**
     * A row in a menu.
     */
    private abstract static class Item {
        final String title;
        String icon;

        Item(String title) {
            this.title = title;
        }

        Item icon(String name) {
            icon = name;
            return this;
        }

        /**
         * Text that search looks in.
         */
        String searchText(Context context) {
            return title;
        }
    }

    /**
     * The switches that only matter while another one is on: key, and the key of that other switch.
     */
    private static final Map<String, String> PARENTS = new HashMap<>();

    /**
     * The switches that can't be used for a reason that may change, such as a patch that is missing: greyed out, with
     * the reason in place of their summary.
     */
    private static final Map<String, Toggle> UNUSABLE = new HashMap<>();

    /**
     * A switch, saved under its key.
     */
    private static final class Toggle extends Item {
        final String key;
        final String summaryOn;
        final String summaryOff;
        boolean needsRestart;
        /** The reason this switch can't be used now, or null. */
        Summary unusable;

        Toggle(String key, String title, String summaryOn, String summaryOff) {
            super(title);
            this.key = key;
            this.summaryOn = summaryOn;
            this.summaryOff = summaryOff;
        }

        Toggle needsRestart() {
            needsRestart = true;
            return this;
        }

        /**
         * Greys this switch out, with the reason as its summary, while [reason] has one.
         */
        Toggle unusable(Summary reason) {
            unusable = reason;
            UNUSABLE.put(key, this);
            return this;
        }

        /**
         * Greys this switch out while the switch with that key is off: it has no effect then.
         */
        Toggle dependsOn(String parentKey) {
            PARENTS.put(key, parentKey);
            return this;
        }

        @Override
        String searchText(Context context) {
            return title + "\n" + (summaryOn == null ? "" : summaryOn) + "\n" + (summaryOff == null ? "" : summaryOff);
        }
    }

    /**
     * A submenu.
     */
    private static final class Screen extends Item {
        final String id;
        final String summary;
        final Item[] items;

        Screen(String id, String title, String summary, Item... items) {
            super(title);
            this.id = id;
            this.summary = summary;
            this.items = items;
        }

        @Override
        String searchText(Context context) {
            return summary == null ? title : title + "\n" + summary;
        }
    }

    private interface Summary {
        String get(Context context);
    }

    private interface Click {
        void run(MorpheSettingsActivity activity);
    }

    private interface Check {
        boolean test(Context context);
    }

    /**
     * A row that does something when tapped.
     */
    private static final class Action extends Item {
        final Summary summary;
        final Click onClick;
        Check enabled;
        /** Its summary changes by itself while the page is open, and is read again every second. */
        boolean live;

        Action(String title, Summary summary, Click onClick) {
            super(title);
            this.summary = summary;
            this.onClick = onClick;
        }

        Action enabledWhen(Check check) {
            enabled = check;
            return this;
        }

        Action live() {
            live = true;
            return this;
        }

        @Override
        String searchText(Context context) {
            String text = summary == null ? null : summary.get(context);
            return text == null ? title : title + "\n" + text;
        }
    }

    /**
     * Text that can't be tapped.
     */
    private static final class Note extends Item {
        final String summary;

        Note(String summary) {
            super(null);
            this.summary = summary;
        }
    }

    /** The tiles of the themes (see {@link Themes}), on a card of their own. */
    private static final class ThemeTiles extends Item {
        ThemeTiles() {
            super(null);
        }
    }

    private static final String ROOT = "root";

    /**
     * Rows under a heading.
     */
    private static final class Group extends Item {
        final Item[] items;

        Group(String title, Item... items) {
            super(title);
            this.items = items;
        }

        @Override
        String searchText(Context context) {
            // The rows can be found, not the heading.
            return "";
        }
    }

    /** A switch for each part of the profile popup: on shows it, which is how Maps has it. */
    private static Item[] profileToggles(ProfileMenu.Part[] parts) {
        Item[] toggles = new Item[parts.length];
        for (int i = 0; i < parts.length; i++) {
            toggles[i] = new Toggle(parts[i].key(), parts[i].title,
                    "Shown in the profile popup", "Hidden from the profile popup");
        }
        return toggles;
    }

    private static final Screen MENU = new Screen(ROOT, "Morphe", null,
            new Action("About", null, MorpheSettingsActivity::showAbout).icon("info"),

            new Screen("ads", "Ads, popups and promos", "Sponsored results and pins, promo popups, Ask Maps, Local vibe",
                    new Toggle(MorpheSettings.HIDE_SPONSORED_RESULTS,
                            "Hide sponsored results",
                            "Sponsored places are removed from search results, and ads from place sheets",
                            "Sponsored places are shown in search results, and place sheets show ads"),
                    new Toggle(MorpheSettings.HIDE_PROMOTED_PINS,
                            "Hide promoted pins",
                            "The map shows no square ad pins",
                            "Advertisers' places show on the map as square pins with an offer"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.HIDE_PROMO_POPUPS,
                            "Hide promo popups",
                            "Promotions, tips, navigation notices and trip feedback are not shown",
                            "Maps may show promotions, tips, navigation notices and trip feedback"),
                    new Toggle(MorpheSettings.HIDE_ASK_MAPS,
                            "Hide Ask Maps",
                            "Place sheets have no Ask button or Know before you go card; search results, directions and navigation no Ask Maps button",
                            "Maps offers its Gemini chat from place sheets, search results, directions and navigation"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.HIDE_ORDER_BUTTONS,
                            "Hide order buttons",
                            "Place sheets have no Order or Order online button",
                            "Restaurants and cafes offer ordering food through Google from an Order button"),
                    new Toggle(MorpheSettings.HIDE_ADD_PLACE_ROWS,
                            "Hide add place rows",
                            "Place sheets have no Add a missing place or Add your business row",
                            "A dropped pin's sheet asks to add a missing place and to add your business to Maps"),
                    new Toggle(MorpheSettings.HIDE_MAPS_LOGO,
                            "Hide Google Maps logo",
                            "The map has no Google Maps logo in its corner",
                            "The map shows the Google Maps logo in its bottom left corner"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.HIDE_DIRECTORY_ROW,
                            "Hide business row",
                            "The row of businesses under an address is hidden; the Directory button still lists them",
                            "A place sheet for an address shows a row of the businesses there"),
                    new Toggle(MorpheSettings.HIDE_SCREENSHOT_SHARE,
                            "Hide screenshot share sheet",
                            "Maps does not open its share sheet when you take a screenshot",
                            "Maps opens its share sheet when you take a screenshot"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.HIDE_EXPLORE_PANEL,
                            "Hide Local vibe panel",
                            "The panel at the bottom of the Explore tab is hidden",
                            "Local places and news are shown on the Explore tab, unless the search bar is at the bottom"
                    ).needsRestart()
            ).icon("block"),

            new Screen("layout", "Layout", "Icons, search bar, report button, navigation bar",
                    new Screen("icons", "Icons", "App icon and search bar icon",
                            new Action("App icon",
                                    AppIcon::summary,
                                    AppIcon::choose
                            ).enabledWhen(AppIcon::patched),
                            new Group("Search bar icon",
                                    new Toggle(MorpheSettings.SHOW_SEARCH_BAR_ICON,
                                            "Show icon",
                                            "The icon is shown at the start of the search bar",
                                            "The search bar has no icon"),
                                    new Action("Icon image",
                                            context -> SearchBarIcon.isCustom(context)
                                                    ? "Your own image"
                                                    : AppIcon.patched(context) ? "Matches the app icon"
                                                    : "The Google Maps pin",
                                            MorpheSettingsActivity::chooseSearchBarIcon
                                    ).enabledWhen(context -> MorpheSettings.showSearchBarIcon()),
                                    new Toggle(MorpheSettings.ROUND_SEARCH_BAR_ICON,
                                            "Round image",
                                            "Your image is cropped to a circle",
                                            "Your image keeps its own shape"
                                    ).dependsOn(MorpheSettings.SHOW_SEARCH_BAR_ICON)),
                            new Note("The search bar icon has no effect while the locate button is in the search bar. "
                                    + "It only applies to the home screen.")
                    ),
                    new Toggle(MorpheSettings.SEARCH_BAR_AT_BOTTOM,
                            "Search bar at the bottom",
                            "The search bar and badges are at the bottom of the map, and on the search page the bar "
                                    + "is above the keyboard. The Google Maps logo and Local vibe panel are hidden.",
                            "The search bar and badges are at the top of the map"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.LOCATE_IN_SEARCH_BAR,
                            "Locate button in the search bar",
                            "The Maps icon in the search bar is the locate button, and the one on the map is hidden",
                            "The locate button is on the map"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.DRIVING_MODE_BUTTON,
                            "Driving mode button",
                            "Once the map is centered on you, the locate button is a car arrow for driving mode",
                            "Once the map is centered on you, the locate button turns on compass mode"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.MAP_REPORT_BUTTON,
                            "Report button on the map",
                            "A button above the Layers button adds a report, such as a crash or police, without navigating",
                            "Reports can only be added during navigation"),
                    new Toggle(MorpheSettings.FILL_CAMERA_CUTOUT,
                            "Fill the camera area",
                            "Maps fills the screen beside the front camera, when it is at a side of the screen",
                            "Maps stays clear of a front camera at a side of the screen"
                    ).needsRestart(),
                    new Screen("navigation_bar", "Navigation bar",
                            "Hide the bottom navigation bar, or choose which tabs appear in it",
                            new Toggle(MorpheSettings.SHOW_NAVIGATION_BAR,
                                    "Show navigation bar",
                                    "The bar is shown, with the tabs chosen below",
                                    "The whole bar is hidden, whatever the settings below say"),
                            new Toggle(MorpheSettings.SHOW_EXPLORE_TAB,
                                    "Show Explore tab",
                                    "Explore tab is shown",
                                    "Explore tab is hidden").dependsOn(MorpheSettings.SHOW_NAVIGATION_BAR),
                            new Toggle(MorpheSettings.SHOW_YOU_TAB,
                                    "Show You tab",
                                    "You tab is shown. Your saved lists are in this tab.",
                                    "You tab is hidden. Your saved lists are in this tab.").dependsOn(MorpheSettings.SHOW_NAVIGATION_BAR),
                            new Toggle(MorpheSettings.SHOW_CONTRIBUTE_TAB,
                                    "Show Contribute tab",
                                    "Contribute tab is shown",
                                    "Contribute tab is hidden").dependsOn(MorpheSettings.SHOW_NAVIGATION_BAR),
                            new Toggle(MorpheSettings.SHOW_SEARCH_TAB,
                                    "Show Search tab",
                                    "A tab that opens the search box is shown",
                                    "Search tab is hidden").dependsOn(MorpheSettings.SHOW_NAVIGATION_BAR),
                            new Toggle(MorpheSettings.SHOW_TAB_LABELS,
                                    "Show tab labels",
                                    "Tab names are shown under the icons",
                                    "Only icons are shown, a bit larger").dependsOn(MorpheSettings.SHOW_NAVIGATION_BAR)
                    )
            ).icon("tune"),

            new Screen("themes", "Themes", "Default, Floating, Expressive",
                    new ThemeTiles(),
                    new Note("Default is Maps' own look. Themes mix and match: tap one to turn it on or off, or "
                            + "Default to turn them all off."),
                    new Group("Floating",
                            new Toggle(MorpheSettings.FLOATING_NAV_DOCK,
                                    "Navigation dock",
                                    "During navigation the bottom bar and the shelf pulled up from it float over the map, without New labels",
                                    "The bottom bar is Maps' own, full width"
                            ).dependsOn(MorpheSettings.THEME_FLOATING),
                            new Toggle(MorpheSettings.FLOATING_DIRECTIONS_PREVIEW,
                                    "Directions preview",
                                    "The route's sheet with the Start button, and the card with the start and destination, float over the map",
                                    "The directions preview is Maps' own, full width"
                            ).dependsOn(MorpheSettings.THEME_FLOATING),
                            new Toggle(MorpheSettings.FLOATING_SHEETS,
                                    "Place and search sheets",
                                    "The sheets of places, dropped pins and search results float over the map, at every height",
                                    "These sheets are Maps' own, full width"
                            ).dependsOn(MorpheSettings.THEME_FLOATING),
                            new Toggle(MorpheSettings.FLOATING_LAYERS_MENU,
                                    "Layers menu",
                                    "The Layers menu floats over the map as a card",
                                    "The Layers menu is Maps' own, full width"
                            ).dependsOn(MorpheSettings.THEME_FLOATING),
                            new Toggle(MorpheSettings.FLOATING_TAB_BAR,
                                    "Tab bar",
                                    "The bar with Explore, You and Contribute floats over the map as a card",
                                    "The tab bar is Maps' own, full width"
                            ).dependsOn(MorpheSettings.THEME_FLOATING),
                            new Toggle(MorpheSettings.DOCK_ABOVE_HOME_BAR,
                                    "Rest on the home bar",
                                    "Floating pieces and the home screen's bottom search box sit above the home bar, with the bar's height as the gap on every side",
                                    "They reach under the home bar, 12 dp from the screen's edges")),
                    new Group("Expressive",
                            new Toggle(MorpheSettings.EXPRESSIVE_SETTINGS_PAGES,
                                    "Settings pages",
                                    "Maps' own settings pages use rounded cards, switches and connected buttons, like these screens",
                                    "Maps' own settings pages look the way Google made them"
                            ).dependsOn(MorpheSettings.RESTYLE_MAPS_SETTINGS),
                            new Toggle(MorpheSettings.EXPRESSIVE_LAYERS_MENU,
                                    "Layers menu",
                                    "The Layers menu uses rounded section cards and expressive tiles",
                                    "The Layers menu looks the way Google made it"
                            ).dependsOn(MorpheSettings.RESTYLE_MAPS_SETTINGS))
            ).icon("palette"),

            new Screen("search", "Search", "Sorting, contacts, badges, search bar buttons",
                    new Toggle(MorpheSettings.SORT_BY_DISTANCE,
                            "Sort by distance",
                            "New searches list the nearest places first",
                            "New searches are sorted by relevance"),
                    new Toggle(MorpheSettings.CONTACTS_FIRST,
                            "Contacts first",
                            "While you type, the address of the best matching contact is listed first",
                            "Search suggestions are left as Maps shows them"),
                    new Toggle(MorpheSettings.HIDE_SEARCH_SHORTCUTS,
                            "Hide search shortcuts",
                            "Recent searches start right under the search box, without Choose on map at the end",
                            "Home, Work, your lists, the Recent heading and Choose on map are shown"),
                    new Toggle(MorpheSettings.HIDE_SUGGESTION_ARROWS,
                            "Hide suggestion arrows",
                            "Typed suggestions have no arrow beside them",
                            "The arrow beside a suggestion puts it in the search box"),
                    new Toggle(MorpheSettings.FLOATING_SEARCH_BAR,
                            "Floating search bar",
                            "On the search page the list scrolls behind and above the search box",
                            "On the search page the list starts under a solid strip with the search box"),
                    new Action("Search badges",
                            context -> "Choose which badges appear under the search box",
                            activity -> activity.open(new Intent(activity, BadgeEditorActivity.class))),
                    new Toggle(MorpheSettings.HIDE_LENS_BUTTON,
                            "Hide Lens button",
                            "Google Lens button in the search bar is hidden",
                            "Google Lens button in the search bar is shown"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.HIDE_VOICE_SEARCH_BUTTON,
                            "Hide voice search button",
                            "Microphone button in the search bar is hidden",
                            "Microphone button in the search bar is shown"
                    ).needsRestart()
            ).icon("search"),

            new Screen("profile_popup", "Profile popup", "Hide parts of the menu opened from your picture",
                    new Toggle(MorpheSettings.KEEP_ACCOUNT_SHEET_OPEN,
                            "Keep the menu open after Settings",
                            "Returning from Settings brings the menu back",
                            "Returning from Settings goes back to the map"),
                    new Group("Header", profileToggles(ProfileMenu.HEADER)),
                    new Group("Menu", profileToggles(ProfileMenu.ENTRIES)),
                    new Group("Footer", profileToggles(ProfileMenu.FOOTER))
            ).icon("account_circle"),

            new Screen("navigation", "Navigation", "Buttons, theme and media",
                    new Screen("navigation_buttons", "Navigation buttons",
                            "Choose which buttons appear on the map during navigation",
                            new Toggle(MorpheSettings.SHOW_COMPASS_BUTTON,
                                    "Show compass",
                                    "Compass is shown",
                                    "Compass is hidden"),
                            new Toggle(MorpheSettings.SHOW_SEARCH_BUTTON,
                                    "Show search along route button",
                                    "Search along route button is shown",
                                    "Search along route button is hidden"),
                            new Toggle(MorpheSettings.SHOW_SOUND_BUTTON,
                                    "Show sound button",
                                    "Sound button is shown",
                                    "Sound button is hidden"),
                            new Toggle(MorpheSettings.SHOW_DRIVE_BUTTON,
                                    "Show spoof drive button",
                                    "While the location is spoofed, a button starts and stops the drive",
                                    "No button: the spoofed drive starts by itself"
                            ).unusable(context -> LocationSpoof.patched() ? null : "Not included in this build"),
                            new Toggle(MorpheSettings.SHOW_ROUTE_PREVIEW_BUTTON,
                                    "Show route preview button",
                                    "Route preview button is shown",
                                    "Route preview button is hidden"),
                            new Toggle(MorpheSettings.SHOW_REPORT_BUTTON,
                                    "Show add a report button",
                                    "Add a report button is shown",
                                    "Add a report button is hidden"),
                            new Action("Quick report buttons",
                                    MorpheSettingsActivity::quickReportsSummary,
                                    MorpheSettingsActivity::chooseQuickReports
                            ).enabledWhen(context -> MapReports.patched()).live()
                    ),
                    new Toggle(MorpheSettings.MATCH_NAVIGATION_THEME,
                            "Match app theme",
                            "Changing the Maps theme also sets navigation to day or night",
                            "The theme and navigation's color scheme are set separately"),
                    new Group("Media",
                            new Action("Media apps in navigation",
                                    MorpheSettingsActivity::mediaAppsSummary,
                                    MorpheSettingsActivity::chooseMediaApps
                            ).enabledWhen(context -> MediaApps.patched()),
                            new Action("Follow playing media",
                                    MorpheSettingsActivity::followMediaSummary,
                                    MorpheSettingsActivity::requestMediaAccess
                            ).enabledWhen(context -> PlayingMedia.patched()
                                    && PlayingMedia.declared(context, MediaListener.class)).live())
            ).icon("navigation"),

            new Screen("power_saving", "Power saving", "Black navigation screen, idle switch, frame rate",
                    new Toggle(MorpheSettings.POWER_SAVING_MODE,
                            "Power saving mode",
                            "Turning the screen off and on during navigation shows simple black directions",
                            "Navigation stays the same when the screen turns off"),
                    new Toggle(MorpheSettings.POWER_SAVING_BUTTON,
                            "Open without locking",
                            "A button in navigation opens the power saving screen",
                            "No button opens the power saving screen: turn the screen off and on"),
                    new Toggle(MorpheSettings.POWER_SAVING_IMMERSIVE,
                            "Immersive mode",
                            "The power saving screen hides the status and navigation bars. Swipe from an edge to see them",
                            "The status and navigation bars stay on the power saving screen"),
                    new Action("Auto-switch when idle",
                            context -> secondsSummary(MorpheSettings.getInt(MorpheSettings.POWER_SAVING_IDLE_SECONDS),
                                    "Off", "After %s without a touch"),
                            activity -> activity.chooseSeconds("Auto-switch when idle",
                                    MorpheSettings.POWER_SAVING_IDLE_SECONDS, PowerSavingOptions.IDLE_CHOICES,
                                    "Off", "After %s without a touch")
                    ).enabledWhen(context -> MorpheSettings.powerSavingMode()),
                    new Action("Normal screen near turns",
                            context -> secondsSummary(MorpheSettings.getInt(MorpheSettings.POWER_SAVING_WAKE_SECONDS),
                                    "Off", "Navigation within 500 m of a turn, then power saving after %s"),
                            activity -> activity.chooseSeconds("Normal screen near turns",
                                    MorpheSettings.POWER_SAVING_WAKE_SECONDS, PowerSavingOptions.WAKE_CHOICES,
                                    "Off", "Navigation within 500 m of a turn, then power saving after %s")
                    ).enabledWhen(context -> MorpheSettings.powerSavingMode()),
                    new Group("Speedometer",
                            new Toggle(MorpheSettings.POWER_SAVING_SHOW_SPEED,
                                    "Show speed",
                                    "Your speed is shown on the power saving screen",
                                    "Your speed is not shown on the power saving screen"),
                            new Toggle(MorpheSettings.POWER_SAVING_SHOW_LIMIT,
                                    "Show speed limit",
                                    "The speed limit is shown on the power saving screen",
                                    "The speed limit is not shown on the power saving screen")),
                    new Group("Frame rate",
                            new Action("Lower frame rate",
                                    context -> frameRateSummary(MorpheSettings.getInt(MorpheSettings.POWER_SAVING_FRAME_RATE)),
                                    MorpheSettingsActivity::chooseFrameRate)),
                    new Note("Auto-switch and the normal screen near turns only work while power saving mode is on.")
            ).icon("battery_full_fill1"),

            new Screen("external_data", "Waze & external data source",
                    "Speed and Flock cameras, Waze alerts, speeding chime",
                    new Action("Speeding chime",
                            MorpheSettingsActivity::speedingChimeSummary,
                            MorpheSettingsActivity::chooseSpeedingChime
                    ).enabledWhen(context -> SpeedAlerts.patched()),
                    new Toggle(MorpheSettings.SPEED_CAMERAS,
                            "Speed cameras",
                            "Alerts for cameras ahead. Downloads the cameras near you from OpenStreetMap",
                            "Alerts for cameras ahead. Downloads the cameras near you from OpenStreetMap"
                    ).unusable(MorpheSettingsActivity::needsExternalData),
                    new Toggle(MorpheSettings.SPEED_CAMERAS_ON_MAP, "Speed cameras on the map", null, null
                    ).dependsOn(MorpheSettings.SPEED_CAMERAS).unusable(MorpheSettingsActivity::needsExternalData),
                    new Toggle(MorpheSettings.FLOCK_CAMERAS,
                            "Flock cameras",
                            "Flock and other license plate readers, as DeFlock maps them. Downloads the ones near you "
                                    + "from OpenStreetMap",
                            "Flock and other license plate readers, as DeFlock maps them. Downloads the ones near you "
                                    + "from OpenStreetMap"
                    ).unusable(MorpheSettingsActivity::needsExternalData),
                    new Toggle(MorpheSettings.FLOCK_CAMERAS_ON_MAP, "Flock cameras on the map",
                            "Also a tile in the Layers menu's Map details",
                            "Also a tile in the Layers menu's Map details"
                    ).dependsOn(MorpheSettings.FLOCK_CAMERAS).unusable(MorpheSettingsActivity::needsExternalData),
                    new Toggle(MorpheSettings.FLOCK_CAMERAS_CHIME, "Chime for a Flock camera ahead", null, null
                    ).dependsOn(MorpheSettings.FLOCK_CAMERAS).unusable(MorpheSettingsActivity::needsExternalData),
                    new Toggle(MorpheSettings.AVOID_FLOCK_CAMERAS,
                            "Avoid Flock cameras",
                            "Steers driving directions around them. The way around is worked out with BRouter, which "
                                    + "gets your route's start and end",
                            "Steers driving directions around them. The way around is worked out with BRouter, which "
                                    + "gets your route's start and end"
                    ).dependsOn(MorpheSettings.FLOCK_CAMERAS).unusable(MorpheSettingsActivity::needsAvoidFlock),
                    new Action("Camera download area",
                            context -> SpeedCameras.AREA_LABELS[SpeedCameras.area()],
                            MorpheSettingsActivity::chooseCameraArea),
                    new Action("Cameras now",
                            MorpheSettingsActivity::cameraStatus,
                            activity -> {
                                SpeedCameras.retryNow();
                                activity.refreshMenu();
                            }
                    ).live(),
                    new Toggle(MorpheSettings.LABELS_ON_MAP,
                            "Custom labels on the map",
                            "Maps' own labels, the blue flags. Also a tile in the Layers menu's Map details",
                            "Maps' own labels, the blue flags. Also a tile in the Layers menu's Map details"
                    ),
                    new Toggle(MorpheSettings.WAZE_ALERTS,
                            "Alerts from Waze",
                            "Police and other reports from Waze on this phone -- patched with Share alerts with Maps, "
                                    + "signed in and open, in the background is enough",
                            "Police and other reports from Waze on this phone -- patched with Share alerts with Maps, "
                                    + "signed in and open, in the background is enough"
                    ).unusable(MorpheSettingsActivity::needsExternalData),
                    new Action("Waze alert types",
                            context -> WazeAlerts.kindsSummary(),
                            MorpheSettingsActivity::chooseWazeAlertTypes),
                    new Toggle(MorpheSettings.WAZE_ALERTS_ON_MAP, "Waze alerts on the map", null, null
                    ).dependsOn(MorpheSettings.WAZE_ALERTS).unusable(MorpheSettingsActivity::needsExternalData),
                    new Toggle(MorpheSettings.WAZE_ALERTS_CHIME, "Chime for a Waze alert ahead", null, null
                    ).dependsOn(MorpheSettings.WAZE_ALERTS).unusable(MorpheSettingsActivity::needsExternalData),
                    new Toggle(MorpheSettings.START_WAZE_WITH_MAPS,
                            "Start Waze with Maps",
                            "Runs Waze in the background while Maps is open",
                            "Runs Waze in the background while Maps is open"
                    ).unusable(WazeAlerts::startUnusable),
                    new Action("Waze now",
                            context -> WazeAlerts.status(),
                            activity -> {
                                WazeAlerts.ask();
                                activity.refreshMenu();
                            }
                    ).live()
            ).icon("traffic_jam"),

            new Screen("misc", "Miscellaneous", "Bug fixes, map links, MicroG-RE",
                    new Toggle(MorpheSettings.HIGH_REFRESH_RATE,
                            "Highest refresh rate",
                            "Maps and its map use your screen's fastest refresh rate, such as 120 Hz",
                            "Maps stays at 60 Hz, as Google made it"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.STOCK_BUG_FIXES,
                            "Stock Google Maps bug fixes",
                            "Search badges reach the screen edge when you pull the row, badges and round map buttons "
                                    + "have no outline, like the search bar, and the speaker icons have no stray speck",
                            "Maps' own bugs are left as they are"
                    ).needsRestart(),
                    new Toggle(MorpheSettings.BETTER_OFFLINE_MAPS,
                            "Better offline maps",
                            "Zooming out in the offline map selector selects more, the box can be resized by its "
                                    + "edges, a large area is split into several downloads and downloaded areas are "
                                    + "drawn on the map",
                            "The offline map selector works the way Google made it"
                    ),
                    new Action("Location source",
                            LocationSource::summary,
                            MorpheSettingsActivity::chooseLocationSource
                    ).enabledWhen(context -> LocationSource.patched()),
                    new Screen("location_spoof", "Location spoof", "Set the phone's location, for testing",
                            new Toggle(MorpheSettings.LOCATION_SPOOF,
                                    "Spoof location",
                                    "Every app, Maps and MicroG-RE included, gets the location set here. While "
                                            + "navigating it can drive along the route",
                                    "Every app gets the real location"
                            ).unusable(LocationSpoof::unusable),
                            new Action("Mock location app",
                                    LocationSpoof::mockAppSummary,
                                    activity -> activity.open(LocationSpoof.developerOptions())),
                            new Action("Spoofed location",
                                    LocationSpoof::pointSummary,
                                    MorpheSettingsActivity::chooseSpoofPoint),
                            new Toggle(MorpheSettings.LOCATION_SPOOF_LONG_PRESS,
                                    "Long press moves it",
                                    "A long press on the map moves the spoofed location there, outside navigation",
                                    "A long press on the map only drops a pin"
                            ).dependsOn(MorpheSettings.LOCATION_SPOOF),
                            new Action("Now",
                                    LocationSpoof::status,
                                    activity -> activity.refreshMenu()
                            ).live(),
                            new Note("Maps sets the location through Android's mock location providers, as a mock "
                                    + "location app does: Android needs Developer options on and this Maps chosen as "
                                    + "the mock location app. While navigating, a button under the sound button starts "
                                    + "and stops a drive along the route, at the speed limit the speedometer shows (30 mph "
                                    + "where it shows none) or over it: hold the button to pick. A notification shows "
                                    + "while the spoof is on.")
                    ),
                    new Screen("proxy", "Proxy", "Send Maps' own traffic through an HTTP proxy",
                            new Toggle(ProxySettings.KEY_ON,
                                    "Use a proxy",
                                    "Maps' own traffic, map data included, goes through the proxy below",
                                    "Maps connects directly"
                            ).needsRestart(),
                            new Action("Host",
                                    context -> ProxySettings.host().isEmpty() ? "Not set" : ProxySettings.host(),
                                    MorpheSettingsActivity::chooseProxyHost),
                            new Action("Port",
                                    context -> ProxySettings.port() > 0 ? String.valueOf(ProxySettings.port()) : "Not set",
                                    MorpheSettingsActivity::chooseProxyPort),
                            new Note("An HTTP proxy, for example Orbot's at 127.0.0.1 port 8118 to use Tor. Map data never "
                                    + "goes direct: if the proxy stops, Maps stops loading. Google Play services runs "
                                    + "separately and is not covered. Maps restarts after a change.")
                    ),
                    new Screen("map_links", "Map links", "Open Google Maps and Apple Maps links here",
                            new Group("This app",
                                    new Action("Turn on map links",
                                            MapLinks::summary,
                                            activity -> activity.open(MapLinks.settingsIntent(activity))
                                    ).enabledWhen(MapLinks::isIncluded)),
                            new Group("If another app takes them first",
                                    new Action("Google Play services",
                                            MapLinks::playServicesSummary,
                                            MorpheSettingsActivity::explainPlayServices
                                    ).enabledWhen(context -> MapLinks.hasGoogleLinks(context)
                                            && isInstalled(context, MapLinks.PLAY_SERVICES)),
                                    new Action("Google Maps",
                                            MapLinks::stockMapsSummary,
                                            MorpheSettingsActivity::explainStockMaps
                                    ).enabledWhen(context -> MapLinks.hasGoogleLinks(context)
                                            && isInstalled(context, MapLinks.STOCK_MAPS)))
                    ),
                    new Action("Import / Export",
                            context -> "Import / Export Morphe settings",
                            SettingsBackup::show),
                    new Action("MicroG-RE settings",
                            context -> isInstalled(context, MICROG_PACKAGE)
                                    ? "Google account, location and other Google services"
                                    : "MicroG-RE is not installed. Maps needs it to work.",
                            activity -> activity.open(new Intent()
                                    .setClassName(MICROG_PACKAGE, MICROG_SETTINGS_ACTIVITY))
                    ).enabledWhen(context -> isInstalled(context, MICROG_PACKAGE))
            ).icon("more_horiz")
    );

    /**
     * @return The submenu, and the submenus leading to it, from the main menu down.
     */
    private static List<Screen> pathTo(String id) {
        List<Screen> path = new ArrayList<>();
        return findPath(MENU, id, path) ? path : null;
    }

    private static boolean findPath(Screen screen, String id, List<Screen> path) {
        path.add(screen);
        if (screen.id.equals(id)) return true;
        for (Item item : screen.items) {
            if (item instanceof Screen && findPath((Screen) item, id, path)) return true;
        }
        path.remove(path.size() - 1);
        return false;
    }

    private static void collectToggles(Item[] items, List<Toggle> toggles) {
        for (Item item : items) {
            if (item instanceof Toggle) toggles.add((Toggle) item);
            else if (item instanceof Screen) collectToggles(((Screen) item).items, toggles);
            else if (item instanceof Group) collectToggles(((Group) item).items, toggles);
        }
    }

    // endregion

    private TextView titleView;
    private EditText searchField;
    private View searchButton;
    private View clearButton;
    private boolean updatingSearchField;

    /**
     * Values of the switches that need a restart, when the screen was opened.
     */
    private HashMap<String, Boolean> restartValues;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(themeFor(this));
        super.onCreate(savedInstanceState);
        MorpheSettings.setContext(getApplicationContext());
        setTitle("Morphe");

        setContentView(createLayout());

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }

        Bundle saved = savedInstanceState == null ? null : savedInstanceState.getBundle(STATE_RESTART_VALUES);
        restartValues = new HashMap<>();
        if (saved != null) {
            for (String key : saved.keySet()) restartValues.put(key, saved.getBoolean(key));
        } else {
            SharedPreferences preferences = MorpheSettings.preferences(this);
            List<Toggle> toggles = new ArrayList<>();
            collectToggles(MENU.items, toggles);
            for (Toggle toggle : toggles) {
                if (toggle.needsRestart) restartValues.put(toggle.key, preferences.getBoolean(toggle.key, MorpheSettings.defaultValue(toggle.key)));
            }
        }

        if (savedInstanceState == null) {
            getFragmentManager()
                    .beginTransaction()
                    .replace(CONTAINER_ID, MenuFragment.screen(ROOT))
                    .commit();
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        Bundle values = new Bundle();
        for (Map.Entry<String, Boolean> entry : restartValues.entrySet()) {
            values.putBoolean(entry.getKey(), entry.getValue());
        }
        outState.putBundle(STATE_RESTART_VALUES, values);
    }

    static int themeFor(Context context) {
        // Maps' own theme setting, so these screens look like the Maps settings they're opened from.
        boolean night = SettingsStyle.isDark(context);
        int theme = context.getResources().getIdentifier(
                night ? "MorpheMapsSettingsDark" : "MorpheMapsSettingsLight", "style", context.getPackageName());
        if (theme != 0) return theme;
        return night ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar;
    }

    private View createLayout() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(SettingsStyle.background(this));

        // The top bar: back arrow, the title (shown once the large title of the page has scrolled away), search.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        ImageButton back = headerButton("arrow_back", "Navigate up", SettingsStyle.primary(this), v -> goBack());
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48));
        backParams.setMarginStart(dp(this, 8));
        header.addView(back, backParams);

        titleView = new TextView(this);
        titleView.setPaddingRelative(dp(this, 8), 0, 0, 0);
        SettingsStyle.text(titleView, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_TITLE_LARGE, SettingsStyle.primary(this));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        titleView.setText("Morphe");
        header.addView(titleView, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        searchField = new EditText(this);
        searchField.setBackground(null);
        SettingsStyle.text(searchField, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_LARGE + 2, SettingsStyle.primary(this));
        searchField.setPaddingRelative(dp(this, 8), 0, 0, 0);
        searchField.setHintTextColor(SettingsStyle.secondary(this));
        searchField.setHint("Search settings");
        searchField.setSingleLine(true);
        searchField.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        searchField.setImeOptions(EditorInfo.IME_ACTION_SEARCH | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        searchField.setVisibility(View.GONE);
        searchField.setOnEditorActionListener((v, actionId, event) -> {
            hideKeyboard();
            return true;
        });
        searchField.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                if (clearButton != null) clearButton.setVisibility(s.length() > 0 ? View.VISIBLE : View.GONE);
                if (updatingSearchField) return;
                Fragment fragment = getFragmentManager().findFragmentById(CONTAINER_ID);
                if (fragment instanceof MenuFragment) ((MenuFragment) fragment).setQuery(s.toString());
            }
        });
        header.addView(searchField, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        clearButton = headerButton("close", "Clear", SettingsStyle.primary(this), v -> {
            searchField.setText("");
            showKeyboard();
        });
        clearButton.setVisibility(View.GONE);
        header.addView(clearButton, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));

        searchButton = headerButton("search", "Search settings", SettingsStyle.primary(this), v -> openSearch());
        header.addView(searchButton, new LinearLayout.LayoutParams(dp(this, 48), dp(this, 48)));

        View endSpace = new View(this);
        header.addView(endSpace, new LinearLayout.LayoutParams(dp(this, 4), 1));

        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 64)));

        FrameLayout container = new FrameLayout(this);
        container.setId(CONTAINER_ID);
        root.addView(container, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        // Apps are edge-to-edge on Android 15+: keep everything clear of the system bars and the keyboard.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return root;
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsets.CONSUMED;
        });
        return root;
    }

    private ImageButton headerButton(String iconName, String description, int color, View.OnClickListener onClick) {
        ImageButton button = new ImageButton(this);
        button.setImageDrawable(icon(this, iconName, color));
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setContentDescription(description);
        button.setPadding(0, 0, 0, 0);
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, ripple, true)) {
            button.setBackgroundResource(ripple.resourceId);
        } else {
            button.setBackground(null);
        }
        button.setOnClickListener(onClick);
        return button;
    }

    // region Navigation

    /**
     * Called by each menu when it's shown, to set up the header for it.
     */
    void onMenuShown(MenuFragment fragment) {
        boolean searching = fragment.isSearch();
        Screen screen = fragment.screen();

        titleView.setText(screen == null ? "Morphe" : screen.title);
        titleView.setVisibility(searching ? View.GONE : View.VISIBLE);
        // The page shows its title in large type until it scrolls away.
        titleView.setAlpha(0f);
        searchButton.setVisibility(!searching && screen == MENU ? View.VISIBLE : View.GONE);
        searchField.setVisibility(searching ? View.VISIBLE : View.GONE);

        if (searching) {
            String query = fragment.query();
            if (!query.contentEquals(searchField.getText())) {
                updatingSearchField = true;
                searchField.setText(query);
                searchField.setSelection(query.length());
                updatingSearchField = false;
            }
            clearButton.setVisibility(query.isEmpty() ? View.GONE : View.VISIBLE);
            if (query.isEmpty()) showKeyboard();
        } else {
            clearButton.setVisibility(View.GONE);
            hideKeyboard();
        }
    }

    /**
     * Shows the top bar's title as the page's large title scrolls away: 0 while the large title shows, 1 when gone.
     */
    void setTitleFade(float fade) {
        titleView.setAlpha(Math.max(0f, Math.min(fade, 1f)));
    }

    void openScreen(String id) {
        getFragmentManager()
                .beginTransaction()
                .setTransition(FragmentTransaction.TRANSIT_FRAGMENT_OPEN)
                .replace(CONTAINER_ID, MenuFragment.screen(id))
                .addToBackStack(id)
                .commit();
    }

    private void openSearch() {
        getFragmentManager()
                .beginTransaction()
                .replace(CONTAINER_ID, MenuFragment.search())
                .addToBackStack("search")
                .commit();
    }

    /**
     * Opens a submenu found by search, through the submenus leading to it so back goes up one level at a time.
     */
    void openFromSearch(String id) {
        List<Screen> path = pathTo(id);
        if (path == null) return;
        FragmentManager manager = getFragmentManager();
        manager.popBackStackImmediate("search", FragmentManager.POP_BACK_STACK_INCLUSIVE);
        for (int i = 1; i < path.size(); i++) openScreen(path.get(i).id);
    }

    private void goBack() {
        FragmentManager manager = getFragmentManager();
        if (manager.getBackStackEntryCount() > 0) {
            manager.popBackStack();
        } else {
            close();
        }
    }

    @Override
    public void onBackPressed() {
        // Used before Android 13. Later versions call goBack() through the back callback.
        goBack();
    }

    /**
     * Closes the screen, first offering to restart Maps if a changed switch needs it.
     */
    private void close() {
        SharedPreferences preferences = MorpheSettings.preferences(this);
        boolean changed = false;
        for (Map.Entry<String, Boolean> entry : restartValues.entrySet()) {
            if (preferences.getBoolean(entry.getKey(), MorpheSettings.defaultValue(entry.getKey())) != entry.getValue()) changed = true;
        }
        if (!changed) {
            finish();
            return;
        }
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Restart required")
                .setMessage("Restart Maps for this change to take effect")
                .setPositiveButton("Restart", (dialog, which) -> restartApp(this))
                .setNegativeButton("Not now", (dialog, which) -> finish())
                .show();
    }

    // endregion

    /** Contacts first does nothing without the permission, so it is turned off again when that is refused. */
    @Override
    public void onRequestPermissionsResult(int request, String[] permissions, int[] granted) {
        super.onRequestPermissionsResult(request, permissions, granted);
        // Empty when the request was interrupted.
        if (request != CONTACTS_REQUEST || granted.length == 0
                || granted[0] == PackageManager.PERMISSION_GRANTED) return;
        MorpheSettings.preferences(this).edit().putBoolean(MorpheSettings.CONTACTS_FIRST, false).apply();
        Fragment menu = getFragmentManager().findFragmentById(CONTAINER_ID);
        if (menu instanceof MenuFragment) ((MenuFragment) menu).refreshSwitches();
        Toast.makeText(this, "Turn on the Contacts permission in the app's settings", Toast.LENGTH_LONG).show();
    }

    // region Menu screens

    public static final class MenuFragment extends PreferenceFragment {
        private static final String ARG_SCREEN = "screen";
        private static final String ARG_QUERY = "query";

        /** Rows whose summary may change while this menu is in the background. */
        private final Map<Preference, Action> actionRows = new HashMap<>();
        private final Handler liveHandler = new Handler(Looper.getMainLooper());
        /** Reads the rows that change by themselves again, once a second while the menu shows. */
        private final Runnable liveTick = new Runnable() {
            @Override
            public void run() {
                if (getActivity() == null) return;
                refreshActions();
                liveHandler.postDelayed(this, 1000);
            }
        };

        private boolean hasLiveRows() {
            for (Action action : actionRows.values()) if (action.live) return true;
            return false;
        }

        static MenuFragment screen(String id) {
            MenuFragment fragment = new MenuFragment();
            Bundle args = new Bundle();
            args.putString(ARG_SCREEN, id);
            fragment.setArguments(args);
            return fragment;
        }

        static MenuFragment search() {
            MenuFragment fragment = new MenuFragment();
            Bundle args = new Bundle();
            args.putString(ARG_QUERY, "");
            fragment.setArguments(args);
            return fragment;
        }

        boolean isSearch() {
            return getArguments() != null && getArguments().containsKey(ARG_QUERY);
        }

        String query() {
            String query = getArguments() == null ? null : getArguments().getString(ARG_QUERY);
            return query == null ? "" : query;
        }

        Screen screen() {
            String id = getArguments() == null ? null : getArguments().getString(ARG_SCREEN);
            List<Screen> path = id == null ? null : pathTo(id);
            return path == null ? null : path.get(path.size() - 1);
        }

        @Override
        public void onCreate(Bundle savedInstanceState) {
            super.onCreate(savedInstanceState);
            PreferenceManager manager = getPreferenceManager();
            manager.setSharedPreferencesName(MorpheSettings.PREFERENCES_NAME);
            manager.setSharedPreferencesMode(Context.MODE_PRIVATE);
            build();
        }

        @Override
        public Animator onCreateAnimator(int transit, boolean enter, int nextAnim) {
            float density = getResources().getDisplayMetrics().density;
            if (transit == FragmentTransaction.TRANSIT_FRAGMENT_OPEN) return Expressive.slide(density, true, enter);
            if (transit == FragmentTransaction.TRANSIT_FRAGMENT_CLOSE) return Expressive.slide(density, false, enter);
            return null;
        }

        @Override
        public void onViewCreated(View view, Bundle savedInstanceState) {
            super.onViewCreated(view, savedInstanceState);
            View list = view.findViewById(android.R.id.list);
            if (list instanceof ListView) {
                Activity activity = getActivity();
                ListView listView = (ListView) list;
                listView.setDivider(null);
                listView.setDividerHeight(0);
                listView.setSelector(new ColorDrawable(Color.TRANSPARENT));
                listView.setPadding(0, 0, 0, dp(activity, 24));
                listView.setClipToPadding(false);
                if (!isSearch()) addLargeTitle(listView);
            }
        }

        /**
         * The page's title in large type at the top of the list. It scrolls away, and the top bar's title fades in.
         */
        private void addLargeTitle(ListView listView) {
            Context context = getActivity();
            Screen screen = screen();
            TextView title = new TextView(context);
            SettingsStyle.text(title, SettingsStyle.FONT_BRAND, SettingsStyle.TYPE_HEADLINE_LARGE,
                    SettingsStyle.primary(context), 40);
            title.setText(screen == null || screen == MENU ? "Morphe" : screen.title);
            title.setPaddingRelative(dp(context, Expressive.MARGIN_DP + 16), dp(context, 8),
                    dp(context, Expressive.MARGIN_DP + 16), dp(context, 24));
            listView.addHeaderView(title, null, false);
            listView.setOnScrollListener(new AbsListView.OnScrollListener() {
                @Override
                public void onScrollStateChanged(AbsListView view, int scrollState) {
                }

                @Override
                public void onScroll(AbsListView view, int first, int visible, int total) {
                    Activity activity = getActivity();
                    if (!(activity instanceof MorpheSettingsActivity)) return;
                    float fade = 1f;
                    if (first == 0) {
                        View child = view.getChildAt(0);
                        if (child != null) {
                            // Fully shown at the top, gone once its text has gone under the top bar.
                            fade = (-child.getTop() - dp(activity, 8)) / (float) dp(activity, 40);
                        }
                    }
                    ((MorpheSettingsActivity) activity).setTitleFade(fade);
                }
            });
        }

        @Override
        public void onResume() {
            super.onResume();
            // A switch may have been changed in search or another menu since this menu was built.
            refreshSwitches(getPreferenceScreen());
            refreshActions();
            // Rows that depend on a switch follow it right away.
            getPreferenceManager().getSharedPreferences().registerOnSharedPreferenceChangeListener(changeListener);
            liveHandler.removeCallbacks(liveTick);
            if (hasLiveRows()) liveHandler.postDelayed(liveTick, 1000);
            Activity activity = getActivity();
            if (activity instanceof MorpheSettingsActivity) ((MorpheSettingsActivity) activity).onMenuShown(this);
        }

        @Override
        public void onPause() {
            super.onPause();
            getPreferenceManager().getSharedPreferences().unregisterOnSharedPreferenceChangeListener(changeListener);
            liveHandler.removeCallbacks(liveTick);
        }

        private final SharedPreferences.OnSharedPreferenceChangeListener changeListener = (preferences, key) -> {
            if (getActivity() == null) return;
            refreshSwitches(getPreferenceScreen());
            refreshActions();
        };

        void refreshSwitches() {
            refreshSwitches(getPreferenceScreen());
        }

        private void refreshSwitches(PreferenceScreen screen) {
            if (screen == null) return;
            SharedPreferences preferences = getPreferenceManager().getSharedPreferences();
            refreshSwitches(screen, preferences);
        }

        private static void refreshSwitches(android.preference.PreferenceGroup group, SharedPreferences preferences) {
            for (int i = 0; i < group.getPreferenceCount(); i++) {
                Preference preference = group.getPreference(i);
                if (preference instanceof SwitchPreference) {
                    SwitchPreference toggle = (SwitchPreference) preference;
                    boolean value = preferences.getBoolean(toggle.getKey(), MorpheSettings.defaultValue(toggle.getKey()));
                    if (toggle.isChecked() != value) toggle.setChecked(value);
                    String parent = PARENTS.get(toggle.getKey());
                    Toggle item = UNUSABLE.get(toggle.getKey());
                    String reason = item == null ? null : item.unusable.get(toggle.getContext());
                    if (parent != null || item != null) {
                        boolean parentOn = parent == null || preferences.getBoolean(parent, MorpheSettings.defaultValue(parent));
                        boolean enabled = parentOn && reason == null;
                        if (toggle.isEnabled() != enabled) toggle.setEnabled(enabled);
                    }
                    if (item != null) {
                        String on = reason != null ? reason : item.summaryOn;
                        String off = reason != null ? reason : item.summaryOff;
                        if (!TextUtils.equals(toggle.getSummaryOn(), on)) toggle.setSummaryOn(on);
                        if (!TextUtils.equals(toggle.getSummaryOff(), off)) toggle.setSummaryOff(off);
                    }
                } else if (preference instanceof android.preference.PreferenceGroup) {
                    refreshSwitches((android.preference.PreferenceGroup) preference, preferences);
                }
            }
        }

        void refreshActions() {
            Context context = getActivity();
            if (context == null) return;
            refreshSwitches(getPreferenceScreen());
            for (Map.Entry<Preference, Action> row : actionRows.entrySet()) {
                Action action = row.getValue();
                if (action.summary != null && row.getKey().getSummary() != null) {
                    row.getKey().setSummary(action.summary.get(context));
                }
                if (action.enabled != null) row.getKey().setEnabled(action.enabled.test(context));
            }
        }

        void setQuery(String query) {
            if (getArguments() == null) return;
            getArguments().putString(ARG_QUERY, query);
            build();
        }

        private void build() {
            Context context = getActivity();
            actionRows.clear();
            PreferenceScreen preferenceScreen = getPreferenceManager().createPreferenceScreen(context);
            if (isSearch()) {
                buildSearch(context, preferenceScreen, query().trim());
            } else {
                Screen screen = screen();
                if (screen == null) screen = MENU;
                boolean mainMenu = screen == MENU;
                // Rows that follow each other are one group of cards.
                List<Preference> run = new ArrayList<>();
                for (Item item : screen.items) {
                    if (item instanceof Group) {
                        shape(run);
                        run.clear();
                        // A heading is added to the screen before its rows.
                        PreferenceCategory category = new StyledCategory(context);
                        category.setTitle(item.title);
                        preferenceScreen.addPreference(category);
                        List<Preference> grouped = new ArrayList<>();
                        for (Item inGroup : ((Group) item).items) {
                            Preference preference = row(context, inGroup, false, null);
                            category.addPreference(preference);
                            grouped.add(preference);
                        }
                        shape(grouped);
                    } else {
                        Preference preference = row(context, item, mainMenu, null);
                        preferenceScreen.addPreference(preference);
                        run.add(preference);
                    }
                }
                shape(run);
            }
            setPreferenceScreen(preferenceScreen);
        }

        private Preference row(Context context, Item item, boolean mainMenu, String query) {
            Preference preference;
            if (item instanceof ThemeTiles) {
                preference = new ThemesPreference(context);
                preference.setPersistent(false);
                preference.setSelectable(false);
                return preference;
            }
            if (item instanceof Toggle) {
                Toggle toggle = (Toggle) item;
                SwitchPreference switchPreference = new StyledSwitchPreference(context);
                switchPreference.setKey(toggle.key);
                switchPreference.setSummaryOn(toggle.summaryOn);
                switchPreference.setSummaryOff(toggle.summaryOff);
                switchPreference.setDefaultValue(MorpheSettings.defaultValue(toggle.key));
                switchPreference.setPersistent(true);
                String parent = PARENTS.get(toggle.key);
                SharedPreferences preferences = getPreferenceManager().getSharedPreferences();
                String reason = toggle.unusable == null ? null : toggle.unusable.get(context);
                if (parent != null || reason != null) {
                    boolean parentOn = parent == null || preferences.getBoolean(parent, MorpheSettings.defaultValue(parent));
                    switchPreference.setEnabled(parentOn && reason == null);
                }
                if (reason != null) {
                    switchPreference.setSummaryOn(reason);
                    switchPreference.setSummaryOff(reason);
                }
                if (MorpheSettings.CONTACTS_FIRST.equals(toggle.key)) {
                    switchPreference.setOnPreferenceChangeListener((p, on) -> {
                        Activity activity = getActivity();
                        if (Boolean.TRUE.equals(on) && activity != null && !MapsPlaces.canReadContacts(activity)) {
                            activity.requestPermissions(new String[]{Manifest.permission.READ_CONTACTS},
                                    CONTACTS_REQUEST);
                        }
                        return true;
                    });
                }
                preference = switchPreference;
            } else {
                preference = mainMenu ? new MenuRowPreference(context) : new StyledPreference(context);
                preference.setPersistent(false);
                if (item instanceof Screen) {
                    Screen screen = (Screen) item;
                    preference.setSummary(screen.summary);
                    preference.setOnPreferenceClickListener(p -> {
                        MorpheSettingsActivity activity = (MorpheSettingsActivity) getActivity();
                        if (activity == null) return true;
                        if (isSearch()) activity.openFromSearch(screen.id);
                        else activity.openScreen(screen.id);
                        return true;
                    });
                } else if (item instanceof Action) {
                    Action action = (Action) item;
                    actionRows.put(preference, action);
                    if (!mainMenu && action.summary != null) preference.setSummary(action.summary.get(context));
                    if (action.enabled != null) preference.setEnabled(action.enabled.test(context));
                    preference.setOnPreferenceClickListener(p -> {
                        Activity activity = getActivity();
                        if (activity instanceof MorpheSettingsActivity) action.onClick.run((MorpheSettingsActivity) activity);
                        return true;
                    });
                } else if (item instanceof Note) {
                    preference.setSummary(((Note) item).summary);
                    preference.setSelectable(false);
                }
                if (mainMenu && item.icon != null) {
                    preference.setIcon(icon(context, item.icon, SettingsStyle.colorOnSecondaryContainer(context)));
                }
            }
            if (item.title != null) preference.setTitle(highlight(context, item.title, query));
            return preference;
        }

        private void buildSearch(Context context, PreferenceScreen preferenceScreen, String query) {
            if (query.isEmpty()) {
                preferenceScreen.addPreference(note(context, null, "Search every Morphe setting by its name or description"));
                return;
            }

            // Matching rows, grouped by the menu they're in.
            Map<String, List<Item>> groups = new LinkedHashMap<>();
            collectMatches(context, MENU, "", query.toLowerCase(Locale.ROOT), groups);

            if (groups.isEmpty()) {
                preferenceScreen.addPreference(note(context, "No results found for '" + query + "'", "Try another keyword"));
                return;
            }
            for (Map.Entry<String, List<Item>> group : groups.entrySet()) {
                PreferenceCategory category = new StyledCategory(context);
                category.setTitle(group.getKey());
                preferenceScreen.addPreference(category);
                List<Preference> grouped = new ArrayList<>();
                for (Item item : group.getValue()) {
                    Preference preference = row(context, item, false, query);
                    category.addPreference(preference);
                    grouped.add(preference);
                }
                shape(grouped);
            }
        }

        /**
         * Rounds the cards of rows that follow each other as one group: big corners at its ends, small ones between
         * rows. A row without a card (a note) ends a group.
         */
        private static void shape(List<Preference> rows) {
            List<Shaped> cards = new ArrayList<>();
            for (int i = 0; i <= rows.size(); i++) {
                Preference row = i < rows.size() ? rows.get(i) : null;
                if (row instanceof Shaped && ((Shaped) row).hasCard()) {
                    cards.add((Shaped) row);
                    continue;
                }
                for (int c = 0; c < cards.size(); c++) cards.get(c).setPosition(Expressive.position(c, cards.size()));
                cards.clear();
            }
        }

        private static void collectMatches(Context context, Screen screen, String path, String query,
                                           Map<String, List<Item>> groups) {
            String screenPath = screen == MENU ? "" : path.isEmpty() ? screen.title : path + " > " + screen.title;
            collectMatches(context, screen.items, screenPath, query, groups);
        }

        private static void collectMatches(Context context, Item[] screenItems, String screenPath, String query,
                                           Map<String, List<Item>> groups) {
            for (Item item : screenItems) {
                if (item instanceof Group) {
                    collectMatches(context, ((Group) item).items, screenPath, query, groups);
                    continue;
                }
                if (item.title == null) continue;
                if (item.searchText(context).toLowerCase(Locale.ROOT).contains(query)) {
                    String group = screenPath.isEmpty() ? "Morphe" : screenPath;
                    List<Item> items = groups.get(group);
                    if (items == null) groups.put(group, items = new ArrayList<>());
                    items.add(item);
                }
                if (item instanceof Screen) collectMatches(context, (Screen) item, screenPath, query, groups);
            }
        }

        private static Preference note(Context context, String title, String summary) {
            Preference preference = new StyledPreference(context);
            preference.setTitle(title);
            preference.setSummary(summary);
            preference.setPersistent(false);
            preference.setSelectable(false);
            return preference;
        }

        private static CharSequence highlight(Context context, String text, String query) {
            if (query == null || query.isEmpty()) return text;
            int start = text.toLowerCase(Locale.ROOT).indexOf(query.toLowerCase(Locale.ROOT));
            if (start < 0) return text;
            SpannableString spannable = new SpannableString(text);
            int accent = accentColor(context);
            spannable.setSpan(new BackgroundColorSpan(Color.argb(0x55, Color.red(accent), Color.green(accent), Color.blue(accent))),
                    start, start + query.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            return spannable;
        }
    }

    /**
     * A row of a submenu, styled like the rows of Maps' settings subpages.
     */
    /**
     * A row that is a card in a group of rows, once the group has set its position.
     */
    private interface Shaped {
        /** @return Whether the row has a card: a note doesn't. */
        boolean hasCard();

        void setPosition(int position);
    }

    private static class StyledPreference extends Preference implements Shaped {
        private int position = Expressive.ONLY;

        StyledPreference(Context context) {
            super(context);
        }

        @Override
        public boolean hasCard() {
            return isSelectable();
        }

        @Override
        public void setPosition(int position) {
            this.position = position;
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            SettingsStyle.styleRow(view, hasCard() ? position : Expressive.NONE);
        }
    }

    private static class StyledSwitchPreference extends SwitchPreference implements Shaped {
        private int position = Expressive.ONLY;

        StyledSwitchPreference(Context context) {
            super(context);
        }

        @Override
        public boolean hasCard() {
            return true;
        }

        @Override
        public void setPosition(int position) {
            this.position = position;
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            SettingsStyle.styleRow(view, position);
        }
    }

    /** The card with the theme tiles. */
    private static final class ThemesPreference extends Preference implements Shaped {
        private static final String THEME_TILES_TAG = "morphe_theme_tiles";
        private int position = Expressive.ONLY;

        ThemesPreference(Context context) {
            super(context);
        }

        @Override
        public boolean hasCard() {
            return true;
        }

        @Override
        public void setPosition(int position) {
            this.position = position;
        }

        @Override
        protected View onCreateView(ViewGroup parent) {
            Context context = getContext();
            FrameLayout card = new FrameLayout(context);
            card.setClipChildren(false);
            int side = dp(context, Expressive.MARGIN_DP + 8);
            card.setPadding(side, dp(context, 12), side, dp(context, 16));
            View tiles = Themes.tiles(context);
            tiles.setTag(THEME_TILES_TAG);
            card.addView(tiles, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            return card;
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            view.setBackground(new Expressive.RowShape(getContext(), position));
            Themes.refresh(view.findViewWithTag(THEME_TILES_TAG));
        }
    }

    private static final class StyledCategory extends PreferenceCategory {
        StyledCategory(Context context) {
            super(context);
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            SettingsStyle.styleHeading(view);
        }
    }

    /**
     * A main menu row: the icon in a 40dp tonal circle, then the title and a summary, on a card of its group.
     */
    private static final class MenuRowPreference extends Preference implements Shaped {
        private static final int TAG_CARD_POSITION = 0x4d4f0003;
        private int position = Expressive.ONLY;

        MenuRowPreference(Context context) {
            super(context);
        }

        @Override
        public boolean hasCard() {
            return true;
        }

        @Override
        public void setPosition(int position) {
            this.position = position;
        }

        @Override
        protected void onBindView(View view) {
            super.onBindView(view);
            // The list reuses row views as it scrolls, and a view keeps the card it was made with: it takes the shape
            // of the row it shows now (the last row was drawn with the corners of the first).
            Object shown = view.getTag(TAG_CARD_POSITION);
            if (!(shown instanceof Integer) || (Integer) shown != position) {
                view.setBackground(new Expressive.RowShape(getContext(), position));
                view.setTag(TAG_CARD_POSITION, position);
            }
        }

        @Override
        protected View onCreateView(ViewGroup parent) {
            Context context = getContext();
            LinearLayout row = new LinearLayout(context);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(context, 72 + 2));
            row.setBackground(new Expressive.RowShape(context, position));
            row.setPaddingRelative(0, 0, dp(context, Expressive.MARGIN_DP), 0);

            FrameLayout circle = new FrameLayout(context);
            circle.setBackground(SettingsStyle.circle(SettingsStyle.iconCircle(context)));
            LinearLayout.LayoutParams circleParams = new LinearLayout.LayoutParams(dp(context, 40), dp(context, 40));
            circleParams.setMarginStart(dp(context, Expressive.MARGIN_DP + 16));
            circleParams.setMarginEnd(dp(context, 16));
            row.addView(circle, circleParams);

            ImageView icon = new ImageView(context);
            icon.setId(android.R.id.icon);
            circle.addView(icon, new FrameLayout.LayoutParams(dp(context, 24), dp(context, 24), Gravity.CENTER));

            LinearLayout texts = new LinearLayout(context);
            texts.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams textsParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            textsParams.setMarginEnd(dp(context, 16));
            textsParams.topMargin = dp(context, 16);
            textsParams.bottomMargin = textsParams.topMargin;
            row.addView(texts, textsParams);

            TextView title = new TextView(context);
            title.setId(android.R.id.title);
            SettingsStyle.text(title, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_LARGE,
                    SettingsStyle.primary(context), 24);
            title.setSingleLine(true);
            title.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(title);

            TextView summary = new TextView(context);
            summary.setId(android.R.id.summary);
            SettingsStyle.text(summary, SettingsStyle.FONT_TEXT, SettingsStyle.TYPE_BODY_MEDIUM,
                    SettingsStyle.secondary(context), 20);
            summary.setMaxLines(2);
            summary.setEllipsize(TextUtils.TruncateAt.END);
            texts.addView(summary);
            return row;
        }
    }

    // endregion

    // region About

    private void showAbout() {
        int foreground = foregroundColor(this);
        int accent = accentColor(this);
        int secondary = secondaryTextColor(this);
        boolean night = SettingsStyle.isDark(this);
        int outline = night ? 0x33FFFFFF : 0x1F000000;
        int surface = SettingsStyle.colorSurfaceContainerHigh(this);

        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(this, 24), dp(this, 28), dp(this, 24), dp(this, 24));
        card.setBackground(rounded(surface, dp(this, 28), 0, 0));

        ImageView logo = new ImageView(this);
        try {
            logo.setImageDrawable(getPackageManager().getApplicationIcon(getPackageName()));
        } catch (PackageManager.NameNotFoundException ignored) {
        }
        card.addView(logo, new LinearLayout.LayoutParams(dp(this, 80), dp(this, 80)));

        TextView name = text("Google Maps Morphe", 24, foreground, true);
        name.setPadding(0, dp(this, 12), 0, dp(this, 16));
        card.addView(name);

        LinearLayout versionBox = new LinearLayout(this);
        versionBox.setOrientation(LinearLayout.VERTICAL);
        versionBox.setPadding(dp(this, 16), dp(this, 14), dp(this, 16), dp(this, 14));
        versionBox.setBackground(rounded(0, dp(this, 16), dp(this, 1), outline));
        TextView patched = text("Patched on " + MorpheSettings.patchedOn(), 15, accent, true);
        versionBox.addView(patched);
        TextView version = text("Google Maps " + appVersion(this), 14, foreground, false);
        version.setPadding(0, dp(this, 6), 0, 0);
        versionBox.addView(version);
        TextView hint = text("To update, patch a newer version of Google Maps with Morphe", 13, secondary, false);
        hint.setPadding(0, dp(this, 12), 0, 0);
        versionBox.addView(hint);
        card.addView(versionBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView linksHeader = text("Links", 17, foreground, true);
        linksHeader.setPadding(0, dp(this, 24), 0, dp(this, 12));
        card.addView(linksHeader);

        LinearLayout links = new LinearLayout(this);
        links.setOrientation(LinearLayout.VERTICAL);
        links.setPadding(dp(this, 16), dp(this, 4), dp(this, 16), dp(this, 4));
        links.setBackground(rounded(0, dp(this, 16), dp(this, 1), outline));
        links.addView(linkRow("code", "Source code", accent, foreground, () -> openUrl(SOURCE_URL)));
        View divider = new View(this);
        divider.setBackgroundColor(outline);
        links.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(this, 1)));
        links.addView(linkRow("language", "Morphe", accent, foreground, () -> openUrl(MORPHE_URL)));
        card.addView(links, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        ScrollView scroll = new ScrollView(this);
        scroll.addView(card);
        FrameLayout frame = new FrameLayout(this);
        frame.setPadding(dp(this, 20), dp(this, 24), dp(this, 20), dp(this, 24));
        frame.addView(scroll, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        dialog.setContentView(frame);

        if (dialog.getWindow() != null) {
            dialog.getWindow().setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int width = Math.min(getResources().getDisplayMetrics().widthPixels, dp(this, 480));
            dialog.getWindow().setLayout(width, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
    }

    private View linkRow(String iconName, String label, int accent, int foreground, Runnable onClick) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(this, 52));
        TypedValue ripple = new TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true)) {
            row.setBackgroundResource(ripple.resourceId);
        }
        row.setOnClickListener(v -> onClick.run());

        ImageView icon = new ImageView(this);
        icon.setImageDrawable(icon(this, iconName, accent));
        row.addView(icon, new LinearLayout.LayoutParams(dp(this, 24), dp(this, 24)));

        TextView text = text(label, 16, foreground, true);
        text.setGravity(Gravity.START);
        LinearLayout.LayoutParams textParams = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        textParams.setMarginStart(dp(this, 16));
        row.addView(text, textParams);

        ImageView chevron = new ImageView(this);
        chevron.setImageDrawable(icon(this, "chevron_right", accent));
        row.addView(chevron, new LinearLayout.LayoutParams(dp(this, 20), dp(this, 20)));
        return row;
    }

    private TextView text(String value, int sizeSp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_HORIZONTAL);
        view.setTypeface(SettingsStyle.font(this, bold ? SettingsStyle.FONT_TEXT_MEDIUM : SettingsStyle.FONT_TEXT));
        return view;
    }

    private static GradientDrawable rounded(int fill, int radius, int strokeWidth, int strokeColor) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(radius);
        if (strokeWidth > 0) drawable.setStroke(strokeWidth, strokeColor);
        return drawable;
    }

    // endregion

    // region Helpers

    static int dp(Context context, int dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    static int foregroundColor(Context context) {
        return SettingsStyle.colorOnSurface(context);
    }

    static int secondaryTextColor(Context context) {
        return SettingsStyle.colorOnSurfaceVariant(context);
    }

    static int accentColor(Context context) {
        return SettingsStyle.colorPrimary(context);
    }

    private static int resolveStyle(Context context, int attribute) {
        TypedValue value = new TypedValue();
        return context.getTheme().resolveAttribute(attribute, value, true) ? value.resourceId : 0;
    }

    /**
     * Maps' own icon of that name, else the one the patch adds, in the given color.
     */
    static Drawable icon(Context context, String name, int color) {
        return SettingsStyle.icon(context, name, color);
    }

    private void showKeyboard() {
        searchField.requestFocus();
        searchField.post(() -> {
            InputMethodManager manager = getSystemService(InputMethodManager.class);
            if (manager != null) manager.showSoftInput(searchField, InputMethodManager.SHOW_IMPLICIT);
        });
    }

    private void hideKeyboard() {
        InputMethodManager manager = getSystemService(InputMethodManager.class);
        if (manager != null) manager.hideSoftInputFromWindow(searchField.getWindowToken(), 0);
        searchField.clearFocus();
    }

    private static boolean isInstalled(Context context, String packageName) {
        try {
            context.getPackageManager().getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private static String appVersion(Context context) {
        try {
            PackageInfo info = context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
            return info.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "unknown";
        }
    }

    private void openUrl(String url) {
        open(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    private void explainPlayServices() {
        explain("Google Play services",
                "Android sends Google Maps share links (maps.app.goo.gl) to Google Play services first, and it has "
                        + "no switch for only those links.\n\n"
                        + "1. On the next page, turn off \"Open supported links\".\n"
                        + "2. Come back, tap \"Turn on map links\" and turn on maps.app.goo.gl.\n\n"
                        + "This also stops Play services opening its other links, such as Wallet, Nearby Share, "
                        + "digital car keys, Find My and Family links. They open in your browser or another app "
                        + "instead. Turn the switch back on to undo this.",
                MapLinks.PLAY_SERVICES);
    }

    private void explainStockMaps() {
        explain("Google Maps",
                "The Google Maps app takes maps.google.com links first.\n\n"
                        + "1. On the next page, turn off \"Open supported links\".\n"
                        + "2. Come back, tap \"Turn on map links\" and turn on maps.google.com.\n\n"
                        + "Google Maps then opens none of its web links. Turn the switch back on to undo this.",
                MapLinks.STOCK_MAPS);
    }

    /**
     * Says what to do on another app's "Open by default" page, then opens it.
     */
    private void explain(String title, String message, String packageName) {
        new SettingsStyle.DialogBuilder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("Open settings", (dialog, which) -> open(MapLinks.settingsIntent(packageName)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    // region Waze & external data source

    private static String needsExternalData(Context context) {
        return ExternalData.patched() ? null : "Needs the Waze & external data source patch";
    }

    private static String needsAvoidFlock(Context context) {
        String reason = needsExternalData(context);
        if (reason != null) return reason;
        return Steer.patched() ? null : "Needs the Avoid Flock cameras patch";
    }

    private static String speedingChimeSummary(Context context) {
        if (!SpeedAlerts.patched()) return "Needs the Speeding chime patch";
        int mode = MorpheSettings.getInt(MorpheSettings.SPEEDING_CHIME);
        return SpeedAlerts.LABELS[Math.max(0, Math.min(mode, SpeedAlerts.LABELS.length - 1))];
    }

    /** "Speed cameras: 42 cameras around you", and the Flock cameras' line below it. */
    private static String cameraStatus(Context context) {
        return "Speed cameras: " + SpeedCameras.status(false) + "\nFlock cameras: " + SpeedCameras.status(true);
    }

    /** Asks for one of [labels], saves its number under [key], and shows it in the row. */
    private void chooseNumber(String title, String key, CharSequence[] labels) {
        new SettingsStyle.DialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, Math.max(0, Math.min(MorpheSettings.getInt(key), labels.length - 1)),
                        (dialog, which) -> {
                            MorpheSettings.setInt(this, key, which);
                            dialog.dismiss();
                            refreshMenu();
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void chooseSpeedingChime() {
        chooseNumber("Speeding chime", MorpheSettings.SPEEDING_CHIME, SpeedAlerts.LABELS);
    }

    private void chooseCameraArea() {
        chooseNumber("Camera download area", MorpheSettings.CAMERA_DOWNLOAD_AREA, SpeedCameras.AREA_LABELS);
    }

    /** Asks which kinds of Waze alert show: a bit of the number each. */
    private void chooseWazeAlertTypes() {
        int mask = MorpheSettings.getInt(MorpheSettings.WAZE_ALERT_TYPES);
        boolean[] checked = new boolean[WazeAlerts.KIND_LABELS.length];
        for (int i = 0; i < checked.length; i++) checked[i] = (mask & (1 << i)) != 0;
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Waze alert types")
                .setMultiChoiceItems(WazeAlerts.KIND_LABELS, checked, (dialog, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("OK", (dialog, which) -> {
                    int chosen = 0;
                    for (int i = 0; i < checked.length; i++) if (checked[i]) chosen |= 1 << i;
                    MorpheSettings.setInt(this, MorpheSettings.WAZE_ALERT_TYPES, chosen);
                    refreshMenu();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // endregion

    // region Power saving choices

    private static String duration(int seconds) {
        if (seconds < 60) return seconds + " seconds";
        int minutes = seconds / 60;
        return minutes == 1 ? "1 minute" : minutes + " minutes";
    }

    private static String secondsSummary(int seconds, String off, String pattern) {
        return seconds <= 0 ? off : String.format(pattern, duration(seconds));
    }

    private static String frameRateSummary(int mode) {
        switch (mode) {
            case PowerSavingOptions.FRAME_RATE_NAVIGATING: return "The map draws 15 frames a second while navigating";
            case PowerSavingOptions.FRAME_RATE_EVERYWHERE: return "The map draws 15 frames a second everywhere";
            default: return "Off";
        }
    }

    /** Asks for one of a few lengths of time, saves it under the key, and shows it in the row. */
    private void chooseSeconds(String title, String key, int[] choices, String off, String pattern) {
        int current = MorpheSettings.getInt(key);
        CharSequence[] labels = new CharSequence[choices.length];
        int checked = 0;
        for (int i = 0; i < choices.length; i++) {
            labels[i] = choices[i] == 0 ? off : duration(choices[i]);
            if (choices[i] == current) checked = i;
        }
        new SettingsStyle.DialogBuilder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    MorpheSettings.setInt(this, key, choices[which]);
                    dialog.dismiss();
                    refreshMenu();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Asks for the spoofed location's coordinates, as typed or pasted (a geo: or Google Maps link works too). */
    private void chooseSpoofPoint() {
        double[] point = LocationSpoof.savedPoint();
        EditText field = new EditText(this);
        field.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        field.setSingleLine(true);
        field.setHint("28.0089, -82.2757");
        if (point != null) field.setText(String.format(java.util.Locale.US, "%.6f, %.6f", point[0], point[1]));
        field.setSelection(field.getText().length());
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Spoofed location")
                .setMessage("Latitude and longitude, or a link to a place")
                .setView(field)
                .setPositiveButton("Save", (dialog, which) -> {
                    double[] chosen = LocationSpoof.parse(field.getText().toString());
                    if (chosen == null) {
                        Toast.makeText(this, "No coordinates found in that", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    LocationSpoof.setPoint(this, chosen[0], chosen[1]);
                    refreshMenu();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void chooseProxyHost() {
        promptProxy("Proxy host", ProxySettings.host(), android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_URI, text -> ProxySettings.setHost(this, text));
    }

    private void chooseProxyPort() {
        int port = ProxySettings.port();
        promptProxy("Proxy port", port > 0 ? String.valueOf(port) : "", android.text.InputType.TYPE_CLASS_NUMBER, text -> {
            int number = 0;
            try {
                number = Integer.parseInt(text.trim());
            } catch (NumberFormatException ignored) {
            }
            ProxySettings.setPort(this, number > 0 && number < 65536 ? number : 0);
        });
    }

    /** Asks for a line of text, saves it, and offers the restart the change needs. */
    private void promptProxy(String title, String current, int inputType, java.util.function.Consumer<String> save) {
        EditText field = new EditText(this);
        field.setInputType(inputType);
        field.setSingleLine(true);
        field.setText(current);
        field.setSelection(field.getText().length());
        new SettingsStyle.DialogBuilder(this)
                .setTitle(title)
                .setView(field)
                .setPositiveButton("Save", (dialog, which) -> {
                    String text = field.getText().toString().trim();
                    if (text.equals(current)) return;
                    save.accept(text);
                    refreshMenu();
                    new SettingsStyle.DialogBuilder(this)
                            .setTitle("Restart required")
                            .setMessage("Restart Maps for this change to take effect")
                            .setPositiveButton("Restart", (d, w) -> restartApp(this))
                            .setNegativeButton("Not now", null)
                            .show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    /** Where Maps gets its location from. A source that is missing or disabled is listed but cannot be picked. */
    private void chooseLocationSource() {
        String[] sources = {LocationSource.ANDROID, LocationSource.MICROG, LocationSource.GOOGLE};
        CharSequence[] labels = new CharSequence[sources.length];
        for (int i = 0; i < sources.length; i++) {
            labels[i] = LocationSource.label(sources[i])
                    + (LocationSource.usable(this, sources[i]) ? "" : " (not installed or disabled)");
        }
        String current = LocationSource.inUse(this);
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Location source")
                .setSingleChoiceItems(labels, Math.max(0, Arrays.asList(sources).indexOf(current)), (dialog, which) -> {
                    dialog.dismiss();
                    if (!LocationSource.usable(this, sources[which])) {
                        Toast.makeText(this, labels[which], Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (sources[which].equals(current)) return;
                    LocationSource.choose(this, sources[which]);
                    refreshMenu();
                    new SettingsStyle.DialogBuilder(this)
                            .setTitle("Restart required")
                            .setMessage("Restart Maps for this change to take effect")
                            .setPositiveButton("Restart", (d, w) -> restartApp(this))
                            .setNegativeButton("Not now", null)
                            .show();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void chooseFrameRate() {
        CharSequence[] labels = {"Off", "While navigating", "Everywhere"};
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Lower frame rate")
                .setSingleChoiceItems(labels, MorpheSettings.getInt(MorpheSettings.POWER_SAVING_FRAME_RATE),
                        (dialog, which) -> {
                            MorpheSettings.setInt(this, MorpheSettings.POWER_SAVING_FRAME_RATE, which);
                            dialog.dismiss();
                            refreshMenu();
                        })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // endregion

    // region Quick report buttons

    private static String quickReportsSummary(Context context) {
        if (!MapReports.patched()) return "Not in this build";
        java.util.Set<String> chosen = MorpheSettings.quickReportTypes();
        List<String> names = new ArrayList<>();
        for (String[] choice : MapReports.quickChoices()) {
            if (chosen.contains(choice[0])) names.add(MapReports.quickLabel(context, choice[0]));
        }
        if (names.isEmpty()) return "None: no report buttons on the side";
        if (names.size() <= 3) return String.join(", ", names) + (names.size() == 1 ? ": one tap reports it" : "");
        return String.join(", ", names.subList(0, 2)) + " & " + (names.size() - 2) + " more";
    }

    /** The report types that get a round button of their own on the navigation screen, a tick for each. */
    private void chooseQuickReports() {
        List<String[]> choices = MapReports.quickChoices();
        java.util.Set<String> chosen = MorpheSettings.quickReportTypes();
        CharSequence[] labels = new CharSequence[choices.size()];
        boolean[] checked = new boolean[choices.size()];
        for (int i = 0; i < choices.size(); i++) {
            labels[i] = MapReports.quickLabel(this, choices.get(i)[0]);
            checked[i] = chosen.contains(choices.get(i)[0]);
        }
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Quick report buttons")
                .setMultiChoiceItems(labels, checked, (dialog, which, on) -> checked[which] = on)
                .setPositiveButton("OK", (dialog, which) -> {
                    java.util.Set<String> picked = new java.util.HashSet<>();
                    for (int i = 0; i < choices.size(); i++) if (checked[i]) picked.add(choices.get(i)[0]);
                    MorpheSettings.preferences(this).edit().putStringSet(MorpheSettings.QUICK_REPORTS, picked).apply();
                    refreshMenu();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // endregion

    // region Media apps in navigation

    private static String mediaAppsSummary(Context context) {
        if (!MediaApps.patched()) return "Not in this build";
        List<String> chosen = MediaApps.chosen(context);
        if (chosen.isEmpty()) return "All, the one playing first";
        List<String> names = new ArrayList<>();
        for (String pkg : chosen) names.add(MediaApps.label(context, pkg));
        if (names.size() <= 3) return String.join(", ", names);
        return String.join(", ", names.subList(0, 2)) + " & " + (names.size() - 2) + " more";
    }

    private static String followMediaSummary(Context context) {
        if (!PlayingMedia.patched()) return "Not in this build";
        if (!PlayingMedia.declared(context, MediaListener.class)) return "Needs a patched install";
        return PlayingMedia.allowed(context)
                ? "On: the media controls show what any app is playing"
                : "Needs notification access";
    }

    /** Notification access has no runtime prompt: Android's own page, or first what to do there if it is restricted. */
    private void requestMediaAccess() {
        PlayingMedia.requestAccess(this, 0);
    }

    /** The apps shown in the row under the media controls in navigation; none chosen shows all of them. */
    private void chooseMediaApps() {
        List<String> all = MediaApps.candidates(this);
        List<String> chosen = MediaApps.chosen(this);
        // Chosen, but not offered right now (not installed, no media browser): kept so choosing is not lost.
        for (String pkg : chosen) if (!all.contains(pkg)) all.add(pkg);
        if (all.isEmpty()) {
            Toast.makeText(this, "No media apps found", Toast.LENGTH_SHORT).show();
            return;
        }
        List<String> apps = all;
        CharSequence[] labels = new CharSequence[apps.size()];
        boolean[] checked = new boolean[apps.size()];
        for (int i = 0; i < apps.size(); i++) {
            labels[i] = MediaApps.label(this, apps.get(i));
            checked[i] = chosen.contains(apps.get(i));
        }
        new SettingsStyle.DialogBuilder(this)
                .setTitle("Media apps in navigation")
                .setMultiChoiceItems(labels, checked, (dialog, which, on) -> checked[which] = on)
                .setPositiveButton("OK", (dialog, which) -> {
                    List<String> picked = new ArrayList<>();
                    for (int i = 0; i < apps.size(); i++) if (checked[i]) picked.add(apps.get(i));
                    MediaApps.setChosen(this, picked);
                    refreshMenu();
                    // Read when navigation starts, so no restart -- unless an app newly picked is one Maps lists only
                    // when picked (no Android Auto support, and no app picked before): Maps collects its media apps once,
                    // at start.
                    for (String pkg : picked) {
                        boolean wasListed = chosen.isEmpty() ? MediaApps.listedWhenNonePicked(this, pkg)
                                : chosen.contains(pkg) || MediaApps.listedAnyway(this, pkg);
                        if (!wasListed) {
                            new SettingsStyle.DialogBuilder(this)
                                    .setTitle("Restart required")
                                    .setMessage("Restart Maps to offer the apps you added")
                                    .setPositiveButton("Restart", (d, w) -> restartApp(this))
                                    .setNegativeButton("Later", null)
                                    .show();
                            break;
                        }
                    }
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    // endregion

    private static final int REQUEST_SEARCH_BAR_ICON = 7001;

    /** Offers an image from the phone for the search bar's icon, or the app icon's pin back. */
    private void chooseSearchBarIcon() {
        boolean custom = SearchBarIcon.isCustom(this);
        AlertDialog.Builder builder = new SettingsStyle.DialogBuilder(this)
                .setTitle("Search bar icon")
                .setNegativeButton("Cancel", null);
        if (custom) {
            String pin = AppIcon.patched(this) ? "Match the app icon" : "Use the Google Maps pin";
            builder.setItems(new CharSequence[]{"Choose another image", pin}, (dialog, which) -> {
                if (which == 0) pickSearchBarIcon();
                else {
                    SearchBarIcon.reset(this);
                    refreshAfterIconChange();
                }
            });
        } else {
            builder.setItems(new CharSequence[]{"Choose an image"}, (dialog, which) -> pickSearchBarIcon());
        }
        builder.show();
    }

    private void pickSearchBarIcon() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("image/*");
        try {
            startActivityForResult(pick, REQUEST_SEARCH_BAR_ICON);
        } catch (ActivityNotFoundException e) {
            Toast.makeText(this, "No app can pick an image", Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (SettingsBackup.onActivityResult(this, requestCode, resultCode, data)) return;
        if (requestCode != REQUEST_SEARCH_BAR_ICON || resultCode != RESULT_OK || data == null || data.getData() == null) {
            return;
        }
        if (SearchBarIcon.save(this, data.getData())) refreshAfterIconChange();
        else Toast.makeText(this, "Could not use that image", Toast.LENGTH_SHORT).show();
    }

    private void refreshMenu() {
        Fragment fragment = getFragmentManager().findFragmentById(CONTAINER_ID);
        if (fragment instanceof MenuFragment) ((MenuFragment) fragment).refreshActions();
    }

    private void refreshAfterIconChange() {
        refreshMenu();
        Toast.makeText(this, "Search bar icon changed", Toast.LENGTH_SHORT).show();
    }

    private void open(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            Toast.makeText(this, "Could not open it", Toast.LENGTH_SHORT).show();
        }
    }

    static void restartApp(Context context) {
        Intent launch = context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        if (launch == null || launch.getComponent() == null) return;
        context.startActivity(Intent.makeRestartActivityTask(launch.getComponent()));
        Runtime.getRuntime().exit(0);
    }

    // endregion
}
