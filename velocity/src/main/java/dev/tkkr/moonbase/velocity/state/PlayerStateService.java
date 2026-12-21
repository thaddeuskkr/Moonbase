package dev.tkkr.moonbase.velocity.state;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupChange;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.PlayerSettings;
import dev.tkkr.moonbase.core.model.PlayerSocialState;
import dev.tkkr.moonbase.core.service.ChatStateProvider;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.utility.GroupVoice;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

public final class PlayerStateService implements ChatStateProvider {
    private static final class FriendReads {
        long started;
        long applied;
        int pending;
    }

    @FunctionalInterface
    public interface GroupSwitch {
        void selecting(UUID player, Group target, CompletionStage<Void> saved);
    }

    private record GroupSelection(UUID target, CompletionStage<Void> saved) {}

    private static final class Session {
        private long revision;
        private final Map<UUID, FriendReads> friendReads = new HashMap<>();
        private long membershipSequence;
        private long lastMembershipUpdate;
        private boolean loaded;
        private volatile boolean active = true;
        private final Writes settings = new Writes();
        private final Writes channels = new Writes();
        private volatile GroupSelection selection;

        // Reserve the next position before starting I/O. Never run callbacks under the queue lock.
        private final class Writes {
            private CompletableFuture<?> tail = CompletableFuture.completedFuture(null);

            <T> CompletionStage<T> submit(Supplier<CompletionStage<T>> write) {
                var start = new CompletableFuture<Void>();
                var result = start.thenCompose(ignored -> active ? write.get() : PlayerStateService.<T>notReady());
                CompletableFuture<?> previous;
                synchronized (this) {
                    previous = tail;
                    tail = result;
                }
                previous.whenComplete((ignored, failure) -> start.complete(null));
                return result.copy();
            }
        }
    }

    private final SocialRepository repository;
    private final boolean sharedGroupMembership;
    private volatile ChannelRegistry channels;
    private volatile String defaultChannel;
    private final Map<UUID, Session> sessions = new ConcurrentHashMap<>();
    private final Map<UUID, PlayerSettings> cache = new ConcurrentHashMap<>();
    private final Map<UUID, List<GroupMembership>> groupCache = new ConcurrentHashMap<>();
    private final Map<UUID, Set<UUID>> groupMembersCache = new ConcurrentHashMap<>();
    private final Map<UUID, Map<String, Boolean>> preferences = new ConcurrentHashMap<>();
    private volatile GroupSwitch groupSwitch = (id, group, saved) -> {};
    private volatile Set<String> preferencesOff = Set.of();
    private volatile java.util.function.Consumer<UUID> sync = id -> {};
    private final Map<UUID, Set<UUID>> ignoreCache = new ConcurrentHashMap<>();
    private final AtomicLong membershipRevision = new AtomicLong();

    public PlayerStateService(SocialRepository repository, ChannelRegistry channels, String defaultChannel) {
        this(repository, channels, defaultChannel, false);
    }

    public PlayerStateService(SocialRepository repository, ChannelRegistry channels, String defaultChannel,
                              boolean sharedGroupMembership) {
        this.repository = repository;
        this.sharedGroupMembership = sharedGroupMembership;
        this.channels = channels;
        this.defaultChannel = defaultChannel;
    }

    public void activate(UUID playerId) {
        sessions.compute(playerId, (id, previous) -> {
            clearSession(id, previous);
            return new Session();
        });
    }

    private void clearSession(UUID playerId, Session session) {
        if (session != null) {
            synchronized (session) {
                session.active = false;
            }
        }
        cache.remove(playerId);
        groupCache.remove(playerId);
        ignoreCache.remove(playerId);
        preferences.remove(playerId);
    }

    @Override
    public boolean ready(UUID playerId) {
        return isLoaded(playerId);
    }

    public boolean isLoaded(UUID playerId) {
        return loadedSession(playerId) != null;
    }

    private Session loadedSession(UUID playerId) {
        Session session = sessions.get(playerId);
        if (session == null) {
            return null;
        }
        synchronized (session) {
            return session.active && session.loaded ? session : null;
        }
    }

