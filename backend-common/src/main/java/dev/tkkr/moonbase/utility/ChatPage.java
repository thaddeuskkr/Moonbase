package dev.tkkr.moonbase.utility;

import java.util.List;
import java.util.Map;

/** Keep the header, entries and navigation within a normal chat window. */
public record ChatPage<T>(List<T> entries, int number, int total) {
    private static final int SIZE = 6;

    public static <T> ChatPage<T> of(List<T> items, String requested) {
        int pages = Math.max(1, (items.size() + SIZE - 1) / SIZE);
        int page;
        try {
            page = Math.clamp(Integer.parseInt(requested), 1, pages);
        } catch (NumberFormatException invalid) {
            page = 1;
        }
        int start = (page - 1) * SIZE;
        return new ChatPage<>(items.subList(start, Math.min(start + SIZE, items.size())), page, pages);
    }

    public void controls(Dashboard.Output out, String command) {
        if (total > 1) {
            Dashboard row = number == 1 ? Dashboard.FIRST : number == total ? Dashboard.LAST : Dashboard.MIDDLE;
            row.send(out, Map.of("page", Integer.toString(number), "pages", Integer.toString(total),
                    "prev", command + " " + (number - 1), "next", command + " " + (number + 1)));
        }
    }
}
