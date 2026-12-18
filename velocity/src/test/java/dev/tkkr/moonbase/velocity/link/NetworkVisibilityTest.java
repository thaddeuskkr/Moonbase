package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ServerConnection;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class NetworkVisibilityTest {
    private final UUID id = UUID.randomUUID();
    private ServerConnection current;
    private ServerConnection limbo;
    private final List<Boolean> changes = new ArrayList<>();
    private final List<ServerConnection> dropped = new ArrayList<>();
    private final List<CompletableFuture<Boolean>> sent = new ArrayList<>();
    private final NetworkVisibility visibility = new NetworkVisibility(connection -> connection == limbo,
            (connection, hidden) -> send(),
            (player, hidden) -> changes.add(hidden), dropped::add);

    private CompletableFuture<Boolean> send() {
        var reply = new CompletableFuture<Boolean>();
        sent.add(reply);
        return reply;
    }

    private static <T> T stub(Class<T> type, Function<String, Object> result) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, (self, method, args) ->
                switch (method.getName()) {
                    case "hashCode" -> System.identityHashCode(self);
                    case "equals" -> self == args[0];
                    default -> result.apply(method.getName());
                }));
    }

    private Player login(boolean hidden) {
        Player player = stub(Player.class, method -> switch (method) {
            case "getUniqueId" -> id;
            case "getCurrentServer" -> Optional.ofNullable(current);
            case "isActive" -> true;
            default -> null;
        });
        current = stub(ServerConnection.class, name -> player);
        visibility.login(player, hidden);
        return player;
    }

    @Test
    void hiddenInLimboWithoutRequestsThenProtectedOnNextBackend() {
        var player = login(true);
        limbo = current;
        visibility.arrived(current, false);
        assertTrue(visibility.hidden(player));
        assertTrue(sent.isEmpty());
        assertTrue(changes.isEmpty());
        current = stub(ServerConnection.class, name -> player);
        visibility.arrived(current, true);
        sent.getFirst().complete(false);
        sent.get(1).complete(false);
        assertEquals(List.of(current), dropped);
    }

    @Test
    void limboSettlesPendingAndLocalChangesWithoutWaitingForOldBackend() {
        var player = login(false);
        var hiding = visibility.set(player, true);
        limbo = current = stub(ServerConnection.class, name -> player);
        visibility.arrived(current, false);
        assertTrue(hiding.isDone());
        assertTrue(hiding.join());
        sent.getFirst().complete(false);
        assertTrue(visibility.hidden(player));
        assertFalse(visibility.set(player, false).join());
        assertFalse(visibility.hidden(player));
        assertEquals(List.of(true, false), changes);
        assertEquals(1, sent.size());
        assertTrue(dropped.isEmpty());
    }

    @Test
    void missingReportAloneNeverExemptsHiddenPlayers() {
        login(true);
        visibility.arrived(current, false);
        sent.getFirst().complete(false);
        sent.get(1).complete(false);
        assertEquals(List.of(current), dropped);
    }

    @Test
    void newBackendOwnsTheResultEvenWhenOldBackendTimesOut() {
        var player = login(false);
        var result = visibility.set(player, true);
        current = stub(ServerConnection.class, name -> player);
        visibility.arrived(current, true);
        sent.get(1).complete(true);
        sent.getFirst().completeExceptionally(new java.util.concurrent.TimeoutException());
        assertTrue(result.join());
        assertTrue(visibility.hidden(player));
        assertEquals(List.of(true), changes);
        assertEquals(2, sent.size());
    }

    @Test
    void oldDisconnectAndLateReplyCannotClearNewSession() {
        var old = login(true);
        var change = visibility.set(old, false);
        var replacement = login(true);
        visibility.disconnect(old);
        sent.getFirst().complete(true);
        assertNull(change.join());
        assertTrue(visibility.hidden(replacement));
        assertTrue(changes.isEmpty());
    }

    @Test
    void onlyAnUnconfirmedHiddenArrivalDisconnectsAfterOneRetry() {
        login(false);
        visibility.arrived(current, true);
        sent.getFirst().complete(false);
        assertTrue(dropped.isEmpty());
        login(true);
        visibility.arrived(current, true);
        sent.get(1).complete(false);
        assertTrue(dropped.isEmpty());
        sent.get(2).complete(false);
        assertEquals(List.of(current), dropped);
    }

    @Test
    void lateArrivalRetryDoesNotDisconnectSomeoneWhoVanishedAgain() {
        var player = login(true);
        visibility.arrived(current, true);
        sent.getFirst().complete(false);
        var showing = visibility.set(player, false);
        sent.get(2).complete(true);
        assertFalse(showing.join());
        var hiding = visibility.set(player, true);
        sent.get(3).complete(true);
        assertTrue(hiding.join());
        sent.get(1).complete(false);
        assertTrue(dropped.isEmpty());
    }

    @Test
    void toolClearRetriesAndLateFailureCannotInvalidateANewerUpdate() {
        var player = login(false);
        var tools = new PowerToolSync();
        var item = Set.of("stick");
        tools.update(player, item, (connection, value) -> send());
        tools.update(player, Set.of(), (connection, value) -> send());
        sent.get(1).completeExceptionally(new java.util.concurrent.TimeoutException());
        tools.update(player, Set.of(), (connection, value) -> send());
        assertEquals(3, sent.size());
        tools.update(player, item, (connection, value) -> send());
        sent.get(3).complete(true);
        sent.getFirst().complete(false);
        sent.get(2).complete(true);
        tools.update(player, item, (connection, value) -> send());
        assertEquals(4, sent.size());
    }
}
