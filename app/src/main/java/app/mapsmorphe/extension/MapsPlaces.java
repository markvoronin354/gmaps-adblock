package app.mapsmorphe.extension;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal;
import android.util.Log;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Places that can get a badge: the ones saved in Maps and the addresses of contacts.
 * <p>
 * Maps keeps a copy of what is saved to the account in its database gmm_sync.db, one protocol buffer per row of the
 * table sync_item_data, sorted into numbered kinds ("corpus"): starred places, Home, Work and labeled places, the
 * saved lists, and the places in those lists. It is only read, never written.
 */
final class MapsPlaces {
    private static final String TAG = "MapsMorphe";
    private static final String DATABASE = "gmm_sync.db";

    private static final int STARRED = 7;
    private static final int LABELED = 11;
    private static final int LISTS = 13;
    private static final int LIST_PLACES = 14;

    /** Maps' kinds of list. */
    private static final int FAVORITES_LIST = 2;
    private static final int WANT_TO_GO_LIST = 3;

    static final String LABELED_GROUP = "Labeled";
    static final String CONTACTS_GROUP = "Contacts";

    /** One place that can be picked. */
    static final class Choice {
        /** The list it is in. */
        final String group;
        final String name;
        /** Shown under the name. */
        final String detail;
        /** What Maps is asked for directions to. */
        final String destination;
        /** The icon its badge starts with, one of {@link SavedPlaces#ICONS}. */
        final String icon;

        Choice(String group, String name, String detail, String destination, String icon) {
            this.group = group;
            this.name = name;
            this.detail = detail;
            this.destination = destination;
            this.icon = icon;
        }
    }

    private MapsPlaces() {
    }

    // ---- Saved in Maps ----------------------------------------------------------------------------------------

    /**
     * @return Labeled places (Home and Work first), then the lists, favorites and starred places first.
     */
    static List<Choice> saved(Context context) {
        List<Choice> places = new ArrayList<>();
        File file = context.getDatabasePath(DATABASE);
        if (!file.exists()) return places;
        // The default error handler deletes a database it can't read.
        try (SQLiteDatabase database = SQLiteDatabase.openDatabase(file.getPath(), null,
                SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS, broken -> { })) {
            labeled(database, places);
            // The name Maps gives a saved point that is no business or address, in the phone's language.
            int id = context.getResources().getIdentifier("DROPPED_PIN_TEXT", "string", context.getPackageName());
            String droppedPin = id == 0 ? "Dropped pin" : context.getString(id);
            Map<String, List<Choice>> lists = lists(database, droppedPin);
            List<Choice> starred = starred(database, droppedPin);
            // Favorites and Want to go come first, then Starred, then the others.
            for (List<Choice> list : lists.values()) {
                if (!list.isEmpty() && "heart".equals(list.get(0).icon)) places.addAll(list);
            }
            for (List<Choice> list : lists.values()) {
                if (!list.isEmpty() && "flag".equals(list.get(0).icon)) places.addAll(list);
            }
            places.addAll(starred);
            for (List<Choice> list : lists.values()) {
                if (!list.isEmpty() && "bookmark".equals(list.get(0).icon)) places.addAll(list);
            }
        } catch (Throwable t) {
            Log.e(TAG, "Maps places: could not read the saved places", t);
        }
        return places;
    }

