package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.network.ProtocolState;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.velocity.config.AppConfig;

import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiPredicate;
import java.util.function.Supplier;

/**
 * Offers a mention, such as {@code @Alex}, for every player the viewer can see. Chat gets them as the client's custom
 * chat completions, which it offers on Tab; the message argument of Moonbase's chat commands offers them as command
 * suggestions.
 * <p>
 * Events only mark players for an update, and {@link #flush()} sends the changes, so a burst of joins becomes one
 * update per player. A client clears its custom completions when it reconfigures during a server switch, and cannot
 * receive them while configuring, so each player is sent their whole list again once they reach the play state on
 * a server. Updates otherwise add and remove single names, leaving completions other plugins send in place.
 */
public final class MentionCompletions {
    private record Settings(boolean enabled, String prefix) {
        private static Settings of(AppConfig.Mentions mentions) {
            return new Settings(mentions.enabled && !mentions.prefix.isEmpty(), mentions.prefix);
        }
    }

    private final Supplier<Collection<Player>> online;
    private final BiPredicate<Player, Player> visible;
    private volatile Settings settings;
    private final Map<Player, Set<String>> sent = new ConcurrentHashMap<>();
    private final Set<Player> dirty = ConcurrentHashMap.newKeySet();
    private final Set<Player> reset = ConcurrentHashMap.newKeySet();

    public MentionCompletions(Supplier<Collection<Player>> online, BiPredicate<Player, Player> visible,
                              AppConfig.Mentions mentions) {
        this.online = online;
        this.visible = visible;
        this.settings = Settings.of(mentions);
    }

    public void reconfigure(AppConfig.Mentions mentions) {
        Settings replacement = Settings.of(mentions);
        if (!replacement.equals(settings)) {
            settings = replacement;
            markAll();
        }
    }

    /** Updates every player's list after someone vanishes or reappears. */
    public void visibilityChanged() {
        markAll();
    }

    /** Sends a player who was already connected when Moonbase started their whole list. */
    public void loadExisting(Player player) {
        reset.add(player);
        dirty.add(player);
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        reset.add(player);
        if (event.getPreviousServer() == null) {
            markAll();
        }
        dirty.add(player);
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        sent.remove(player);
        reset.remove(player);
        dirty.remove(player);
        markAll();
    }

    /**
     * Returns the mentions that complete {@code partial} for {@code source}, for a free-text command argument. Returns
     * nothing unless {@code partial} starts with the mention prefix.
     */
    public List<String> suggest(CommandSource source, String partial) {
        Settings current = settings;
        if (!current.enabled() || !(source instanceof Player viewer)
                || !partial.toLowerCase(Locale.ROOT).startsWith(current.prefix().toLowerCase(Locale.ROOT))) {
            return List.of();
        }
        return List.copyOf(mentions(viewer, online.get(), current));
    }

    /** Sends each marked player in the play state the changes to their list. */
    public synchronized void flush() {
        if (dirty.isEmpty()) {
            return;
        }
        Settings current = settings;
        Collection<Player> players = online.get();
        for (Player viewer : List.copyOf(dirty)) {
            if (!viewer.isActive()) {
                dirty.remove(viewer);
                reset.remove(viewer);
                sent.remove(viewer);
                continue;
            }
            if (viewer.getProtocolState() != ProtocolState.PLAY) {
                continue;
            }
            dirty.remove(viewer);
            if (viewer.getProtocolVersion().compareTo(ProtocolVersion.MINECRAFT_1_19_1) < 0) {
                continue;
            }
            Set<String> desired = current.enabled() ? mentions(viewer, players, current) : Set.of();
            Set<String> previous = sent.getOrDefault(viewer, Set.of());
            boolean whole = reset.remove(viewer);
            Set<String> removed = new HashSet<>(previous);
            removed.removeAll(desired);
            Set<String> added = new LinkedHashSet<>(desired);
            if (!whole) {
                added.removeAll(previous);
            }
            if (!removed.isEmpty()) {
                viewer.removeCustomChatCompletions(removed);
            }
            if (!added.isEmpty()) {
                viewer.addCustomChatCompletions(added);
            }
            sent.put(viewer, desired);
        }
    }

    private Set<String> mentions(Player viewer, Collection<Player> players, Settings current) {
        Set<String> names = new LinkedHashSet<>();
        for (Player target : players) {
            if (target != viewer && target.isActive() && visible.test(viewer, target)) {
                names.add(current.prefix() + target.getUsername());
            }
        }
        return names;
    }

    private void markAll() {
        dirty.addAll(online.get());
    }
}
