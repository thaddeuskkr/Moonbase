package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.*;

class GroupVoiceTest {
    private final UUID owner = UUID.randomUUID();
    private final UUID player = UUID.randomUUID();
    private final Storage storage = new Storage();
    private final Group group = create("Builders");
    private final Rooms rooms = new Rooms();
    private final GroupVoice voice = new GroupVoice(storage, message -> fail(message));
    private String response;
    private Map<String, String> values;

    private Group create(String name) {
        return storage.createGroup(owner, name, GroupVisibility.PUBLIC, null).toCompletableFuture().join();
    }

    private void member() {
        storage.joinGroup(player, group.name(), null, false, Instant.now()).toCompletableFuture().join();
    }

    private void command(Group selected, String... args) {
        voice.execute(player, selected, args, () -> true, () -> false,
                id -> id.equals(player) ? "Sam" : null,
                (key, fallback, parts) -> {
                    response = key;
                    values = parts;
                });
    }

    @Test
    void roomsFollowGroupIdentityAndParticipationIsExplicit() {
        voice.ready(rooms);
        assertTrue(rooms.members.containsKey(group.id()));
        assertTrue(rooms.members.get(group.id()).isEmpty());
        command(group, "voice");
        assertEquals(Dashboard.VOICE_SELECT.key(), response);
        member();
        command(group, "voice", "list");
        assertTrue(rooms.members.get(group.id()).isEmpty());
        command(group, "voice");
        assertEquals(Dashboard.VOICE_JOINED.key(), response);
        var renamed = storage.manage(owner, group.id(), GroupAction.RENAME, owner, "Crew").toCompletableFuture().join();
        voice.changed(GroupAction.RENAME, renamed);
        rooms.members.get(group.id()).put(owner, false);
        command(renamed.group(), "voice", "list");
        assertEquals(Map.of("speaking", "Sam", "listening", "—", "group", "Crew"), values);
        command(null, "voice", "leave");
        assertEquals(Dashboard.VOICE_LEFT.key(), response);
        assertEquals(Set.of(owner), rooms.members.get(group.id()).keySet());
        voice.changed(GroupAction.DISBAND, storage.manage(owner, group.id(), GroupAction.DISBAND, owner, "Crew")
                .toCompletableFuture().join());
        assertTrue(rooms.members.isEmpty());
    }

