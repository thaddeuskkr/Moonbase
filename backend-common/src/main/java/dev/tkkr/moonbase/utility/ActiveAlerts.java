package dev.tkkr.moonbase.utility;

import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

/** Bars live at the command authority. Each renderer gets a final null frame to detach its viewers. */
public final class ActiveAlerts {
    @FunctionalInterface
    public interface Renderer {
        void update(String id, Alert alert, Alert.Frame frame);
    }

    private record Bar(Alert alert, Instant started) {
        Alert.Frame frame(long now) {
            return alert.frame(now - started.toEpochMilli());
        }
    }

    private final Map<String, Bar> bars = new LinkedHashMap<>();
    private final Clock clock;
    private final Renderer renderer;

    public ActiveAlerts(Clock clock, Renderer renderer) {
        this.clock = clock;
        this.renderer = renderer;
    }

    private synchronized List<AlertMenu.Entry> entries() {
        long now = clock.millis();
        var entries = new ArrayList<AlertMenu.Entry>();
        bars.forEach((id, bar) -> {
            var frame = bar.frame(now);
            if (frame == null) return;
            var servers = bar.alert().servers();
            entries.add(new AlertMenu.Entry(id, servers.isEmpty() ? "all" : String.join(", ", servers), frame.title()));
        });
        return entries;
    }

    /** Handle read-only requests locally. Only validated changes need publishing. */
    public Alert command(String[] args, boolean linked, Dashboard.Output out, Supplier<List<String>> servers) {
        if (args.length == 0 || args[0].equalsIgnoreCase("menu")) {
            if (args.length <= 1 || args.length == 2 && args[1].matches("[0-9]+")) {
                AlertMenu.home(out, entries(), args.length == 2 ? args[1] : "1");
            } else {
                AlertMenu.edit(out, args, linked, servers.get());
            }
            return null;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("list")) {
            var entries = entries();
            for (var entry : entries) {
                out.send("alert-entry", "<white><id></white> <gray>[<servers>]</gray> <gold><message></gold> "
                                + ClickArguments.suggest("/alert stop <id>", "[Stop]", "red"),
                        Map.of("id", entry.id(), "servers", entry.servers(), "message", entry.title()));
            }
            if (entries.isEmpty()) out.send("alert-empty", "<gray>No active alert bars.</gray>", Map.of());
            return null;
        }
        Alert next = Alert.parse(args, linked);
        if (next == null) {
            out.send("alert-usage", Alert.USAGE, Map.of("scope", linked ? "[server (servers)] " : ""));
        } else if (next.stopId() != null && !next.stopId().equals("all") && !active(next.stopId())) {
            out.send("alert-unknown", "<red>No active alert with ID <id>.</red>", Map.of("id", next.stopId()));
            return null;
        }
        return next;
    }

    private synchronized boolean active(String id) {
        var bar = bars.get(id);
        return bar != null && bar.frame(clock.millis()) != null;
    }

    public static void confirm(Alert alert, String id, Dashboard.Output out) {
        if (alert.sends("bar")) {
            out.send("alert-started", "<green>Started alert <white><id></white>.</green> "
                    + ClickArguments.suggest("/alert stop <id>", "[Stop]", "red"), Map.of("id", id));
        } else {
            out.send("alert-updated", "<green>Alert updated.</green>", Map.of());
        }
    }

    public synchronized List<String> ids() {
        long now = clock.millis();
        return bars.entrySet().stream().filter(entry -> entry.getValue().frame(now) != null)
                .map(Map.Entry::getKey).toList();
    }

    public synchronized void apply(String id, Alert alert, Instant created) {
        if ("all".equals(alert.stopId())) {
            // A delayed stop-all must leave any newer starts alone.
            bars.entrySet().removeIf(entry -> {
                if (entry.getValue().started().isAfter(created)) return false;
                renderer.update(entry.getKey(), entry.getValue().alert(), null);
                return true;
            });
        } else if (alert.stopId() != null) {
            Bar removed = bars.remove(alert.stopId());
            if (removed != null) renderer.update(alert.stopId(), removed.alert(), null);
        } else if (alert.sends("bar")) {
            Bar bar = new Bar(alert, created);
            var frame = bar.frame(clock.millis());
            if (frame != null) {
                bars.put(id, bar);
                renderer.update(id, alert, frame);
            }
        }
    }

    public synchronized void tick() {
        if (bars.isEmpty()) return;
        long now = clock.millis();
        bars.entrySet().removeIf(entry -> {
            var bar = entry.getValue();
            var frame = bar.frame(now);
            renderer.update(entry.getKey(), bar.alert(), frame);
            return frame == null;
        });
    }

    public synchronized void clear() {
        bars.forEach((id, bar) -> renderer.update(id, bar.alert(), null));
        bars.clear();
    }
}
