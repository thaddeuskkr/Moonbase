package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.stream.Stream;

/** Both authorities validate the same explicit, idempotent button commands, including clicks from older panels. */
public final class SettingsPanel {
    public static final List<String> NOTICES = List.of("highlights", "sounds", "joins", "leaves", "deaths", "advancements");
    public static final List<String> FRIEND_SETTINGS = List.of(Friendship.REQUESTS, Friendship.REQUEST_ALERTS,
            Friendship.ACCEPT_ALERTS, Friendship.JOIN_ALERTS, Friendship.LEAVE_ALERTS);
    static final Map<String, List<String>> CYCLES = Map.of(
            "personaltime", List.of("Server", "Dawn", "Noon", "Sunset", "Midnight"),
            "personalweather", List.of("Server", "Clear", "Rain"));

    static final Map<String, List<String>> FORMS = Map.of(
            "chat", List.of("dmtoggle", "invites", GroupVoice.AUTO_JOIN, "highlights", "sounds"),
            "notices", List.of("joins", "leaves", "deaths", "advancements"),
            "friends-settings", FRIEND_SETTINGS,
            "teleport-settings", List.of("tptoggle", "visits", "summons", "tpauto", "tpconfirm"),
            "gameplay", List.of("fullbright", "autoafk", "deathcoords", "powertooltoggle", "combattimer", "coordinates", "direction", "biome", "clock", "refill", "sitting", "durability"));
    private static final List<String> PERSONAL = Stream.of("chat", "friends-settings", "teleport-settings", "gameplay")
            .flatMap(key -> FORMS.get(key).stream()).filter(key -> !NOTICES.contains(key)).toList();
    public static final List<String> DIAGNOSTICS = List.of("doctor", "network", "debug");
    private static final List<String> STAFF = List.of("socialspy", "vanish");
    static final Map<String, String> LABELS = Map.ofEntries(
            Map.entry(Friendship.REQUESTS, "Allow Friend Requests"),
            Map.entry(Friendship.REQUEST_ALERTS, "Friend Request Alerts"),
            Map.entry(Friendship.ACCEPT_ALERTS, "Friend Acceptance Alerts"),
            Map.entry(Friendship.JOIN_ALERTS, "Friend Join Alerts"),
            Map.entry(Friendship.LEAVE_ALERTS, "Friend Leave Alerts"),
            Map.entry("dmtoggle", "Private Messages"), Map.entry("invites", "Group Invitations"),
            Map.entry(GroupVoice.AUTO_JOIN, "Auto-Join Group Voice"),
            Map.entry("highlights", "Mention Highlights"), Map.entry("sounds", "Mention Sounds"),
            Map.entry("joins", "Join Messages"), Map.entry("leaves", "Leave Messages"),
            Map.entry("deaths", "Death Messages"), Map.entry("advancements", "Advancements"),
            Map.entry("tptoggle", "Allow Requests"), Map.entry("tpauto", "Auto-Accept Allowed Requests"),
            Map.entry("textmode", "Use Chat for Settings and Travel Confirmations"),
            Map.entry("fullbright", "Night Vision (Fullbright)"), Map.entry("autoafk", "Automatic AFK Detection"),
            Map.entry("combattimer", "Combat Timer"),
            Map.entry("coordinates", "Coordinates HUD"),
            Map.entry("direction", "Direction HUD"), Map.entry("biome", "Biome HUD"),
            Map.entry("clock", "Time HUD"), Map.entry("refill", "Hotbar Refill"),
            Map.entry("sitting", "Click to Sit"), Map.entry("durability", "Durability Warnings"),
            Map.entry("deathcoords", "Private Death Coordinates"), Map.entry("powertooltoggle", "Power Tools"),
            Map.entry("visits", "Teleport Requests"), Map.entry("summons", "Teleport-Here Requests"),
            Map.entry("tpconfirm", "Confirm before Teleporting"),
            Map.entry("socialspy", "Social Spy"), Map.entry("vanish", "Vanish"));

    public interface Controls {
        boolean menuPermission(String node);
        default boolean canOpen(String section) {
            return DialogSettings.permitted(section, this::menuPermission);
        }