    public CompletionStage<Void> reconfigure(ChannelRegistry channels, String defaultChannel) {
        this.channels = channels;
        this.defaultChannel = defaultChannel;
        repository.setDefaultChannel(defaultChannel);

        java.util.ArrayList<CompletableFuture<Void>> repairs = new java.util.ArrayList<>();
        sessions.forEach((playerId, session) -> {
            PlayerSettings settings = cache.get(playerId);
            if (settings == null) {
                return;
            }
            boolean staticChannel = channels.find(settings.activeChannel()).isPresent();
            GroupMembership membership = selected(playerId);
            boolean validGroupChannel = membership != null
                    && GroupChannels.id(membership.group().id()).equals(settings.activeChannel());
            if (staticChannel || validGroupChannel) {
                return;
            }
            repairs.add(repository.compareAndSetActiveChannel(
                            playerId, settings.activeChannel(), defaultChannel)
                    .thenAccept(changed -> {
                        if (changed) {
                            updateSession(session, () -> cache.computeIfPresent(playerId, (id, current) ->
                                    current.activeChannel().equals(settings.activeChannel())
                                            ? new PlayerSettings(id, defaultChannel, current.directMessagesEnabled())
                                            : current));
                        }
                    })
                    .toCompletableFuture());
        });
        return CompletableFuture.allOf(repairs.toArray(CompletableFuture[]::new));
    }

    public CompletionStage<PlayerSettings> load(UUID playerId) {
        return load(playerId, null);
    }

    public CompletionStage<PlayerSettings> load(UUID playerId, String username) {
        Session session = sessions.get(playerId);
        if (session == null) {
            return CompletableFuture.failedFuture(
                    new IllegalStateException("Player session ended before state loading began"));
        }
        long revision;
        synchronized (session) {
            revision = session.revision;
        }
        long groupRevision = membershipRevision.get();
        CompletionStage<PlayerSocialState> snapshotStage = username == null
                ? repository.loadPlayerState(playerId, defaultChannel)
                : repository.loadPlayerState(playerId, username, defaultChannel);
        return snapshotStage.thenCompose(snapshot -> repository.preferences(playerId)
                .thenCompose(values -> applyLoadedState(playerId, session, revision, groupRevision, snapshot, values)))
                .thenApply(loaded -> {
                    sync.accept(playerId);
                    return loaded;
                });
    }

    private CompletionStage<PlayerSettings> applyLoadedState(
            UUID playerId,
            Session session,
            long expectedRevision,
            long expectedGroupRevision,
            PlayerSocialState snapshot, Map<String, Boolean> values
    ) {
        PlayerSettings settings = snapshot.settings();
        boolean staticChannel = channels.find(settings.activeChannel()).isPresent();
        boolean validGroupChannel = snapshot.groupMembership()
                .map(membership -> GroupChannels.id(membership.group().id())
                        .equals(settings.activeChannel()))
                .orElse(false);
        PlayerSettings valid = staticChannel || validGroupChannel
                ? settings
                : new PlayerSettings(playerId, defaultChannel, settings.directMessagesEnabled());
        CompletionStage<Boolean> repair = valid.activeChannel().equals(settings.activeChannel())
                ? CompletableFuture.completedFuture(true)
                : repository.compareAndSetActiveChannel(
                        playerId, settings.activeChannel(), defaultChannel);
        return repair.thenApply(repaired -> {
            synchronized (session) {
                if (!session.active || session.revision != expectedRevision || !repaired) {
                    throw new IllegalStateException(
                            "Player state changed while a database load was in progress");
                }
                session.lastMembershipUpdate = ++session.membershipSequence;
                groupCache.put(playerId, snapshot.memberships());
                if (!sharedGroupMembership && membershipRevision.get() == expectedGroupRevision) {
                    snapshot.groupMembership().ifPresent(m ->
                            groupMembersCache.put(m.group().id(), snapshot.groupMembers()));
                }
                ignoreCache.put(playerId, snapshot.ignoredPlayers());
                session.friendReads.clear();
                preferences.put(playerId, values);
                cache.put(playerId, valid);
                session.loaded = true;
                return valid;
            }
        });
    }

    public void configurePreferences(Set<String> off, java.util.function.Consumer<UUID> sync) {
        preferencesOff = off;
        this.sync = sync;
        preferences.keySet().forEach(sync);
    }

