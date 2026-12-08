package app.mapsmorphe.extension;

import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Makes a view part of the first row of one of Maps' lists, so that it scrolls, stretches and fades with the list.
 * <p>
 * The row is padded at its top, and the view is drawn there from the row's overlay, which leaves the row's own views as
 * Maps made them. Taps on that part of the row are handed to the view, and a drag on it still scrolls the list. Rows are
 * reused, so before every frame the view is moved to whichever row is first by then.
 */
final class FirstRowHeader {
    /** Tells a row's place in its list. A method of the layout parameters of Maps' lists, named by its obfuscator. */
    private static Method position;

    private final View header;
    private View holder;
    /** The rows padded for the header, with the top padding and height they had. */
    private final Map<View, int[]> padded = new WeakHashMap<>();
    /** How far the list is to be scrolled to make up for a row that grew above what is on screen. */
    private int scroll;
    private boolean forwarding;

    private final View.OnTouchListener touch;

    FirstRowHeader(View header) {
        this.header = header;
        touch = (row, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                forwarding = row == holder && event.getY() < this.header.getHeight();
            }
            if (!forwarding) return false;
            this.header.dispatchTouchEvent(event);
            return true;
        };
    }

    /**
     * @param passed The places of rows that don't show, so the header goes into the first row after them.
     * @return Whether the layout was changed.
     */
    boolean place(ViewGroup list, Set<Integer> passed) throws ReflectiveOperationException {
        boolean changed = false;
        if (scroll != 0 && !list.isLayoutRequested()) {
            list.scrollBy(0, scroll);
            scroll = 0;
            changed = true;
        }
        int first = 0;
        while (passed.contains(first)) first++;
        boolean placed = false;
        for (int i = 0; i < list.getChildCount(); i++) {
            View row = list.getChildAt(i);
            if (!placed && row.getVisibility() == View.VISIBLE && position(row) == first) {
                placed = true;
                changed |= put(list, row);
            } else {
                changed |= restore(row);
            }
        }
        return changed;
    }

    /** Takes the header out of the list, and gives the rows their padding back. */
    void remove() {
        for (View row : new ArrayList<>(padded.keySet())) restore(row);
        scroll = 0;
    }

    private boolean put(ViewGroup list, View row) {
        if (row.getWidth() == 0) return false;
        if (header.isLayoutRequested() || header.getWidth() != row.getWidth()) {
            header.measure(View.MeasureSpec.makeMeasureSpec(row.getWidth(), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            header.layout(0, 0, header.getMeasuredWidth(), header.getMeasuredHeight());
        }
        if (holder != row) {
            ((ViewGroup) row).getOverlay().add(header);
            holder = row;
            row.setOnTouchListener(touch);
        }
        ViewGroup.LayoutParams params = row.getLayoutParams();
        int[] was = padded.get(row);
        if (was == null) {
            was = new int[] {row.getPaddingTop(), params.height};
            padded.put(row, was);
        }
        int top = was[0] + header.getMeasuredHeight();
        if (row.getPaddingTop() == top) return false;
        // A row that comes back from above would push everything on screen down as it grows.
        if (row.getTop() < list.getPaddingTop()) scroll = top - row.getPaddingTop();
        if (was[1] > 0) {
            params.height = was[1] + header.getMeasuredHeight();
            row.setLayoutParams(params);
        }
        row.setPadding(row.getPaddingLeft(), top, row.getPaddingRight(), row.getPaddingBottom());
        return true;
    }

    private boolean restore(View row) {
        int[] was = padded.remove(row);
        if (was == null) return false;
        if (holder == row) {
            ((ViewGroup) row).getOverlay().remove(header);
            holder = null;
        }
        row.setOnTouchListener(null);
        if (was[1] > 0) {
            ViewGroup.LayoutParams params = row.getLayoutParams();
            params.height = was[1];
            row.setLayoutParams(params);
        }
        row.setPadding(row.getPaddingLeft(), was[0], row.getPaddingRight(), row.getPaddingBottom());
        return true;
    }

    static int position(View row) throws ReflectiveOperationException {
        ViewGroup.LayoutParams params = row.getLayoutParams();
        if (position == null) position = params.getClass().getMethod("lS");
        return (Integer) position.invoke(params);
    }
}