        boolean available(String key);
        boolean enabled(String key);
        Map<String, Boolean> preferences();
        int serverAfkSeconds();
        CompletionStage<Void> setValues(Map<String, Boolean> changes);
        CompletionStage<Void> setAudience(String key, dev.tkkr.moonbase.core.service.RequestAudience audience);
        CompletionStage<Void> set(String key, boolean enabled);
        CompletionStage<Void> unblock(UUID target);
        UUID visibleVisitor(String name);
        String onlineName(UUID player);
        CompletionStage<Void> message(UUID player, String text);
        CompletionStage<Void> mail(MailCommands.Recipient recipient, String text);
        CompletionStage<String> lastSeen(UUID player);
        void teleportRequest(UUID player, boolean here);
        CompletionStage<List<TeleportMenu.Target>> teleportTargets(UUID only, boolean visit, boolean summon);
        java.util.Set<UUID> onlinePlayers();
        String requestTargetName(UUID player);
        void friendChanged(UUID player, Friendship action);
        java.util.Set<UUID> trusted();
        CompletionStage<Void> trust(UUID target, boolean allow);
        CompletionStage<Void> clearFriendTrust(UUID target);
        GroupDialogs.Actions groups();
        String channel();
        Map<String, String> channels(boolean sending);
        CompletionStage<Void> show(String json);
        CompletionStage<Void> homes(String action);
        CompletionStage<Void> profile(String name, UUID friend);
        CompletionStage<PlayerActivity.Ranking> ranking(String filter, int offset, int limit);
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

    public static void friendPresence(Dashboard.Output out, String player, boolean joined) {
        if (joined) {
            out.send("friend-join", "<green>Your friend <player> joined the game.</green>", Map.of("player", player));
        } else {
            out.send("friend-leave", "<yellow>Your friend <player> left the game.</yellow>", Map.of("player", player));
        }
    }

    public static void friendNotice(Dashboard.Output out, String player, Friendship action,
                                    java.util.function.Predicate<String> enabled) {
        if (action == Friendship.REQUEST && enabled.test(Friendship.REQUEST_ALERTS)) {
            out.send("friend-request", "<yellow><player> sent a friend request.</yellow> "
                    + ClickArguments.run("/friends requests", "[View requests]", "green"), Map.of("player", player));
        } else if (action == Friendship.ACCEPT && enabled.test(Friendship.ACCEPT_ALERTS)) {
            out.send("friend-accepted", "<green><player> accepted your friend request.</green>", Map.of("player", player));
        }
    }

    public static boolean staffAvailable(java.util.function.Predicate<String> available) {
        return STAFF.stream().anyMatch(available) || DIAGNOSTICS.stream().anyMatch(available) || available.test("alert");
    }

    public static String command(String key) {
        return switch (key) {
            case "invites", GroupVoice.AUTO_JOIN -> "group";
            case "visits", "summons", "tpconfirm" -> "tptoggle";
            case "autoafk" -> "afk";
            case "deathcoords", "coordinates" -> "getpos";
            default -> key;
        };
    }

    private SocialCommands social() {
        return new SocialCommands(id, repository, controls, out);
    }

    public CompletionStage<Void> friends(String[] args) {
        return social().friends(args);
    }

    public CompletionStage<List<String>> friendTargets(String action) {
        return social().friendTargets(action);
    }

    public static boolean offersArgument(String key, java.util.function.Predicate<String> permission,
                                         java.util.function.Predicate<String> available) {
        if (key.equals("text") || key.equals("textmode")) return permission.test(DialogSettings.PERMISSION);
        if (!DialogSettings.permitted(textSection(key), permission)) return false;
        if (FORMS.containsKey(key) || FRIEND_SETTINGS.contains(key)) return true;
        return switch (key) {
            case "notifications", "channels" -> true;
            case "groups", "invite" -> available.test("group");
            case "teleport" -> available.test("tpa") || available.test("tpahere");
            case "threshold" -> available.test("durability");
            case "timeout" -> available.test("autoafk");
            case "trusted" -> available.test("tpauto");
            case "ignored" -> available.test("ignore");
            default -> available.test(key);
        };
    }

