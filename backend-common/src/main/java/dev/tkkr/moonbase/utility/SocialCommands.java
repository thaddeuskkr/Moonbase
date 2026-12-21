package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.Friendship.ListKind;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static dev.tkkr.moonbase.utility.SettingsChat.action;
import static dev.tkkr.moonbase.utility.SettingsChat.line;

/** Chat links bind UUIDs. A typed name must match exactly one entry in the caller's current list. */
record SocialCommands(UUID actor, SocialRepository repository, SettingsPanel.Controls controls, Dashboard.Output out) {
    private static final String ROOT = "/moonbase settings ";
    private static final String FRIENDS = "/friends ";
    private static final String INVITE = ROOT + "invite";
    private static final String TELEPORT = ROOT + "teleport";
    private static final Comparator<String> NAMES = String.CASE_INSENSITIVE_ORDER;

    CompletionStage<Void> open(String[] args) {
        return switch (args[0]) {
            case "invite" -> invite(args);
            case "teleport" -> teleport(args);
            default -> unavailable();
        };
    }

    private static ListKind listKind(String verb) {
        return switch (verb) {
            case "list", "online", "view", "remove", "trust", "untrust" -> ListKind.FRIENDS;
            case "requests", "received", "accept", "decline" -> ListKind.RECEIVED;
            case "sent", "cancel" -> ListKind.SENT;
            case "previous", "forget" -> ListKind.PREVIOUS;
            default -> null;
        };
    }

    CompletionStage<List<String>> friendTargets(String verb) {
        if (!controls.available("friends")) return CompletableFuture.completedFuture(List.of());
        if (verb.equals("add") || verb.equals("request")) {
            return repository.friendRequestTargets(actor, controls.onlinePlayers()).thenApply(ids ->
                    controls.available("friends") ? visible(ids).stream().map(PlayerPicker.Entry::name).toList() : List.of());
        }
        ListKind kind = listKind(verb);
        if (kind == null) return CompletableFuture.completedFuture(List.of());
        return repository.preferences(actor).thenCompose(prefs -> {
            var ids = kind.players(prefs);
            return repository.playerNames(ids).thenApply(names -> {
                if (!controls.available("friends")) return List.of();
                var entries = PlayerPicker.stored(ids, names).stream();
                if (verb.equals("trust") || verb.equals("untrust")) {
                    if (!controls.canOpen("teleport") || !controls.available("tpauto")) return List.of();
                    var trusted = controls.trusted();
                    entries = entries.filter(e -> trusted.contains(e.id()) == verb.equals("untrust"));
                }
                return entries.map(PlayerPicker.Entry::name).sorted(NAMES).toList();
            });
        });
    }

    CompletionStage<Void> friends(String[] args) {
        if (!controls.available("friends")) return unavailable();
        String verb = args.length == 0 ? "list" : args[0].toLowerCase(Locale.ROOT);
        if (verb.equals("help") && args.length == 1) {
            line(out, FRIENDS + "list | online | available | requests | sent | previous [page]");
            line(out, FRIENDS + "add | accept | decline | cancel | view | remove | forget <player>");
            if (controls.canOpen("teleport") && controls.available("tpauto"))
                line(out, FRIENDS + "trust | untrust <player> · Auto-accept visits");
            action(out, FRIENDS + "list", "Friends");
            return done();
        }
        if (verb.equals("available") || verb.equals("request") || verb.equals("add")) {
            boolean send = !verb.equals("available") && args.length == 2;
            if (args.length > 2 || !send && args.length == 2 && !DialogActions.pageNumber(args[1])) return unavailable();
            return repository.friendRequestTargets(actor, controls.onlinePlayers()).thenCompose(ids -> {
                if (!controls.available("friends")) return unavailable();
                var players = visible(ids);
                if (!send) {
                    String request = FRIENDS + "add ";
                    line(out, request + "<player>");
                    picker(players, FRIENDS + "available", request, args.length == 2 ? args[1] : "1");
                    back();
                    return done();
                }
                UUID target = PlayerPicker.resolve(players, args[1]);
                return target == null ? unavailable() : change(target, Friendship.REQUEST);
            });
        }
        ListKind kind = listKind(verb);
        if (kind == null) return unavailable();
        boolean list = List.of("list", "online", "requests", "received", "sent", "previous").contains(verb);
        if (list ? args.length > 2 || args.length == 2 && !DialogActions.pageNumber(args[1])
                : args.length != 2 && !(verb.equals("remove") && args.length == 3 && args[2].equals("confirm"))) {
            return info(FRIENDS + verb + (list ? " [page]" : " <player>"));
        }
        return repository.preferences(actor).thenCompose(prefs -> {
            Set<UUID> ids = kind.players(prefs);
            return repository.playerNames(ids).thenCompose(names -> {
                if (!controls.available("friends")) return unavailable();
                var entries = PlayerPicker.stored(ids, names);
                if (list) {
                    contacts(kind, prefs, entries, verb, args.length == 2 ? args[1] : "1");
                    return done();
                }
                UUID other = PlayerPicker.resolve(entries, args[1]);
                if (other == null) return unavailable();
                String name = names.getOrDefault(other, other.toString());
                if (verb.equals("view")) return view(other, name);
                if (verb.equals("remove") && args.length == 2) {
                    action(out, FRIENDS + "remove " + other + " confirm", "Remove " + name + " and clear mutual auto-accept?");
                    return info(FRIENDS + "remove " + name + " confirm");
                }
                if (verb.equals("trust") || verb.equals("untrust")) {
                    boolean allow = verb.equals("trust");
                    return new FriendActions(actor, repository, controls).trust(other, allow)
                            .thenCompose(error -> info(error == null ? "Auto-accept for " + name + " · " + (allow ? "ON" : "OFF") : error));
                }
                return change(other, Friendship.valueOf(verb.toUpperCase(Locale.ROOT)));
            });
        });
    }

