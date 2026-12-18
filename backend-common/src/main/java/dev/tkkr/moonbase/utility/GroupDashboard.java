package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Locale;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

public final class GroupDashboard {
    private GroupDashboard() {
    }

    /** Membership, invitation and ban records are independent of online status. */
    public static CompletionStage<List<String>> targets(SocialRepository repository, UUID actor,
                                                         GroupAction action, Instant now) {
        return repository.groupForMember(actor).thenCompose(selected -> {
            if (selected.isEmpty() || !action.permitted(selected.get().role())) {
                return CompletableFuture.completedFuture(List.of());
            }
            UUID group = selected.get().group().id();
            CompletionStage<Set<UUID>> targets = switch (action) {
                case REVOKE -> repository.groupInvitees(group, now);
                case UNBAN -> repository.bannedPlayers(group);
                case KICK, PROMOTE, DEMOTE, TRANSFER -> repository.groupRoles(group).thenApply(roles -> {
                    Set<UUID> eligible = new HashSet<>();
                    roles.forEach((id, role) -> {
                        if (!actor.equals(id) && action.eligible(selected.get().role(), role)) eligible.add(id);
                    });
                    return eligible;
                });
                default -> CompletableFuture.completedFuture(Set.of());
            };
            return targets.thenCompose(repository::playerNames).thenApply(names -> names.values().stream()
                    .sorted(String.CASE_INSENSITIVE_ORDER).toList());
        });
    }

    private static Map<String, String> details(GroupMembership selected) {
        return Map.of("group", selected.group().name(), "access", selected.group().visibility().description(),
                "role", selected.role().name().toLowerCase(Locale.ROOT));
    }

    public static void overview(Dashboard.Output out, String selected) {
        Dashboard.GROUPS.send(out);
        if (selected != null) {
            out.send("group-home-open", ClickArguments.run("/group homes", "[Group homes]", "green"), Map.of());
            Dashboard.SELECTED.send(out, Map.of("group", selected));
        }
    }

    public static void bans(Dashboard.Output out, java.util.List<String> names, String[] args) {
        var page = ChatPage.of(names, args.length > 1 ? args[1] : "1");
        for (String name : page.entries()) {
            Dashboard.UNBAN.send(out, Map.of("player", name));
        }
        page.controls(out, "/group bans");
        Dashboard.BACK.send(out);
    }

    public static void appearance(Dashboard.Output out, dev.tkkr.moonbase.core.model.Group group) {
        out.send("group-appearance", "<gray>Group style</gray> <badge>", Map.of("label", group.label(),
                "colour", group.colour()));
    }

    public static void appearanceUsage(Dashboard.Output out) {
        out.send("group-style-usage", "<yellow>Use /group tag [1–6 letters, digits or underscores] or /group colour [colour]. Use off to clear.</yellow>", Map.of());
    }

    private static void settings(Dashboard.Output out, GroupMembership selected) {
        appearance(out, selected.group());
        Dashboard.ACCESS.send(out, details(selected));
        Dashboard.PREFERENCES.send(out);
        if (selected.role() == GroupRole.OWNER) {
            out.send("group-style-edit", ClickArguments.suggest("/group tag ", "[Tag]", "yellow")
                    + " " + ClickArguments.suggest("/group colour ", "[Colour]", "yellow"), Map.of());
            Dashboard.PRIVACY.send(out);
            if (selected.group().passwordProtected()) {
                Dashboard.LISTING.send(out);
            }
            Dashboard.OWNER.send(out, details(selected));
            Dashboard.TRANSFER.send(out);
        } else {
            Dashboard.LEAVE.send(out);
        }
        Dashboard.BACK.send(out);
    }

    public static CompletionStage<Void> open(Dashboard.Output out, SocialRepository storage,
            UUID viewer, String[] args, Instant now) {
        return storage.groupForMember(viewer).thenCompose(current -> {
            if (current.isEmpty()) {
                overview(out, null);
                return CompletableFuture.completedFuture(null);
            }
            GroupMembership selected = current.get();
            if (args[0].equalsIgnoreCase("settings")) {
                settings(out, selected);
                return CompletableFuture.completedFuture(null);
            }
            UUID group = selected.group().id();
            return storage.groupRoles(group).thenCombine(storage.groupInvitees(group, now), Roster::new)
                    .thenCompose(roster -> {
                        Set<UUID> ids = new HashSet<>(roster.roles().keySet());
                        ids.addAll(roster.invited());
                        return storage.playerNames(ids).thenAccept(names -> roster.show(out, selected, ids, names,
                                args.length > 1 ? args[1] : "1"));
                    });
        });
    }

    private record Roster(Map<UUID, GroupRole> roles, Set<UUID> invited) {
        void show(Dashboard.Output out, GroupMembership selected, Set<UUID> ids, Map<UUID, String> names, String requested) {
            GroupRole viewer = roles.get(selected.memberId());
            if (viewer == null) {
                overview(out, null);
                return;
            }
            var ordered = ids.stream().sorted(Comparator.comparingInt((UUID id) -> roles.containsKey(id)
                    ? roles.get(id).ordinal() : GroupRole.values().length)
                    .thenComparing(id -> names.getOrDefault(id, id.toString()), String.CASE_INSENSITIVE_ORDER)).toList();
            var page = ChatPage.of(ordered, requested);
            Dashboard.MEMBERS.send(out, Map.of("group", selected.group().name(),
                    "count", Integer.toString(roles.size()), "pending", Integer.toString(invited.size())));
            for (UUID id : page.entries()) {
                GroupRole role = roles.get(id);
                Dashboard row = names.containsKey(id) ? controls(viewer, role) : Dashboard.MEMBER;
                row.send(out, Map.of("player", names.getOrDefault(id, id.toString()),
                        "role", role == null ? "invited" : role.name().toLowerCase(Locale.ROOT)));
            }
            page.controls(out, "/group members");
            Dashboard.BACK.send(out);
        }

        private static Dashboard controls(GroupRole viewer, GroupRole target) {
            if (viewer == GroupRole.MEMBER || target == GroupRole.OWNER) {
                return Dashboard.MEMBER;
            }
            if (target == null) {
                return Dashboard.REVOKE;
            }
            if (viewer == GroupRole.MANAGER) {
                return target == GroupRole.MEMBER ? Dashboard.KICK : Dashboard.MEMBER;
            }
            return target == GroupRole.MANAGER ? Dashboard.DEMOTE : Dashboard.PROMOTE;
        }
    }
}
