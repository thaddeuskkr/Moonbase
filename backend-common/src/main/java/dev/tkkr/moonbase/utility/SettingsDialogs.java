package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.service.SocialRepository;

import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static dev.tkkr.moonbase.utility.DialogIcon.head;
import static dev.tkkr.moonbase.utility.DialogIcon.item;
import static dev.tkkr.moonbase.utility.DialogPage.UI;

/** Treat submissions as untrusted, including older open forms. */
final class SettingsDialogs {
    // Back from a native page stays in the menu even when the typed command opens chat.
    static final String ROOT = "settings ui";
    private final UUID id;
    private final SocialRepository repository;
    private final SettingsPanel.Controls controls;
    private final DialogSettings menu;

    SettingsDialogs(UUID id, SocialRepository repository, SettingsPanel.Controls controls, DialogSettings menu) {
        this.id = id;
        this.repository = repository;
        this.controls = controls;
        this.menu = menu;
    }

    private static String section(String key) {
        return switch (key) {
            case "channels", "sending", "ignored", "notices" -> "chat";
            case "teleport-settings" -> "teleport";
            case "friends-settings" -> "friends";
            default -> key;
        };
    }

    private boolean available(String key) {
        if (key.equals("settings")) return menu.submenus().stream().anyMatch(this::available);
        if (!controls.canOpen(section(key))) return false;
        return switch (key) {
            case "stats" -> controls.available("profile");
            case "leaders" -> controls.available("playtimetop");
            case "groups" -> controls.available("group");
            case "friends" -> controls.available("friends");
            case "teleport" -> controls.available("tpa") || controls.available("tpahere");
            case "ignored" -> controls.available("ignore");
            case "channels" -> controls.available("group") || !controls.channels(false).isEmpty();
            case "sending" -> controls.available("channel") && !controls.channels(true).isEmpty();
            case "gameplay" -> SettingsPanel.FORMS.get(key).stream().anyMatch(controls::available)
                    || controls.available("personaltime") || controls.available("personalweather");
            case "homes", "chat" -> true;
            default -> SettingsPanel.FORMS.getOrDefault(key, List.of()).stream().anyMatch(controls::available);
        };
    }

    CompletionStage<Void> open(String[] args, String input) {
        // The pause menu has its own Friends shortcut. The settings command only offers friend preferences.
        if (args.length == 0) return show(DialogPage.hub(menu, key -> !key.equals("friends") && available(key)));
        String key = args[0];
        if (key.equals("settings")) {
            if (args.length != 1) return unavailable();
            var page = new DialogPage("Settings", 1, ROOT);
            var entries = menu.submenus().stream().filter(this::available).toList();
            if (entries.isEmpty()) page.line("No settings are available.");
            for (String entry : entries) {
                String hint = switch (entry) {
                    case "friends-settings" -> "Choose whether to receive friend requests and alerts.";
                    case "teleport-settings" -> "Manage incoming requests, automatic acceptance and confirmations.";
                    default -> DialogSettings.SECTIONS.get(entry);
                };
                page.action(DialogIcon.section(section(entry)), menu.label(entry), hint, UI + entry);
            }
            return show(page);
        }
        if (menu.label(section(key)) == null) return unavailable();
        if (!controls.canOpen(section(key))) {
            return show(new DialogPage(menu.title(), 1, ROOT).line("You do not have permission to use this section."));
        }
        if (!available(key)) return unavailable();
        String[] tail = Arrays.copyOfRange(args, 1, args.length);
        return switch (key) {
            case "gameplay" -> gameplay(tail);
            case "homes" -> controls.homes(String.join(" ", tail));
            case "stats" -> tail.length <= 1 && (tail.length == 0 || tail[0].matches("[a-zA-Z0-9_.-]{1,32}"))
                    ? controls.profile(tail.length == 0 ? "" : tail[0], null) : unavailable();
            case "leaders" -> leaders(tail);
            case "teleport" -> new TeleportMenu(controls, menu.label(key)).open(tail);
            case "channels" -> channels(tail);
            case "sending" -> {
                boolean fromChat = tail.length > 0 && tail[0].equals("chat");
                var channels = controls.channels(true);
                var page = new DialogPage("Send Messages to", 1, fromChat ? UI + "chat" : ROOT)
                        .line("Current channel  ·  " + controls.channel());
                int offset = fromChat ? 1 : 0;
                if (tail.length > offset + 1 || tail.length > offset && !DialogActions.pageNumber(tail[offset])) yield unavailable();
                var slice = ChatPage.of(List.copyOf(channels.keySet()), tail.length == offset ? "1" : tail[offset]);
                for (String channel : slice.entries()) page.action(DialogIcon.section("chat"), channels.get(channel), "Send your chat to this channel.", "channel " + channel);
                navigate(page, fromChat ? "sending chat" : key, slice);
                yield show(page);
            }
            case "groups" -> new GroupDialogs(id, repository, controls, menu.label(key)).open(tail, input);
            case "friends" -> new FriendDialogs(id, repository, controls, menu).open(tail, input);
            case "ignored" -> ignored(tail);
            default -> form(key, tail);
        };
    }

