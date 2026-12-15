package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import com.velocitypowered.api.proxy.server.ServerInfo;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NetworkActivityTest {
    @Test
    void listSortsServersAndNamesAndOmitsHiddenPlayersFromBothCounts() {
        var hidden = player("Admin", "private");
        var players = List.of(player("Bob", "survival"), hidden, player("alice", "survival"), player("Cara", "Lobby"));
        var lines = new ArrayList<Map<String, String>>();
        NetworkActivity.list(players, player -> player != hidden, (key, fallback, tags) -> lines.add(tags));
        assertEquals(List.of(Map.of("count", "3"),
                Map.of("server", "Lobby", "count", "1", "players", "Cara"),
                Map.of("server", "survival", "count", "2", "players", "alice, Bob")), lines);
    }

    private static Player player(String name, String server) {
        var info = new ServerInfo(server, new InetSocketAddress("127.0.0.1", 25565));
        var connection = (ServerConnection) Proxy.newProxyInstance(ServerConnection.class.getClassLoader(),
                new Class<?>[]{ServerConnection.class}, (proxy, method, args) -> info);
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> method.getName().equals("getUsername") ? name : Optional.of(connection));
    }
}
