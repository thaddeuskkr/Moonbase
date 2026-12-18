package dev.tkkr.moonbase.utility;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import static dev.tkkr.moonbase.utility.DialogIcon.item;
import static dev.tkkr.moonbase.utility.DialogPage.UI;

public final class TravelDialogs {
    private TravelDialogs() {}

    static void requestButtons(DialogPage page, String to, String here) {
        if (to != null) page.action(item("ender_pearl"), "Ask to Teleport to Them", "You move to their location if they accept.", to);
        if (here != null) page.action(item("chorus_fruit"), "Ask Them to Teleport to You", "They move to your location if they accept.", here);
    }

    static String confirmVisit(UUID id, String name, String back, String send) {
        return new DialogPage("Confirm Teleport", 1, back)
                .line(DialogIcon.head(id), confirmation("tpa", name).question())
                .action("Confirm", "Send the teleport request now.", send).json();
    }

    /** Confirmation is a convenience for the moving player. The second command still runs every permission,
     * consent, cooldown and landing check. The marker cannot be a player or destination name. */
    public static boolean personal(String command) {
        return switch (command) {
            case "home", "sharedhome", "warp", "spawn", "back", "bed", "tpa", "tpaccept" -> true;
            default -> false;
        };
    }

    public static boolean confirmed(String[] args) {
        return args.length > 0 && args[0].equals("!confirm");
    }

    public static final String CONFIRM = "<yellow><question></yellow> <click:run_command:\"<command>\"><green>[Confirm] <command></green></click>";

    public record Confirmation(String question, String command) {
        public String page() {
            return new DialogPage("Confirm Teleport", 1, null).line(question).action("Confirm", "Confirm the action shown above.", command.equals("/moonbase settings") ? SettingsDialogs.ROOT
                    : command.substring("/moonbase:".length())).json();
        }

        public Map<String, String> values() {
            return Map.of("question", question, "command", command);
        }
    }

    public static Confirmation confirmation(String command, String... args) {
        String target = String.join(" ", args).strip();
        if (!personal(command) || !target.matches("[a-zA-Z0-9_* .@:-]{0,100}")) {
            return new Confirmation("Check the destination and try again.", "/moonbase settings");
        }
        String suffix = target.isEmpty() ? "" : " " + target;
        return new Confirmation(command.equals("tpa") ? "Ask to teleport to " + target + "? You may teleport immediately."
                        : command.equals("tpaccept") ? "Accept the teleport request from " + target + "?"
                        : "Teleport using /" + command + suffix + "?",
                "/moonbase:" + command + " !confirm" + suffix);
    }

    static DialogPage homes(String title, List<String> homes, Predicate<String> offers, String action) {
        String[] args = action.split(" ");
        String root = UI + "homes";
        if (args[0].equals("save") && offers.test("sethome")) {
            if (args.length != 2 || !args[1].matches("[a-zA-Z0-9_-]{1,32}")) {
                return new DialogPage("Check the Home Name", 1, root + " new")
                        .line("Use 1–32 letters, numbers, underscores or hyphens.");
            }
            String name = args[1];
            boolean replace = homes.stream().anyMatch(name::equalsIgnoreCase);
            return new DialogPage((replace ? "Replace " : "Save ") + name + "?", 1, root + " new")
                    .line(replace ? "Your current location will replace the saved one." : "Save your current location as a home.")
                    .action(replace ? "Replace Home" : "Save Home",
                            replace ? "Move this home to where you stand." : "Save your current location.", "sethome " + name);
        }
        if (args.length == 2 && homes.contains(args[1])) {
            String home = args[1];
            if (args[0].equals("delete") && offers.test("delhome")) {
                return new DialogPage("Delete " + home + "?", 1, root + " edit " + home)
                        .line("This removes the saved location. You cannot undo this action.")
                        .action(item("barrier"), "Delete Home", "Permanently remove this saved location.", "delhome " + home);
            }
            if (args[0].equals("edit")) {
                var page = new DialogPage(home, 1, root);
                if (offers.test("home")) page.action(item("ender_pearl"), "Teleport Home", "Travel to this saved location.", "home " + home);
                if (offers.test("renamehome")) page.text("New Name", 32).action(item("name_tag"), "Rename", "Give this home the name above.", "renamehome " + home + " $(name)");
                if (offers.test("delhome")) page.action(item("barrier"), "Delete…", "Review before deleting this home.", root + " delete " + home);
                return page;
            }
        }
        var page = new DialogPage(title, 2, SettingsDialogs.ROOT);
        var slice = ChatPage.of(homes, action);
        if (homes.isEmpty()) page.line("No homes saved on this server.");
        for (String home : slice.entries()) page.action(item("oak_door"), home, "Open travel and home options.", root + " edit " + home);
        if (slice.number() > 1) page.action("Previous", "Show the previous page.", root + " " + (slice.number() - 1));
        if (slice.number() < slice.total()) page.action("Next", "Show the next page.", root + " " + (slice.number() + 1));
        if (offers.test("sethome")) {
            if (action.equals("new")) {
                return new DialogPage("Save Current Location", 1, root).text("Home Name", 32)
                        .line("Use letters, numbers, underscores or hyphens.")
                        .action("Continue", "Review this home before saving.", root + " save $(name)");
            }
            page.action(item("oak_door"), "New Home…", "Name and save your current location.", root + " new");
        }
        if (offers.test("bed")) {
            page.action(item("ender_pearl"), "Teleport to Bed", "Return to your bed or respawn point on this server.", "bed");
        }
        return page;
    }
}
