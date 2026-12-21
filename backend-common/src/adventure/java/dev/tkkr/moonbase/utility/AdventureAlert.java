package dev.tkkr.moonbase.utility;

import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;

import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Set;

/** Keep a single bar and attach late joiners. A reconnect may reuse a UUID. */
public final class AdventureAlert<P extends Audience> {
    private final Set<P> viewers = Collections.newSetFromMap(new IdentityHashMap<>());
    private BossBar bar;

    public void update(Alert.Frame frame, Collection<? extends P> online) {
        if (frame == null) {
            if (bar != null) viewers.forEach(player -> player.hideBossBar(bar));
            viewers.clear();
            bar = null;
            return;
        }
        var colour = BossBar.Color.valueOf(frame.colour().toUpperCase(Locale.ROOT));
        var title = Component.text(frame.title());
        if (bar == null) bar = BossBar.bossBar(title, frame.progress(), colour, BossBar.Overlay.PROGRESS);
        else {
            if (!bar.name().equals(title)) bar.name(title);
            if (bar.color() != colour) bar.color(colour);
            if (bar.progress() != frame.progress()) bar.progress(frame.progress());
        }
        Set<P> current = Collections.newSetFromMap(new IdentityHashMap<>());
        for (P player : online) {
            current.add(player);
            if (viewers.add(player)) player.showBossBar(bar);
        }
        viewers.removeIf(player -> {
            if (current.contains(player)) return false;
            player.hideBossBar(bar);
            return true;
        });
    }
}