    /** Complete only the caller's own lists, with the same access checks as the text controls. */
    public CompletionStage<List<String>> suggestions(List<String> typed) {
        var empty = CompletableFuture.completedFuture(List.<String>of());
        if (typed.isEmpty()) return empty;
        String key = typed.getFirst();
        if (!controls.canOpen(textSection(key))) return empty;
        if (key.equals("channels") && typed.size() == 1) {
            return CompletableFuture.completedFuture(List.copyOf(controls.channels(false).keySet()));
        }
        if ((key.equals("groups") || key.equals("invite")) && controls.available("group")) {
            if (typed.size() == 1) {
                return repository.memberships(id).thenApply(all ->
                        controls.canOpen(textSection(key)) && controls.available("group")
                                ? all.stream().map(m -> m.group().name()).toList() : List.of());
            }
            if (key.equals("invite") && typed.size() == 3 && typed.getLast().equals("send")) {
                return social().inviteTargets(typed.get(1));
            }
        }
        if (typed.size() != 2) return empty;
        if (key.equals("trusted") && controls.available("tpauto")) {
            var trusted = controls.trusted();
            if (typed.getLast().equals("add")) {
                return CompletableFuture.completedFuture(controls.onlinePlayers().stream()
                        .filter(other -> !other.equals(id) && !trusted.contains(other))
                        .map(controls::onlineName).filter(java.util.Objects::nonNull).toList());
            }
            if (typed.getLast().equals("remove")) return storedNames(key, "tpauto", trusted);
        }
        if (key.equals("ignored") && typed.getLast().equals("remove") && controls.available("ignore")) {
            return repository.ignoredPlayers(id).thenCompose(ids -> storedNames(key, "ignore", ids));
        }
        return empty;
    }

    private CompletionStage<List<String>> storedNames(String key, String command, java.util.Set<UUID> ids) {
        return repository.playerNames(ids).thenApply(names ->
                controls.canOpen(textSection(key)) && controls.available(command)
                        ? PlayerPicker.stored(ids, names).stream().map(PlayerPicker.Entry::name).toList() : List.of());
    }

