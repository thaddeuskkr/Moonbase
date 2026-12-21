package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupChange;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.function.Function;

/** One voice authority per standalone server or proxy. Chat selection never implies consent to join. */
public final class GroupVoice implements AutoCloseable {
    public static final String AUTO_JOIN = "voiceautojoin";

    interface Channels {
        void create(UUID group);
        void delete(UUID group);
        boolean connected(UUID player);
        Dashboard join(UUID player, UUID group, Action action);
        boolean leave(UUID player, UUID group);
        void revoke(UUID player, UUID group);
        Map<UUID, Boolean> participants(UUID group);
        Map<UUID, Set<UUID>> occupied();
        void close();
    }

    private sealed interface Pending {
        UUID group();
    }

    private record Selecting(UUID group) implements Pending {}
    private record Waiting(UUID group, Action action, BooleanSupplier eligible, Consumer<Runnable> dispatch,
                           Dashboard.Output out) implements Pending {}

    enum Action {
        JOIN, LIST, LOGIN, SWITCH;

        boolean automatic() { return this == LOGIN || this == SWITCH; }
    }

    private record Request(UUID group, Action action, BooleanSupplier active, BooleanSupplier hidden,
                           Function<UUID, String> visibleName, Dashboard.Output out) implements Pending {}

    private final SocialRepository repository;
    private final Consumer<String> log;
    private final Map<UUID, Pending> pending = new ConcurrentHashMap<>();
    // Looking at the roster while voice connects must not cancel an automatic join.
    private final Map<UUID, Request> listings = new HashMap<>();
    private Channels channels;
    private Runnable unload = () -> {};
    private boolean closed;

    GroupVoice(SocialRepository repository, Consumer<String> log) {
        this.repository = repository;
        this.log = log;
    }

    public static GroupVoice start(SocialRepository repository, Consumer<String> log) {
        GroupVoice voice = new GroupVoice(repository, log);
        try {
            Class.forName("su.plo.voice.groups.api.GroupsApi", false, GroupVoice.class.getClassLoader());
            voice.unload = PlasmoGroups.load(voice);
        } catch (ClassNotFoundException absent) {
            // The Groups add-on is optional.
        } catch (RuntimeException | LinkageError error) {
            voice.failure(error);
        }
        return voice;
    }

    synchronized void ready(Channels provider) {
        if (closed) return;
        channels = provider;
        repository.listGroups(true).whenComplete((groups, error) -> {
            if (error != null) failure(error);
            else groups.forEach(group -> create(group.id()));
        });
    }

    public synchronized boolean available() {
        return channels != null;
    }

    public synchronized void controls(Dashboard.Output out) {
        if (channels != null) Dashboard.VOICE_CONTROLS.send(out);
    }

    public synchronized void create(UUID group) {
        if (channels == null) return;
        try {
            channels.create(group);
        } catch (RuntimeException | LinkageError error) {
            failure(error);
        }
    }

    public synchronized void execute(UUID player, Group selected, String[] args, BooleanSupplier active,
                                     BooleanSupplier hidden, Function<UUID, String> visibleName, Dashboard.Output out) {
        boolean leave = args.length == 2 && args[1].equalsIgnoreCase("leave");
        boolean list = args.length == 2 && args[1].equalsIgnoreCase("list");
        if (args.length != 1 && !leave && !list) {
            Dashboard.VOICE_USAGE.send(out);
        } else if (channels == null) {
            Dashboard.VOICE_UNAVAILABLE.send(out);
        } else if (leave) {
            (disconnect(player) ? Dashboard.VOICE_LEFT : Dashboard.VOICE_NONE).send(out);
        } else if (selected == null) {
            Dashboard.VOICE_SELECT.send(out);
        } else {
            request(player, new Request(selected.id(), list ? Action.LIST : Action.JOIN, active, hidden, visibleName, out));
        }
    }

    synchronized void join(UUID player, UUID group, SettingsPanel.Controls controls, Dashboard.Output out) {
        if (channels == null) {
            Dashboard.VOICE_UNAVAILABLE.send(out);
            return;
        }
        request(player, new Request(group, Action.JOIN, () -> controls.canOpen("groups") && controls.available("group"),
                () -> controls.enabled("vanish"), controls::onlineName, out));
    }

    public synchronized void login(UUID player, Group selected, BooleanSupplier eligible, Consumer<Runnable> dispatch,
                                   Dashboard.Output out) {
        if (selected != null) awaitVoice(player, new Waiting(selected.id(), Action.LOGIN, eligible, dispatch, out));
    }

    /** A manual leave or newer selection can supersede the switch even while its save is in flight. */
    public synchronized void switchGroup(UUID player, Group target, CompletionStage<Void> saved,
                                         BooleanSupplier eligible, Consumer<Runnable> dispatch, Dashboard.Output out) {
        if (channels == null) return;
        Selecting selection = new Selecting(target.id());
        pending.put(player, selection);
        saved.whenComplete((ignored, error) -> {
            synchronized (this) {
                if (pending.get(player) != selection) return;
                pending.remove(player);
                if (error == null) awaitVoice(player, new Waiting(target.id(), Action.SWITCH, eligible, dispatch, out));
            }
        });
    }