    private static void labeled(SQLiteDatabase database, List<Choice> places) {
        List<Choice> home = new ArrayList<>();
        List<Choice> work = new ArrayList<>();
        List<Choice> others = new ArrayList<>();
        try (Cursor rows = rows(database, LABELED)) {
            while (rows.moveToNext()) {
                byte[] item = rows.getBlob(0);
                // 0 is Home, 1 is Work, anything else has a label of its own.
                long type = number(message(item, 1), 1);
                String label = type == 0 ? "Home" : type == 1 ? "Work" : text(item, 3);
                String address = first(text(item, 5, 3), text(item, 5, 2), text(item, 5, 1));
                String coordinates = coordinates(rows);
                String destination = isAddress(address) ? address : coordinates;
                if (destination.isEmpty()) continue;
                String name = first(label, address, coordinates);
                Choice choice = new Choice(LABELED_GROUP, name, first(address, coordinates), destination,
                        type == 0 ? "home" : type == 1 ? "work" : "pin");
                (type == 0 ? home : type == 1 ? work : others).add(choice);
            }
        }
        places.addAll(home);
        places.addAll(work);
        places.addAll(others);
    }

    private static List<Choice> starred(SQLiteDatabase database, String droppedPin) {
        List<Choice> places = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        try (Cursor rows = rows(database, STARRED)) {
            while (rows.moveToNext()) {
                byte[] item = rows.getBlob(0);
                String address = first(text(item, 2, 3), text(item, 2, 2));
                // A link with ?q= is a dropped pin: only its coordinates say where it is.
                String title = text(item, 2, 1);
                boolean pin = text(item, 1).contains("?q=") || title.equals(droppedPin);
                Choice choice = place("Starred", "star", title, address, coordinates(rows), pin);
                if (choice != null && seen.add(choice.name + "\n" + choice.destination)) places.add(choice);
            }
        }
        return places;
    }

    /**
     * @return The places of each list, under the list's id.
     */
    private static Map<String, List<Choice>> lists(SQLiteDatabase database, String droppedPin) {
        Map<String, String[]> names = new HashMap<>();
        try (Cursor rows = rows(database, LISTS)) {
            while (rows.moveToNext()) {
                String id = rows.getString(3);
                if (id == null) continue;
                byte[] list = message(message(rows.getBlob(0), 1), 1);
                long type = number(message(list, 1), 2);
                String icon = type == WANT_TO_GO_LIST ? "flag" : type == FAVORITES_LIST ? "heart" : "bookmark";
                names.put(id, new String[]{text(list, 5), icon});
            }
        }

        Map<String, List<Choice>> lists = new LinkedHashMap<>();
        try (Cursor rows = rows(database, LIST_PLACES)) {
            while (rows.moveToNext()) {
                String id = rows.getString(3);
                String[] list = id == null ? null : names.get(id);
                if (list == null || list[0].isEmpty()) continue;
                byte[] item = message(rows.getBlob(0), 1);
                byte[] details = message(item, 1);
                String address = first(text(item, 2, 3), text(item, 2, 2), text(details, 2, 5));
                String title = text(details, 3);
                Choice choice = place(list[0], list[1], title, address, coordinates(rows), title.equals(droppedPin));
                if (choice == null) continue;
                List<Choice> places = lists.get(id);
                if (places == null) lists.put(id, places = new ArrayList<>());
                places.add(choice);
            }
        }
        return lists;
    }

    /**
     * Newest first. The columns: the protocol buffer, the latitude and longitude in millionths of a degree, and, for
     * lists and their places, the list's id.
     */
    private static Cursor rows(SQLiteDatabase database, int corpus) {
        return database.rawQuery("SELECT item_proto, latitude_e6, longitude_e6, string_index FROM sync_item_data "
                + "WHERE corpus = " + corpus + " AND item_proto IS NOT NULL ORDER BY timestamp DESC", null);
    }

    private static Choice place(String group, String icon, String title, String address, String coordinates,
                                boolean pin) {
        String name = first(title, address, coordinates);
        String destination;
        if (pin || !isAddress(address)) {
            destination = coordinates;
        } else if (isAddress(title) && !address.startsWith(title)) {
            // With the name, Maps finds the business rather than the building.
            destination = title + ", " + address;
        } else {
            destination = address;
        }
        if (destination.isEmpty() || name.isEmpty()) return null;
        return new Choice(group, name, first(address, coordinates), destination, icon);
    }

