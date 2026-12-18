package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.Friendship.ListKind;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static dev.tkkr.moonbase.utility.SettingsChat.action;
import static dev.tkkr.moonbase.utility.SettingsChat.line;

/** Chat links bind UUIDs. A typed name must match exactly one entry in the caller's current list. */
record SocialCommands(UUID actor, SocialRepository repository, SettingsPanel.Controls controls, Dashboard.Output out) {
    private static final String ROOT = "/moonbase settings ";
    private static final String FRIENDS = ROOT + "friends ";
    private static final String INVITE = ROOT + "invite";
    private static final String TELEPORT = ROOT + "teleport";
    private static final Comparator<String> NAMES = String.CASE_INSENSITIVE_ORDER;

    CompletionStage<Void> open(String[] args) {
        return switch (args[0]) {
            case "friends" -> friends(args);
            case "invite" -> invite(args);
            case "teleport" -> teleport(args);
            default -> unavailable();
        };
    }

    private CompletionStage<Void> friends(String[] args) {
        if (!controls.available("friends")) return unavailable();
        String verb = args.length == 1 ? "list" : args[1];
        if (verb.equals("available") || verb.equals("request")) {
            boolean send = verb.equals("request") && args.length == 3;
            if (args.length > 3 || !send && args.length == 3 && !DialogActions.pageNumber(args[2])) return unavailable();
            return repository.friendRequestTargets(actor, controls.onlinePlayers()).thenCompose(ids -> {
                if (!controls.available("friends")) return unavailable();
                var players = visible(ids);
                if (!send) {
                    line(out, FRIENDS + "request <player>");
                    picker(players, FRIENDS + "available", FRIENDS + "request ", args.length == 3 ? args[2] : "1");
                    return done();
                }
                UUID target = PlayerPicker.resolve(players, args[2]);
                return target == null ? unavailable() : change(target, Friendship.REQUEST);
            });
        }
        ListKind kind = switch (verb) {
            case "list", "view", "remove", "trust", "untrust" -> ListKind.FRIENDS;
            case "received", "accept", "decline" -> ListKind.RECEIVED;
            case "sent", "cancel" -> ListKind.SENT;
            case "previous", "forget" -> ListKind.PREVIOUS;
            default -> null;
        };
        if (kind == null) return unavailable();
        boolean list = List.of("list", "received", "sent", "previous").contains(verb);
        if (list ? args.length > 3 || args.length == 3 && !DialogActions.pageNumber(args[2])
                : args.length != 3 && !(verb.equals("remove") && args.length == 4 && args[3].equals("confirm"))) {
            return info(FRIENDS + verb + (list ? " [page]" : " <player>"));
        }
        return repository.preferences(actor).thenCompose(prefs -> {
            Set<UUID> ids = kind.players(prefs);
            return repository.playerNames(ids).thenCompose(names -> {
                if (!controls.available("friends")) return unavailable();
                var entries = PlayerPicker.stored(ids, names);
                if (list) {
                    contacts(kind, entries, FRIENDS + verb, args.length == 3 ? args[2] : "1");
                    return done();
                }
                UUID other = PlayerPicker.resolve(entries, args[2]);
                if (other == null) return unavailable();
                String name = names.getOrDefault(other, other.toString());
                if (verb.equals("view")) return view(other, name);
                if (verb.equals("remove") && args.length == 3) {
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

    private void contacts(ListKind kind, List<PlayerPicker.Entry> entries, String command, String number) {
        var online = new java.util.HashSet<UUID>();
        if (kind == ListKind.FRIENDS) {
            for (var player : entries) if (controls.onlineName(player.id()) != null) online.add(player.id());
            line(out, "Friends · " + online.size() + " online · " + entries.size() + " total");
            line(out, FRIENDS + "view <player>");
            for (String list : List.of("available", "received", "sent", "previous"))
                action(out, FRIENDS + list, FRIENDS + list);
        } else {
            line(out, command + " · " + entries.size());
        }
        var sorted = entries.stream().sorted(Comparator.comparing((PlayerPicker.Entry e) -> !online.contains(e.id()))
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
        return !online && controls.available("seen") ? controls.lastSeen(id).thenCompose(this::info) : done();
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
            var group = groups.stream().filter(g -> g.name().equalsIgnoreCase(args[1]) || g.id().toString().equals(args[1]))
                    .findFirst().orElse(null);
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
