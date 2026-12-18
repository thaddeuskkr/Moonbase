package dev.tkkr.moonbase.utility;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Inventory commands, per-player unlimited items and item operation feedback. */
final class InventoryCommands<P> extends UtilityContext<P> {
    private final Map<UUID, Set<String>> unlimited = new HashMap<>();

    InventoryCommands(UtilityContext<P> context) {
        super(context);
    }

    void disconnect(UUID id) {
        unlimited.remove(id);
    }

    public boolean isUnlimited(P player, String item) {
        Set<String> enabled = unlimited.get(platform.id(player));
        return enabled != null && enabled.contains(item) && settings.get().utilitiesEnabled() && allowed(player, "unlimited");
    }

    void unlimited(P player, String argument) {
        UUID id = platform.id(player);
        if (argument.equalsIgnoreCase("clear")) {
            unlimited.remove(id);
            respond(player, "unlimited-cleared", "<yellow>Cleared all of your unlimited items.</yellow>");
            return;
        }
        if (argument.equalsIgnoreCase("list")) {
            respond(player, "unlimited-list", "<gray>Unlimited items: <items></gray>",
                    Map.of("items", String.join(", ", unlimited.getOrDefault(id, Set.of()))));
            return;
        }
        String item = platform.eligibleUnlimitedItem(player, argument);
        if (item == null) {
            respond(player, "unlimited-usage", "<red>Hold a placeable block or use "
                    + ClickArguments.suggest("/unlimited ", "/unlimited <item|list|clear>") + ".</red>");
            return;
        }
        Set<String> items = unlimited.computeIfAbsent(id, ignored -> new java.util.TreeSet<>());
        boolean next = items.add(item);
        if (!next) {
            items.remove(item);
            if (items.isEmpty()) unlimited.remove(id);
        }
        Map<String, String> values = Map.of("item", item, "player", platform.name(player));
        if (next) {
            respond(player, "unlimited-enabled", "<green>Giving unlimited amount of <item> to <player>.</green>", values);
        } else {
            respond(player, "unlimited-disabled", "<yellow>Disabled unlimited placing of <item> for <player>.</yellow>", values);
        }
    }

    /** Checks an {@code /item} or {@code /give} request against the amount limit and item blacklist. */
    boolean itemAllowed(P player, String[] args) {
        if (args.length == 0) {
            return true;
        }
        int max = utilities().maxItemAmount();
        if (UtilityArguments.itemCount(args) > max) {
            respond(player, "item-limit", "<red>You can only spawn up to <max> items at once.</red>",
                    Map.of("max", Integer.toString(max)));
            return false;
        }
        String id = platform.itemId(player, args[0]);
        if (id != null && utilities().blacklisted(id) && !platform.allowed(player, "moonbase.bypass.item_blacklist")) {
            respond(player, "item-blacklisted", "<red><item> cannot be spawned on this server.</red>", Map.of("item", id));
            return false;
        }
        return true;
    }

    void itemInfo(P player, String argument) {
        String item = platform.itemId(player, argument);
        if (item == null) {
            respond(player, "item-unknown", "<red>That item does not exist. Check the item ID and try again.</red>");
        } else {
            respond(player, "item-id", "<gray>Item ID: <item></gray>", Map.of("item", item));
        }
    }

    void give(P player, String[] args) {
        if (args.length < 2) {
            respond(player, "give-usage", "<red>Usage: "
                    + ClickArguments.suggest("/give ", "/give [player|*] [item] [amount]") + "</red>");
            return;
        }
        List<P> recipients = targets(player, "give", args[0], false);
        if (recipients == null) {
            return;
        }
        String[] item = Arrays.copyOfRange(args, 1, args.length);
        if (!itemAllowed(player, item)) {
            return;
        }
        Outcomes outcomes = new Outcomes(player, recipients.size());
        for (P recipient : recipients) {
            Map<String, String> values = Map.of("player", platform.name(recipient), "sender", platform.name(player),
                    "item", itemName(recipient, item[0]), "amount", Integer.toString(UtilityArguments.itemCount(item)));
            if (!platform.operation(recipient, "item", item)) {
                outcomes.always(recipient, "give-failed",
                        "<red>That item does not exist or is disabled, or the amount is not between 1 and 2304.</red>", values);
                break;
            }
            outcomes.always(recipient, "give-complete", "<green>Giving <amount> of <item> to <player>.</green>", values);
            if (!same(player, recipient)) {
                respond(recipient, "give-received", "<green><sender> gave you <amount> × <item>.</green>", values);
            }
        }
        outcomes.send();
    }