    /** Whether the text says where something is in words, not as degrees, minutes and seconds. */
    private static boolean isAddress(String text) {
        return !text.isEmpty() && text.indexOf('°') < 0;
    }

    private static String coordinates(Cursor row) {
        if (row.isNull(1) || row.isNull(2)) return "";
        return String.format(Locale.US, "%.6f,%.6f", row.getInt(1) / 1e6, row.getInt(2) / 1e6);
    }

    private static String first(String... texts) {
        for (String text : texts) {
            if (!text.isEmpty()) return text;
        }
        return "";
    }

    // ---- Protocol buffers -------------------------------------------------------------------------------------

    /**
     * @return The text at the path of field numbers, or "".
     */
    private static String text(byte[] data, int... path) {
        for (int field : path) data = message(data, field);
        return data == null ? "" : new String(data, StandardCharsets.UTF_8).trim();
    }

    /** @return The bytes of the field (a text or a message), or null. */
    private static byte[] message(byte[] data, int field) {
        Object value = find(data, field);
        return value instanceof byte[] ? (byte[]) value : null;
    }

    /** @return The number in the field, or 0, which protocol buffers may leave out. */
    private static long number(byte[] data, int field) {
        Object value = find(data, field);
        return value instanceof Long ? (Long) value : 0;
    }

    private static Object find(byte[] data, int wanted) {
        if (data == null) return null;
        int[] at = {0};
        while (at[0] < data.length) {
            long key = varint(data, at);
            int wire = (int) (key & 7);
            boolean found = (key >>> 3) == wanted;
            if (wire == 0) {
                long value = varint(data, at);
                if (found) return value;
            } else if (wire == 1) {
                at[0] += 8;
            } else if (wire == 5) {
                at[0] += 4;
            } else if (wire == 2) {
                long length = varint(data, at);
                if (length < 0 || length > data.length - at[0]) return null;
                if (found) return Arrays.copyOfRange(data, at[0], at[0] + (int) length);
                at[0] += (int) length;
            } else {
                return null;
            }
        }
        return null;
    }

    private static long varint(byte[] data, int[] at) {
        long value = 0;
        for (int shift = 0; shift < 64 && at[0] < data.length; shift += 7) {
            byte next = data[at[0]++];
            value |= (long) (next & 0x7f) << shift;
            if (next >= 0) break;
        }
        return value;
    }

    // ---- Contacts ---------------------------------------------------------------------------------------------

    static boolean canReadContacts(Context context) {
        return context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * @return The contacts' addresses by name, or none without the permission.
     */
    static List<Choice> contacts(Context context) {
        if (!canReadContacts(context)) return Collections.emptyList();
        Map<String, Choice> contacts = new LinkedHashMap<>();
        String[] columns = {StructuredPostal.DISPLAY_NAME_PRIMARY, StructuredPostal.FORMATTED_ADDRESS};
        try (Cursor rows = context.getContentResolver().query(StructuredPostal.CONTENT_URI, columns, null, null,
                StructuredPostal.DISPLAY_NAME_PRIMARY + " COLLATE LOCALIZED")) {
            while (rows != null && rows.moveToNext()) {
                String name = rows.getString(0);
                String address = rows.getString(1);
                if (name == null || address == null) continue;
                address = address.trim().replaceAll("\\s*\\n\\s*", ", ");
                if (address.isEmpty()) continue;
                // A contact synced by two accounts is listed once, even when only one of them has commas.
                String key = name + "\n" + address.replaceAll("[^\\p{L}\\p{N}]", "").toLowerCase(Locale.ROOT);
                if (!contacts.containsKey(key)) {
                    contacts.put(key, new Choice(CONTACTS_GROUP, name.trim(), address, address, "person"));
                }
            }
        } catch (Throwable t) {
            Log.e(TAG, "Maps places: could not read the contacts", t);
        }
        return new ArrayList<>(contacts.values());
    }
}
