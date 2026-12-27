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
        voice.execute(player, selected, args, () -> true,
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
    void loginWaitsForVoiceAndOnlyJoinsOnceEvenIfTheClientReconnects() {
        member();
        voice.ready(rooms);
        var tasks = new java.util.ArrayList<Runnable>();
        Dashboard.Output out = (key, fallback, parts) -> response = key;
        voice.login(player, group, () -> true, tasks::add, out);
        assertTrue(tasks.isEmpty());
        command(group, "voice", "list");
        assertEquals(Dashboard.VOICE_LIST.key(), response);
        voice.connected(player);
        voice.connected(player);
        assertTrue(rooms.members.get(group.id()).isEmpty());
        tasks.forEach(Runnable::run);
        assertEquals(Dashboard.VOICE_JOINED.key(), response);
        assertTrue(rooms.members.get(group.id()).containsKey(player));
        assertEquals(1, rooms.automaticJoins);
        command(null, "voice", "leave");
        tasks.clear();
        voice.connected(player);
        assertTrue(tasks.isEmpty());

        rooms.connected = true;
        voice.login(player, group, () -> true, Runnable::run, out);
        assertEquals(2, rooms.automaticJoins);
    }

    @Test
    void loginRequiresTheSameActiveGroupAndCannotOverrideManualActions() {
        member();
        Group other = create("Another");
        storage.joinGroup(player, other.name(), null, false, Instant.now()).toCompletableFuture().join();
        voice.ready(rooms);
        Dashboard.Output silent = (key, fallback, parts) -> fail(key);
        voice.login(player, null, () -> true, Runnable::run, silent);
        voice.login(player, group, () -> false, Runnable::run, silent);
        voice.connected(player);
        voice.login(player, group, () -> true, Runnable::run, silent);
        storage.selectGroup(player, other.id(), false).toCompletableFuture().join();
        voice.connected(player);
        assertEquals(0, rooms.automaticJoins);

        voice.login(player, other, () -> true, Runnable::run, silent);
        command(null, "voice", "leave");
        voice.connected(player);
        assertEquals(0, rooms.automaticJoins);
        voice.login(player, other, () -> true, Runnable::run, silent);
        command(group, "voice");
        voice.connected(player);
        assertTrue(rooms.members.get(group.id()).containsKey(player));
        assertEquals(0, rooms.automaticJoins);
    }

    @Test
    void switchingMovesVoiceOnlyAfterSaveAndReplacesPendingLogin() {
        member();
        Group other = create("Another");
        storage.joinGroup(player, other.name(), null, false, Instant.now()).toCompletableFuture().join();
        voice.ready(rooms);
        Dashboard.Output out = (key, fallback, parts) -> response = key;
        voice.login(player, group, () -> true, Runnable::run, out);
        var saved = new CompletableFuture<Void>();
        voice.switchGroup(player, other, saved, () -> true, Runnable::run, out);
        rooms.connected = true;
        voice.connected(player);
        assertEquals(0, rooms.automaticJoins);
        storage.selectGroup(player, other.id(), false).toCompletableFuture().join();
        saved.complete(null);
        assertEquals(Dashboard.VOICE_JOINED.key(), response);
        assertTrue(rooms.members.get(other.id()).containsKey(player));

        voice.switchGroup(player, group, storage.selectGroup(player, group.id(), false), () -> true, Runnable::run, out);
        assertTrue(rooms.members.get(group.id()).containsKey(player));
        assertTrue(rooms.members.get(other.id()).isEmpty());
        assertEquals(2, rooms.automaticJoins);
    }

    @Test
    void failedOrSupersededSwitchCannotMoveVoice() {
        member();
        Group other = create("Another");
        storage.joinGroup(player, other.name(), null, false, Instant.now()).toCompletableFuture().join();
        voice.ready(rooms);
        rooms.connected = true;
        command(group, "voice");
        Dashboard.Output silent = (key, fallback, parts) -> fail(key);
        voice.switchGroup(player, other, CompletableFuture.failedFuture(new IllegalStateException()),
                () -> true, Runnable::run, silent);
        assertTrue(rooms.members.get(group.id()).containsKey(player));

        var saved = new CompletableFuture<Void>();
        voice.switchGroup(player, other, saved, () -> true, Runnable::run, silent);
        command(null, "voice", "leave");
        storage.selectGroup(player, other.id(), false).toCompletableFuture().join();
        saved.complete(null);
        assertEquals(0, rooms.automaticJoins);

        var tasks = new java.util.ArrayList<Runnable>();
        voice.switchGroup(player, group, storage.selectGroup(player, group.id(), false), () -> true, tasks::add, silent);
        voice.switchGroup(player, other, storage.selectGroup(player, other.id(), false), () -> true, tasks::add,
                (key, fallback, parts) -> response = key);
        tasks.reversed().forEach(Runnable::run);
        assertTrue(rooms.members.get(other.id()).containsKey(player));
        assertEquals(1, rooms.automaticJoins);
    }

    @Test
    void staleVoiceEventsAndLateMembershipReadsCannotRestoreAccess() {
        member();
        voice.ready(rooms);
        var tasks = new java.util.ArrayList<Runnable>();
        Dashboard.Output silent = (key, fallback, parts) -> fail(key);
        voice.login(player, group, () -> true, tasks::add, silent);
        voice.connected(player);
        voice.disconnect(player);
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        voice.login(player, group, allowed::get, tasks::add, silent);
        tasks.removeFirst().run();
        var snapshot = storage.memberships(player).toCompletableFuture().join();
        storage.read = new CompletableFuture<>();
        voice.connected(player);
        tasks.removeFirst().run();
        allowed.set(false);
        storage.read.complete(snapshot);
        assertEquals(0, rooms.automaticJoins);

        voice.login(player, group, () -> true, Runnable::run, silent);
        voice.changed(GroupAction.KICK, storage.manage(owner, group.id(), GroupAction.KICK, player, "")
                .toCompletableFuture().join());
        voice.connected(player);
        assertEquals(0, rooms.automaticJoins);
    }

    @Test
    void chatSettingsToggleSavesExplicitChoicesAndRechecksAccess() {
        var pages = new java.util.ArrayList<String>();
        var allowed = new java.util.concurrent.atomic.AtomicBoolean(true);
        var controls = (SettingsPanel.Controls) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{SettingsPanel.Controls.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "canOpen" -> args[0].equals("chat");
                    case "available" -> args[0].equals(GroupVoice.AUTO_JOIN) && allowed.get();
                    case "preferences" -> storage.preferences(player).toCompletableFuture().join();
                    case "enabled" -> storage.preferences(player).toCompletableFuture().join().getOrDefault(args[0], true);
                    case "set" -> storage.setPreference(player, (String) args[0], (boolean) args[1]);
                    case "channels" -> Map.of();
                    case "show" -> {
                        pages.add((String) args[0]);
                        yield CompletableFuture.completedFuture(null);
                    }
                    default -> throw new AssertionError(method.getName());
                });
        var menu = new SettingsDialogs(player, storage, controls, DialogSettings.DEFAULTS);
        menu.open(new String[]{"chat"}, null).toCompletableFuture().join();
        assertTrue(pages.getLast().contains("Auto-Join Group Voice"));
        assertTrue(pages.getLast().contains("settings ui chat voiceautojoin off"));
        menu.open(new String[]{"chat", "voiceautojoin", "off"}, null).toCompletableFuture().join();
        assertTrue(pages.getLast().contains("settings ui chat voiceautojoin on"));
        allowed.set(false);
        menu.open(new String[]{"chat", "voiceautojoin", "on"}, null).toCompletableFuture().join();
        assertFalse(controls.enabled(GroupVoice.AUTO_JOIN));
        allowed.set(true);
        menu.open(new String[]{"chat", "voiceautojoin", "on"}, null).toCompletableFuture().join();
        assertTrue(controls.enabled(GroupVoice.AUTO_JOIN));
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
        for (String permission : List.of("groups", "group")) {
            storage.read = new CompletableFuture<>();
            menu.open(join, null).toCompletableFuture().join();
            denied.add(permission);
            storage.read.complete(snapshot);
            assertTrue(rooms.members.get(other.id()).isEmpty());
            denied.clear();
        }
        storage.read = null;
        denied.add("visible");
        menu.open(new String[0], null).toCompletableFuture().join();
        assertTrue(pages.getLast().contains("Group members can hear you while vanished"));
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
    void unvanishDoesNotReplaceAnExplicitJoinWhileMembershipIsLoading() {
        member();
        Group other = create("Another");
        storage.joinGroup(player, other.name(), null, false, Instant.now()).toCompletableFuture().join();
        voice.ready(rooms);
        rooms.connected = true;
        var snapshot = storage.memberships(player).toCompletableFuture().join();
        storage.read = new CompletableFuture<>();
        command(other, "voice");
        voice.login(player, group, () -> true, Runnable::run, (key, fallback, parts) -> fail(key));
        storage.read.complete(snapshot);
        assertEquals(Dashboard.VOICE_JOINED.key(), response);
        assertTrue(rooms.members.get(other.id()).containsKey(player));
        assertEquals(0, rooms.automaticJoins);
    }

    @Test
    void malformedOrExpiredJoinsDoNotChangeVoice() {
        member();
        voice.ready(rooms);
        command(group, "voice", "leave", "extra");
        assertEquals(Dashboard.VOICE_USAGE.key(), response);
        voice.execute(player, group, new String[]{"voice"}, () -> false, id -> "Sam",
                (key, fallback, parts) -> fail(key));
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

    static final class Rooms implements GroupVoice.Channels {
        final Map<UUID, Map<UUID, Boolean>> members = new HashMap<>();
        boolean connected;
        int automaticJoins;

        public void create(UUID group) { members.computeIfAbsent(group, ignored -> new HashMap<>()); }
        public void delete(UUID group) { members.remove(group); }
        public boolean connected(UUID player) { return connected; }
        public Dashboard join(UUID player, UUID group, GroupVoice.Action action) {
            if (action.automatic()) {
                automaticJoins++;
                if (action == GroupVoice.Action.LOGIN && members.values().stream().anyMatch(room -> room.containsKey(player))) {
                    return Dashboard.VOICE_ALREADY;
                }
            }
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
