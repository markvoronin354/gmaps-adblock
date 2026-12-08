package app.mapsmorphe.extension;

import android.view.View;

/**
 * Padding for a list that may already be laid out, such as the row of search badges.
 * <p>
 * A RecyclerView's layout manager keeps its items where they are when the padding changes: the next layout starts from
 * the first item's current place, not from the new padding. A list whose start padding grows would leave its first
 * item that much short of the new start (scrolled into the padding), and one whose padding shrinks would push it past.
 * Scrolling the items by the change moves them with the padding, so the row keeps its scroll position relative to it.
 */
final class ListPadding {
    private ListPadding() {}

    /** Sets {@code view}'s padding, and moves a list's items with the change at its start. */
    static void set(View view, int left, int top, int right, int bottom) {
        boolean rtl = view.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
        int change = rtl ? right - view.getPaddingRight() : left - view.getPaddingLeft();
        view.setPadding(left, top, right, bottom);
        // A list without items has nothing laid out: its first layout starts from the padding.
        if (change == 0 || !isList(view) || ((android.view.ViewGroup) view).getChildCount() == 0) return;
        // Positive scrolls move the items toward the left, which is the end of a left-to-right row.
        view.scrollBy(rtl ? change : -change, 0);
    }

    private static boolean isList(View view) {
        for (Class<?> type = view.getClass(); type != null; type = type.getSuperclass()) {
            if (type.getName().endsWith(".RecyclerView")) return true;
        }
        return false;
    }
}