    private static final String GAME = UI + "gameplay";

    private CompletionStage<Void> gameplay(String[] args) {
        if (args.length == 0) return form("gameplay", args);
        String key = args[0];
        var prefs = controls.preferences();
        if (SettingsPanel.CYCLES.containsKey(key)) {
            if (args.length != 2 || !controls.available(key)) return unavailable();
            int size = SettingsPanel.CYCLES.get(key).size();
            int next = (Gameplay.value(prefs, key, size - 1) + 1) % size;
            if (!args[1].equals(Integer.toString(next))) return unavailable();
            return saveValue(key, next, size - 1);
        }
        boolean afk = key.equals("timeout");
        if (!afk && !key.equals("threshold")) return form("gameplay", args);
        if (!controls.available(afk ? "autoafk" : "durability")) return unavailable();
        int max = afk ? 60 : 50;
        if (args.length == 1) {
            int seconds = controls.serverAfkSeconds();
            int initial = afk ? Gameplay.value(prefs, key, max) : Gameplay.warning(prefs);
            if (initial == 0) initial = Math.clamp(Math.round(seconds / 60f), 1, max);
            return show(new DialogPage(afk ? "AFK Timeout" : "Durability Threshold", 1, GAME)
                    .line(afk ? "Minutes of inactivity before automatic AFK. Server default is " + ActivityCommands.format(seconds * 1000L) + "."
                            : "Warn once when held or equipped gear reaches this percentage of durability remaining.")
                    .range(key, afk ? "Minutes" : "Durability Left (%)", initial, 1, max)
                    .action(afk ? "Set Timeout" : "Set Threshold",
                            afk ? "Save the selected idle time." : "Warn at this much durability left.", GAME + " " + key + " $(" + key + ")")
                    .action(afk ? "Use Server Default" : "Reset to 10%",
                            afk ? "Follow the server’s AFK timer." : "Warn at 10% durability left.", GAME + " " + key + " reset"));
        }
        if (args.length != 2) return unavailable();
        if (args[1].equals("reset")) return saveValue(key, 0, max);
        int value = DialogActions.slider(args[1], max);
        return value > 0 ? saveValue(key, value, max) : unavailable();
    }

    private CompletionStage<Void> saveValue(String key, int value, int max) {
        return controls.setValues(Gameplay.flags(key, value, max)).thenCompose(v -> form("gameplay", new String[0]));
    }

    private void timeout(DialogPage page, Map<String, Boolean> prefs) {
        int minutes = Gameplay.value(prefs, "timeout", 60);
        String duration = minutes == 0 ? "Server (" + ActivityCommands.format(controls.serverAfkSeconds() * 1000L) + ")" : minutes + " min";
        page.action(item("clock_00"), "AFK Timeout · " + duration + "…", "Choose how long before you go AFK.", GAME + " timeout");
    }