    public CompletionStage<Void> open(boolean staff, String[] args, DialogSettings menu, String input) {
        if (!staff && !controls.menuPermission(DialogSettings.PERMISSION)) {
            if (menu.enabled() && args.length > 0 && args[0].equals("ui")) {
                return controls.show(new DialogPage(menu.title(), 1, null)
                        .line("You do not have permission to use this menu.").json());
            }
            return denied();
        }
        if (!staff && menu.enabled() && (args.length == 0 ? !textMode() : args[0].equals("ui"))) {
            return new SettingsDialogs(id, repository, controls, menu).open(args.length == 0 ? args
                    : java.util.Arrays.copyOfRange(args, 1, args.length), input);
        }
        if (!staff && args.length == 1 && args[0].equals("text")) return show(false);
        if (!staff && args.length > 0) {
            String key = args[0];
            if (key.equals("textmode")) {
                if (args.length == 1) return show(false);
                if (args.length != 2 || !valid(args[1])) return usage("textmode on|off");
                return controls.set("textmode", args[1].equals("on")).thenCompose(v -> show(false));
            }
            if (!controls.canOpen(textSection(key))) return denied();
            if (key.equals("teleport") || key.equals("invite")) {
                return social().open(args);
            }
            if (FORMS.containsKey(key) && !key.equals("notices") && args.length == 1) return show(false, key);
            if (key.equals("timeout") || key.equals("threshold") || CYCLES.containsKey(key)) {
                return gameplay(key, args);
            }
        }
        if (!staff && args.length > 0 && args[0].equals("channels")) {
            var channels = controls.channels(false);
            if (args.length == 1) return subscriptions(channels);
            if (args.length == 3 && channels.containsKey(args[1]) && valid(args[2])) {
                return controls.set("channel-" + args[1], args[2].equals("on")).thenCompose(unused -> subscriptions(channels));
            }
            return denied();
        }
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
                Group target = args.length == 3 ? groups.stream().filter(g -> g.id().toString().equals(args[1])
                        || g.name().equalsIgnoreCase(args[1])).findFirst().orElse(null) : null;
                if (target == null || !valid(args[2]) || !controls.available("group")) {
                    return denied();
                }
                return controls.set("group-" + target.id(), args[2].equals("on")).thenRun(() -> groups(groups));
            });
        }
        boolean notice = !staff && NOTICES.contains(key);
        if ((!notice && !(staff ? STAFF : PERSONAL).contains(key)) || !controls.available(key)) return denied();
        if (staff) {
            if (args.length != 2 || !valid(args[1])) return denied();
            return controls.set(key, args[1].equals("on")).thenCompose(v -> show(true));
        }
        boolean audience = RequestAudience.supports(key);
        if (args.length != 2 || !(valid(args[1]) || audience && RequestAudience.parse(args[1]) != null)) {
            return usage(key + (audience ? " anyone|friends|group|both|off|on" : " on|off"));
        }
        String form = switch (textSection(key)) {
            case "friends" -> "friends-settings";
            case "teleport" -> "teleport-settings";
            default -> textSection(key);
        };
        boolean enabled = audience && !key.equals("invites") && controls.enabled(key);
        return save(id, repository, controls, key, args[1], enabled)
                .thenCompose(unused -> notice ? notifications() : show(false, form));
    }

    private boolean textMode() {
        return controls.preferences().getOrDefault("textmode", false);
    }

    private CompletionStage<Void> usage(String suffix) {
        SettingsChat.suggest(out, "/moonbase settings " + suffix.split(" ")[0] + " ", "/moonbase settings " + suffix);
        return CompletableFuture.completedFuture(null);
    }

    private CompletionStage<Void> gameplay(String key, String[] args) {
        boolean timeout = key.equals("timeout");
        var choices = CYCLES.get(key);
        String permission = choices != null ? key : timeout ? "autoafk" : "durability";
        if (!controls.available(permission)) return denied();
        int max = choices != null ? choices.size() - 1 : timeout ? 60 : 50;
        String value = args.length == 2 ? args[1] : "";
        int selected = -1;
        if (value.equals("reset")) selected = 0;
        else if (choices != null) {
            for (int i = 0; i < choices.size(); i++) if (choices.get(i).equalsIgnoreCase(value)) selected = i;
        } else if (value.matches("[1-9][0-9]?") && Integer.parseInt(value) <= max) {
            selected = Integer.parseInt(value);
        }
        if (selected < 0) return usage(key + " " + (choices == null ? "1–" + max + "|reset"
                : String.join("|", choices).toLowerCase(java.util.Locale.ROOT)));
        return controls.setValues(Gameplay.flags(key, selected, max)).thenCompose(v -> show(false, "gameplay"));
    }

    static CompletionStage<Void> save(UUID id, SocialRepository repository, Controls controls, String name, String value, boolean enabled) {
        boolean on = !value.equals("off");
        // Install the audience before enabling the master flag. A filter-only change needs one write.
        if (on && !value.equals("on") && RequestAudience.supports(name)) {
            var filter = controls.setAudience(name, RequestAudience.parse(value));
            if (enabled) return filter;
            return filter.thenCompose(unused -> set(id, repository, controls, name, true));
        }
        return set(id, repository, controls, name, on);
    }

    private static CompletionStage<Void> set(UUID id, SocialRepository repository, Controls controls, String name, boolean on) {
        if (!controls.available(name)) return CompletableFuture.failedFuture(new IllegalStateException("Unavailable control"));
        return name.equals("invites") ? repository.setInvitesEnabled(id, on) : controls.set(name, on);
    }

    // The text panel's "groups" command manages incoming chat, not group membership.
    private static String textSection(String key) {
        if (FRIEND_SETTINGS.contains(key) || key.equals("friends-settings")) return "friends";
        return switch (key) {
            case "invite" -> "groups";
            case "teleport", "teleport-settings", "tptoggle", "tpauto", "visits", "summons", "tpconfirm", "trusted" -> "teleport";
            case "gameplay", "timeout", "threshold", "personaltime", "personalweather", "fullbright", "autoafk", "deathcoords", "powertooltoggle", "combattimer", "coordinates", "direction", "biome", "clock", "refill", "sitting", "durability" -> "gameplay";
            default -> "chat";
        };
    }

    private CompletionStage<Void> subscriptions(Map<String, String> channels) {
        title("Subscribed Channels");
        channels.forEach((key, name) -> toggle(name, "settings channels " + key, controls.enabled("channel-" + key)));
        back();
        return CompletableFuture.completedFuture(null);
    }

    private CompletionStage<Void> notifications() {
        title("Notifications");
        for (String key : NOTICES) {
            if (controls.available(key)) {
                toggle(LABELS.get(key) + " (" + key + ")", "settings " + key, controls.enabled(key));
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
        return show(staff, "");
    }

    private CompletionStage<Void> show(boolean staff, String section) {
        boolean all = section.isEmpty();
        var keys = staff ? STAFF : all ? PERSONAL : FORMS.get(section);
        return (keys.contains("invites") ? repository.invitesEnabled(id) : CompletableFuture.completedFuture(false)).thenAccept(invites -> {
            title(staff ? "Staff" : all ? "Settings" : DialogSettings.DEFAULTS.label(section));
            var prefs = controls.preferences();
            if (!staff && all) {
                for (String form : List.of("chat", "friends-settings", "teleport-settings", "gameplay")) {
                    if (!controls.canOpen(textSection(form))) continue;
                    SettingsChat.action(out, "/moonbase settings " + form, DialogSettings.DEFAULTS.label(form) + " · /moonbase settings " + form);
                }
                toggle(LABELS.get("textmode") + " (textmode)", "settings textmode", textMode());
                SettingsChat.line(out, "Use /moonbase settings followed by the option in parentheses and its value.");
            }
            for (String key : keys) {
                if ((!staff && !controls.canOpen(textSection(key))) || !controls.available(key)) continue;
                boolean on = key.equals("invites") ? invites : controls.enabled(key);
                if (RequestAudience.supports(key)) {
                    var audience = on ? RequestAudience.read(prefs, key) : RequestAudience.OFF;
                    SettingsChat.action(out, "/moonbase settings " + key + " " + audience.next().id,
                            LABELS.get(key) + " · " + audience.label + "  (" + key + ")");
                } else {
                    toggle(staff ? LABELS.get(key) : LABELS.get(key) + " (" + key + ")", (staff ? "staff " : "settings ") + key, on);
                }
                if (key.equals("autoafk")) {
                    int minutes = Gameplay.value(prefs, "timeout", 60);
                    range("timeout", "AFK Timeout", minutes == 0 ? "Server (" + ActivityCommands.format(controls.serverAfkSeconds() * 1000L) + ")" : minutes + " min", 60);
                } else if (key.equals("durability")) {
                    range("threshold", "Durability Threshold", Gameplay.warning(prefs) + "%", 50);
                }
            }
            if (!staff && (all || section.equals("gameplay")) && controls.canOpen("gameplay")) {
                for (String key : List.of("personaltime", "personalweather")) {
                    if (!controls.available(key)) continue;
                    var choices = CYCLES.get(key);
                    int current = Gameplay.value(prefs, key, choices.size() - 1);
                    var next = choices.get((current + 1) % choices.size()).toLowerCase(java.util.Locale.ROOT);
                    SettingsChat.action(out, "/moonbase settings " + key + " " + next,
                            (key.equals("personaltime") ? "Personal Time" : "Personal Weather") + " · " + choices.get(current) + "  (" + key + ")");
                }
            }
            shortcuts(staff, section);
            if (!all) back();
            else footer(staff ? "staff" : "settings text");
        });
    }

    private void shortcuts(boolean staff, String section) {
        boolean all = section.isEmpty();
        if (staff) {
            if (controls.available("alert")) {
                out.send("settings-alerts", ClickArguments.run("/alert", "[Alerts]", "green"), Map.of());
            }
            if (controls.available("doctor")) {
                out.send("settings-doctor", ClickArguments.run("/moonbase doctor", "[Diagnostics]", "green"), Map.of());
            }
            if (controls.available("network")) {
                out.send("settings-network", ClickArguments.run("/moonbase network", "[Network]", "green"), Map.of());
            }
            if (controls.available("debug")) {
                out.send("settings-debug", ClickArguments.suggest("/moonbase debug ", "[Inspect player]", "yellow"), Map.of());
            }
        } else if ((all || section.equals("chat")) && controls.canOpen("chat")) {
            out.send("settings-notifications", ClickArguments.run("/moonbase settings notifications",
                    "[Notifications]", "green"), Map.of());
            if (!controls.channels(false).isEmpty()) {
                out.send("settings-channels", ClickArguments.run("/moonbase settings channels", "[Subscribed channels]", "green"), Map.of());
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
        if (!staff) {
            if ((all || section.equals("teleport-settings")) && controls.canOpen("teleport")) {
                if (controls.available("tpa") || controls.available("tpahere"))
                    SettingsChat.action(out, "/moonbase settings teleport", "Teleport · /moonbase settings teleport");
                if (controls.available("tpauto"))
                    SettingsChat.action(out, "/moonbase settings trusted", "Auto-accept list · /moonbase settings trusted");
            }
            if (all && controls.canOpen("groups") && controls.available("group")) {
                SettingsChat.action(out, "/group", "Groups · /group");
                SettingsChat.action(out, "/moonbase settings invite", "Invite players · /moonbase settings invite");
            }
            if (all && controls.canOpen("homes") && controls.available("homes"))
                SettingsChat.action(out, "/homes", "Homes · /homes");
            if (all && controls.canOpen("stats") && controls.available("profile"))
                SettingsChat.action(out, "/profile", "Player Stats · /profile");
            if (all && controls.canOpen("leaders") && controls.available("playtimetop"))
                SettingsChat.action(out, "/playtimetop", "Leaderboards · /playtimetop");
        }
    }

    private void range(String key, String label, String value, int max) {
        String command = "/moonbase settings " + key + " ";
        SettingsChat.suggest(out, command, label + " · " + value + "  (" + key + " 1–" + max + "|reset)");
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
            if (!add) return remove(ids, args[2], true);
            UUID target = controls.visibleVisitor(args[2]);
            if (target == null || target.equals(id)) {
                out.send("settings-trusted-missing", "<red>Choose another online player by full name or refresh the list.</red>", Map.of());
                return CompletableFuture.completedFuture(null);
            }
            if (ids.size() >= TeleportPreferences.MAX_TRUSTED && !ids.contains(target)) {
                out.send("settings-trusted-full", "<red>Turn off auto-accept for another player first.</red>", Map.of());
                return CompletableFuture.completedFuture(null);
            }
            return controls.trust(target, true).thenCompose(unused -> trusted(new String[]{"trusted"}));
        }
        if (args.length > 2) {
            return denied();
        }
        boolean everyone = controls.enabled("tpauto");
        return repository.playerNames(ids).thenAccept(names -> {
            title("Auto-Accept Teleport Requests · " + ids.size());
            if (everyone) {
                out.send("settings-trusted-everyone", "<yellow>You currently auto-accept everyone.</yellow> "
                        + ClickArguments.run("/moonbase settings tpauto off", "[Turn off]", "green"), Map.of());
            }
            out.send("settings-trusted-help", "<gray>Auto-accept only lets these players teleport to you.</gray> "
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

    private CompletionStage<Void> remove(java.util.Set<UUID> ids, String value, boolean trusted) {
        return repository.playerNames(ids).thenCompose(names -> {
            UUID target = PlayerPicker.resolve(PlayerPicker.stored(ids, names), value);
            if (target == null || !controls.canOpen(trusted ? "teleport" : "chat")
                    || !controls.available(trusted ? "tpauto" : "ignore")) return denied();
            return trusted ? controls.trust(target, false).thenCompose(v -> trusted(new String[]{"trusted"}))
                    : controls.unblock(target).thenCompose(v -> ignored(new String[]{"ignored"}));
        });
    }

    private CompletionStage<Void> ignored(String[] args) {
        return repository.ignoredPlayers(id).thenCompose(ids -> {
            if (args.length == 3 && args[1].equals("remove")) {
                return remove(ids, args[2], false);
            }
            return repository.playerNames(ids).thenAccept(names -> {
                title("Ignored Players · " + ids.size());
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
        out.send("settings-back", ClickArguments.run("/moonbase settings text", "[Back to settings]", "green"), Map.of());
    }

    private void title(String title) {
        out.send("settings-title", "<gold>━━ <title> ━━</gold>", Map.of("title", title));
    }

    private void footer(String panel) {
        out.send("settings-footer", ClickArguments.run("/moonbase", "[Back]", "green") + " "
                + ClickArguments.run("/moonbase <panel>", "[Refresh]", "green"), Map.of("panel", panel));
    }
}