    String itemName(P player, String input) {
        String id = platform.itemId(player, input);
        return id == null ? input : id;
    }

    record Result(String key, String success, String failure) {}

    Result describe(P player, String command, String[] args, Map<String, String> values) {
        String key = command + "-complete";
        String success;
        String failure;
        switch (command) {
            case "item" -> {
                values.put("item", args.length == 0 ? "" : itemName(player, args[0]));
                values.put("amount", Integer.toString(UtilityArguments.itemCount(args)));
                success = "<green>Giving <amount> of <item>.</green>";
                failure = "<red>That item does not exist or is disabled, or the amount is not between 1 and 2304.</red>";
            }
            case "more" -> {
                success = "<green>Filled your stack of <item> to its maximum size.</green>";
                failure = "<red>Hold an item in your main hand to fill its stack.</red>";
            }
            case "hat" -> {
                success = "<green>Enjoy your new hat!</green>";
                failure = "<red>You must have something to wear in your hand.</red>";
            }
            case "itemname" -> {
                String previous = platform.current(player, "itemname");
                values.put("old", previous == null ? "its default name" : previous);
                values.put("new", String.join(" ", args));
                if (args.length == 0) {
                    key = "itemname-cleared";
                    success = "<green>You have cleared this item's name (was \"<old>\").</green>";
                } else {
                    success = "<green>You have renamed your held item to \"<new>\".</green>";
                }
                failure = "<red>You need to hold an item to rename it.</red>";
            }
            case "itemlore" -> {
                String action = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
                failure = "<red>Hold an item and use "
                        + ClickArguments.suggest("/itemlore add ", "/itemlore add", "white") + ", "
                        + ClickArguments.suggest("/itemlore set ", "/itemlore set", "white")
                        + " with a line number, or "
                        + ClickArguments.suggest("/itemlore clear", "/itemlore clear", "white")
                        + ". Items can have up to 32 lore lines.</red>";
                switch (action) {
                    case "add" -> {
                        key = "itemlore-added";
                        values.put("new", String.join(" ", Arrays.copyOfRange(args, 1, args.length)));
                        success = "<green>You have added \"<new>\" to your held item's lore.</green>";
                    }
                    case "set" -> {
                        key = "itemlore-set";
                        values.put("line", args.length < 2 ? "" : args[1]);
                        values.put("new", args.length < 3 ? "" : String.join(" ", Arrays.copyOfRange(args, 2, args.length)));
                        success = "<green>You have set line <line> of your held item's lore to \"<new>\".</green>";
                    }
                    default -> {
                        key = "itemlore-cleared";
                        success = "<green>You have cleared this item's lore.</green>";
                    }
                }
            }
            case "enchant" -> {
                String enchantment = args.length == 0 ? "" : args[0];
                values.put("enchantment", enchantment);
                values.put("new", args.length < 2 ? "1" : args[1]);
                if ("0".equals(values.get("new"))) {
                    key = "enchant-removed";
                    success = "<green>The enchantment <enchantment> has been removed from your item in hand.</green>";
                } else {
                    success = "<green>The enchantment <enchantment> on your item in hand has been set to level <new>.</green>";
                }
                failure = "<red>That enchantment cannot be applied. Hold a compatible item and use a valid enchantment "
                        + "ID and level.</red>";
            }
            case "clearinventory" -> {
                success = "<green>Cleared all inventory items from <player>.</green>";
                failure = "<red>The inventory of <player> could not be cleared.</red>";
            }
            default -> throw new IllegalArgumentException("Unknown operation " + command);
        }
        return new Result(key, success, failure);
    }
}