    @Test
    void menuTargetsTheDisplayedGroupAndRechecksAccessBeforeJoining() {
        member();
        Group other = create("Another");
        storage.joinGroup(player, other.name(), null, false, Instant.now()).toCompletableFuture().join();
        var pages = new java.util.ArrayList<String>();
        var denied = new java.util.HashSet<String>();
        var controls = (SettingsPanel.Controls) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SettingsPanel.Controls.class, GroupDialogs.Actions.class}, (proxy, method, args) ->
                        switch (method.getName()) {
                            case "groups" -> proxy;
                            case "voice" -> voice;
                            case "output" -> (Dashboard.Output) (key, fallback, parts) -> response = key;
                            case "available", "canOpen" -> !denied.contains(args[0]);
                            case "enabled" -> denied.contains("visible");
                            case "show" -> {
                                pages.add((String) args[0]);
                                yield CompletableFuture.completedFuture(null);
                            }
                            default -> throw new AssertionError(method.getName());
                        });
        var menu = new GroupDialogs(player, storage, controls, "Groups");
        menu.open(new String[0], null).toCompletableFuture().join();
        assertFalse(pages.getLast().contains("Join Group Voice"));
        voice.ready(rooms);
        menu.open(new String[0], null).toCompletableFuture().join();
        assertTrue(pages.getLast().contains("groups " + group.id() + " voice"));
        assertFalse(pages.getLast().contains("groups " + other.id() + " voice"));
        menu.open(new String[]{other.id().toString()}, null).toCompletableFuture().join();
        assertTrue(pages.getLast().contains("groups " + other.id() + " voice"));
        assertTrue(rooms.occupied().values().stream().allMatch(Set::isEmpty));

        String[] join = {other.id().toString(), "voice"};
        var snapshot = storage.memberships(player).toCompletableFuture().join();
        for (String permission : List.of("groups", "group", "visible")) {
            storage.read = new CompletableFuture<>();
            menu.open(join, null).toCompletableFuture().join();
            denied.add(permission);
            storage.read.complete(snapshot);
            assertTrue(rooms.members.get(other.id()).isEmpty());
            denied.clear();
        }
        storage.read = null;
        menu.open(join, null).toCompletableFuture().join();
        assertEquals(Dashboard.VOICE_JOINED.key(), response);
        assertTrue(rooms.members.get(other.id()).containsKey(player));
        assertEquals(snapshot, storage.memberships(player).toCompletableFuture().join());
        voice.disconnect(player);
        storage.manage(owner, other.id(), GroupAction.KICK, player, "").toCompletableFuture().join();
        menu.open(join, null).toCompletableFuture().join();
        assertEquals(Dashboard.VOICE_SELECT.key(), response);
        assertTrue(rooms.members.get(other.id()).isEmpty());
    }

    @Test
    void removalsAreScopedAndRemoteChangesAreRechecked() {
        member();
        Group other = create("Another");
        storage.joinGroup(player, other.name(), null, false, Instant.now()).toCompletableFuture().join();
        voice.ready(rooms);
        command(group, "voice");
        command(other, "voice");
        voice.changed(GroupAction.KICK, storage.manage(owner, group.id(), GroupAction.KICK, player, "")
                .toCompletableFuture().join());
        assertTrue(rooms.members.get(other.id()).containsKey(player));
        storage.manage(owner, other.id(), GroupAction.BAN, player, "").toCompletableFuture().join();
        voice.refresh();
        assertTrue(rooms.members.get(other.id()).isEmpty());
        command(other, "voice");
        assertEquals(Dashboard.VOICE_SELECT.key(), response);
    }

    @Test
    void delayedAuthorizationCannotUndoLeaveDisconnectOrKick() {
        member();
        voice.ready(rooms);
        var snapshot = storage.memberships(player).toCompletableFuture().join();
        for (Runnable cancel : List.<Runnable>of(() -> command(null, "voice", "leave"),
                () -> voice.disconnect(player),
                () -> voice.changed(GroupAction.KICK, storage.manage(owner, group.id(), GroupAction.KICK, player, "")
                        .toCompletableFuture().join()))) {
            storage.read = new CompletableFuture<>();
            command(group, "voice");
            cancel.run();
            storage.read.complete(snapshot);
            assertTrue(rooms.members.get(group.id()).isEmpty());
        }
    }

    @Test
    void malformedOrHiddenJoinsDoNotChangeVoice() {
        member();
        voice.ready(rooms);
        command(group, "voice", "leave", "extra");
        assertEquals(Dashboard.VOICE_USAGE.key(), response);
        voice.execute(player, group, new String[]{"voice"}, () -> true, () -> true, id -> "Sam",
                (key, fallback, parts) -> assertEquals(Dashboard.VOICE_HIDDEN.key(), key));
        assertTrue(rooms.members.get(group.id()).isEmpty());
        voice.close();
        command(group, "voice");
        assertEquals(Dashboard.VOICE_UNAVAILABLE.key(), response);
    }

    private static final class Storage extends InMemorySocialRepository {
        CompletableFuture<List<GroupMembership>> read;

        @Override
        public CompletionStage<List<GroupMembership>> memberships(UUID player) {
            return read == null ? super.memberships(player) : read;
        }
    }

    private static final class Rooms implements GroupVoice.Channels {
        final Map<UUID, Map<UUID, Boolean>> members = new HashMap<>();

        public void create(UUID group) { members.computeIfAbsent(group, ignored -> new HashMap<>()); }
        public void delete(UUID group) { members.remove(group); }
        public Dashboard join(UUID player, UUID group) {
            leave(player, null);
            members.get(group).put(player, true);
            return Dashboard.VOICE_JOINED;
        }
        public boolean leave(UUID player, UUID group) {
            if (group != null) return members.get(group).remove(player) != null;
            return members.values().stream().anyMatch(room -> room.remove(player) != null);
        }
        public void revoke(UUID player, UUID group) { members.get(group).remove(player); }
        public Map<UUID, Boolean> participants(UUID group) { return members.get(group); }
        public Map<UUID, Set<UUID>> occupied() {
            Map<UUID, Set<UUID>> snapshot = new HashMap<>();
            members.forEach((id, room) -> snapshot.put(id, Set.copyOf(room.keySet())));
            return snapshot;
        }
        public void close() { members.clear(); }
    }
}
