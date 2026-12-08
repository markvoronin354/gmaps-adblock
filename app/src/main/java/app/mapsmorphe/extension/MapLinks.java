package app.mapsmorphe.extension;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.verify.domain.DomainVerificationManager;
import android.content.pm.verify.domain.DomainVerificationUserState;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.TextUtils;
import android.widget.Toast;

import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Opens map links from other apps in Maps, for the links Maps can't open by itself.
 * <ul>
 * <li>Apple Maps links (maps.apple.com, and the short maps.apple links) are turned into a geo: link or a Google Maps
 * directions link. Short links are first followed to the full maps.apple.com link they redirect to. A link with
 * nothing Maps can use (a guide, or a place given only by Apple's place id) opens in the browser instead.</li>
 * <li>Google Maps share links (maps.app.goo.gl) are followed to the google.com/maps link they redirect to. Stock Maps
 * relies on Play services to do this, so without it they would open in the browser.</li>
 * </ul>
 * Each kind of link reaches this activity through an activity alias of its own patch.
 */
@SuppressWarnings("unused")
public final class MapLinks extends Activity {
    static final String APPLE_ALIAS = "app.mapsmorphe.extension.AppleMapsLinks";
    static final String GOOGLE_ALIAS = "app.mapsmorphe.extension.GoogleMapsLinks";
    private static final String ACTIVITY = "app.mapsmorphe.extension.MapLinks";
    private static final String MAPS_ACTIVITY = "com.google.android.maps.MapsActivity";
    private static final String HOST = "maps.apple.com";
    private static final String SHORT_HOST = "maps.apple";
    private static final String GOOGLE_SHARE_HOST = "maps.app.goo.gl";
    private static final String[] APPLE_HOSTS = {HOST, SHORT_HOST};
    /** The hosts of Google Maps links. The Google Maps links patch removes the other ones Maps declares. */
    private static final String[] GOOGLE_HOSTS = {GOOGLE_SHARE_HOST, "maps.google.com"};

    /**
     * Apps that can take Google Maps links before this one. Play services' name is put together at run time, as the
     * GmsCore support patch renames it to MicroG-RE's wherever it appears in the code.
     */
    static final String PLAY_SERVICES = String.join(".", "com", "google", "android", "gms");
    static final String STOCK_MAPS = "com.google.android.apps.maps";

    private static final Pattern COORDINATE =
            Pattern.compile("\\s*[-+]?\\d{1,3}(\\.\\d+)?\\s*,\\s*[-+]?\\d{1,3}(\\.\\d+)?\\s*");

    /** Names Apple gives a place that is only a spot on the map. Searching for them finds nothing useful. */
    private static final String[] PIN_NAMES = {
            "dropped pin", "marked location", "my location", "current location", "location",
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Uri link = getIntent() == null ? null : getIntent().getData();
        if (link == null) {
            finish();
            return;
        }
        if (isShortLink(link) || isGoogleShareLink(link)) {
            // Following the redirect needs the network, so not on the main thread.
            new Thread(() -> {
                Uri full = isGoogleShareLink(link) ? expandGoogle(link) : expandApple(link);
                runOnUiThread(() -> open(full != null ? full : link));
            }, "MorpheMapLink").start();
        } else {
            open(link);
        }
    }

    private void open(Uri link) {
        Uri converted;
        if (isGoogleMapsLink(link)) {
            // A share link that was followed.
            converted = link;
        } else if (isAppleLink(link)) {
            converted = convert(link);
        } else {
            // A short link that could not be followed.
            converted = null;
        }
        try {
            if (converted != null) {
                startActivity(mapsIntent(converted));
            } else {
                openInBrowser(link);
            }
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                openInBrowser(link);
            } catch (ActivityNotFoundException | SecurityException ignored) {
                Toast.makeText(this, "Could not open the link", Toast.LENGTH_SHORT).show();
            }
        }
        finish();
        overridePendingTransition(0, 0);
    }

    private Intent mapsIntent(Uri uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW, uri)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setPackage(getPackageName());
        ComponentName maps = new ComponentName(getPackageName(), MAPS_ACTIVITY);
        if (intent.setComponent(maps).resolveActivity(getPackageManager()) == null) intent.setComponent(null);
        return intent;
    }

    /**
     * Opens the link in the browser, never back here.
     */
    private void openInBrowser(Uri link) {
        Intent intent = new Intent(Intent.ACTION_VIEW, link)
                .addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String browser = defaultBrowser();
        if (browser != null) {
            startActivity(intent.setPackage(browser));
            return;
        }
        // No default browser: let the person pick one, but not this app.
        Intent chooser = Intent.createChooser(intent, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        chooser.putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, new ComponentName[]{
                new ComponentName(getPackageName(), ACTIVITY),
                new ComponentName(getPackageName(), APPLE_ALIAS),
                new ComponentName(getPackageName(), GOOGLE_ALIAS),
                new ComponentName(getPackageName(), MAPS_ACTIVITY),
        });
        startActivity(chooser);
    }

    /**
     * @return The package of the default browser: the app a plain web link opens in. Null if none is set.
     */
    private String defaultBrowser() {
        Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/"))
                .addCategory(Intent.CATEGORY_BROWSABLE);
        android.content.pm.ResolveInfo info =
                getPackageManager().resolveActivity(web, PackageManager.MATCH_DEFAULT_ONLY);
        if (info == null || info.activityInfo == null) return null;
        String browser = info.activityInfo.packageName;
        // "android" is the app picker, shown when there is no default.
        return "android".equals(browser) || getPackageName().equals(browser) ? null : browser;
    }

    // ---- Kinds of links ---------------------------------------------------------------------------------------

    private static String host(Uri link) {
        return link.getHost() == null ? "" : link.getHost().toLowerCase(Locale.ROOT);
    }

    private static boolean isShortLink(Uri link) {
        return host(link).equals(SHORT_HOST);
    }

    private static boolean isAppleLink(Uri link) {
        return host(link).equals(HOST);
    }

    private static boolean isGoogleShareLink(Uri link) {
        return host(link).equals(GOOGLE_SHARE_HOST);
    }

    /**
     * @return Whether the link is a Google Maps link on google.com or a country's google.*, with or without "www.".
     */
    private static boolean isGoogleMapsLink(Uri link) {
        String host = host(link);
        if (host.startsWith("www.")) host = host.substring(4);
        else if (host.startsWith("maps.")) host = host.substring(5);
        return host.matches("google(\\.[a-z]{2,3}){1,2}");
    }

    // ---- Short links ------------------------------------------------------------------------------------------

    /**
     * @return The maps.apple.com link the short link redirects to, or null if it could not be followed.
     */
    private static Uri expandApple(Uri link) {
        return expand(link, host -> host.equals(HOST), host -> host.endsWith(".apple.com") || host.equals(SHORT_HOST));
    }

    /**
     * @return The google.com/maps link the share link redirects to, or null if it could not be followed.
     */
    private static Uri expandGoogle(Uri link) {
        return expand(link,
                host -> isGoogleMapsLink(Uri.parse("https://" + host + "/")),
                host -> host.equals("goo.gl") || host.endsWith(".goo.gl"));
    }

    private interface HostCheck {
        boolean test(String host);
    }

    /**
     * Follows the link's redirects without loading any page.
     *
     * @param done    Hosts of the full link: following stops there.
     * @param through Hosts whose redirects may be followed. Any other host stops it.
     */
    private static Uri expand(Uri link, HostCheck done, HostCheck through) {
        String url = link.buildUpon().scheme("https").build().toString();
        for (int hop = 0; hop < 5; hop++) {
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(url).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(6000);
                connection.setReadTimeout(6000);
                int code = connection.getResponseCode();
                String location = connection.getHeaderField("Location");
                if (code < 300 || code >= 400 || location == null) return null;
                Uri next = Uri.parse(new URL(new URL(url), location).toString());
                String host = host(next);
                if (done.test(host)) return next;
                if (!through.test(host)) return null;
                url = next.toString();
            } catch (Exception e) {
                return null;
            } finally {
                if (connection != null) connection.disconnect();
            }
        }
        return null;
    }

    // ---- Conversion -------------------------------------------------------------------------------------------

    /**
     * Turns a maps.apple.com link into a link Maps opens: a Google Maps directions link for directions, else a geo:
     * link. Handles both the current links (/place, /search, /directions, /frame) and the older ones (?q=, ?ll=,
     * ?daddr=, ...).
     *
     * @return The link for Maps, or null if the Apple link has nothing Maps can use.
     */
    static Uri convert(Uri link) {
        String path = link.getPath() == null ? "" : link.getPath().toLowerCase(Locale.ROOT);
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);

        if (path.equals("/directions") || param(link, "daddr") != null || param(link, "destination") != null) {
            return directions(link);
        }

        String name = first(param(link, "name"), param(link, "q"), param(link, "query"));
        String address = param(link, "address");
        String pin = first(param(link, "coordinate"), param(link, "ll"));
        String center = first(param(link, "center"), param(link, "sll"), param(link, "near"));
        if (!isCoordinate(pin)) pin = null;
        if (!isCoordinate(center)) center = null;

        String label = null;
        if (name != null && (isPinName(name) || isCoordinate(name))) {
            label = name;
            name = null;
        }
        String query = joinPlace(name, address);

        if (pin != null) {
            // A place: search for it by name and address around its spot, so Maps shows the place itself and not
            // just a pin. With no name or address, drop a pin.
            return query != null
                    ? geo(pin, query)
                    : geo("0,0", trim(pin) + (label == null ? "" : "(" + label + ")"));
        }
        if (query != null) {
            return geo(center != null ? center : "0,0", query);
        }
        if (center != null) {
            Uri.Builder builder = Uri.parse("geo:" + trim(center)).buildUpon();
            String zoom = param(link, "z");
            if (zoom != null && zoom.matches("\\d{1,2}(\\.\\d+)?")) builder.appendQueryParameter("z", zoom);
            return builder.build();
        }
        if ("my-location".equals(param(link, "place-id"))) {
            return geo("0,0", "");
        }
        return null;
    }

    private static Uri directions(Uri link) {
        Uri.Builder builder = Uri.parse("https://www.google.com/maps/dir/").buildUpon()
                .appendQueryParameter("api", "1");
        String destination = first(param(link, "destination"), param(link, "daddr"));
        String origin = first(param(link, "source"), param(link, "saddr"));
        if (origin != null && !isPinName(origin)) builder.appendQueryParameter("origin", trim(origin));
        if (destination != null) builder.appendQueryParameter("destination", trim(destination));

        List<String> waypoints = new ArrayList<>();
        for (String waypoint : link.getQueryParameters("waypoint")) {
            if (!TextUtils.isEmpty(waypoint) && !TextUtils.isEmpty(waypoint.trim())) waypoints.add(waypoint.trim());
        }
        if (!waypoints.isEmpty()) builder.appendQueryParameter("waypoints", TextUtils.join("|", waypoints));

        String mode = travelMode(first(param(link, "mode"), param(link, "dirflg")));
        if (mode != null) builder.appendQueryParameter("travelmode", mode);

        String avoid = param(link, "avoid");
        if (avoid != null) {
            List<String> google = new ArrayList<>();
            for (String part : avoid.toLowerCase(Locale.ROOT).split(",")) {
                if (part.trim().equals("tolls")) google.add("tolls");
                else if (part.trim().equals("highways")) google.add("highways");
            }
            if (!google.isEmpty()) builder.appendQueryParameter("avoid", TextUtils.join(",", google));
        }
        return builder.build();
    }

    private static String travelMode(String mode) {
        if (mode == null) return null;
        switch (mode.toLowerCase(Locale.ROOT)) {
            case "driving":
            case "d":
                return "driving";
            case "walking":
            case "w":
                return "walking";
            case "transit":
            case "r":
                return "transit";
            case "cycling":
            case "c":
                return "bicycling";
            default:
                return null;
        }
    }

    private static Uri geo(String coordinate, String query) {
        String uri = "geo:" + trim(coordinate);
        return Uri.parse(TextUtils.isEmpty(query) ? uri : uri + "?q=" + Uri.encode(query));
    }

    /**
     * "Name, address", leaving out the name when the address already starts with it.
     */
    private static String joinPlace(String name, String address) {
        if (name == null) return address;
        if (address == null) return name;
        String lowerAddress = address.toLowerCase(Locale.ROOT);
        String lowerName = name.toLowerCase(Locale.ROOT);
        if (lowerAddress.startsWith(lowerName)) return address;
        if (lowerName.startsWith(lowerAddress)) return name;
        return name + ", " + address;
    }

    private static String param(Uri link, String name) {
        try {
            String value = link.getQueryParameter(name);
            return value == null || value.trim().isEmpty() ? null : value.trim();
        } catch (UnsupportedOperationException e) {
            return null;
        }
    }

    private static String first(String... values) {
        for (String value : values) if (value != null) return value;
        return null;
    }

    private static boolean isCoordinate(String value) {
        return value != null && COORDINATE.matcher(value).matches();
    }

    private static boolean isPinName(String value) {
        String lower = value.trim().toLowerCase(Locale.ROOT);
        for (String name : PIN_NAMES) if (lower.equals(name)) return true;
        return false;
    }

    private static String trim(String coordinate) {
        return coordinate.replaceAll("\\s+", "");
    }

    // ---- Settings ---------------------------------------------------------------------------------------------

    private static boolean hasComponent(Context context, String name) {
        try {
            context.getPackageManager().getActivityInfo(new ComponentName(context, name), 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /**
     * @return Whether this build has either link patch.
     */
    static boolean isIncluded(Context context) {
        return hasComponent(context, APPLE_ALIAS) || hasComponent(context, GOOGLE_ALIAS);
    }

    /**
     * @return Whether Android sends all these hosts' links to this app: the person allowed them under Open by
     * default.
     */
    private static boolean isAllowed(Context context, String[] hosts) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        try {
            DomainVerificationManager manager = context.getSystemService(DomainVerificationManager.class);
            DomainVerificationUserState state = manager.getDomainVerificationUserState(context.getPackageName());
            if (state == null || !state.isLinkHandlingAllowed()) return false;
            Map<String, Integer> states = state.getHostToStateMap();
            for (String host : hosts) {
                Integer value = states.get(host);
                if (value == null || value == DomainVerificationUserState.DOMAIN_STATE_NONE) return false;
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    /**
     * @return Whether this build has the Google Maps links patch.
     */
    static boolean hasGoogleLinks(Context context) {
        return hasComponent(context, GOOGLE_ALIAS);
    }

    /**
     * @return The package a link opens in, or null if Android can't tell.
     */
    private static String handler(Context context, String url) {
        Intent link = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE);
        android.content.pm.ResolveInfo info =
                context.getPackageManager().resolveActivity(link, PackageManager.MATCH_DEFAULT_ONLY);
        return info == null || info.activityInfo == null ? null : info.activityInfo.packageName;
    }

    static String playServicesSummary(Context context) {
        String handler = handler(context, "https://" + GOOGLE_SHARE_HOST + "/x");
        if (PLAY_SERVICES.equals(handler)) return "Takes share links (" + GOOGLE_SHARE_HOST + ") first. Tap for help.";
        if (context.getPackageName().equals(handler)) return "Share links open here";
        return "Not taking share links";
    }

    static String stockMapsSummary(Context context) {
        String handler = handler(context, "https://maps.google.com/maps");
        if (STOCK_MAPS.equals(handler)) return "Takes maps.google.com links first. Tap for help.";
        if (context.getPackageName().equals(handler)) return "maps.google.com links open here";
        return "Not taking maps.google.com links";
    }

    static String summary(Context context) {
        boolean apple = hasComponent(context, APPLE_ALIAS);
        boolean google = hasComponent(context, GOOGLE_ALIAS);
        if (!apple && !google) return "Not included in this build";
        boolean appleOn = !apple || isAllowed(context, APPLE_HOSTS);
        boolean googleOn = isAllowed(context, GOOGLE_HOSTS);
        String kinds = apple ? "Google Maps and Apple Maps" : "Google Maps";
        if (appleOn && googleOn) return "On. " + kinds + " links open here. Tap to change it.";
        return "Some " + kinds + " links open elsewhere. Tap, then allow every supported link.";
    }

    /**
     * Opens Android's "Open by default" page of this app, where links of other sites can be allowed.
     */
    static Intent settingsIntent(Context context) {
        return settingsIntent(context.getPackageName());
    }

    /**
     * The "Open by default" page of any app.
     */
    static Intent settingsIntent(String packageName) {
        Uri app = Uri.parse("package:" + packageName);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new Intent(Settings.ACTION_APP_OPEN_BY_DEFAULT_SETTINGS, app);
        }
        return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app);
    }
}