    private void gameplayOptions(DialogPage page, Map<String, Boolean> prefs) {
        if (controls.available("durability")) {
            page.action(item("iron_ingot"), "Durability Threshold · " + Gameplay.warning(prefs) + "%…",
                    "Choose when to warn about worn gear.", GAME + " threshold");
        }
        for (String key : List.of("personaltime", "personalweather")) {
            if (!controls.available(key)) continue;
            var choices = SettingsPanel.CYCLES.get(key);
            int value = Gameplay.value(prefs, key, choices.size() - 1);
            page.toggle(icon(key), key.equals("personaltime") ? "Personal Time" : "Personal Weather", choices.get(value),
                    hint(key), GAME + " " + key + " " + ((value + 1) % choices.size()));
        }
    }

    private static DialogIcon icon(String key) {
        return item(switch (key) {
            case Friendship.REQUESTS -> "totem_of_undying";
            case Friendship.REQUEST_ALERTS -> "paper";
            case Friendship.ACCEPT_ALERTS -> "emerald";
            case "dmtoggle" -> "feather";
            case "invites" -> "name_tag";
            case GroupVoice.AUTO_JOIN -> "goat_horn";
            case "highlights" -> "glow_ink_sac";
            case "sounds" -> "goat_horn";
            case "notices" -> "paper";
            case "channels" -> "oak_sign";
            case "ignored" -> "barrier";
            case "joins", Friendship.JOIN_ALERTS -> "oak_door";
            case "leaves", Friendship.LEAVE_ALERTS -> "iron_door";
            case "deaths" -> "bone";
            case "advancements" -> "golden_apple";
            case "tptoggle" -> "ender_eye";
            case "visits" -> "ender_pearl";
            case "summons" -> "chorus_fruit";
            case "tpauto" -> "blaze_powder";
            case "tpconfirm" -> "repeater";
            case "fullbright" -> "golden_carrot";
            case "autoafk" -> "clock_00";
            case "deathcoords" -> "recovery_compass_16";
            case "powertooltoggle" -> "diamond_axe";
            case "combattimer" -> "iron_sword";
            case "direction" -> "compass_16";
            case "biome" -> "wheat";
            case "clock" -> "clock_00";
            case "refill" -> "hopper";
            case "sitting" -> "saddle";
            case "coordinates" -> "map";
            case "durability" -> "iron_pickaxe";
            case "personaltime" -> "clock_32";
            case "personalweather" -> "water_bucket";
            default -> throw new IllegalArgumentException("Unknown setting " + key);
        });
    }

    private static String hint(String key) {
        return switch (key) {
            case Friendship.REQUESTS -> "Allow new requests. Existing friends and pending requests stay on your list.";
            case Friendship.REQUEST_ALERTS -> "Show a chat alert when you receive a friend request.";
            case Friendship.ACCEPT_ALERTS -> "Show a chat alert when someone accepts your request.";
            case "dmtoggle" -> "Choose who can message you privately.";
            case "invites" -> "Choose who can invite you to groups.";
            case GroupVoice.AUTO_JOIN -> "Join voice at login and when you change your default group. Changing chat channels keeps you in the same voice room.";
            case "highlights" -> "Highlight your name in chat.";
            case "sounds" -> "Play a sound when someone mentions you.";
            case "notices" -> "Choose which server events appear in chat.";
            case "channels" -> "Choose which chats you receive.";
            case "ignored" -> "See who you ignore and unblock players.";
            case Friendship.JOIN_ALERTS -> "See when friends join, even with general join messages off.";
            case Friendship.LEAVE_ALERTS -> "See when friends leave, even with general leave messages off.";
            case "joins" -> "See when players join.";
            case "leaves" -> "See when players leave.";
            case "deaths" -> "See how players died.";
            case "advancements" -> "See when players earn advancements.";
            case "tptoggle" -> "OFF blocks both types of teleport requests.";
            case "visits" -> "Choose who can ask to teleport to you.";
            case "summons" -> "Choose who can ask you to teleport to them.";
            case "tpauto" -> "Accept allowed requests automatically.";
            case "tpconfirm" -> "Ask before moving you. Never auto-accept /tpahere.";
            case "fullbright" -> "See in the dark without a potion.";
            case "autoafk" -> "Go AFK automatically when idle.";
            case "deathcoords" -> "Show your death location only to you.";
            case "powertooltoggle" -> "Enable the commands bound to your items.";
            case "combattimer" -> "Show the PvP countdown above the hotbar. Leaving during combat causes death even with this OFF.";
            case "direction" -> "Show your compass direction above the hotbar.";
            case "biome" -> "Show your current biome above the hotbar.";
            case "clock" -> "Show the world's 24-hour clock above the hotbar.";
            case "refill" -> "Move a matching stack from your inventory when you use up a hotbar stack.";
            case "sitting" -> "Right-click a lower slab or stair with both hands empty to sit. Sneak to stand.";
            case "coordinates" -> "Show your block coordinates above the hotbar.";
            case "durability" -> "Warn before your gear breaks.";
            case "personaltime" -> "Change the time of day just for you.";
            case "personalweather" -> "Change the weather just for you.";
            default -> throw new IllegalArgumentException("Unknown menu option: " + key);
        };
    }

