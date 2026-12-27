package dev.tkkr.moonbase.utility;

import java.util.Locale;
import java.util.Map;
import java.util.StringJoiner;
import java.util.function.Predicate;

/** Shared chat controls. Dynamic names and command arguments are literal placeholders. */
public enum Dashboard {
    VOICE_CONTROLS(ClickArguments.run("/group voice", "[Join voice]", "green")
            + " " + ClickArguments.run("/group voice list", "[Voice list]", "green")
            + " " + ClickArguments.run("/group voice leave", "[Leave voice]", "yellow")),
    VOICE_USAGE("<yellow>Use /group voice, /group voice leave or /group voice list.</yellow>"),
    VOICE_UNAVAILABLE("<red>Group voice is unavailable. It requires Plasmo Voice and the Groups add-on.</red>"),
    VOICE_FAILED("<red>Could not access group voice. Please try again.</red>"),
    VOICE_SELECT("<yellow>Select a group you belong to with /group switch [name].</yellow>"),
    VOICE_CONNECT("<yellow>Connect to Plasmo Voice before joining group voice.</yellow>"),
    VOICE_JOINED("<green>Joined voice for <group>. Use /group voice leave to disconnect.</green>"),
    VOICE_ALREADY("<yellow>You are already in voice for <group>.</yellow>"),
    VOICE_LEFT("<green>Left group voice.</green>"),
    VOICE_NONE("<yellow>You are not in a Moonbase voice channel.</yellow>"),
    VOICE_LIST("<aqua><group> voice</aqua> <gray>· Speaking: <speaking> · Listening: <listening></gray>"),
    HELP(ClickArguments.run("/moonbase help", "[Commands]", "green")),
    FRIENDS(ClickArguments.run("/friends online", "[Online]", "green")
            + " " + ClickArguments.run("/friends available", "[Add]", "green")
            + " " + ClickArguments.run("/friends requests", "[Requests: <incoming>]", "green")
            + " " + ClickArguments.run("/friends sent", "[Sent: <outgoing>]", "green")),
    GROUPS(ClickArguments.run("/group mine", "[My groups]", "green")
            + " " + ClickArguments.run("/group list", "[Browse]", "green")
            + " " + ClickArguments.run("/group invites", "[Invites]", "green")
            + " " + ClickArguments.suggest("/group create ", "[Create]", "yellow")),
    SELECTED(ClickArguments.run("/group members", "[Members]", "green")
            + " " + ClickArguments.suggest("/group invite ", "[Invite]", "yellow")
            + " " + ClickArguments.suggest("/group send <group> ", "[Message]", "yellow")
            + " " + ClickArguments.run("/group settings", "[Settings]", "green")),
    BACK(ClickArguments.run("/group", "[Overview]", "green")
            + " " + ClickArguments.run("/group mine", "[My groups]", "green")
            + " " + ClickArguments.run("/group list", "[Browse]", "green")
            + " " + ClickArguments.run("/group invites", "[Invites]", "green")),
    MEMBERSHIP("<aqua><group></aqua> <gray>· <role> <active></gray>"
            + " " + ClickArguments.run("/group switch <group>", "[Select]", "green")
            + " " + ClickArguments.suggest("/group send <group> ", "[Message]", "yellow")),
    PUBLIC("<aqua><group></aqua> <gray>· <access></gray>"
            + " " + ClickArguments.run("/group join <group>", "[Join]", "green")),
    LOCKED("<aqua><group></aqua> <gray>· <access></gray>"
            + " " + ClickArguments.suggest("/group join <group> ", "[Password]", "yellow")),
    LOCKED_DIALOG("<aqua><group></aqua> <gray>· <access></gray>"
            + " " + ClickArguments.run("/group join <group> ?", "[Password]", "yellow")),
    ACCESS("<aqua><group></aqua> <gray>· <access> · <role></gray>"),
    PRIVACY(ClickArguments.suggest("/group privacy public", "[Public]", "yellow")
            + " " + ClickArguments.suggest("/group privacy invite-only", "[Invite only]", "yellow")
            + " " + ClickArguments.suggest("/group password ", "[Set password]", "yellow")),
    PRIVACY_DIALOG(ClickArguments.suggest("/group privacy public", "[Public]", "yellow")
            + " " + ClickArguments.suggest("/group privacy invite-only", "[Invite only]", "yellow")
            + " " + ClickArguments.run("/group password", "[Set password]", "yellow")),
    LISTING(ClickArguments.suggest("/group listing on", "[List]", "yellow")
            + " " + ClickArguments.suggest("/group listing off", "[Hide]", "yellow")),
    OWNER(ClickArguments.suggest("/group rename ", "[Rename]", "yellow")
            + " " + ClickArguments.run("/group bans", "[Bans]", "green")
            + " " + ClickArguments.suggest("/group ban ", "[Ban]", "yellow")
            + " " + ClickArguments.suggest("/group disband <group>", "[Disband]", "yellow")),
    LEAVE(ClickArguments.suggest("/group leave", "[Leave group]", "yellow")),
    PREFERENCES("<gray>New invites</gray>"
            + " " + ClickArguments.run("/group invites on", "[Allow]", "green")
            + " " + ClickArguments.run("/group invites off", "[Block]", "green")),
    MEMBERS("<aqua><group></aqua> <gray>· <count> members · <pending> invited</gray>"),
    MEMBER("<click:run_command:\"/profile <player>\"><white><player></white></click> <gray>· <role></gray>"),
    KICK("<click:run_command:\"/profile <player>\"><white><player></white></click> <gray>· <role></gray>"
            + " " + ClickArguments.suggest("/group kick <player>", "[Kick]", "yellow")),
    PROMOTE("<click:run_command:\"/profile <player>\"><white><player></white></click> <gray>· <role></gray>"
            + " " + ClickArguments.suggest("/group promote <player>", "[Promote]", "yellow")
            + " " + ClickArguments.suggest("/group kick <player>", "[Kick]", "yellow")
            + " " + ClickArguments.suggest("/group ban <player>", "[Ban]", "yellow")),
    DEMOTE("<click:run_command:\"/profile <player>\"><white><player></white></click> <gray>· <role></gray>"
            + " " + ClickArguments.suggest("/group demote <player>", "[Demote]", "yellow")
            + " " + ClickArguments.suggest("/group kick <player>", "[Kick]", "yellow")
            + " " + ClickArguments.suggest("/group ban <player>", "[Ban]", "yellow")),
    REVOKE("<click:run_command:\"/profile <player>\"><white><player></white></click> <gray>· <role></gray>"
            + " " + ClickArguments.suggest("/group revoke <player>", "[Revoke]", "yellow")),
    TRANSFER(ClickArguments.suggest("/group transfer ", "[Transfer ownership]", "yellow")),
    UNBAN("<white><player></white>"
            + " " + ClickArguments.suggest("/group unban <player>", "[Unban]", "yellow")),
    CHANNEL_SUMMARY("<gray>Channel <channel> · Updated <updated> · Skipped <skipped></gray>"),
    CHANNEL(ClickArguments.run("/channel <channel>", "[<channel>]", "green")),
    FIRST("<gray><page>/<pages></gray>"
            + " " + ClickArguments.run("<next>", "[Next \u203a]", "green")),
    MIDDLE(ClickArguments.run("<prev>", "[\u2039 Prev]", "green")
            + " " + "<gray><page>/<pages></gray>"
            + " " + ClickArguments.run("<next>", "[Next \u203a]", "green")),
    LAST(ClickArguments.run("<prev>", "[\u2039 Prev]", "green")
            + " " + "<gray><page>/<pages></gray>"),
    COMPOSE(ClickArguments.suggest("/mail send ", "[Write mail]", "yellow")),
    PREVIOUS(ClickArguments.run("<prev>", "[\u2039 Prev]", "green")
            + " " + ClickArguments.suggest("/mail send ", "[Write mail]", "yellow")),
    NEW_HOME(ClickArguments.suggest("/sethome ", "[Set home]", "yellow")),
    NEW_WARP(ClickArguments.suggest("/setwarp ", "[Set warp]", "yellow")),
    DESTINATION("<aqua><destination></aqua>"
            + " " + ClickArguments.run("<travel>", "[Go]", "green")),
    INFO("<aqua><destination></aqua>"
            + " " + ClickArguments.run("<travel>", "[Go]", "green")
            + " " + ClickArguments.run("/warpinfo <destination>", "[Info]", "green")),
    RENAME("<aqua><destination></aqua>"
            + " " + ClickArguments.run("<travel>", "[Go]", "green")
            + " " + ClickArguments.suggest("/renamehome <target> ", "[Rename]", "yellow")),
    MANAGE("<aqua><destination></aqua>"
            + " " + ClickArguments.run("<travel>", "[Go]", "green")
            + " " + ClickArguments.suggest("/renamehome <target> ", "[Rename]", "yellow")
            + " " + ClickArguments.suggest("/delhome <target>", "[Delete]", "yellow")),
    REMOVE("<aqua><destination></aqua>"
            + " " + ClickArguments.run("<travel>", "[Go]", "green")
            + " " + ClickArguments.suggest("/delhome <target>", "[Delete]", "yellow")),
    LABEL("<gray><destination></gray>");