    public boolean enabled(UUID id, String key) {
        boolean defaultOn = switch (key) {
            case Friendship.JOIN_ALERTS, Friendship.LEAVE_ALERTS, "textmode",
                    "fullbright", "tpconfirm", "deathcoords", "coordinates", "direction", "biome", "clock", "refill", "sitting", "durability" -> false;
            default -> !preferencesOff.contains(key);
        };
        return preferences.getOrDefault(id, Map.of()).getOrDefault(key, defaultOn);
    }

    public CompletionStage<Void> setPreference(UUID id, String key, boolean enabled) {
        return setPreferences(id, Map.of(key, enabled));
    }

    public Map<String, Boolean> preferences(UUID id) {
        return preferences.getOrDefault(id, Map.of());
    }

    public CompletionStage<Void> setAudience(UUID id, String key, RequestAudience audience) {
        return setPreferences(id, audience.flags(key));
    }

    public CompletionStage<Void> setPreferences(UUID id, Map<String, Boolean> changes) {
        var snapshot = Map.copyOf(changes);
        return queueSetting(id, session -> savePreferences(session, id, snapshot));
    }

    private CompletionStage<Void> savePreferences(Session session, UUID id, Map<String, Boolean> changes) {
        return repository.setPreferences(id, changes).thenRun(() -> {
            updateSession(session, () -> preferences.computeIfPresent(id, (unused, old) -> Friendship.merge(old, changes)));
            sync.accept(id);
        });
    }

    /** A single fresh read also covers logouts and friendships removed through another proxy. */
    public CompletionStage<Set<UUID>> presenceFriends(UUID subject) {
        return repository.preferences(subject).thenApply(Friendship.ListKind.FRIENDS::players);
    }

    public void friendChanged(UUID actor, UUID other, Friendship action) {
        applyFriendChange(actor, other, action.changes(other, true));
        applyFriendChange(other, actor, action.changes(actor, false));
    }

    private void applyFriendChange(UUID player, UUID other, Map<String, Boolean> changes) {
        Session session = loadedSession(player);
        updateSession(session, () -> {
            if (changes.containsKey(RequestAudience.friend(other))) session.friendReads.remove(other);
            preferences.computeIfPresent(player, (id, old) -> Friendship.merge(old, changes));
        });
    }

    public boolean allowsNow(UUID recipient, UUID sender, String key) {
        if (!isLoaded(recipient)) return false;
        var prefs = preferences(recipient);
        return RequestAudience.read(prefs, key).allows(prefs, sender, () -> RequestAudience.shared(
                groupCache.getOrDefault(recipient, List.of()), groupCache.getOrDefault(sender, List.of())));
    }

    /** One snapshot for the picker. A submitted request still goes through allows() for its recipient. */
    public CompletionStage<java.util.function.BiPredicate<UUID, String>> teleportFilter(UUID sender, List<UUID> candidates) {
        if (!sharedGroupMembership) {
            return CompletableFuture.completedFuture((id, key) -> enabled(id, key) && allowsNow(id, sender, key));
        }
        boolean friends = false, groups = false;
        for (UUID id : candidates) {
            var values = preferences(id);
            for (String key : List.of("visits", "summons")) {
                if (!enabled(id, key)) continue;
                var mode = RequestAudience.read(values, key);
                friends |= mode == RequestAudience.FRIENDS || mode == RequestAudience.BOTH;
                groups |= mode == RequestAudience.GROUP || mode == RequestAudience.BOTH;
            }
        }
        // Friend grants are reciprocal. Read the sender's list once instead of querying every online player.
        var contacts = friends ? repository.preferences(sender) : CompletableFuture.completedFuture(Map.<String, Boolean>of());
        var peers = groups ? repository.sharedGroupPlayers(sender) : CompletableFuture.completedFuture(Set.<UUID>of());
        return contacts.thenCombine(peers, (saved, shared) -> (id, key) -> isLoaded(id) && enabled(id, key)
                && RequestAudience.read(preferences(id), key).allows(saved, id, () -> shared.contains(id)));
    }

