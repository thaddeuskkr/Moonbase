package dev.tkkr.moonbase.utility;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

/** Shared online player picker. Names are display text only, each selection carries the player's UUID. */
record PlayerPicker(String key, String title, String back, String hint, String empty) {
    record Entry(UUID id, String name) {}

    static List<Entry> stored(Set<UUID> ids, Map<UUID, String> names) {
        return ids.stream().map(id -> new Entry(id, names.getOrDefault(id, id.toString()))).toList();
    }

    static UUID resolve(List<Entry> entries, String value) {
        UUID match = null;
        for (var entry : entries) {
            if (!entry.name().equalsIgnoreCase(value) && !entry.id().toString().equals(value)) continue;
            if (match != null) return null;
            match = entry.id();
        }
        return match;
    }

    // Friends and Groups have two route components before the picker action.
    static UUID selection(String[] args) {
        if (args.length != 5 || !args[2].equals("player") || !DialogActions.pageNumber(args[4])) return null;
        try {
            UUID id = UUID.fromString(args[3]);
            return id.toString().equals(args[3]) ? id : null;
        } catch (IllegalArgumentException invalid) {
            return null;
        }
    }

    String page(SettingsPanel.Controls controls, Set<UUID> ids, String number) {
        return page(visible(controls, ids), number);
    }

    static Stream<Entry> visible(SettingsPanel.Controls controls, Set<UUID> ids) {
        // A storage read may outlive a player session or a visibility change.
        return ids.stream().map(id -> new Entry(id, controls.requestTargetName(id)))
                .filter(player -> player.name() != null);
    }

    String page(Stream<Entry> candidates, String number) {
        var page = new DialogPage(title, 1, back);
        var sorted = candidates.sorted(Comparator.comparing(Entry::name, String.CASE_INSENSITIVE_ORDER)).toList();
        var slice = ChatPage.of(sorted, number);
        if (sorted.isEmpty()) page.line(empty);
        else page.line("Choose a player  ·  Page " + slice.number() + " of " + slice.total());
        String route = DialogPage.UI + key;
        for (var player : slice.entries()) {
            page.action(DialogIcon.head(player.id()), player.name(), hint, route + " player " + player.id() + " " + slice.number());
        }
        SettingsDialogs.navigate(page, key, slice);
        page.action(DialogIcon.item("clock_00"), "Refresh", "Update available players.", route + " " + slice.number());
        return page.json();
    }
}