    private CompletionStage<Void> change(UUID other, Friendship action) {
        return new FriendActions(actor, repository, controls).change(other, action).thenCompose(this::info);
    }

    private void contacts(ListKind kind, Map<String, Boolean> prefs, List<PlayerPicker.Entry> entries,
                          String verb, String number) {
        String command = FRIENDS + verb;
        var online = new java.util.HashSet<UUID>();
        if (kind == ListKind.FRIENDS) {
            for (var player : entries) if (controls.onlineName(player.id()) != null) online.add(player.id());
            line(out, "Friends · " + online.size() + " online · " + entries.size() + " total");
            Dashboard.FRIENDS.send(out, Map.of("incoming", Integer.toString(ListKind.RECEIVED.count(prefs)),
                    "outgoing", Integer.toString(ListKind.SENT.count(prefs))));
            if (ListKind.PREVIOUS.count(prefs) > 0) action(out, FRIENDS + "previous", "Previous contacts");
        } else {
            line(out, command + " · " + entries.size());
        }
        var sorted = entries.stream().filter(e -> !verb.equals("online") || online.contains(e.id()))
                .sorted(Comparator.comparing((PlayerPicker.Entry e) -> !online.contains(e.id()))
                        .thenComparing(PlayerPicker.Entry::name, NAMES)).toList();
        var page = ChatPage.of(sorted, number);
        for (var player : page.entries()) {
            String name = player.name();
            UUID id = player.id();
            switch (kind) {
                case FRIENDS -> action(out, FRIENDS + "view " + id, name + (online.contains(id) ? " · Online" : " · Offline"));
                case RECEIVED -> {
                    action(out, FRIENDS + "accept " + id, "Accept " + name);
                    action(out, FRIENDS + "decline " + id, "Decline " + name);
                }
                case SENT -> action(out, FRIENDS + "cancel " + id, "Cancel request to " + name);
                case PREVIOUS -> {
                    if (controls.requestTargetName(id) != null) action(out, FRIENDS + "request " + id, "Request " + name);
                    SettingsChat.suggest(out, FRIENDS + "forget " + id, "Forget " + name);
                }
            }
        }
        page.controls(out, command);
        if (!verb.equals("list")) back();
    }

    private void back() {
        action(out, "/friends", "All friends");
    }

    private CompletionStage<Void> view(UUID id, String name) {
        boolean online = controls.onlineName(id) != null;
        line(out, name + (online ? " · Online" : " · Offline"));
        if (controls.canOpen("chat") && controls.available(online ? "message" : "mail") && (!online || controls.available("msg"))) {
            String command = (online ? "/msg " : "/mail send ") + name + " ";
            SettingsChat.suggest(out, command, command + "<message>");
        }
        if (controls.canOpen("stats") && controls.available("profile")) action(out, "/profile " + name, "/profile " + name);
        if (controls.canOpen("teleport")) {
            if (controls.available("tpauto")) {
                String verb = controls.trusted().contains(id) ? "untrust " : "trust ";
                action(out, FRIENDS + verb + id, FRIENDS + verb + name);
            }
            if (online && controls.available("tpa")) action(out, "/tpa " + name, "/tpa " + name);
            if (online && controls.available("tpahere")) action(out, "/tpahere " + name, "/tpahere " + name);
        }
        if (online && controls.canOpen("groups") && controls.available("group")) action(out, INVITE, "Invite to group · " + INVITE);
        action(out, FRIENDS + "remove " + id, "Remove friend · " + FRIENDS + "remove " + name);
        back();
        return !online && controls.available("seen") ? controls.lastSeen(id).thenCompose(this::info) : done();
    }

