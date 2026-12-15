package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.network.ProtocolState;
import com.velocitypowered.api.network.ProtocolVersion;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MentionCompletionsTest {
    private static final class Client {
        final String name;
        final List<String> packets = new ArrayList<>();
        ProtocolState state = ProtocolState.PLAY;
        boolean active = true;
        Player player;

        Client(String name) {
            this.name = name;
        }
    }

    private final List<Player> online = new CopyOnWriteArrayList<>();
    private final Set<String> hidden = new TreeSet<>();
    private final AppConfig.Mentions settings = new AppConfig.Mentions();
    private final MentionCompletions completions = new MentionCompletions(() -> online,
            (viewer, target) -> !hidden.contains(target.getUsername()), settings);

    @Test
    void sendsEachPlayerTheOthersTheyCanSeeAndOnlyTheChangesAfterwards() {
        Client alex = join("Alex");
        Client sam = join("Sam");
        completions.flush();

        assertEquals(List.of("add [@Sam]"), alex.packets);
        assertEquals(List.of("add [@Alex]"), sam.packets);

        hidden.add("Sam");
        completions.visibilityChanged();
        completions.flush();
        assertEquals(List.of("add [@Sam]", "remove [@Sam]"), alex.packets);
        assertEquals(List.of("add [@Alex]"), sam.packets);

        online.remove(alex.player);
        completions.onDisconnect(new com.velocitypowered.api.event.connection.DisconnectEvent(alex.player,
                com.velocitypowered.api.event.connection.DisconnectEvent.LoginStatus.SUCCESSFUL_LOGIN));
        completions.flush();
        assertEquals(List.of("add [@Alex]", "remove [@Alex]"), sam.packets);
    }

    @Test
    void waitsForConfigurationToFinishAndResendsTheWholeListAfterASwitch() {
        Client alex = join("Alex");
        join("Sam");
        alex.state = ProtocolState.CONFIGURATION;
        completions.flush();
        assertEquals(List.of(), alex.packets);

        alex.state = ProtocolState.PLAY;
        completions.flush();
        assertEquals(List.of("add [@Sam]"), alex.packets);

        completions.loadExisting(alex.player);
        completions.flush();
        assertEquals(List.of("add [@Sam]", "add [@Sam]"), alex.packets);
    }

    @Test
    void followsThePrefixAndRemovesEverythingWhenDisabled() {
        Client alex = join("Alex");
        join("Sam");
        completions.flush();

        settings.prefix = "#";
        completions.reconfigure(settings);
        completions.flush();
        assertEquals(List.of("add [@Sam]", "remove [@Sam]", "add [#Sam]"), alex.packets);
        assertEquals(List.of("#Sam"), completions.suggest(alex.player, "#s"));
        assertEquals(List.of(), completions.suggest(alex.player, "s"));

        AppConfig.Mentions disabled = new AppConfig.Mentions();
        disabled.enabled = false;
        completions.reconfigure(disabled);
        completions.flush();
        assertEquals("remove [#Sam]", alex.packets.getLast());
        assertEquals(List.of(), completions.suggest(alex.player, "@"));
    }

    private Client join(String name) {
        Client client = new Client(name);
        client.player = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUsername" -> client.name;
                    case "isActive" -> client.active;
                    case "getProtocolState" -> client.state;
                    case "getProtocolVersion" -> ProtocolVersion.MAXIMUM_VERSION;
                    case "addCustomChatCompletions" -> record(client, "add", args[0]);
                    case "removeCustomChatCompletions" -> record(client, "remove", args[0]);
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "equals" -> proxy == args[0];
                    case "toString" -> client.name;
                    default -> null;
                });
        online.add(client.player);
        completions.loadExisting(client.player);
        return client;
    }

    private static Object record(Client client, String action, Object names) {
        @SuppressWarnings("unchecked")
        Collection<String> values = (Collection<String>) names;
        client.packets.add(action + " " + new ArrayList<>(new TreeSet<>(values)));
        return null;
    }
}
