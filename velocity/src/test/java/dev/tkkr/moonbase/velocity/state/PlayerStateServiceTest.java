package dev.tkkr.moonbase.velocity.state;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.PlayerSettings;
import dev.tkkr.moonbase.core.model.PlayerSocialState;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;

import dev.tkkr.moonbase.core.service.SocialRepository;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerStateServiceTest {
    @Test
    void groupVoiceAutoJoinsByDefaultAndRemembersExplicitChoices() {
        var states = new PlayerStateService(new InMemorySocialRepository(), channels(channel("global")), "global");
        UUID id = UUID.randomUUID();
        for (boolean expected : List.of(true, false, true)) {
            states.activate(id);
            states.load(id).toCompletableFuture().join();
            assertEquals(expected, states.enabled(id, "voiceautojoin"));
            states.setPreference(id, "voiceautojoin", !expected).toCompletableFuture().join();
            states.remove(id);
        }
    }

    @Test
    void deathAndAdvancementChatStartOnAndRespectOptOuts(@TempDir Path directory) throws Exception {
        var defaults = new ConfigLoader().load(directory).utilities.settings().preferencesOff();
        var states = new PlayerStateService(new InMemorySocialRepository(), channels(channel("global")), "global");
        states.configurePreferences(defaults, ignored -> {});
        var player = UUID.randomUUID();
        states.activate(player);
        states.load(player).toCompletableFuture().join();
        for (String notice : List.of("deaths", "advancements")) {
            assertTrue(states.enabled(player, notice));
            states.setPreference(player, notice, false).toCompletableFuture().join();
        }
        states.configurePreferences(defaults, ignored -> {});
        assertFalse(states.enabled(player, "deaths"));
        assertFalse(states.enabled(player, "advancements"));
    }

    @Test
    void audienceUsesAnySharedGroupAndChecksOfflineMailAndRevocation() {
        var db = new InMemorySocialRepository();
        var states = new PlayerStateService(db, channels(channel("global")), "global", true);
        UUID owner = UUID.randomUUID(), sender = UUID.randomUUID();
        db.createGroup(owner, "Selected", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        var shared = db.createGroup(sender, "Shared", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        db.joinGroup(owner, "Shared", null, false, Instant.now()).toCompletableFuture().join();
        for (UUID id : List.of(owner, sender)) {
            states.activate(id);
            states.load(id).toCompletableFuture().join();
        }
        for (var mode : RequestAudience.values()) {
            if (mode == RequestAudience.OFF) continue;
            states.setAudience(owner, "dmtoggle", mode).toCompletableFuture().join();
            assertEquals(mode != RequestAudience.FRIENDS, states.directState(owner, sender, "global")
                    .toCompletableFuture().join().settings().directMessagesEnabled());
        }
        states.setAudience(sender, "visits", RequestAudience.GROUP).toCompletableFuture().join();
        states.setAudience(sender, "summons", RequestAudience.FRIENDS).toCompletableFuture().join();
        var directions = states.teleportFilter(owner, List.of(sender)).toCompletableFuture().join();
        assertTrue(directions.test(sender, "visits"), "inactive memberships count");
        assertFalse(directions.test(sender, "summons"));
        db.manage(owner, shared.id(), dev.tkkr.moonbase.core.model.GroupAction.LEAVE, owner, null)
                .toCompletableFuture().join();
        assertFalse(states.allows(owner, sender, "dmtoggle").toCompletableFuture().join());
        db.friendship(sender, owner, Friendship.REQUEST).toCompletableFuture().join();
        db.friendship(owner, sender, Friendship.ACCEPT).toCompletableFuture().join();
        directions = states.teleportFilter(owner, List.of(sender)).toCompletableFuture().join();
        assertFalse(directions.test(sender, "visits"));
        assertTrue(directions.test(sender, "summons"));
        assertTrue(states.allows(owner, sender, "dmtoggle").toCompletableFuture().join());
        states.setAudience(owner, "visits", RequestAudience.GROUP).toCompletableFuture().join();
        assertFalse(states.allows(owner, sender, "visits").toCompletableFuture().join());
        assertTrue(states.allows(owner, sender, "summons").toCompletableFuture().join());
        db.friendship(sender, owner, Friendship.REMOVE).toCompletableFuture().join();
        assertFalse(states.allows(owner, sender, "dmtoggle").toCompletableFuture().join());
        assertFalse(states.allowsNow(owner, sender, "dmtoggle"));
        db.friendship(sender, owner, Friendship.REQUEST).toCompletableFuture().join();
        db.friendship(owner, sender, Friendship.ACCEPT).toCompletableFuture().join();
        states.remove(owner);
        assertTrue(states.directState(owner, sender, "global").toCompletableFuture().join().settings().directMessagesEnabled());
        db.friendship(sender, owner, Friendship.REMOVE).toCompletableFuture().join();
        assertFalse(states.directState(owner, sender, "global").toCompletableFuture().join().settings().directMessagesEnabled());
    }

    private static PlayerStateService delayedFriendCheck(UUID recipient, String key, CompletableFuture<Boolean> first) {
        var repository = new InMemorySocialRepository() {
            int reads;

            @Override
            public CompletionStage<Boolean> friends(UUID player, UUID other) {
                return ++reads == 1 ? first : super.friends(player, other);
            }
        };
        var states = new PlayerStateService(repository, channels(channel("global")), "global", true);
        states.activate(recipient);
        states.load(recipient).toCompletableFuture().join();
        states.setAudience(recipient, key, RequestAudience.FRIENDS).toCompletableFuture().join();
        return states;
    }

    @Test
    void lateFriendReadCannotRestoreAccessAfterANewerDenial() {
        UUID recipient = UUID.randomUUID(), sender = UUID.randomUUID();
        var first = new CompletableFuture<Boolean>();
        var states = delayedFriendCheck(recipient, "visits", first);
        var earlier = states.allows(recipient, sender, "visits").toCompletableFuture();
        assertFalse(states.allows(recipient, sender, "visits").toCompletableFuture().join());
        first.complete(true);
        assertFalse(earlier.join());
        assertFalse(states.allowsNow(recipient, sender, "visits"));
    }

    @Test
    void pendingFriendCheckRespectsNewIgnoreAndDirectMessageSettings() {
        UUID recipient = UUID.randomUUID(), sender = UUID.randomUUID();
        var result = new CompletableFuture<Boolean>();
        var states = delayedFriendCheck(recipient, "dmtoggle", result);
        var pending = states.directState(recipient, sender, "global").toCompletableFuture();
        states.setIgnoring(recipient, sender, true).toCompletableFuture().join();
        states.directMessages(recipient, false).toCompletableFuture().join();
        result.complete(true);
        assertTrue(pending.join().ignoringSender());
        assertFalse(pending.join().settings().directMessagesEnabled());
    }

    @Test
    void onlyChangesToThisFriendshipInvalidateItsPendingLookup() {
        UUID recipient = UUID.randomUUID(), sender = UUID.randomUUID();
        for (UUID removed : List.of(sender, UUID.randomUUID())) {
            var result = new CompletableFuture<Boolean>();
            var states = delayedFriendCheck(recipient, "visits", result);
            var pending = states.allows(recipient, sender, "visits").toCompletableFuture();
            states.friendChanged(removed, recipient, Friendship.REMOVE);
            result.complete(true);
            assertEquals(!removed.equals(sender), pending.join());
        }
    }

    @Test
    void namedLoginLoadRecordsThePlayersLatestUsername() {
        UUID playerId = UUID.randomUUID();
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        PlayerStateService states = new PlayerStateService(
                repository, channels(channel("global")), "global");

        states.activate(playerId);
        states.load(playerId, "FirstName").toCompletableFuture().join();
        states.load(playerId, "LatestName").toCompletableFuture().join();

        assertEquals(Map.of(playerId, "LatestName"), repository.playerNames(Set.of(playerId))
                .toCompletableFuture().join());
    }

    @Test
    void reconfigureRepairsAnActiveChannelThatWasRemoved() {
        UUID playerId = UUID.randomUUID();
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        PlayerStateService states = new PlayerStateService(repository,
                channels(channel("global"), channel("local")), "global");
        states.activate(playerId);
        states.load(playerId).toCompletableFuture().join();
        states.setActiveChannel(playerId, "local").toCompletableFuture().join();

        states.reconfigure(channels(channel("global")), "global")
                .toCompletableFuture().join();

        assertEquals("global", states.activeChannel(playerId));
        assertEquals("global", repository.settings(playerId, "global")
                .toCompletableFuture().join().activeChannel());
    }

    @Test
    void failedPersistenceDoesNotChangeTheCachedActiveChannel() {
        UUID playerId = UUID.randomUUID();
        InMemorySocialRepository delegate = new InMemorySocialRepository("global");
        SocialRepository repository = (SocialRepository) java.lang.reflect.Proxy.newProxyInstance(
                SocialRepository.class.getClassLoader(),
                new Class<?>[]{SocialRepository.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("setActiveChannel")) {
                        return CompletableFuture.failedFuture(
                                new IllegalStateException("database unavailable"));
                    }
                    try {
                        return method.invoke(delegate, arguments);
                    } catch (java.lang.reflect.InvocationTargetException error) {
                        throw error.getCause();
                    }
                });
        PlayerStateService states = new PlayerStateService(repository,
                channels(channel("global"), channel("local")), "global");
        states.activate(playerId);
        states.load(playerId).toCompletableFuture().join();

        assertThrows(CompletionException.class, () -> states.setActiveChannel(playerId, "local")
                .toCompletableFuture().join());

        assertEquals("global", states.activeChannel(playerId));
    }

    @Test
    void fullbrightStartsOffSerializesChangesAndRestoresOnLogin() {
        UUID player = UUID.randomUUID();
        var firstWrite = new CompletableFuture<Void>();
        var repository = new InMemorySocialRepository() {
            @Override
            public CompletionStage<Void> setPreference(UUID id, String key, boolean enabled) {
                return firstWrite.thenCompose(ignored -> super.setPreference(id, key, enabled));
            }
        };
        var states = new PlayerStateService(repository, channels(channel("global")), "global");
        var synced = new java.util.ArrayList<Boolean>();
        states.configurePreferences(Set.of(), id -> synced.add(states.enabled(id, "fullbright")));
        states.activate(player);
        states.load(player).toCompletableFuture().join();
        var first = states.fullbright(player, null).toCompletableFuture();
        var second = states.fullbright(player, null).toCompletableFuture();
        assertFalse(states.enabled(player, "fullbright"));
        firstWrite.complete(null);
        assertTrue(first.join());
        assertFalse(second.join());
        states.fullbright(player, true).toCompletableFuture().join();
        states.remove(player);
        assertFalse(states.enabled(player, "fullbright"));
        states.activate(player);
        states.load(player).toCompletableFuture().join();
        assertEquals(List.of(false, true, false, true, true), synced);
    }

    @Test
    void concurrentDmTogglesKeepTheirOrderAndPreserveANewerChannel() {
        UUID playerId = UUID.randomUUID();
        var firstWrite = new CompletableFuture<Void>();
        var repository = new InMemorySocialRepository() {
            @Override
            public CompletionStage<Void> setDirectMessagesEnabled(UUID id, boolean enabled) {
                return firstWrite.thenCompose(ignored -> super.setDirectMessagesEnabled(id, enabled));
            }
        };
        var states = new PlayerStateService(repository, channels(channel("global"), channel("local")), "global");
        states.activate(playerId);
        states.load(playerId).toCompletableFuture().join();

        var firstToggle = states.toggleDirectMessages(playerId).toCompletableFuture();
        var secondToggle = states.toggleDirectMessages(playerId).toCompletableFuture();
        states.setActiveChannel(playerId, "local").toCompletableFuture().join();
        firstWrite.complete(null);

        assertFalse(firstToggle.join());
        assertTrue(secondToggle.join());
        assertEquals("local", states.activeChannel(playerId));
    }

    @Test
    void finishingAnOldChannelCommandDoesNotReplaceAReconnectedPlayersCache() {
        UUID playerId = UUID.randomUUID();
        var firstReply = new CompletableFuture<Void>();
        var repository = new InMemorySocialRepository() {
            @Override
            public CompletionStage<Void> setActiveChannel(UUID id, String channelId) {
                return super.setActiveChannel(id, channelId).thenCompose(ignored ->
                        channelId.equals("local") ? firstReply : CompletableFuture.completedFuture(null));
            }
        };
        var states = new PlayerStateService(repository, channels(channel("global"), channel("local")), "global");
        states.activate(playerId);
        states.load(playerId).toCompletableFuture().join();
        var oldCommand = states.setActiveChannel(playerId, "local").toCompletableFuture();
        states.activate(playerId);
        states.load(playerId).toCompletableFuture().join();
        states.setActiveChannel(playerId, "global").toCompletableFuture().join();

        firstReply.complete(null);
        oldCommand.join();
        assertEquals("global", states.activeChannel(playerId));
    }

    @Test
    void loadedPlayersUseCachedStateForDirectAndGroupChatRouting() {
        UUID playerId = UUID.randomUUID();
        UUID otherPlayer = UUID.randomUUID();
        InMemorySocialRepository delegate = new InMemorySocialRepository("global");
        var group = delegate.createGroup(
                playerId, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        delegate.setIgnoring(playerId, otherPlayer, true).toCompletableFuture().join();
        AtomicInteger chatStateReads = new AtomicInteger();
        SocialRepository repository = (SocialRepository) java.lang.reflect.Proxy.newProxyInstance(
                SocialRepository.class.getClassLoader(),
                new Class<?>[]{SocialRepository.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("loadPlayerState")) {
                        chatStateReads.incrementAndGet();
                    }
                    try {
                        return method.invoke(delegate, arguments);
                    } catch (java.lang.reflect.InvocationTargetException error) {
                        throw error.getCause();
                    }
                });
        PlayerStateService states = new PlayerStateService(
                repository, channels(channel("global")), "global");
        states.activate(playerId);
        states.load(playerId).toCompletableFuture().join();
        int readsAfterLogin = chatStateReads.get();

        var direct = states.directState(playerId, otherPlayer, "global")
                .toCompletableFuture().join();
        var cachedGroup = states.groupState(playerId).toCompletableFuture().join().orElseThrow();

        assertTrue(direct.ignoringSender());
        assertEquals(group.id(), cachedGroup.group().id());
        assertTrue(cachedGroup.members().contains(playerId));
        assertEquals(1, readsAfterLogin);
        assertEquals(readsAfterLogin, chatStateReads.get());
    }

    @Test
    void voiceFollowsExplicitDefaultGroupChangesButNeverChatChannelChanges() {
        UUID player = UUID.randomUUID();
        var repository = new InMemorySocialRepository();
        var first = repository.createGroup(player, "First", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        var second = repository.createGroup(player, "Second", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        var states = new PlayerStateService(repository, channels(channel("global")), "global");
        var switches = new java.util.ArrayList<UUID>();
        states.onGroupSwitch((id, group, saved) -> saved.thenRun(() -> switches.add(group.id())));
        states.activate(player);
        states.load(player).toCompletableFuture().join();
        states.selectGroup(player, second, false).toCompletableFuture().join();
        assertEquals(List.of(second.id()), switches);
        switches.clear();
        states.setActiveGroup(player, second).toCompletableFuture().join();
        states.setActiveGroup(player, first).toCompletableFuture().join();
        states.selectGroup(player, first, false).toCompletableFuture().join();
        assertTrue(switches.isEmpty());
        states.selectGroup(player, second, false).toCompletableFuture().join();
        states.setActiveGroup(player, first).toCompletableFuture().join();
        states.setActiveChannel(player, "global").toCompletableFuture().join();
        assertEquals(List.of(second.id()), switches);
        states.setPreference(player, "voiceautojoin", false).toCompletableFuture().join();
        states.selectGroup(player, second, false).toCompletableFuture().join();
        assertEquals(List.of(second.id()), switches);
    }

    @Test
    void inactiveGroupsStillReceiveAndSwitchingFollowsOnlyGroupChat() {
        var repository = new InMemorySocialRepository();
        UUID player = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        var first = repository.createGroup(player, "Friends", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        var second = repository.createGroup(other, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        repository.joinGroup(player, "Builders", null, false, Instant.now()).toCompletableFuture().join();
        var states = new PlayerStateService(repository, channels(channel("global")), "global");
        states.activate(player);
        states.load(player).toCompletableFuture().join();
        assertTrue(states.isGroupMember(player, second.id()));
        assertEquals(first, states.group(player).orElseThrow());
        assertEquals(Set.of(player, other), states.groupState(player, second.id()).toCompletableFuture().join()
                .orElseThrow().members());
        states.selectGroup(player, second, false).toCompletableFuture().join();
        assertEquals("global", states.activeChannel(player));
        states.setActiveGroup(player, first).toCompletableFuture().join();
        states.selectGroup(player, second, false).toCompletableFuture().join();
        assertEquals("Builders", states.activeDisplayName(player));
        states.clearGroupMembership(player, first.id()).toCompletableFuture().join();
        assertFalse(states.isGroupMember(player, first.id()));
        assertEquals(second, states.group(player).orElseThrow());
        assertTrue(states.groupState(player, first.id()).toCompletableFuture().join().isEmpty());
    }

    @Test
    void lateMembershipReadCannotRestoreAGroupRemovedByAnotherProxy() {
        var member = UUID.randomUUID();
        var delayed = new CompletableFuture<List<GroupMembership>>();
        var repository = new InMemorySocialRepository() {
            boolean delay;

            @Override
            public CompletionStage<List<GroupMembership>> memberships(UUID player) {
                return delay ? delayed : super.memberships(player);
            }
        };
        var group = repository.createGroup(UUID.randomUUID(), "Builders", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.joinGroup(member, "Builders", null, false, Instant.EPOCH).toCompletableFuture().join();
        var states = new PlayerStateService(repository, channels(channel("global")), "global", true);
        states.activate(member);
        states.load(member).toCompletableFuture().join();

        var original = repository.memberships(member).toCompletableFuture().join();
        repository.delay = true;
        var earlier = states.publicGroup(member).toCompletableFuture();
        repository.delay = false;
        repository.manage(member, group.id(), dev.tkkr.moonbase.core.model.GroupAction.LEAVE, member, null)
                .toCompletableFuture().join();
        assertTrue(states.memberships(member).toCompletableFuture().join().isEmpty());
        delayed.complete(original);
        assertTrue(earlier.join().isEmpty());
        assertTrue(states.group(member).isEmpty());
    }

    @Test
    void sharedGroupRoutingSeesMembershipChangesFromAnotherProxy() {
        UUID owner = UUID.randomUUID();
        UUID member = UUID.randomUUID();
        var repository = new InMemorySocialRepository();
        repository.createGroup(owner, "Builders", GroupVisibility.PUBLIC, null).toCompletableFuture().join();
        var states = new PlayerStateService(repository, channels(channel("global")), "global", true);
        states.activate(owner);
        states.load(owner).toCompletableFuture().join();

        repository.joinGroup(member, "Builders", null, false, Instant.EPOCH).toCompletableFuture().join();
        assertEquals(Set.of(owner, member), states.groupState(owner)
                .toCompletableFuture().join().orElseThrow().members());

        states.activate(member);
        states.load(member).toCompletableFuture().join();
        assertTrue(states.publicGroup(member).toCompletableFuture().join().isPresent());
        repository.manage(member, states.group(owner).orElseThrow().id(),
                dev.tkkr.moonbase.core.model.GroupAction.LEAVE, member, null).toCompletableFuture().join();
        assertTrue(states.publicGroup(member).toCompletableFuture().join().isEmpty());
        assertTrue(states.groupState(member).toCompletableFuture().join().isEmpty());
        assertTrue(states.groups(member).isEmpty());
        assertEquals(Set.of(owner), states.groupState(owner)
                .toCompletableFuture().join().orElseThrow().members());
    }

    @Test
    void disconnectPreventsALateLoginLoadFromRepopulatingState() {
        UUID playerId = UUID.randomUUID();
        CompletableFuture<PlayerSocialState> pending = new CompletableFuture<>();
        SocialRepository repository = repositoryWithLoad(pending);
        PlayerStateService states = new PlayerStateService(
                repository, channels(channel("global")), "global");

        states.activate(playerId);
        CompletableFuture<PlayerSettings> load = states.load(playerId).toCompletableFuture();
        states.remove(playerId);
        pending.complete(emptyState(playerId));

        assertThrows(CompletionException.class, load::join);
        assertFalse(states.isLoaded(playerId));
        assertFalse(states.directEnabled(playerId));
    }

    @Test
    void reconnectRejectsThePreviousSessionsLateLoad() {
        UUID playerId = UUID.randomUUID();
        CompletableFuture<PlayerSocialState> first = new CompletableFuture<>();
        CompletableFuture<PlayerSocialState> second = new CompletableFuture<>();
        AtomicInteger loads = new AtomicInteger();
        SocialRepository repository = repositoryWithLoadSelector(() ->
                loads.getAndIncrement() == 0 ? first : second);
        PlayerStateService states = new PlayerStateService(
                repository, channels(channel("global")), "global");

        states.activate(playerId);
        CompletableFuture<PlayerSettings> oldLoad = states.load(playerId).toCompletableFuture();
        states.activate(playerId);
        CompletableFuture<PlayerSettings> newLoad = states.load(playerId).toCompletableFuture();
        first.complete(emptyState(playerId));
        second.complete(emptyState(playerId));

        assertThrows(CompletionException.class, oldLoad::join);
        newLoad.join();
        assertTrue(states.isLoaded(playerId));
    }

    @Test
    void failedLoadCanBeRetriedWithoutUsingDefaults() {
        UUID playerId = UUID.randomUUID();
        AtomicInteger loads = new AtomicInteger();
        SocialRepository repository = repositoryWithLoadSelector(() ->
                loads.getAndIncrement() == 0
                        ? CompletableFuture.failedFuture(new IllegalStateException("offline"))
                        : CompletableFuture.completedFuture(emptyState(playerId)));
        PlayerStateService states = new PlayerStateService(
                repository, channels(channel("global")), "global");

        states.activate(playerId);
        assertThrows(CompletionException.class,
                () -> states.load(playerId).toCompletableFuture().join());
        assertFalse(states.isLoaded(playerId));

        states.load(playerId).toCompletableFuture().join();
        assertTrue(states.isLoaded(playerId));
        assertEquals(2, loads.get());
    }

    private static SocialRepository repositoryWithLoad(
            CompletableFuture<PlayerSocialState> load
    ) {
        return repositoryWithLoadSelector(() -> load);
    }

    private static SocialRepository repositoryWithLoadSelector(
            java.util.function.Supplier<CompletableFuture<PlayerSocialState>> loads
    ) {
        InMemorySocialRepository delegate = new InMemorySocialRepository("global");
        return (SocialRepository) java.lang.reflect.Proxy.newProxyInstance(
                SocialRepository.class.getClassLoader(),
                new Class<?>[]{SocialRepository.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("loadPlayerState")) {
                        return loads.get();
                    }
                    try {
                        return method.invoke(delegate, arguments);
                    } catch (java.lang.reflect.InvocationTargetException error) {
                        throw error.getCause();
                    }
                });
    }

    private static PlayerSocialState emptyState(UUID playerId) {
        return new PlayerSocialState(
                new PlayerSettings(playerId, "global", true),
                java.util.List.of(), java.util.Set.of(), java.util.Set.of());
    }

    private static ChannelRegistry channels(ChannelDefinition... channels) {
        return new ChannelRegistry(List.of(channels));
    }

    private static ChannelDefinition channel(String id) {
        return new ChannelDefinition(id, id, ChannelScope.GLOBAL,
                "send", "receive", "bypass", List.of(), "<message>");
    }
}