    CompletionStage<List<String>> inviteTargets(String name) {
        return repository.memberships(actor).thenCompose(all -> {
            var group = findGroup(all.stream().map(GroupMembership::group).toList(), name);
            if (group == null) return CompletableFuture.completedFuture(List.of());
            return repository.groupInviteTargets(group.id(), actor, controls.onlinePlayers(), controls.groups().now())
                    .thenApply(ids -> controls.canOpen("groups") && controls.available("group")
                            ? visible(ids).stream().map(PlayerPicker.Entry::name).toList() : List.of());
        });
    }

    private static Group findGroup(List<Group> groups, String name) {
        return groups.stream().filter(g -> g.name().equalsIgnoreCase(name) || g.id().toString().equals(name))
                .findFirst().orElse(null);
    }

    private CompletionStage<Void> invite(String[] args) {
        boolean send = args.length == 4 && args[2].equals("send");
        if (!controls.available("group") || !send && (args.length > 3 || args.length == 3 && !DialogActions.pageNumber(args[2]))) {
            return unavailable();
        }
        return repository.memberships(actor).thenCompose(all -> {
            if (!controls.canOpen("groups") || !controls.available("group")) return unavailable();
            var groups = all.stream().map(GroupMembership::group).sorted(Comparator.comparing(Group::normalizedName)).toList();
            if (args.length == 1) {
                if (groups.isEmpty()) return info("Join a group or create your own with /group.");
                for (var group : groups) action(out, INVITE + " " + group.id(), INVITE + " " + group.name());
                return done();
            }
            var group = findGroup(groups, args[1]);
            if (group == null) return unavailable();
            return repository.groupInviteTargets(group.id(), actor, controls.onlinePlayers(), controls.groups().now()).thenCompose(ids -> {
                if (!controls.canOpen("groups") || !controls.available("group")) return unavailable();
                var players = visible(ids);
                if (!send) {
                    line(out, INVITE + " " + group.name() + " send <player>");
                    String command = INVITE + " " + group.id();
                    picker(players, command, command + " send ", args.length == 3 ? args[2] : "1");
                    return done();
                }
                UUID target = PlayerPicker.resolve(players, args[3]);
                if (target == null) return unavailable();
                return new GroupDialogs(actor, repository, controls, "Groups").invite(group, target)
                        .thenCompose(v -> info("Invitation sent for " + group.name() + "."))
                        .exceptionallyCompose(error -> GroupDialogs.failure(error, this::info));
            });
        });
    }

    private CompletionStage<Void> teleport(String[] args) {
        boolean visit = controls.available("tpa"), summon = controls.available("tpahere");
        if (!visit && !summon || args.length > 2 || args.length == 2 && !DialogActions.pageNumber(args[1])) return unavailable();
        return controls.teleportTargets(null, visit, summon).thenCompose(targets -> {
            if (!controls.canOpen("teleport")) return unavailable();
            var sorted = targets.stream().sorted(Comparator.comparing(TeleportMenu.Target::name, NAMES)).toList();
            var page = ChatPage.of(sorted, args.length == 2 ? args[1] : "1");
            if (sorted.isEmpty()) return info("Nobody is available for a teleport request right now.");
            line(out, "Teleport · /tpa to visit · /tpahere to summon");
            for (var target : page.entries()) {
                if (target.visit() && controls.available("tpa")) action(out, "/tpa " + target.name(), "/tpa " + target.name());
                if (target.summon() && controls.available("tpahere")) action(out, "/tpahere " + target.name(), "/tpahere " + target.name());
            }
            page.controls(out, TELEPORT);
            return done();
        });
    }

    private List<PlayerPicker.Entry> visible(Set<UUID> ids) {
        return PlayerPicker.visible(controls, ids).sorted(Comparator.comparing(PlayerPicker.Entry::name, NAMES)).toList();
    }

    private void picker(List<PlayerPicker.Entry> players, String command, String send, String number) {
        var page = ChatPage.of(players, number);
        if (players.isEmpty()) line(out, "Nobody is available right now.");
        for (var player : page.entries()) action(out, send + player.id(), player.name());
        page.controls(out, command);
        action(out, command + " " + page.number(), "Refresh");
    }

    private CompletionStage<Void> unavailable() {
        return info(FriendActions.UNAVAILABLE);
    }

    private CompletionStage<Void> info(String text) {
        line(out, text);
        return done();
    }

    private static CompletionStage<Void> done() {
        return CompletableFuture.completedFuture(null);
    }
}