    /** Recheck MariaDB memberships even when no broker is broadcasting removals. */
    public CompletionStage<Boolean> allows(UUID recipient, UUID sender, String key) {
        var mode = RequestAudience.read(preferences(recipient), key);
        if (!sharedGroupMembership || mode == RequestAudience.ANYONE) {
            return CompletableFuture.completedFuture(allowsNow(recipient, sender, key));
        }
        // Another proxy can remove this friendship while the recipient stays logged in.
        Session session = loadedSession(recipient);
        if (session == null) return CompletableFuture.completedFuture(false);
        var refresh = mode == RequestAudience.GROUP ? CompletableFuture.completedFuture(false)
                : refreshFriend(session, recipient, sender);
        return refresh.thenCompose(friend -> {
            if (loadedSession(recipient) != session || RequestAudience.read(preferences(recipient), key) != mode) {
                return CompletableFuture.completedFuture(false);
            }
            if (mode == RequestAudience.FRIENDS || friend) {
                return CompletableFuture.completedFuture(friend && allowsNow(recipient, sender, key));
            }
            return memberships(recipient).thenCombine(memberships(sender), (a, b) ->
                    loadedSession(recipient) == session && RequestAudience.read(preferences(recipient), key) == mode
                            && allowsNow(recipient, sender, key));
        });
    }

    private CompletionStage<Boolean> refreshFriend(Session session, UUID recipient, UUID sender) {
        FriendReads reads;
        long read;
        synchronized (session) {
            reads = session.friendReads.computeIfAbsent(sender, unused -> new FriendReads());
            read = ++reads.started;
            reads.pending++;
        }
        String key = RequestAudience.friend(sender);
        return repository.friends(recipient, sender).whenComplete((saved, error) -> {
            synchronized (session) {
                // Even a denial matching the cache supersedes an older grant still in flight.
                if (!session.active || session.friendReads.get(sender) != reads) return;
                if (--reads.pending == 0) session.friendReads.remove(sender);
                if (error != null || read <= reads.applied) return;
                reads.applied = read;
                if (preferences(recipient).getOrDefault(key, false) != saved.booleanValue()) {
                    preferences.computeIfPresent(recipient, (id, old) -> Friendship.merge(old, Map.of(key, saved)));
                }
            }
        }).thenApply(saved -> preferences(recipient).getOrDefault(key, false));
    }

    public boolean directEnabled(UUID id) {
        var settings = cache.get(id);
        return settings != null && settings.directMessagesEnabled();
    }

    public String activeChannel(UUID playerId) {
        PlayerSettings cached = cache.get(playerId);
        if (cached == null) {
            return defaultChannel;
        }
        String active = cached.activeChannel();
        if (channels.find(active).isPresent()) {
            return active;
        }
        GroupMembership membership = selected(playerId);
        return membership != null && GroupChannels.id(membership.group().id()).equals(active)
                ? active
                : defaultChannel;
    }

    public String activeDisplayName(UUID playerId) {
        String active = activeChannel(playerId);
        Optional<UUID> groupId = GroupChannels.groupId(active);
        if (groupId.isPresent()) {
            GroupMembership membership = selected(playerId);
            if (membership != null && membership.group().id().equals(groupId.get())) {
                return membership.group().name();
            }
        }
        return channels.find(active).map(channel -> channel.displayName()).orElse(active);
    }

    public Optional<Group> group(UUID playerId) {
        return Optional.ofNullable(selected(playerId)).map(GroupMembership::group);
    }

    /** Never display a revoked tag. A failed lookup can omit the decoration without blocking public chat. */
    @Override
    public CompletionStage<Optional<Group>> publicGroup(UUID playerId) {
        GroupMembership current = selected(playerId);
        if (current == null || !sharedGroupMembership) {
            return CompletableFuture.completedFuture(Optional.ofNullable(current).map(GroupMembership::group));
        }
        return memberships(playerId).thenApply(all -> all.stream()
                .filter(m -> !m.inactive() && m.group().id().equals(current.group().id()))
                .map(GroupMembership::group).findFirst());
    }

    public boolean isGroupMember(UUID playerId, UUID groupId) {
        return groupCache.getOrDefault(playerId, List.of()).stream().anyMatch(m -> m.group().id().equals(groupId));
    }

    private GroupMembership selected(UUID playerId) {
        return groupCache.getOrDefault(playerId, List.of()).stream().filter(m -> !m.inactive()).findFirst().orElse(null);
    }

    public List<Group> groups(UUID playerId) {
        return groupCache.getOrDefault(playerId, List.of()).stream().map(GroupMembership::group).toList();
    }

