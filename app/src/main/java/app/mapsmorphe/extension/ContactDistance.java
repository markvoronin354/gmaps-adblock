package app.mapsmorphe.extension;

import android.content.Context;
import android.location.Address;
import android.location.Geocoder;
import android.location.Location;
import android.location.LocationManager;
import android.util.Log;
import android.view.View;
import android.widget.TextView;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * How far off a contact's address is, in a straight line, written like the distances under Maps' suggestions.
 * <p>
 * Where the address is comes from the phone's address lookup, which goes online. It is asked once for each address while
 * Maps runs. Used on the main thread only.
 */
final class ContactDistance {
    private static final String TAG = "MapsMorphe";
    /** An older location may be far from where the phone is now. */
    private static final long LOCATION_MAX_AGE_MS = 10 * 60_000;
    private static final double METERS_PER_MILE = 1609.344;

    /** Latitude and longitude by address, null for an address that wasn't found. */
    private static final Map<String, double[]> places = new HashMap<>();
    private static final Set<String> asked = new HashSet<>();

    private ContactDistance() {
    }

    /**
     * Writes the distance to the address in the view and shows it. It stays hidden when the distance isn't known. For an
     * address not looked up yet, {@code found} is run once it is, to call this again.
     */
    static void show(TextView view, String address, Runnable found) {
        if (!places.containsKey(address)) {
            find(view.getContext().getApplicationContext(), view.getRootView(), address, found);
            return;
        }
        double[] place = places.get(address);
        Location here = place == null ? null : lastLocation(view.getContext());
        if (here == null) return;
        float[] meters = new float[1];
        Location.distanceBetween(here.getLatitude(), here.getLongitude(), place[0], place[1], meters);
        view.setText(text(meters[0]));
        view.setVisibility(View.VISIBLE);
    }

    private static void find(Context context, View main, String address, Runnable found) {
        if (!Geocoder.isPresent() || !asked.add(address)) return;
        new Thread(() -> {
            double[] place = null;
            boolean answered = false;
            try {
                @SuppressWarnings("deprecation")
                List<Address> results = new Geocoder(context).getFromLocationName(address, 1);
                answered = true;
                if (results != null && !results.isEmpty() && results.get(0).hasLatitude()
                        && results.get(0).hasLongitude()) {
                    place = new double[]{results.get(0).getLatitude(), results.get(0).getLongitude()};
                }
            } catch (Throwable t) {
                Log.w(TAG, "Contacts first: could not look up an address", t);
            }
            double[] result = place;
            boolean keep = answered;
            main.post(() -> {
                asked.remove(address);
                // Without an answer, such as when offline, it is asked again the next time.
                if (!keep) return;
                places.put(address, result);
                found.run();
            });
        }).start();
    }

    private static Location lastLocation(Context context) {
        try {
            LocationManager manager = context.getSystemService(LocationManager.class);
            Location newest = null;
            for (String provider : manager.getProviders(true)) {
                Location location = manager.getLastKnownLocation(provider);
                if (location != null && (newest == null || location.getTime() > newest.getTime())) newest = location;
            }
            if (newest == null || System.currentTimeMillis() - newest.getTime() > LOCATION_MAX_AGE_MS) return null;
            return newest;
        } catch (SecurityException e) {
            return null;
        }
    }

    /** "500 ft", "4.9 mi" or "12 mi" where miles are the custom (US, UK, Liberia, Myanmar), else "350 m" or "12 km". */
    private static String text(double meters) {
        Locale locale = Locale.getDefault();
        String country = locale.getCountry();
        boolean miles = "US".equals(country) || "GB".equals(country) || "LR".equals(country) || "MM".equals(country);
        double far = meters / (miles ? METERS_PER_MILE : 1000);
        // A no-break space keeps the number with its unit.
        if (miles && far < 0.1) return String.format(locale, "%d ft", Math.round(meters / 0.3048));
        if (!miles && far < 1) return String.format(locale, "%d m", Math.round(meters));
        return String.format(locale, far < 9.95 ? "%.1f %s" : "%,.0f %s", far, miles ? "mi" : "km");
    }
}