    private CompletionStage<Void> form(String key, String[] args) {
        List<String> allowed = SettingsPanel.FORMS.get(key).stream().filter(controls::available).toList();
        if (args.length != 0 && (args.length != 2 || !allowed.contains(args[0]))) return unavailable();
        return (allowed.contains("invites") ? repository.invitesEnabled(id)
                : CompletableFuture.completedFuture(false)).thenCompose(invites -> {
            boolean notices = key.equals("notices");
            var page = new DialogPage(notices ? "Notifications" : menu.label(key), 1, notices ? UI + "chat" : UI + "settings");
            var preferences = controls.preferences();
            for (String name : allowed) {
                boolean on = name.equals("invites") ? invites : controls.enabled(name);
                String label = on ? "ON" : "OFF";
                String next = on ? "off" : "on";
                if (RequestAudience.supports(name)) {
                    var current = on ? RequestAudience.read(preferences, name) : RequestAudience.OFF;
                    label = current.label;
                    next = current.next().id;
                }
                if (args.length == 2 && name.equals(args[0])) {
                    // An old page can only request the same explicit value, never advance twice.
                    if (!next.equals(args[1]) || !controls.available(name)) return unavailable();
                    return SettingsPanel.save(id, repository, controls, name, next, on).thenCompose(unused -> form(key, new String[0]));
                }
                page.toggle(icon(name), SettingsPanel.LABELS.get(name), label, hint(name), UI + key + " " + name + " " + next);
                if (name.equals("autoafk")) timeout(page, preferences);
            }
            if (key.equals("gameplay")) gameplayOptions(page, preferences);
            if (key.equals("chat")) {
                if (available("sending")) page.action(DialogIcon.section("sending"), menu.label("sending"),
                        DialogSettings.CHANNEL_HINT, UI + "sending chat");
                for (String child : List.of("notices", "channels", "ignored")) {
                    if (available(child)) page.action(icon(child), label(child), hint(child), UI + child);
                }
            }
            return show(page);
        });
    }

    private static boolean flag(String value) {
        return value.equals("on") || value.equals("off");
    }

    private static String label(String key) {
        return switch (key) {
            case "channels" -> "Subscribed Channels";
            case "ignored" -> "Ignored Players";
            default -> "Notifications";
        };
    }

    private CompletionStage<Void> channels(String[] args) {
        Map<String, String> entries = new LinkedHashMap<>();
        controls.channels(false).forEach((channel, title) -> entries.put("channel-" + channel, title));
        if (!controls.available("group")) return subscriptions(entries, args);
        return repository.memberships(id).thenCompose(memberships -> {
            if (controls.available("group")) {
                memberships.stream().map(m -> m.group()).sorted(Comparator.comparing(g -> g.normalizedName()))
                        .forEach(g -> entries.put("group-" + g.id(), "Group · " + g.name()));
            }
            return subscriptions(entries, args);
        });
    }