    /** /group mine also refreshes names and roles changed on another proxy. */
    public CompletionStage<List<GroupMembership>> memberships(UUID playerId) {
        Session session = loadedSession(playerId);
        if (session == null) {
            return notReady();
        }
        if (!sharedGroupMembership) {
            return CompletableFuture.completedFuture(groupCache.getOrDefault(playerId, List.of()));
        }
        long read;
        synchronized (session) {
            read = ++session.membershipSequence;
        }
        return repository.memberships(playerId).thenApply(all -> {
            synchronized (session) {
                if (!session.active) return List.of();
                // A slower lookup must not restore a revoked membership or return its old tag to chat.
                if (read > session.lastMembershipUpdate) {
                    session.lastMembershipUpdate = read;
                    groupCache.put(playerId, List.copyOf(all));
                }
                return groupCache.getOrDefault(playerId, List.of());
            }
        });
    }

    public CompletionStage<Integer> pendingInvitations(UUID playerId) {
        return repository.invitations(playerId, java.time.Instant.now()).thenApply(List::size);
    }

    public void updateGroup(GroupChange change, GroupAction action, UUID actor, UUID target) {
        updateGroup(change, member -> action.roleAfter(member.memberId(), actor, target, member.role()));
    }

    public void updateGroup(GroupChange change, java.util.function.Function<GroupMembership, GroupRole> role) {
        membershipRevision.incrementAndGet();
        for (UUID player : change.affectedMembers()) {
            updateMemberships(loadedSession(player), () -> groupCache.computeIfPresent(player,
                    (id, all) -> all.stream().map(member -> {
                        if (!member.group().id().equals(change.group().id())) return member;
                        return new GroupMembership(change.group(), player, role.apply(member), member.inactive());
                    }).toList()));
        }
    }

    public boolean isIgnoring(UUID ownerId, UUID ignoredId) {
        return ignoreCache.getOrDefault(ownerId, Set.of()).contains(ignoredId);
    }

    public CompletionStage<Boolean> toggleIgnoring(UUID ownerId, UUID ignoredId) {
        return queueSetting(ownerId, session -> saveIgnoring(session, ownerId, ignoredId, !isIgnoring(ownerId, ignoredId)));
    }

    public CompletionStage<Boolean> setIgnoring(UUID ownerId, UUID ignoredId, boolean ignored) {
        return queueSetting(ownerId, session -> saveIgnoring(session, ownerId, ignoredId, ignored));
    }

    private CompletionStage<Boolean> saveIgnoring(Session session, UUID ownerId, UUID ignoredId, boolean ignored) {
        return repository.setIgnoring(ownerId, ignoredId, ignored).thenApply(nothing -> {
            updateSession(session, () -> ignoreCache.compute(ownerId, (id, current) -> {
                java.util.HashSet<UUID> updated = new java.util.HashSet<>(
                        current == null ? Set.of() : current);
                if (ignored) {
                    updated.add(ignoredId);
                } else {
                    updated.remove(ignoredId);
                }
                return Set.copyOf(updated);
            }));
            return ignored;
        });
    }

    private static void updateMemberships(Session session, Runnable update) {
        updateSession(session, () -> {
            session.lastMembershipUpdate = ++session.membershipSequence;
            update.run();
        });
    }

    public void setGroupMembership(UUID playerId, Group group, GroupRole role) {
        Session session = loadedSession(playerId);
        if (session == null) {
            return;
        }
        membershipRevision.incrementAndGet();
        updateMemberships(session, () -> {
            List<GroupMembership> all = new java.util.ArrayList<>(groupCache.getOrDefault(playerId, List.of()));
            all.removeIf(m -> m.group().id().equals(group.id()));
            all.add(new GroupMembership(group, playerId, role, all.stream().anyMatch(m -> !m.inactive())));
            groupCache.put(playerId, List.copyOf(all));
        });
        // A join by a player without the full roster must not seed a partial recipient list.
        groupMembersCache.remove(group.id());
    }

