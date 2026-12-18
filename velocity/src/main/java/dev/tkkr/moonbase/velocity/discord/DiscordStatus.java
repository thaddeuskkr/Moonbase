package dev.tkkr.moonbase.velocity.discord;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.config.DiscordSettings;
import net.dv8tion.jda.api.EmbedBuilder;
import net.dv8tion.jda.api.JDA;
import net.dv8tion.jda.api.entities.MessageEmbed;
import net.dv8tion.jda.api.exceptions.ErrorResponseException;
import net.dv8tion.jda.api.requests.ErrorResponse;
import org.slf4j.Logger;

import java.io.IOException;
import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Predicate;

/** One health sample per configured backend, shared by all webhook and bot routes. */
final class DiscordStatus {
    private final ProxyServer proxy;
    private final Predicate<Player> hidden;
    private final Logger logger;
    private final Set<String> failures = new HashSet<>();
    private final Map<String, String> unsaved = new HashMap<>();
    private volatile Map<String, Boolean> availability = Map.of();
    private volatile Instant sampled;

    DiscordStatus(ProxyServer proxy, Predicate<Player> hidden, Logger logger) {
        this.proxy = proxy;
        this.hidden = hidden;
        this.logger = logger;
    }

    void sample(DiscordSettings config, BiConsumer<String, Boolean> changed) {
        var targets = new HashSet<String>();
        config.commandBackends().values().forEach(targets::addAll);
        config.statusChannels().values().forEach(targets::addAll);
        config.webhooks().values().stream().filter(DiscordSettings.Outbound::lifecycle)
                .forEach(route -> targets.addAll(route.servers()));
        Map<String, CompletableFuture<Boolean>> probes = new HashMap<>();
        for (String server : targets) {
            var probe = proxy.getServer(server).map(backend -> backend.ping().orTimeout(5, TimeUnit.SECONDS)
                    .handle((ping, error) -> ping != null && error == null)).orElse(CompletableFuture.completedFuture(false));
            probes.put(server, probe);
        }
        Map<String, Boolean> results = new HashMap<>();
        probes.forEach((server, probe) -> results.put(server, probe.join()));
        record(results, changed);
    }

    // The initial sample establishes a baseline. Don't announce every backend on start or reload.
    void record(Map<String, Boolean> results, BiConsumer<String, Boolean> changed) {
        var next = new HashMap<String, Boolean>();
        failures.retainAll(results.keySet());
        results.forEach((server, online) -> {
            Boolean previous = availability.get(server);
            if (online) {
                failures.remove(server);
            } else if (failures.add(server)) {
                if (previous != null) {
                    next.put(server, previous);
                }
                return;
            }
            next.put(server, online);
            if (previous != null && !previous.equals(online)) {
                changed.accept(server, online);
            }
        });
        availability = Map.copyOf(next);
        sampled = Instant.now();
    }

    MessageEmbed embed(Set<String> servers) {
        var snapshot = availability;
        var counts = new HashMap<String, Integer>();
        for (Player player : proxy.getAllPlayers()) {
            if (!hidden.test(player)) {
                player.getCurrentServer().ifPresent(connection -> counts.merge(
                        connection.getServerInfo().getName().toLowerCase(Locale.ROOT), 1, Integer::sum));
            }
        }
        int total = servers.stream().mapToInt(server -> counts.getOrDefault(server, 0)).sum();
        var text = new StringBuilder();
        for (String server : new TreeSet<>(servers)) {
            Boolean online = snapshot.get(server);
            String line = (online == null ? "⚪" : online ? "🟢" : "🔴")
                    + " `" + server.replace('`', ' ') + "` · "
                    + (online == null ? "Checking…" : online ? counts.getOrDefault(server, 0) + " online" : "Unreachable");
            if (text.length() + line.length() > MessageEmbed.DESCRIPTION_MAX_LENGTH - 8) {
                text.append("…");
                break;
            }
            text.append(line).append('\n');
        }
        boolean healthy = servers.stream().allMatch(server -> Boolean.TRUE.equals(snapshot.get(server)));
        return new EmbedBuilder().setTitle("Server status · " + total + (total == 1 ? " player" : " players"))
                .setDescription(text).setColor(healthy ? 0x57F287 : 0xFEE75C)
                .setFooter("Moonbase • Last check").setTimestamp(sampled).build();
    }

    /** Called only by the single polling worker. Replace a deleted message, never duplicate it on transport errors. */
    void publish(JDA client, DiscordState state, String channelId, Set<String> servers) {
        var channel = client.getTextChannelById(channelId);
        if (channel == null) {
            logger.warn("Discord status channel {} is unavailable", channelId);
            return;
        }
        var embed = embed(servers);
        String id = unsaved.getOrDefault(channelId, state.board(channelId));
        if (id != null) {
            try {
                channel.editMessageEmbedsById(id, embed).complete();
                if (unsaved.containsKey(channelId)) {
                    remember(state, channelId, id);
                }
                return;
            } catch (ErrorResponseException error) {
                if (error.getErrorResponse() != ErrorResponse.UNKNOWN_MESSAGE) {
                    throw error;
                }
            }
        }
        var message = channel.sendMessageEmbeds(embed).setAllowedMentions(Set.of()).complete();
        remember(state, channelId, message.getId());
    }

    private void remember(DiscordState state, String channel, String id) {
        try {
            state.board(channel, id);
            unsaved.remove(channel);
        } catch (IOException error) {
            unsaved.put(channel, id);
            logger.warn("Could not save the Discord status message ID for channel {}", channel);
        }
    }
}