    private final String fallback;

    Dashboard(String fallback) {
        this.fallback = fallback;
    }

    public record Summary(String group, String channel, String homes, int invitations, int unread) {
        String badge(String command) {
            int count = switch (command) {
                case "group" -> invitations;
                case "mail" -> unread;
                default -> 0;
            };
            return count > 0 ? " " + count : "";
        }
    }

    public static void menu(Output out, String player, Predicate<String> available, Summary summary) {
        out.send("menu-title", "<color:#9333ea>━━━━━━━━━━ <white><bold>Moonbase</bold></white> ━━━━━━━━━━</color>\n"
                + "  <gray>Welcome back, <white><player></white>!</gray>", Map.of("player", player));
        section(out, summary, "CHAT & SOCIAL", available, "group", "friends", "channel", "mail", "discord");
        section(out, summary, "TRAVEL", available, "homes", "warps", "spawn");
        section(out, summary, "PLAYER", available, "profile", "playtime", "settings", "help", "staff");
        out.send("menu-footer", "<color:#9333ea>━━━━━━━━━━━━━━━━━━━━━━━━━━━━━</color>", Map.of());
    }

    private static void section(Output out, Summary summary, String title, Predicate<String> available, String... commands) {
        var buttons = new StringJoiner("  ");
        for (String command : commands) {
            boolean personal = command.equals("settings") || command.equals("help");
            if (!command.equals("help") && !available.test(command)) {
                continue;
            }
            boolean staff = command.equals("staff");
            String path = (personal || staff ? "/moonbase " : "/") + command;
            String label = switch (command) {
                case "group" -> "Groups";
                case "channel" -> "Channels";
                default -> Character.toUpperCase(command.charAt(0)) + command.substring(1);
            };
            String hint = switch (command) {
                case "group" -> "Selected group: <selected> · Invitations: <invites>";
                case "friends" -> "View friends and manage requests";
                case "channel" -> "Chatting in <active>";
                case "homes" -> "Homes: <preview>";
                case "discord" -> "Link your Discord account or check its status";
                case "profile" -> "Your statistics and AFK controls";
                case "mail" -> "Unread mail: <unread>";
                default -> "Open " + label;
            };
            String colour = staff ? "gold" : "green";
            buttons.add("<click:run_command:\"" + path + "\"><hover:show_text:\"" + hint + "\"><" + colour
                    + ">[" + label + summary.badge(command) + "]</" + colour + "></hover></click>");
        }
        if (buttons.length() > 0) {
            out.send("menu-section", buttons.toString(), Map.of("section", title,
                    "selected", summary.group(), "active", summary.channel(), "preview", summary.homes(),
                    "invites", Integer.toString(summary.invitations()), "unread", Integer.toString(summary.unread())));
        }
    }

