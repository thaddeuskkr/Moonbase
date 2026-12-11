package dev.tkkr.moonbase.utility;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Predicate;
import java.util.random.RandomGenerator;

/**
 * Picks the next announcement. In order, it continues after the last one sent; at random, it never repeats the last
 * one while another can go out. An announcement nobody would receive, such as one for an empty server, is skipped.
 */
public final class Announcer {
    private final RandomGenerator random;
    private List<Announcements.Entry> rotation = List.of();
    /** The index in {@link #rotation} of the announcement sent last, or -1. */
    private int last = -1;

    public Announcer() {
        this(RandomGenerator.getDefault());
    }

    public Announcer(RandomGenerator random) {
        this.random = random;
    }

    /** Returns the next announcement {@code eligible} accepts, trying each one at most once, or null. */
    public synchronized Announcements.Entry next(Announcements settings, Predicate<Announcements.Entry> eligible) {
        List<Announcements.Entry> messages = settings.messages();
        if (!messages.equals(rotation)) {
            // The operator changed the messages: start over rather than resume at an unrelated position.
            rotation = messages;
            last = -1;
        }
        int size = messages.size();
        List<Integer> order = new ArrayList<>(size);
        if (settings.random()) {
            for (int index = 0; index < size; index++) {
                if (index != last) {
                    order.add(index);
                }
            }
            Collections.shuffle(order, new java.util.Random(random.nextLong()));
            if (last >= 0 && last < size) {
                order.add(last);
            }
        } else {
            for (int step = 1; step <= size; step++) {
                order.add(Math.floorMod(last + step, size));
            }
        }
        for (int index : order) {
            Announcements.Entry entry = messages.get(index);
            if (eligible.test(entry)) {
                last = index;
                return entry;
            }
        }
        return null;
    }
}
