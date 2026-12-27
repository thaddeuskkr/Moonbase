package dev.tkkr.moonbase.utility;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Track viewers by connection identity for each bar. A reconnect may reuse a UUID. */
public final class AdventureAlert<P extends Audience> {
    private record Display<P>(BossBar bar, Set<P> viewers, Predicate<P> eligible) {}

    private final Map<String, Display<P>> displays = new LinkedHashMap<>();

    /** Recheck a single connection as it leaves or enters a backend, between timer ticks. */
    public void refresh(P player) {
        for (var display : displays.values()) {
            if (display.eligible().test(player)) {
                if (display.viewers().add(player)) player.showBossBar(display.bar());
            } else if (display.viewers().remove(player)) {
                player.hideBossBar(display.bar());
            }
        }
    }

    public void update(String id, Alert.Frame frame, Collection<? extends P> online, Predicate<P> eligible) {
        if (frame == null) {
            var removed = displays.remove(id);
            if (removed != null) removed.viewers().forEach(player -> player.hideBossBar(removed.bar()));
            return;
        }
        var colour = BossBar.Color.valueOf(frame.colour().toUpperCase(Locale.ROOT));
        var title = Component.text(frame.title());
        var display = displays.computeIfAbsent(id, ignored -> new Display<>(
                BossBar.bossBar(title, frame.progress(), colour, BossBar.Overlay.PROGRESS),
                Collections.newSetFromMap(new IdentityHashMap<>()), eligible));
        var bar = display.bar();
        Set<P> current = Collections.newSetFromMap(new IdentityHashMap<>());
        for (P player : online) {
            if (display.eligible().test(player)) current.add(player);
        }
        display.viewers().removeIf(player -> {
            if (current.contains(player)) return false;
            player.hideBossBar(bar);
            return true;
        });
        if (!bar.name().equals(title)) bar.name(title);
        if (bar.color() != colour) bar.color(colour);
        if (bar.progress() != frame.progress()) bar.progress(frame.progress());
        for (P player : current) {
            if (display.viewers().add(player)) player.showBossBar(bar);
        }
    }
}