    public CompletionStage<Void> clearGroupMembership(UUID playerId, UUID groupId) {
        membershipRevision.incrementAndGet();
        updateMemberships(sessions.get(playerId), () -> {
            PlayerSettings previous = cache.get(playerId);
            groupCache.computeIfPresent(playerId,
                    (id, all) -> all.stream().filter(m -> !m.group().id().equals(groupId)).toList());
            if (previous != null && GroupChannels.id(groupId).equals(previous.activeChannel())) {
                cache.put(playerId, new PlayerSettings(
                        playerId, defaultChannel, previous.directMessagesEnabled()));
            }
        });
        groupMembersCache.computeIfPresent(groupId, (id, current) -> {
            java.util.HashSet<UUID> updated = new java.util.HashSet<>(current);
            updated.remove(playerId);
            return updated.isEmpty() ? null : Set.copyOf(updated);
        });
        return CompletableFuture.completedFuture(null);
    }

    public CompletionStage<Void> setActiveChannel(UUID playerId, String channelId) {
        Session session = loadedSession(playerId);
        if (session == null) {
            return notReady();
        }
        if (channels.find(channelId).isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Unknown channel " + channelId));
        }
        return session.channels.submit(() -> repository.setActiveChannel(playerId, channelId).thenRun(() ->
                updateCachedChannel(session, playerId, channelId)));
    }

    public void onGroupSwitch(GroupSwitch listener) {
        groupSwitch = listener;
    }

    public CompletionStage<Void> setActiveGroup(UUID playerId, Group group) {
        return selectGroup(playerId, group, true);
    }

    public CompletionStage<Void> selectGroup(UUID playerId, Group group, boolean changeChannel) {
        Session session = loadedSession(playerId);
        if (session == null) {
            return notReady();
        }
        if (!isGroupMember(playerId, group.id())) {
            return CompletableFuture.failedFuture(new IllegalArgumentException("Player is not in that group"));
        }
        // Bind voice to the latest explicit choice immediately, even when the player switches back
        // before the preceding save has updated the selected membership.
        var previous = session.selection;
        boolean switchingBack = previous != null && !previous.saved().toCompletableFuture().isDone()
                && !previous.target().equals(group.id());
        boolean selected = group(playerId).filter(current -> current.id().equals(group.id())).isPresent();
        var saved = session.channels.submit(() -> repository.selectGroup(playerId, group.id(), changeChannel)
                .thenRun(() -> selectCachedGroup(session, playerId, group.id(), changeChannel)));
        session.selection = new GroupSelection(group.id(), saved);
        if (!changeChannel && enabled(playerId, GroupVoice.AUTO_JOIN) && (!selected || switchingBack)) {
            // If the first switch failed, selecting the original group again is a no-op for voice.
            groupSwitch.selecting(playerId, group, selected ? previous.saved().thenCompose(v -> saved) : saved);
        }
        return saved;
    }

    private void selectCachedGroup(Session session, UUID playerId, UUID groupId, boolean changeChannel) {
        updateMemberships(session, () -> {
            if (!isGroupMember(playerId, groupId)) return;
            groupCache.computeIfPresent(playerId, (id, all) -> all.stream()
                    .map(m -> new GroupMembership(m.group(), id, m.role(), !m.group().id().equals(groupId)))
                    .toList());
            cache.computeIfPresent(playerId, (id, previous) ->
                    changeChannel || GroupChannels.groupId(previous.activeChannel()).isPresent()
                            ? new PlayerSettings(id, GroupChannels.id(groupId), previous.directMessagesEnabled())
                            : previous);
        });
    }

    private void updateCachedChannel(Session session, UUID playerId, String channelId) {
        updateSession(session, () -> cache.computeIfPresent(playerId,
                (id, previous) -> new PlayerSettings(id, channelId, previous.directMessagesEnabled())));
    }

    public CompletionStage<Boolean> toggleDirectMessages(UUID playerId) {
        return directMessages(playerId, null);
    }

    public CompletionStage<Boolean> directMessages(UUID playerId, Boolean requested) {
        return queueSetting(playerId, session -> directMessages(playerId, session, requested));
    }

    public CompletionStage<Boolean> fullbright(UUID id, Boolean requested) {
        return queueSetting(id, session -> {
            boolean on = requested == null ? !enabled(id, "fullbright") : requested;
            return savePreferences(session, id, Map.of("fullbright", on)).thenApply(ignored -> on);
        });
    }

    // Read the previous value only after earlier writes for this login have settled.
    private <T> CompletionStage<T> queueSetting(UUID playerId,
            java.util.function.Function<Session, CompletionStage<T>> change) {
        Session session = loadedSession(playerId);
        return session == null ? notReady() : session.settings.submit(() -> change.apply(session));
    }

