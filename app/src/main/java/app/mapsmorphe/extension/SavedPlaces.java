package app.mapsmorphe.extension;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Places the user added with {@link PlaceEditorActivity}, each with its own badge under the search box.
 */
final class SavedPlaces {
    private static final String TAG = "MapsMorphe";
    /** The saved places as JSON, also in the settings export. */
    static final String PLACES = "morphe_places";
    /** One switch per place: this prefix and the place's id, so renaming a place keeps it. */
    private static final String SHOW_PREFIX = "morphe_show_place:";

    /** The icons a badge can have: drawables the patch adds. */
    static final String[] ICONS = {"pin", "person", "home", "work", "heart", "flag", "star", "bookmark",
            "food", "coffee", "bar", "shopping", "gas", "hospital"};

    static final class Place {
        final String id;
        final String name;
        /** What Maps looks up: an address, the name of a business, or coordinates. */
        final String address;

        /** One of {@link #ICONS}. */
        final String icon;

        Place(String id, String name, String address, String icon) {
            this.id = id;
            this.name = name;
            this.address = address;
            this.icon = icon;
        }

        String showKey() {
            return SHOW_PREFIX + id;
        }
    }

    private SavedPlaces() {
    }

    /**
     * @return The places, in the order they were added.
     */
    static List<Place> load(Context context) {
        List<Place> places = new ArrayList<>();
        SharedPreferences preferences = MorpheSettings.preferences(context);
        if (preferences == null) return places;
        try {
            JSONArray array = new JSONArray(preferences.getString(PLACES, "[]"));
            for (int i = 0; i < array.length(); i++) {
                JSONObject place = array.getJSONObject(i);
                places.add(new Place(place.getString("id"), place.getString("name"), place.getString("address"),
                        place.optString("icon", ICONS[0])));
            }
        } catch (Throwable t) {
            Log.e(TAG, "Saved places: could not read", t);
        }
        return places;
    }

    /**
     * Puts the place where the one with its id was, or at the end.
     */
    static void put(Context context, Place place) {
        List<Place> places = load(context);
        int index = indexOf(places, place.id);
        if (index < 0) places.add(place);
        else places.set(index, place);
        save(context, places);
    }

    static void remove(Context context, Place place) {
        List<Place> places = load(context);
        int index = indexOf(places, place.id);
        if (index >= 0) places.remove(index);
        save(context, places);
        MorpheSettings.preferences(context).edit().remove(place.showKey()).apply();
    }

    private static int indexOf(List<Place> places, String id) {
        for (int i = 0; i < places.size(); i++) {
            if (places.get(i).id.equals(id)) return i;
        }
        return -1;
    }

    private static void save(Context context, List<Place> places) {
        try {
            JSONArray array = new JSONArray();
            for (Place place : places) {
                array.put(new JSONObject().put("id", place.id).put("name", place.name).put("address", place.address)
                        .put("icon", place.icon));
            }
            MorpheSettings.preferences(context).edit().putString(PLACES, array.toString()).apply();
        } catch (Throwable t) {
            Log.e(TAG, "Saved places: could not save", t);
        }
    }

    /**
     * Opens directions to the place in this app, like the Home and Work badges do.
     */
    static void open(Context context, Place place) {
        try {
            Uri link = Uri.parse("https://maps.google.com/maps").buildUpon()
                    .appendQueryParameter("daddr", place.address)
                    .build();
            context.startActivity(new Intent(Intent.ACTION_VIEW, link)
                    .addCategory(Intent.CATEGORY_BROWSABLE)
                    .setPackage(context.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Throwable t) {
            Log.e(TAG, "Saved places: could not open directions", t);
        }
    }
}
