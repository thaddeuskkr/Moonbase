package dev.tkkr.moonbase.velocity.listener;

import com.velocitypowered.api.event.EventTask;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.connection.LoginEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.state.ConversationTracker;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;
import org.slf4j.Logger;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicLong;

/** Owns online state generations so late database reads cannot survive a disconnect or reconnect. */
public final class PlayerLifecycleListener {
    private static final long[] RETRY_DELAYS_SECONDS = {1, 5, 15, 30};

    private record ConnectedPlayer(Player player, String serverId) {
    }

    private final Object plugin;
    private final ProxyServer proxy;
    private final Logger logger;
    private final PlayerStateService states;
    private final ConversationTracker conversations;
    private final SocialSpyService spies;
    private final VelocityChatService chat;
    private final NetworkMessageService networkMessages;
    private final ResponseService responses;
    private final java.util.function.Predicate<Player> hidden;
    private java.util.function.Consumer<UUID> voiceDisconnect = ignored -> {};

    public void onVoiceDisconnect(java.util.function.Consumer<UUID> disconnect) {
        voiceDisconnect = disconnect;
    }

    private final AtomicLong nextGeneration = new AtomicLong();
    private final ConcurrentMap<UUID, Long> generations = new ConcurrentHashMap<>();
    private final ConcurrentMap<UUID, ConnectedPlayer> connectedPlayers = new ConcurrentHashMap<>();

    public PlayerLifecycleListener(
            Object plugin,
            ProxyServer proxy,
            Logger logger,
            PlayerStateService states,
            ConversationTracker conversations,
            SocialSpyService spies,
            VelocityChatService chat,
            NetworkMessageService networkMessages,
            ResponseService responses
    ) {
        this(plugin, proxy, logger, states, conversations, spies, chat, networkMessages, responses, player -> false);
    }

    public PlayerLifecycleListener(
            Object plugin, ProxyServer proxy, Logger logger, PlayerStateService states,
            ConversationTracker conversations, SocialSpyService spies, VelocityChatService chat,
            NetworkMessageService networkMessages, ResponseService responses,
            java.util.function.Predicate<Player> hidden
    ) {
        this.plugin = plugin;
        this.proxy = proxy;
        this.logger = logger;
        this.states = states;
        this.conversations = conversations;
        this.spies = spies;
        this.chat = chat;
        this.networkMessages = networkMessages;
        this.responses = responses;
        this.hidden = hidden;
    }

    @Subscribe
    public EventTask onLogin(LoginEvent event) {
        Player player = event.getPlayer();
        long generation = activate(player);
        var completion = states.load(player.getUniqueId(), player.getUsername()).handle((ignored, error) -> {
            if (error != null) {
                logger.warn("Could not load chat state for {}; retrying in the background: {}",
                        player.getUsername(), unwrap(error).toString());
                player.sendMessage(responses.message(ResponseKey.FEEDBACK_STATE_LOAD_FAILED));
                scheduleRetry(player.getUniqueId(), generation, 0);
            }
            return (Void) null;
        }).toCompletableFuture();
        return EventTask.resumeWhenComplete(completion);
    }

    /** Handles the unusual case where Moonbase starts while players are already connected. */
    public void loadExisting(Player player) {
        player.getCurrentServer().ifPresent(connection ->
                trackInitialConnection(player, connection.getServerInfo().getName()));
        long generation = activate(player);
        states.load(player.getUniqueId(), player.getUsername()).whenComplete((ignored, error) -> {
            if (error != null) {
                logger.warn("Could not load chat state for {}; retrying in the background: {}",
                        player.getUsername(), unwrap(error).toString());
                scheduleRetry(player.getUniqueId(), generation, 0);
            }
        });
    }

    @Subscribe
    public void onServerPostConnect(ServerPostConnectEvent event) {
        Player player = event.getPlayer();
        String serverId = serverId(player);
        if (event.getPreviousServer() != null) {
            ConnectedPlayer current = new ConnectedPlayer(player, serverId);
            String previousServerId = event.getPreviousServer().getServerInfo().getName();
            connectedPlayers.compute(player.getUniqueId(), (ignored, connected) ->
                    connected == null || connected.player() == player ? current : connected);
            if (!previousServerId.equals(serverId) && !hidden.test(player)) {
                networkMessages.playerSwitchedServers(
                        player, previousServerId, serverId).exceptionally(error -> {
                            logger.warn("Could not publish server-switch messages for {}: {}",
                                    player.getUsername(), unwrap(error).toString());
                            return null;
                        });
            }
            return;
        }
        if (!trackInitialConnection(player, serverId)) {
            return;
        }
        if (player.hasPermission(Permissions.command("group"))) {
            states.pendingInvitations(player.getUniqueId()).whenComplete((count, error) -> {
                if (error != null) {
                    logger.warn("Could not check group invitations for {}", player.getUsername(), error);
                } else if (count > 0 && proxy.getPlayer(player.getUniqueId()).orElse(null) == player) {
                    player.sendMessage(responses.message(ResponseKey.GROUP_INVITES_REMINDER,
                            ResponseService.text("count", count)));
                }
            });
        }
        if (hidden.test(player)) {
            return;
        }
        networkMessages.playerJoined(player, serverId).exceptionally(error -> {
            logger.warn("Could not publish join message for {}: {}",
                    player.getUsername(), unwrap(error).toString());
            return null;
        });
    }