    private CompletionStage<Boolean> directMessages(UUID playerId, Session session, Boolean requested) {
        PlayerSettings cached;
        synchronized (session) {
            if (!session.active) {
                return notReady();
            }
            cached = cache.get(playerId);
        }
        boolean enabled = requested == null ? !cached.directMessagesEnabled() : requested;
        return repository.setDirectMessagesEnabled(playerId, enabled).thenApply(ignored -> {
            updateSession(session, () -> cache.computeIfPresent(playerId,
                    (id, latest) -> new PlayerSettings(id, latest.activeChannel(), enabled)));
            return enabled;
        });
    }

    @Override
    public CompletionStage<DirectState> directState(
            UUID recipientId,
            UUID senderId,
            String requestedDefaultChannel
    ) {
        Session recipientSession = sessions.get(recipientId);
        if (recipientSession != null) {
            if (!isLoaded(recipientId)) return notReady();
            // Linked Discord senders can be offline. Their groups are absent from the online cache.
            var mode = RequestAudience.read(preferences(recipientId), "dmtoggle");
            var audience = (mode == RequestAudience.GROUP || mode == RequestAudience.BOTH) && !sessions.containsKey(senderId)
                    ? RequestAudience.accepts(repository, recipientId, senderId, "dmtoggle")
                    : allows(recipientId, senderId, "dmtoggle");
            return audience.thenCompose(allowed -> {
                synchronized (recipientSession) {
                    if (!recipientSession.active) return notReady();
                    var direct = new DirectState(cache.get(recipientId), isIgnoring(recipientId, senderId));
                    return CompletableFuture.completedFuture(direct.withAudience(allowed
                            && RequestAudience.read(preferences(recipientId), "dmtoggle") == mode));
                }
            });
        }
        return repository.settings(recipientId, defaultChannel)
                .thenCombine(repository.isIgnoring(recipientId, senderId), DirectState::new)
                .thenCombine(RequestAudience.accepts(repository, recipientId, senderId, "dmtoggle"), DirectState::withAudience);
    }

    @Override
    public CompletionStage<Optional<GroupState>> groupState(UUID playerId) {
        GroupMembership membership = selected(playerId);
        if (membership == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return groupState(playerId, membership.group().id());
    }

    @Override
    public CompletionStage<Optional<GroupState>> groupState(UUID playerId, UUID groupId) {
        Session session = loadedSession(playerId);
        Group group = groups(playerId).stream().filter(g -> g.id().equals(groupId)).findFirst().orElse(null);
        if (group == null || session == null) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        if (!sharedGroupMembership) {
            Set<UUID> members = groupMembersCache.get(groupId);
            if (members != null) {
                return CompletableFuture.completedFuture(Optional.of(new GroupState(group, members)));
            }
        }
        long revision = membershipRevision.get();
        CompletionStage<Optional<Group>> current = sharedGroupMembership
                ? memberships(playerId).thenApply(all -> all.stream().map(GroupMembership::group)
                        .filter(g -> g.id().equals(groupId)).findFirst())
                : CompletableFuture.completedFuture(Optional.of(group));
        return current.thenCompose(stored -> {
            if (stored.isEmpty()) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
            return repository.groupMembers(groupId).thenApply(members -> {
                if (!members.contains(playerId) || loadedSession(playerId) != session || !isGroupMember(playerId, groupId)) {
                    return Optional.empty();
                }
                if (!sharedGroupMembership && membershipRevision.get() == revision) {
                    groupMembersCache.put(groupId, members);
                }
                return Optional.of(new GroupState(stored.get(), members));
            });
        });
    }

    public void remove(UUID playerId) {
        sessions.computeIfPresent(playerId, (id, session) -> {
            clearSession(id, session);
            return null;
        });
    }

    private static void updateSession(Session session, Runnable update) {
        if (session == null) {
            return;
        }
        synchronized (session) {
            if (!session.active) {
                return;
            }
            session.revision++;
            update.run();
        }
    }

    private static <T> CompletionStage<T> notReady() {
        return CompletableFuture.failedFuture(
                new IllegalStateException("Player social state is not loaded"));
    }
}
