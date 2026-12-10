package dev.tkkr.apolune.velocity.link;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.connection.DisconnectEvent;
import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.scheduler.ScheduledTask;
import dev.tkkr.apolune.utility.ActivityCommands;
import dev.tkkr.apolune.utility.PlayerActivity;
import dev.tkkr.apolune.utility.UtilityDefaults;
import dev.tkkr.apolune.utility.UtilityCommands;
import dev.tkkr.apolune.velocity.integration.VelocityAccessController;
import dev.tkkr.apolune.velocity.service.ResponseService;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.slf4j.Logger;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import java.util.function.BiPredicate;

public final class NetworkActivity implements AutoCloseable {
    private static final Set<String> COMMANDS = UtilityCommands.NETWORK_ACTIVITY_COMMANDS;
    private final ProxyServer proxy;
    private final PlayerActivity activity;
    private final VelocityAccessController access;
    private final ResponseService responses;
    private final BiPredicate<Player, Player> canSee;
    private final Logger logger;
    private final ScheduledTask checkpoint;
    private volatile boolean enabled;

    public NetworkActivity(ProxyServer proxy, Object plugin, PlayerActivity activity,
                           VelocityAccessController access, ResponseService responses,
                           BiPredicate<Player, Player> canSee, Logger logger, boolean enabled) {
        this.proxy = proxy;
        this.activity = activity;
        this.access = access;
        this.responses = responses;
        this.canSee = canSee;
        this.logger = logger;
        this.enabled = enabled;
        for (String command : COMMANDS) {
            proxy.getCommandManager().register(proxy.getCommandManager().metaBuilder(command).aliases("apolune:" + command).plugin(plugin).build(),
                    new SimpleCommand() {
                        @Override
                        public void execute(Invocation invocation) {
                            if (invocation.source() instanceof Player player && hasPermission(invocation)) {
                                NetworkActivity.this.execute(player, command, invocation.arguments());
                            }
                        }

                        @Override
                        public boolean hasPermission(Invocation invocation) {
                            String permission = "apolune.command." + command;
                            return NetworkActivity.this.enabled && invocation.source() instanceof Player player
                                    && access.hasPermission(player, permission, UtilityDefaults.isPublic(permission));
                        }
                    });
        }
        proxy.getAllPlayers().forEach(this::connected);
        checkpoint = proxy.getScheduler().buildTask(plugin, this::flush).delay(Duration.ofSeconds(30))
                .repeat(Duration.ofSeconds(30)).schedule();
    }

    public void enabled(boolean enabled) {
        this.enabled = enabled;
    }

    @Subscribe
    public void switched(ServerPostConnectEvent event) {
        connected(event.getPlayer());
    }

    private void connected(Player player) {
        if (proxy.getPlayer(player.getUniqueId()).orElse(null) == player) {
            player.getCurrentServer().ifPresent(connection -> activity.connect(player.getUniqueId(), player.getUsername(),
                    connection.getServerInfo().getName(), player));
        }
    }

    @Subscribe
    public void disconnected(DisconnectEvent event) {
        Player player = event.getPlayer();
        activity.disconnect(player.getUniqueId(), player);
    }

    private void execute(Player player, String command, String[] args) {
        if (command.equals("list")) {
            var names = proxy.getAllPlayers().stream().filter(target -> canSee.test(player, target))
                    .map(Player::getUsername).sorted(String.CASE_INSENSITIVE_ORDER).toList();
            player.sendMessage(responses.backend("player-list", "<gray>Players online (<count>): <players></gray>",
                    ResponseService.text("count", Integer.toString(names.size())),
                    ResponseService.text("players", String.join(", ", names))));
        } else if (command.equals("ping")) {
            player.sendMessage(responses.backend("ping", "<gray>Your latency is <ping> ms.</gray>",
                    ResponseService.text("ping", Long.toString(player.getPing()))));
        } else {
            ActivityCommands.execute(activity, player.getUniqueId(), command, args,
                    id -> proxy.getPlayer(id).map(target -> canSee.test(player, target)).orElse(false),
                    access.hasPermission(player, "apolune.command.playtime.others"),
                    (key, fallback, values) -> player.sendMessage(responses.backend(key, fallback, values.entrySet()
                            .stream().map(entry -> ResponseService.text(entry.getKey(), entry.getValue()))
                            .toArray(TagResolver[]::new))));
        }
    }

    private void flush() {
        try {
            activity.flush();
        } catch (IOException failure) {
            logger.warn("Could not checkpoint Apolune player activity", failure);
        }
    }

    @Override
    public void close() {
        checkpoint.cancel();
        COMMANDS.forEach(name -> {
            proxy.getCommandManager().unregister(name);
            proxy.getCommandManager().unregister("apolune:" + name);
        });
        try {
            activity.close();
        } catch (IOException failure) {
            logger.warn("Could not save Apolune player activity", failure);
        }
    }
}
