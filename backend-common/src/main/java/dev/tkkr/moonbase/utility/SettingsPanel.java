package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

/** Both authorities validate the same explicit, idempotent button commands, including clicks from older panels. */
public final class SettingsPanel {
    public static final List<String> NOTICES = List.of("highlights", "sounds", "joins", "leaves", "deaths", "advancements");
    private static final List<String> PERSONAL = List.of("dmtoggle", "invites", "tptoggle", "tpauto", "fullbright");
    public static final List<String> DIAGNOSTICS = List.of("doctor", "network", "debug");
    private static final List<String> STAFF = List.of("socialspy", "vanish");
    private static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry("dmtoggle", "Private messages"), Map.entry("invites", "Group invitations"),
            Map.entry("highlights", "Mention highlights"), Map.entry("sounds", "Mention sounds"),
            Map.entry("joins", "Join messages"), Map.entry("leaves", "Leave messages"),
            Map.entry("deaths", "Death messages"), Map.entry("advancements", "Advancements"),
            Map.entry("tptoggle", "Teleport requests"), Map.entry("tpauto", "Auto-accept everyone"),
            Map.entry("fullbright", "Fullbright"),
            Map.entry("socialspy", "Social spy"), Map.entry("vanish", "Vanish"));

    public interface Controls {
        boolean available(String key);
        boolean enabled(String key);
        CompletionStage<Void> set(String key, boolean enabled);
        CompletionStage<Void> unblock(UUID target);
        UUID visibleVisitor(String name);
        java.util.Set<UUID> trusted();
        CompletionStage<Void> trust(UUID target, boolean allow);
        String channel();
    }

    private final UUID id;
    private final SocialRepository repository;
    private final Controls controls;
    private final Dashboard.Output out;

    public SettingsPanel(UUID id, SocialRepository repository, Controls controls, Dashboard.Output out) {
        this.id = id;
        this.repository = repository;
        this.controls = controls;
        this.out = out;
    }

    public static boolean staffAvailable(java.util.function.Predicate<String> available) {
        return STAFF.stream().anyMatch(available) || DIAGNOSTICS.stream().anyMatch(available);
    }

    public CompletionStage<Void> open(boolean staff, String[] args) {
        if (staff && !staffAvailable(controls::available)) {
            return denied();
        }
        if (args.length == 0) {
            return show(staff);
        }
        String key = args[0];
        if (!staff && key.equals("notifications") && args.length == 1) {
            return notifications();
        }
        if (!staff && key.equals("trusted") && controls.available("tpauto")) {
            return trusted(args);
        }
        if (!staff && key.equals("ignored") && controls.available("ignore")) {
            return ignored(args);
        }
        if (!staff && key.equals("groups") && controls.available("group")) {
            return repository.memberships(id).thenCompose(all -> {
                List<Group> groups = all.stream().map(m -> m.group()).sorted(Comparator.comparing(Group::normalizedName)).toList();
                if (args.length == 1) {
                    groups(groups);
                    return CompletableFuture.completedFuture(null);
                }
                if (args.length != 3 || !valid(args[2]) || groups.stream().noneMatch(g -> g.id().toString().equals(args[1]))) {
                    return denied();
                }
                return controls.set("group-" + args[1], args[2].equals("on")).thenRun(() -> groups(groups));
            });
        }
        boolean notice = !staff && NOTICES.contains(key);
        if (args.length != 2 || !valid(args[1]) || (!notice && !(staff ? STAFF : PERSONAL).contains(key))
                || !controls.available(key)) {
            return denied();
        }
        boolean enabled = args[1].equals("on");
        var change = key.equals("invites") ? repository.setInvitesEnabled(id, enabled) : controls.set(key, enabled);
        return change.thenCompose(unused -> notice ? notifications() : show(staff));
    }

    private CompletionStage<Void> notifications() {
        title("Notifications");
        for (String key : NOTICES) {
            if (controls.available(key)) {
                toggle(LABELS.get(key), "settings " + key, controls.enabled(key));
            }
        }
        back();
        return CompletableFuture.completedFuture(null);
    }

    private static boolean valid(String value) {
        return value.equals("on") || value.equals("off");
    }

    private CompletionStage<Void> denied() {
        out.send("no-permission", "<red>You do not have permission to do that.</red>", Map.of());
        return CompletableFuture.completedFuture(null);
    }

    private CompletionStage<Void> show(boolean staff) {
        return (staff ? CompletableFuture.completedFuture(false) : repository.invitesEnabled(id)).thenAccept(invites -> {
            title(staff ? "Staff" : "Settings");
            for (String key : staff ? STAFF : PERSONAL) {
                if (controls.available(key)) {
                    toggle(LABELS.get(key), (staff ? "staff " : "settings ") + key,
                            key.equals("invites") ? invites : controls.enabled(key));
                }
            }
            if (staff) {
                if (controls.available("doctor")) {
                    out.send("settings-doctor", ClickArguments.run("/moonbase doctor", "[Diagnostics]", "green"), Map.of());
                }
                if (controls.available("network")) {
                    out.send("settings-network", ClickArguments.run("/moonbase network", "[Network]", "green"), Map.of());
                }
                if (controls.available("debug")) {
                    out.send("settings-debug", ClickArguments.suggest("/moonbase debug ", "[Inspect player]", "yellow"), Map.of());
                }
            } else {
                out.send("settings-notifications", ClickArguments.run("/moonbase settings notifications",
                        "[Notifications]", "green"), Map.of());
                if (controls.available("tpauto")) {
                    out.send("settings-trusted", ClickArguments.run("/moonbase settings trusted",
                            "[Trusted visitors]", "green"), Map.of());
                }
                if (controls.available("channel")) {
                    out.send("settings-channel", "<gray>Channel</gray> " + ClickArguments.run("/channel", "[<channel>]", "green"),
                            Map.of("channel", controls.channel()));
                }
                if (controls.available("ignore")) {
                    out.send("settings-ignored", ClickArguments.run("/moonbase settings ignored", "[Ignored players]", "green"), Map.of());
                }
                if (controls.available("group")) {
                    out.send("settings-groups", ClickArguments.run("/moonbase settings groups", "[Group chat]", "green"), Map.of());
                }
            }
            footer(staff ? "staff" : "settings");
        });
    }

    private void toggle(String label, String action, boolean on) {
        out.send(on ? "settings-on" : "settings-off", "<gray><label></gray> " + (on
                ? ClickArguments.run("<command>", "[ON]", "green")
                : ClickArguments.run("<command>", "[OFF]", "red")),
                Map.of("label", label, "command", "/moonbase " + action + (on ? " off" : " on")));
    }

    private void groups(List<Group> groups) {
        title("Group chat · " + groups.size());
        for (Group group : groups) {
            toggle(group.name(), "settings groups " + group.id(), controls.enabled("group-" + group.id()));
        }
        back();
    }

    private CompletionStage<Void> trusted(String[] args) {
        var ids = controls.trusted();
        if (args.length == 3) {
            boolean add = args[1].equals("add");
            if (!add && !args[1].equals("remove")) {
                return denied();
            }
            UUID target = add ? controls.visibleVisitor(args[2])
                    : ids.stream().filter(uuid -> uuid.toString().equals(args[2])).findFirst().orElse(null);
            if (target == null || target.equals(id)) {
                out.send("settings-trusted-missing", "<red>Choose another online player by full name or refresh the list.</red>", Map.of());
                return CompletableFuture.completedFuture(null);
            }
            if (add && ids.size() >= TeleportPreferences.MAX_TRUSTED && !ids.contains(target)) {
                out.send("settings-trusted-full", "<red>Remove a visitor before adding another.</red>", Map.of());
                return CompletableFuture.completedFuture(null);
            }
            return controls.trust(target, add).thenCompose(unused -> trusted(new String[]{"trusted"}));
        }
        if (args.length > 2) {
            return denied();
        }
        boolean everyone = controls.enabled("tpauto");
        return repository.playerNames(ids).thenAccept(names -> {
            title("Trusted visitors · " + ids.size());
            if (everyone) {
                out.send("settings-trusted-everyone", "<yellow>You currently auto-accept everyone.</yellow> "
                        + ClickArguments.run("/moonbase settings tpauto off", "[Turn off]", "green"), Map.of());
            }
            out.send("settings-trusted-help", "<gray>Trusted visitors can /tpa to you. They cannot summon you.</gray> "
                    + ClickArguments.suggest("/moonbase settings trusted add ", "[Add]", "green"), Map.of());
            var sorted = ids.stream().sorted(Comparator.comparing(uuid -> names.getOrDefault(uuid, uuid.toString()),
                    String.CASE_INSENSITIVE_ORDER)).toList();
            var page = ChatPage.of(sorted, args.length > 1 ? args[1] : "1");
            for (UUID target : page.entries()) {
                out.send("settings-trusted-remove", "<white><player></white> "
                        + ClickArguments.run("/moonbase settings trusted remove <id>", "[Remove]", "yellow"),
                        Map.of("player", names.getOrDefault(target, target.toString()), "id", target.toString()));
            }
            page.controls(out, "/moonbase settings trusted");
            back();
        });
    }

    private CompletionStage<Void> ignored(String[] args) {
        return repository.ignoredPlayers(id).thenCompose(ids -> {
            if (args.length == 3 && args[1].equals("remove")) {
                UUID target = ids.stream().filter(uuid -> uuid.toString().equals(args[2])).findFirst().orElse(null);
                return target == null ? denied() : controls.unblock(target).thenCompose(unused -> ignored(new String[]{"ignored"}));
            }
            return repository.playerNames(ids).thenAccept(names -> {
                title("Ignored players · " + ids.size());
                var sorted = ids.stream().sorted(Comparator.comparing(uuid -> names.getOrDefault(uuid, uuid.toString()),
                        String.CASE_INSENSITIVE_ORDER)).toList();
                var page = ChatPage.of(sorted, args.length > 1 ? args[1] : "1");
                for (UUID target : page.entries()) {
                    out.send("settings-unblock", "<white><player></white> "
                            + ClickArguments.run("/moonbase settings ignored remove <id>", "[Unblock]", "green"),
                            Map.of("player", names.getOrDefault(target, target.toString()), "id", target.toString()));
                }
                page.controls(out, "/moonbase settings ignored");
                back();
            });
        });
    }

    private void back() {
        out.send("settings-back", ClickArguments.run("/moonbase settings", "[Back to settings]", "green"), Map.of());
    }

    private void title(String title) {
        out.send("settings-title", "<gold>━━ <title> ━━</gold>", Map.of("title", title));
    }

    private void footer(String panel) {
        out.send("settings-footer", ClickArguments.run("/moonbase", "[Back]", "green") + " "
                + ClickArguments.run("/moonbase <panel>", "[Refresh]", "green"), Map.of("panel", panel));
    }
}