    /** Only the menu builder supplies the trusted button markup. Player values stay literal. */
    public static String template(String key, String override, String fallback) {
        if ("alert-menu-options".equals(key)) {
            return (override == null ? "<gray><label></gray> <buttons>" : override).replace("<buttons>", fallback);
        }
        if ("menu-section".equals(key)) {
            return (override == null ? "  <gold><bold><section></bold></gold>\n  <buttons>" : override).replace("<buttons>", fallback);
        }
        return override == null ? fallback : override;
    }

    public static String template(String key, String override, String fallback, Map<String, String> values) {
        String result = template(key, override, fallback);
        if (key.equals("group-appearance")) {
            String colour = values.get("colour");
            String badge = dev.tkkr.moonbase.core.model.Group.COLOURS.contains(colour)
                    ? "<" + colour + "><label></" + colour + ">" : "<white><label></white>";
            return result.replace("<badge>", badge);
        }
        return result;
    }

    public static void channelSummary(Output out, String channel, int updated, int total) {
        CHANNEL_SUMMARY.send(out, Map.of("channel", channel, "updated", Integer.toString(updated),
                "skipped", Integer.toString(total - updated)));
    }

    public static boolean continuation(String key) {
        return key.startsWith("diagnostic-")
                || key.startsWith("menu-") || key.startsWith("alert-menu-")
                || key.startsWith("settings-") && !key.equals("settings-title");
    }

    public String key() {
        return "dashboard-" + name().toLowerCase(Locale.ROOT).replace('_', '-');
    }

    public String fallback() {
        return fallback;
    }

    @FunctionalInterface
    public interface Output {
        void send(String key, String fallback, Map<String, String> values);
    }

    public void send(Output out, Map<String, String> values) {
        out.send(key(), fallback, values);
    }

    public void send(Output out) {
        send(out, Map.of());
    }
}
