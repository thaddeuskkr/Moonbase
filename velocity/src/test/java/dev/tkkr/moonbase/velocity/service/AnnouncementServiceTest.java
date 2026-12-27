package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.event.player.ServerPostConnectEvent;
import com.velocitypowered.api.event.player.configuration.PlayerEnteredConfigurationEvent;
import com.velocitypowered.api.network.ProtocolState;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.ServerInfo;
import com.velocitypowered.api.scheduler.ScheduledTask;
import com.velocitypowered.api.scheduler.Scheduler;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.utility.Alert;
import dev.tkkr.moonbase.utility.Announcements;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import net.kyori.adventure.bossbar.BossBar;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.slf4j.LoggerFactory;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AnnouncementServiceTest {
    private ProtocolState state = ProtocolState.PLAY;
    private String server = "Lobby";
    private final List<BossBar> bars = new ArrayList<>();
    private int messages;
    private final ServerConnection connection = stub(ServerConnection.class, (self, method, args) ->
            new ServerInfo(server, new InetSocketAddress("127.0.0.1", 25565)));
    private final Player viewer = stub(Player.class, (self, method, args) -> switch (method.getName()) {
        case "getCurrentServer" -> Optional.of(connection);
        case "getProtocolState" -> state;
        case "showBossBar" -> { bars.add((BossBar) args[0]); yield null; }
        case "hideBossBar" -> { assertTrue(bars.remove(args[0])); yield null; }
        case "sendMessage" -> { messages++; yield null; }
        default -> null;
    });

    @Test
    void dropsScopedBarsBeforeVelocityReplaysThemAndNeverRepeatsChat(@TempDir Path directory) throws Exception {
        var responses = new ResponseService("", new ConfigLoader().load(directory).messages);
        try (var service = service()) {
            service.alert(frame("show 0 blue bar Global"), responses);
            var global = bars.getFirst();
            service.alert(frame("server lobby show 0 green bar,chat Lobby"), responses);
            var lobby = bars.getLast();
            service.alert(frame("server smp show 0 pink bar,chat Survival"), responses);
            assertEquals(List.of(global, lobby), bars);
            assertEquals(1, messages);

            state = ProtocolState.CONFIGURATION;
            service.enteredConfiguration(new PlayerEnteredConfigurationEvent(viewer, connection));
            assertEquals(List.of(global), bars);
            server = "smp";
            state = ProtocolState.PLAY;
            service.connected(new ServerPostConnectEvent(viewer, null));
            service.alerts().tick();
            assertEquals(2, bars.size());
            assertFalse(bars.contains(lobby));
            assertEquals(BossBar.Color.PINK, bars.getLast().color());
            assertEquals(1, messages);
        }
        assertTrue(bars.isEmpty());
    }

    @Test
    void cancellationAheadOfStartDoesNotSuppressUnrelatedOlderAlerts() {
        try (var service = service()) {
            var independent = frame("show 0 blue bar Earlier");
            var cancelled = frame("show 0 red bar Cancelled");
            service.alert(frame("stop " + Alert.id(cancelled.messageId())), null);
            service.alert(cancelled, null);
            service.alert(independent, null);
            assertEquals(List.of(Alert.id(independent.messageId())), service.alerts().ids());
            assertEquals(1, bars.size());
        }
    }

    private ApprovedMessage frame(String command) {
        var servers = Alert.decode(command).servers();
        return new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.ALERT,
                servers.isEmpty() ? "alert" : String.join(",", servers), "Alert", "alert",
                servers.isEmpty() ? ChannelScope.GLOBAL : ChannelScope.SERVER, UUID.randomUUID(),
                "Console", "proxy", "", "", command, Set.of(), null, Set.of());
    }

    private AnnouncementService service() {
        var task = stub(ScheduledTask.class, (self, method, args) -> null);
        var builder = stub(Scheduler.TaskBuilder.class, (self, method, args) -> method.getName().equals("schedule") ? task : self);
        var scheduler = stub(Scheduler.class, (self, method, args) -> builder);
        var proxy = stub(ProxyServer.class, (self, method, args) ->
                method.getName().equals("getScheduler") ? scheduler : List.of(viewer));
        return new AnnouncementService(proxy, this, LoggerFactory.getLogger(getClass()), (a, b) -> true, Announcements.DISABLED);
    }

    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }
}
