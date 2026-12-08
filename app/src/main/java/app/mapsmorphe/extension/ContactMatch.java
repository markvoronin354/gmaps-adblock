package app.mapsmorphe.extension;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Picks the contact name for what is typed. Plain Java, so it can be run off the phone.
 * <p>
 * Case, accents and apostrophes are ignored. A name that starts with what was typed comes first, then one with a later
 * word that does, then one where each typed word starts a word of the name; among equals, one that has the typed words
 * whole. When no name does any of these, the one closest to what was typed is picked, however far off it is.
 */
final class ContactMatch {
    private ContactMatch() {
    }

    /**
     * @return The place in the list of the best matching name, the earlier one of equals, or -1 without names or without
     * a letter or digit typed.
     */
    static int best(List<String> names, String query) {
        String wanted = plain(query);
        if (wanted.isEmpty()) return -1;
        String[] typed = wanted.split(" ");

        int best = -1;
        double bestRank = -1;
        for (int i = 0; i < names.size(); i++) {
            double rank = rank(plain(names.get(i)), wanted, typed);
            if (rank > bestRank) {
                best = i;
                bestRank = rank;
            }
        }
        return best;
    }

    /** Higher is better. Names that have what was typed rank above the score of any that don't. */
    private static double rank(String name, String wanted, String[] typed) {
        int kind;
        if (name.startsWith(wanted)) kind = 3;
        else if (name.contains(" " + wanted)) kind = 2;
        else if (startsWords(name, typed)) kind = 1;
        else return score(name, typed);
        // "Sam" before "Samantha".
        boolean whole = Arrays.asList(name.split(" ")).containsAll(Arrays.asList(typed));
        return 10 * kind + (whole ? 1 : 0);
    }

    /** Lower case words without accents or punctuation, one space apart. */
    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD)
                .toLowerCase(Locale.ROOT)
                // An apostrophe is part of its word: "Sam's" is one word.
                .replaceAll("[\\p{M}'’]", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ")
                .trim();
    }

    private static boolean startsWords(String name, String[] typed) {
        String spaced = " " + name;
        for (String word : typed) {
            if (!spaced.contains(" " + word)) return false;
        }
        return true;
    }

    /** Higher is closer. */
    private static double score(String name, String[] typed) {
        String[] words = name.split(" ");
        double sum = 0;
        double wholeWords = 0;
        int length = 0;
        for (String word : typed) {
            double most = 0;
            double mostWhole = 0;
            for (String other : words) {
                most = Math.max(most, likeness(word, other, true));
                mostWhole = Math.max(mostWhole, likeness(word, other, false));
            }
            sum += near(most) * word.length();
            wholeWords += mostWhole * word.length();
            length += word.length();
        }
        // Spaces left out or put in: "johnsmith", "mc donald".
        double joined = likeness(String.join("", typed), String.join("", words), true);
        double score = Math.max(sum / length, near(joined));
        // Tell apart the names that are equally far off: "sams" is nearer to "Sam" than to "Samantha".
        return score + 0.01 * wholeWords / length + 0.001 * sharedLetters(String.join("", typed), name);
    }

    /**
     * @return The likeness of a word that nearly fits, and nothing for one that hardly does, so several of those do not
     * add up to more than a near one.
     */
    private static double near(double likeness) {
        return likeness >= 0.65 ? likeness * likeness : 0;
    }

    /**
     * @return 1 when the word starts with what was typed, less for each letter that would have to be changed, added,
     * dropped or swapped.
     *
     * @param halfTyped Whether only the start of the word may have been typed.
     */
    private static double likeness(String typed, String word, boolean halfTyped) {
        int[] before = null;
        int[] last = new int[word.length() + 1];
        for (int j = 0; j < last.length; j++) last[j] = j;
        for (int i = 1; i <= typed.length(); i++) {
            int[] row = new int[word.length() + 1];
            row[0] = i;
            for (int j = 1; j <= word.length(); j++) {
                int same = typed.charAt(i - 1) == word.charAt(j - 1) ? 0 : 1;
                row[j] = Math.min(Math.min(last[j] + 1, row[j - 1] + 1), last[j - 1] + same);
                if (i > 1 && j > 1 && typed.charAt(i - 1) == word.charAt(j - 2)
                        && typed.charAt(i - 2) == word.charAt(j - 1)) {
                    row[j] = Math.min(row[j], before[j - 2] + 1);
                }
            }
            before = last;
            last = row;
        }
        if (halfTyped) {
            return Math.max(0, 1 - (double) Arrays.stream(last).min().getAsInt() / typed.length());
        }
        return 1 - (double) last[word.length()] / Math.max(1, Math.max(typed.length(), word.length()));
    }

    /** @return The share of the typed letters that are somewhere in the name. */
    private static double sharedLetters(String typed, String name) {
        int shared = 0;
        for (int i = 0; i < typed.length(); i++) {
            if (name.indexOf(typed.charAt(i)) >= 0) shared++;
        }
        return typed.isEmpty() ? 0 : (double) shared / typed.length();
    }
}