    private CompletionStage<Void> subscriptions(Map<String, String> entries, String[] args) {
        if (args.length == 3 && entries.containsKey(args[1]) && flag(args[2])) {
            return controls.set(args[1], args[2].equals("on"))
                    .thenCompose(unused -> subscriptions(entries, new String[]{args[0]}));
        }
        if (args.length > 1) return unavailable();
        var page = new DialogPage(label("channels"), 1, UI + "chat").line("Choose which messages you receive.");
        var slice = ChatPage.of(List.copyOf(entries.keySet()), args.length == 0 ? "1" : args[0]);
        if (entries.isEmpty()) page.line("No subscriptions available.");
        for (String entry : slice.entries()) {
            boolean on = controls.enabled(entry);
            page.toggle(DialogIcon.section(entry.startsWith("group-") ? "groups" : "chat"), entries.get(entry), on ? "ON" : "OFF",
                    entry.startsWith("group-") ? "Receive chat from this group." : "Receive messages from this channel.",
                    UI + "channels " + slice.number() + " " + entry + (on ? " off" : " on"));
        }
        navigate(page, "channels", slice);
        return show(page);
    }

    private CompletionStage<Void> ignored(String[] args) {
        return repository.ignoredPlayers(id).thenCompose(ids -> {
            if (!available("ignored")) return unavailable();
            if (args.length == 2 && args[0].equals("remove")) {
                UUID target = ids.stream().filter(uuid -> uuid.toString().equals(args[1])).findFirst().orElse(null);
                if (target == null) return unavailable();
                return controls.unblock(target).thenCompose(unused -> ignored(new String[0]));
            }
            if (args.length > 1) return unavailable();
            return repository.playerNames(ids).thenCompose(names -> {
                var page = new DialogPage(label("ignored"), 1, UI + "chat");
                if (ids.isEmpty()) page.line("You haven't ignored anyone.");
                var sorted = ids.stream().sorted(Comparator.comparing(uuid -> names.getOrDefault(uuid, uuid.toString()),
                        String.CASE_INSENSITIVE_ORDER)).toList();
                var slice = ChatPage.of(sorted, args.length == 0 ? "1" : args[0]);
                for (UUID target : slice.entries()) {
                    page.action(head(target), "Unblock " + names.getOrDefault(target, target.toString()),
                            "Stop ignoring this player.", UI + "ignored remove " + target);
                }
                navigate(page, "ignored", slice);
                return show(page);
            });
        });
    }

    static void navigate(DialogPage page, String key, ChatPage<?> slice) {
        if (slice.number() > 1) page.action("Previous", "Show the previous page.", UI + key + " " + (slice.number() - 1));
        if (slice.number() < slice.total()) page.action("Next", "Show the next page.", UI + key + " " + (slice.number() + 1));
    }

    private CompletionStage<Void> leaders(String[] args) {
        String filter = args.length == 0 ? "all" : args[0];
        if (!filter.equals("all") && PlaytimePeriod.of(filter) == null) return unavailable();
        if (args.length > 2 || args.length == 2 && !DialogActions.pageNumber(args[1])) return unavailable();
        int number = args.length < 2 ? 1 : Integer.parseInt(args[1]);
        final int size = 10;
        return controls.ranking(filter.equals("all") ? null : filter, (number - 1) * size, size).thenCompose(board -> {
            var page = new DialogPage(menu.label("leaders"), 2, ROOT)
                    .line("Playtime  ·  Page " + number + " of " + Math.max(1, Math.ceilDiv(board.total(), size)));
            for (var entry : board.entries()) page.line(head(entry.id()), "#" + entry.rank() + "  " + entry.name() + "  ·  " + ActivityCommands.format(entry.millis()));
            if (board.entries().isEmpty()) page.line("No playtime recorded for this page.");
            if (board.self() != null) page.line("Your rank  ·  #" + board.self().rank());
            page.choice("period", "Period", filter, "all", "All Time", "-today", "Today", "-week", "This Week", "-month", "This Month")
                    .action(item("golden_helmet"), "View Rankings", "Show rankings for this period.", UI + "leaders $(period)");
            if (number > 1) page.action("Previous", "Show the previous page.", UI + "leaders " + filter + " " + (number - 1));
            if (number * size < board.total()) page.action("Next", "Show the next page.", UI + "leaders " + filter + " " + (number + 1));
            return show(page);
        });
    }

    private CompletionStage<Void> unavailable() {
        return show(new DialogPage(menu.title(), 1, ROOT).line("That option is unavailable. Check the name or reopen the menu."));
    }

    private CompletionStage<Void> show(DialogPage page) {
        return controls.show(page.json());
    }
}