    /**
     * Announces a player who vanishes as leaving, and one who reappears as joining, on the server they are on. The
     * real join and leave of a vanished player are not announced.
     */
    public void visibilityChanged(Player player, boolean vanished) {
        ConnectedPlayer connected = connectedPlayers.get(player.getUniqueId());
        if (connected == null || connected.player() != player) {
            return;
        }
        var announcement = vanished
                ? networkMessages.playerLeft(player, connected.serverId())
                : networkMessages.playerJoined(player, connected.serverId());
        announcement.exceptionally(error -> {
            logger.warn("Could not publish the {} message for {}: {}", vanished ? "vanish leave" : "unvanish join",
                    player.getUsername(), unwrap(error).toString());
            return null;
        });
    }

    private boolean trackInitialConnection(Player player, String serverId) {
        UUID playerId = player.getUniqueId();
        ConnectedPlayer current = new ConnectedPlayer(player, serverId);
        return connectedPlayers.compute(playerId, (ignored, connected) -> {
            if ((connected != null && connected.player() == player)
                    || proxy.getPlayer(playerId).orElse(null) != player) {
                return connected;
            }
            spies.set(playerId, player.hasPermission(Permissions.SOCIAL_SPY_DEFAULT)
                    && player.hasPermission(Permissions.command("socialspy")));
            return current;
        }) == current;
    }

    private long activate(Player player) {
        long generation = nextGeneration.incrementAndGet();
        generations.put(player.getUniqueId(), generation);
        states.activate(player.getUniqueId());
        return generation;
    }

    private void scheduleRetry(UUID playerId, long generation, int attempt) {
        long baseDelayMillis = RETRY_DELAYS_SECONDS[
                Math.min(attempt, RETRY_DELAYS_SECONDS.length - 1)] * 1_000L;
        long jitterBound = Math.min(5_000L, Math.max(250L, baseDelayMillis / 4));
        long delayMillis = baseDelayMillis + ThreadLocalRandom.current().nextLong(jitterBound + 1);
        proxy.getScheduler().buildTask(plugin,
                        () -> retry(playerId, generation, attempt + 1))
                .delay(Duration.ofMillis(delayMillis))
                .schedule();
    }

    private void retry(UUID playerId, long generation, int attempt) {
        if (!generationMatches(playerId, generation)) {
            return;
        }
        Player player = proxy.getPlayer(playerId).orElse(null);
        if (player == null) {
            return;
        }
        states.load(playerId, player.getUsername()).whenComplete((ignored, error) -> {
            if (!generationMatches(playerId, generation)) {
                return;
            }
            if (error == null && states.isLoaded(playerId)) {
                player.sendMessage(responses.message(ResponseKey.FEEDBACK_STATE_LOAD_RECOVERED));
                return;
            }
            logger.debug("Chat state retry {} failed for {}: {}",
                    attempt, playerId, error == null ? "stale load" : unwrap(error).toString());
            scheduleRetry(playerId, generation, attempt);
        });
    }

    private boolean generationMatches(UUID playerId, long generation) {
        return generations.getOrDefault(playerId, -1L) == generation
                && proxy.getPlayer(playerId).isPresent();
    }

    @Subscribe
    public void onDisconnect(DisconnectEvent event) {
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        Player currentPlayer = proxy.getPlayer(playerId).orElse(null);
        // A replacement connection with the same UUID owns all UUID-keyed chat state.
        if (currentPlayer != null && currentPlayer != player) {
            return;
        }
        voiceDisconnect.accept(playerId);
        ConnectedPlayer connected = connectedPlayers.get(playerId);
        if (connected != null && connected.player() == player
                && connectedPlayers.remove(playerId, connected)) {
            if (!hidden.test(player)) {
                networkMessages.playerLeft(player, connected.serverId()).exceptionally(error -> {
                    logger.warn("Could not publish leave message for {}: {}",
                            player.getUsername(), unwrap(error).toString());
                    return null;
                });
            }
        }
        generations.remove(playerId);
        states.remove(playerId);
        conversations.remove(playerId);
        spies.remove(playerId);
        chat.remove(playerId);
    }

    private static String serverId(Player player) {
        return player.getCurrentServer()
                .map(connection -> connection.getServerInfo().getName())
                .orElse("unknown");
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while (current instanceof CompletionException && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }
}