    private void awaitVoice(UUID player, Waiting waiting) {
        if (channels == null || !waiting.eligible().getAsBoolean()) return;
        pending.put(player, waiting);
        try {
            if (channels.connected(player)) connected(player);
        } catch (RuntimeException | LinkageError error) {
            pending.remove(player, waiting);
            failure(error);
        }
    }

    // Plasmo calls from its network thread. Only the authority may check permissions or start the storage read.
    void connected(UUID player) {
        if (pending.get(player) instanceof Waiting waiting) {
            waiting.dispatch().accept(() -> startAutomatic(player, waiting));
        }
    }

    private synchronized void startAutomatic(UUID player, Waiting waiting) {
        if (pending.get(player) != waiting) return;
        pending.remove(player);
        if (waiting.eligible().getAsBoolean()) {
            request(player, new Request(waiting.group(), waiting.action(), waiting.eligible(), () -> false, null, waiting.out()));
        }
    }

    private void request(UUID player, Request request) {
        // Bind the request before storage I/O. A later leave, removal or disconnect cancels a slow read.
        if (request.action() == Action.LIST) listings.put(player, request);
        else pending.put(player, request);
        repository.memberships(player).thenApply(memberships -> memberships.stream()
                .filter(m -> !request.action().automatic() || !m.inactive())
                .map(m -> m.group()).filter(group -> group.id().equals(request.group())).findFirst().orElse(null))
                .whenComplete((group, error) -> authorized(player, request, group, error));
    }

    private synchronized void authorized(UUID player, Request request, Group group, Throwable error) {
        var requests = request.action() == Action.LIST ? listings : pending;
        if (requests.get(player) != request) return;
        requests.remove(player);
        if (!request.active().getAsBoolean() || channels == null) return;
        Dashboard.Output out = request.out();
        try {
            if (error != null) {
                failure(error);
                if (!request.action().automatic()) Dashboard.VOICE_FAILED.send(out);
            } else if (group == null) {
                if (!request.action().automatic()) Dashboard.VOICE_SELECT.send(out);
            } else if (request.action() == Action.LIST) {
                list(group, request.visibleName(), out);
            } else if (request.hidden().getAsBoolean()) {
                Dashboard.VOICE_HIDDEN.send(out);
            } else {
                Dashboard result = channels.join(player, group.id(), request.action());
                if (!request.action().automatic() || result == Dashboard.VOICE_JOINED) {
                    result.send(out, Map.of("group", group.name()));
                }
            }
        } catch (RuntimeException | LinkageError unavailable) {
            failure(unavailable);
            if (!request.action().automatic()) Dashboard.VOICE_FAILED.send(out);
        }
    }

    private void list(Group group, Function<UUID, String> visibleName, Dashboard.Output out) {
        List<String> talking = new ArrayList<>();
        List<String> listening = new ArrayList<>();
        channels.participants(group.id()).forEach((id, speaking) -> {
            String name = visibleName.apply(id);
            if (name != null) (speaking ? talking : listening).add(name);
        });
        Dashboard.VOICE_LIST.send(out, Map.of("group", group.name(), "speaking", names(talking),
                "listening", names(listening)));
    }

    private static String names(List<String> names) {
        names.sort(String.CASE_INSENSITIVE_ORDER);
        return names.isEmpty() ? "—" : String.join(", ", names);
    }

    public synchronized boolean disconnect(UUID player) {
        pending.remove(player);
        listings.remove(player);
        try {
            return channels != null && channels.leave(player, null);
        } catch (RuntimeException | LinkageError error) {
            failure(error);
            return false;
        }
    }

    public synchronized void changed(GroupAction action, GroupChange change) {
        UUID group = change.group().id();
        if (change.deleted()) {
            pending.values().removeIf(request -> request.group().equals(group));
            listings.values().removeIf(request -> request.group().equals(group));
            try {
                if (channels != null) channels.delete(group);
            } catch (RuntimeException | LinkageError error) {
                failure(error);
            }
        } else if (action == GroupAction.LEAVE || action == GroupAction.KICK || action == GroupAction.BAN) {
            change.affectedMembers().forEach(player -> remove(player, group, action == GroupAction.LEAVE));
        }
    }

    private synchronized void remove(UUID player, UUID group, boolean voluntary) {
        pending.computeIfPresent(player, (id, request) -> request.group().equals(group) ? null : request);
        listings.computeIfPresent(player, (id, request) -> request.group().equals(group) ? null : request);
        if (channels == null) return;
        try {
            if (voluntary) channels.leave(player, group);
            else channels.revoke(player, group);
        } catch (RuntimeException | LinkageError error) {
            failure(error);
        }
    }

    /** Changes committed on another proxy don't pass through our command handler. */
    public synchronized void refresh() {
        if (channels == null) return;
        channels.occupied().forEach((group, players) -> repository.groupMembers(group).whenComplete((members, error) -> {
            if (error != null) failure(error);
            for (UUID player : players) {
                if (error != null || !members.contains(player)) remove(player, group, false);
            }
        }));
    }

    private void failure(Throwable error) {
        log.accept("Moonbase group voice unavailable (" + error.getClass().getSimpleName() + ").");
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        pending.clear();
        listings.clear();
        try {
            if (channels != null) channels.close();
            unload.run();
        } catch (RuntimeException | LinkageError error) {
            failure(error);
        } finally {
            channels = null;
        }
    }
}
