package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.utility.UtilityCommands.Position;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import static dev.tkkr.moonbase.utility.UtilityCommands.place;

/** Homes, shared destinations, group homes, warps and spawn. */
final class LocationCommands<P> extends UtilityContext<P> {
    private static final Pattern NAME = Pattern.compile("[a-zA-Z0-9_-]{1,32}");
    private final UtilityLocations locations;
    private final TeleportCommands<P> teleports;

    LocationCommands(UtilityContext<P> context, Path directory, TeleportCommands<P> teleports) throws IOException {
        super(context);
        this.teleports = teleports;
        locations = new UtilityLocations(directory.resolve("locations.properties"));
    }

    List<String> homes(P player) {
        return locations.list("home/" + platform.id(player) + "/");
    }

    List<String> homeSuggestions(P player, String command, String partial) {
        boolean existing = !command.equals("homes") && !command.equals("sethome");
        boolean others = !command.equals("sharehome") && platform.allowed(player, "moonbase.command." + command + ".others");
        int colon = partial.indexOf(':');
        if (colon >= 0) {
            if (!others || !existing) return List.of();
            var owners = matches(player, partial.substring(0, colon));
            if (owners.size() != 1) return List.of();
            String prefix = partial.substring(0, colon + 1);
            return homes(owners.getFirst()).stream().map(name -> prefix + name).toList();
        }
        var names = new java.util.ArrayList<String>();
        if (existing) names.addAll(homes(player));
        if (others && (!partial.isEmpty() || !existing)) {
            platform.players().stream().filter(other -> !same(player, other) && platform.canSee(player, other))
                    .map(other -> platform.name(other) + ":").sorted(String.CASE_INSENSITIVE_ORDER).forEach(names::add);
        }
        return names;
    }

    List<String> warps(P player) {
        return locations.list("warp/").stream().filter(warp -> warpAllowed(player, warp)).toList();
    }

    String homePreview(P player) {
        List<String> homes = homes(player);
        if (homes.isEmpty()) {
            return "None";
        }
        return String.join(", ", homes.stream().limit(4).toList()) + (homes.size() > 4 ? " …" : "");
    }

    List<String> shareSuggestions(P player, boolean incoming, List<String> typed) {
        var grants = locations.shares(platform.id(player), incoming).stream();
        if (typed.isEmpty()) {
            return grants.map(s -> incoming ? s.ownerName() : s.home()).distinct().toList();
        }
        String first = typed.getFirst();
        return grants.filter(s -> incoming ? s.matches(true, first) : s.home().equalsIgnoreCase(first))
                .map(s -> incoming ? s.home() : s.guestName()).distinct().toList();
    }

    void sharing(P player, String command, String[] args) throws IOException {
        UUID id = platform.id(player);
        boolean incoming = command.startsWith("shared");
        if (command.equals("sharedhomes") || (command.equals("sharehome") && args.length < 2)) {
            var grants = locations.shares(id, incoming);
            var page = ChatPage.of(grants, args.length == 0 ? "1" : args[0]);
            respond(player, incoming ? "shares-in" : "shares-out", incoming
                    ? "<gold>Homes shared with you · <count></gold>" : "<gold>Homes you share · <count></gold>",
                    Map.of("count", Integer.toString(grants.size())));
            for (var grant : page.entries()) {
                var values = Map.of("home", grant.home(), "owner", grant.ownerName(), "guest", grant.guestName(),
                        "id", (incoming ? grant.owner() : grant.guest()).toString());
                if (incoming && offers(player, "sharedhome")) {
                    respond(player, "shares-go", ClickArguments.run("/sharedhome <id> <home>", "[<owner> · <home>]", "green"), values);
                } else if (!incoming && offers(player, "unsharehome")) {
                    respond(player, "shares-revoke", "<gray><home> · <guest></gray> "
                            + ClickArguments.suggest("/unsharehome <home> <id>", "[Revoke]", "yellow"), values);
                } else {
                    respond(player, "shares-label", "<gray><owner> · <home> · <guest></gray>", values);
                }
            }
            page.controls((key, fallback, values) -> respond(player, key, fallback, values), "/" + command);
            if (!incoming) {
                respond(player, "shares-add", ClickArguments.suggest("/sharehome ", "[Share a home]", "yellow"));
            }
            return;
        }
        if (args.length != 2 || !NAME.matcher(args[incoming ? 1 : 0]).matches()) {
            respond(player, "shares-usage", "<red>Use /sharehome or /unsharehome [home] [player], or /sharedhome [owner] [home].</red>");
            return;
        }
        String name = args[incoming ? 1 : 0].toLowerCase(Locale.ROOT);
        String target = args[incoming ? 0 : 1];
        var missing = new Feedback("shares-missing", "<red>That shared home is unavailable.</red>", Map.of());
        if (command.equals("sharehome")) {
            if (locations.get("home/" + id + "/" + name) == null) {
                respond(player, "home-missing", "<red>Home <home> doesn't exist!</red>", Map.of("home", name));
                return;
            }
            P guest = platform.find(target);
            if (guest == null || same(player, guest) || !platform.canSee(player, guest)
                    || !platform.name(guest).equalsIgnoreCase(target)) {
                respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                return;
            }
            locations.share(new UtilityLocations.Share(id, name, platform.id(guest), platform.name(player), platform.name(guest)), true);
            respond(player, "shares-granted", "<green>Shared <home> with <guest>.</green>",
                    Map.of("home", name, "guest", platform.name(guest)));
            if (platform.canSee(guest, player) && offers(guest, "sharedhomes")) {
                respond(guest, "shares-received", "<gray><owner> shared <home> with you.</gray> "
                        + ClickArguments.run("/sharedhomes", "[View]", "green"), Map.of("owner", platform.name(player), "home", name));
            }
            return;
        }
        var matches = locations.shares(id, incoming).stream()
                .filter(s -> s.home().equals(name) && s.matches(incoming, target)).toList();
        if (matches.size() != 1) {
            respond(player, missing.key(), missing.fallback());
            return;
        }
        var grant = matches.getFirst();
        if (incoming) {
            teleports.travel(player, () -> accessible(player, "sharedhome") && locations.shared(grant)
                    ? locations.get(grant.key()) : null, missing,
                    new Feedback("shares-arrived", "<green>Teleported to <owner>'s home <home>.</green>",
                            Map.of("owner", grant.ownerName(), "home", name)), TeleportCommands.QUIETLY);
        } else {
            locations.share(grant, false);
            respond(player, "shares-revoked", "<green>Revoked <guest>'s access to <home>.</green>",
                    Map.of("guest", grant.guestName(), "home", name));
        }
    }

    List<String> groupHomeNames(UUID group) {
        return locations.list("group/" + group + "/");
    }

    String groupHome(P player, GroupHome request, java.util.function.BooleanSupplier member, String check) throws IOException {
        int limit = utilities().groupHomeLimit();
        if (limit == 0 || !settings.get().utilitiesEnabled() || utilities().disabled("group")) {
            respond(player, "group-home-disabled", "<red>Group homes are disabled here.</red>");
            return "refused";
        }
        String prefix = "group/" + request.group() + "/";
        String key = prefix + request.name();
        var values = Map.of("home", request.name(), "limit", Integer.toString(limit));
        var missing = new Feedback("group-home-missing", "<red>That group home is unavailable.</red>", values);
        var arrived = new Feedback("group-home-arrived", "<green>Teleported to group home <home>.</green>", values);
        if (request.command().equals("home")) {
            if (networked) {
                return teleports.groupLanding(player, locations.get(key), missing, arrived, check);
            }
            teleports.travel(player, () -> accessible(player, "group") && utilities().groupHomeLimit() > 0
                    && member.getAsBoolean() ? locations.get(key) : null, missing, arrived, TeleportCommands.QUIETLY);
            return "";
        }
        List<String> saved = locations.list(prefix);
        if (request.command().equals("homes")) {
            var page = ChatPage.of(saved, request.name());
            respond(player, "group-home-list", "<gold>Group homes</gold> <gray>· <count>/<limit></gray>",
                    Map.of("count", Integer.toString(saved.size()), "limit", Integer.toString(limit)));
            for (String name : page.entries()) {
                respond(player, "group-home-go", ClickArguments.run("/group home <home>", "[<home>]", "green"),
                        Map.of("home", name));
            }
            page.controls((id, fallback, fields) -> respond(player, id, fallback, fields), "/group homes");
            if (request.manager()) {
                respond(player, "group-home-edit", ClickArguments.suggest("/group sethome ", "[Set]", "yellow")
                        + " " + ClickArguments.suggest("/group delhome ", "[Remove]", "yellow"));
            }
        } else if (!request.manager()) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
        } else if (request.command().equals("sethome")) {
            if (locations.get(key) == null && saved.size() >= limit) {
                respond(player, "group-home-limit", "<red>This group can have <limit> homes on this server.</red>", values);
                return "refused";
            }
            locations.put(key, platform.position(player));
            respond(player, "group-home-set", "<green>Saved group home <home>.</green>", values);
        } else if (locations.remove(key)) {
            respond(player, "group-home-deleted", "<green>Removed group home <home>.</green>", values);
        } else {
            respond(player, missing.key(), missing.fallback(), values);
        }
        return "";
    }

    void location(P player, String command, String[] args, boolean home) throws IOException {
        String name = args.length == 0 ? "" : args[0];
        int maxArgs = switch (command) {
            case "warp", "renamehome" -> 2;
            case "homes" -> name.endsWith(":") ? 2 : 1;
            default -> 1;
        };
        if (args.length > maxArgs) {
            respond(player, "location-arguments", "<red>Too many arguments for /<command>.</red>", Map.of("command", command));
            return;
        }
        P owner = player;
        P traveler = player;
        if (home && name.contains(":")) {
            if (!platform.allowed(player, "moonbase.command." + command + ".others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            String[] parts = name.split(":", 2);
            owner = target(player, parts[0]);
            if (owner == null) {
                return;
            }
            name = parts[1];
        } else if (command.equals("warp") && args.length == 2) {
            if (!platform.allowed(player, "moonbase.command.warp.others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            traveler = target(player, args[1]);
            if (traveler == null) {
                return;
            }
        }
        String namespace = home ? "home/" + platform.id(owner) + "/" : "warp/";
        String kind = home ? "home" : "warp";
        if (command.equals("homes") || command.equals("warps") || (command.equals("warp") && name.isEmpty())) {
            destinations(player, owner, home, home ? locations.list(namespace) : warps(player), args);
            return;
        }
        if (command.equals("home") && name.isEmpty() && locations.get(namespace + "home") == null) {
            List<String> saved = locations.list(namespace);
            if (saved.size() > 1) {
                destinations(player, owner, true, saved, args);
                return;
            }
            if (saved.isEmpty()) {
                if (!same(player, owner)) {
                    respond(player, "home-missing", "<red>Home <home> doesn't exist!</red>", Map.of("home", "home"));
                } else if (!utilities().homes().bedOrSpawnFallback()) {
                    respond(player, "home-none", "<red>You have not set a home. Use "
                            + ClickArguments.run("/sethome", "white") + " to set one.</red>");
                } else if (platform.bed(player) == null) {
                    teleports.travel(player, () -> spawnPosition(player), SPAWN_MISSING, TELEPORTED_SPAWN);
                } else {
                    teleports.travel(player, () -> platform.bed(player), BED_MISSING, TELEPORTED_BED);
                }
                return;
            }
            name = saved.getFirst();
        } else if (home && name.isEmpty()) {
            name = "home";
        }
        if (command.equals("home") && name.equalsIgnoreCase("bed") && locations.get(namespace + "bed") == null) {
            P bedOwner = owner;
            teleports.travel(player, () -> canVisit(player, bedOwner) ? platform.bed(bedOwner) : null, BED_MISSING, TELEPORTED_BED);
            return;
        }
        if (!NAME.matcher(name).matches()) {
            respond(player, kind + "-invalid-name", "<red>Invalid " + kind
                    + " name! Use 1–32 letters, numbers, underscores, or hyphens.</red>");
            return;
        }
        String key = namespace + name.toLowerCase(Locale.ROOT);
        Map<String, String> named = Map.of(kind, name, "player", platform.name(owner));
        Feedback missing = home
                ? new Feedback("home-missing", "<red>Home <home> doesn't exist!</red>", named)
                : new Feedback("warp-missing", "<red>That warp does not exist.</red>", named);
        if (!home && !command.startsWith("set") && !command.startsWith("del") && !warpAllowed(player, name)) {
            respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            return;
        }
        String travelerName = platform.name(traveler);
        if (command.startsWith("set")) {
            if (home && same(owner, player) && locations.get(key) == null) {
                int limit = utilities().homes().limit(permission -> platform.allowed(player, permission));
                if (locations.list(namespace).size() >= limit) {
                    respond(player, "home-limit",
                            "<red>You can only set <limit> home(s). Remove one with "
                            + ClickArguments.suggest("/delhome ", "/delhome", "white")
                            + " or replace an existing one.</red>",
                            Map.of("limit", Integer.toString(limit)));
                    return;
                }
            }
            save(player, key, home
                    ? new Feedback("home-set", "<green>Home <home> set to your current location at <coords> in <world>.</green>", named)
                    : new Feedback("warp-set", "<green>Warp <warp> set at <coords> in <world>.</green>", named));
        } else if (command.startsWith("del")) {
            if (locations.remove(key)) {
                respond(player, kind + "-deleted", "<green>" + (home ? "Home" : "Warp") + " <" + kind + "> has been removed.</green>", named);
            } else {
                respond(player, missing.key(), missing.fallback(), named);
            }
        } else if (command.equals("renamehome")) {
            if (args.length != 2 || !NAME.matcher(args[1]).matches()) {
                respond(player, "renamehome-usage", "<red>Usage: "
                        + ClickArguments.suggest("/renamehome ", "/renamehome [old name] [new name]") + "</red>");
            } else if (locations.rename(key, namespace + args[1].toLowerCase(Locale.ROOT))) {
                respond(player, "home-renamed", "<green>Home <home> has been renamed to <name>.</green>",
                        Map.of("home", name, "name", args[1]));
            } else {
                respond(player, "home-rename-failed",
                        "<red>Home <home> does not exist, or you already have a home named <name>.</red>",
                        Map.of("home", name, "name", args[1]));
            }
        } else if (command.equals("warpinfo")) {
            Position warp = locations.get(key);
            if (warp == null) {
                respond(player, missing.key(), missing.fallback(), named);
            } else {
                respond(player, "warp-info", "<gray>Information for warp <warp>: <x>, <y>, <z> in <world>, yaw <yaw>, pitch <pitch>.</gray>",
                        with(named, coordinates(warp)));
            }
        } else if (!home && !same(traveler, player) && teleports.teleportDisabled(traveler)) {
            respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
        } else if (home) {
            P homeOwner = owner;
            teleports.travel(traveler, () -> canVisit(player, homeOwner) ? locations.get(key) : null, missing,
                    new Feedback("teleported-home", "<green>Teleported you to home <home> at <coords> in <world>.</green>", named),
                    TeleportCommands.QUIETLY);
        } else if (same(traveler, player)) {
            teleports.travel(player, () -> accessible(player, "warp") && warpAllowed(player, named.get("warp"))
                    ? locations.get(key) : null, missing,
                    new Feedback("teleported-warp", "<green>Teleported you to warp <warp> at <coords> in <world>.</green>", named),
                    TeleportCommands.QUIETLY);
        } else {
            P moving = traveler;
            if (teleports.warpOther(moving, () -> platform.find(platform.id(player)) == player
                    && accessible(player, "warp") && platform.allowed(player, "moonbase.command.warp.others")
                    && warpAllowed(player, named.get("warp")) && platform.canSee(player, moving)
                    && !teleports.teleportDisabled(moving) ? locations.get(key) : null, missing,
                    new Feedback("teleported-warp", "<green>Teleported you to warp <warp> at <coords> in <world>.</green>", named),
                    () -> respond(player, "landing-unsafe-other",
                            "<red>There is no safe place for <player> to land at that destination.</red>",
                            Map.of("player", travelerName)))) {
                respond(player, "teleported-other-warp", "<green>Teleported <player> to warp <warp>.</green>",
                        Map.of("player", travelerName, "warp", name));
            }
        }
    }

    void spawn(P player, String[] args) {
        P subject = player;
        if (args.length == 1) {
            if (!platform.allowed(player, "moonbase.command.spawn.others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            subject = target(player, args[0]);
            if (subject == null) {
                return;
            }
            if (teleports.teleportDisabled(subject)) {
                respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
                return;
            }
        } else if (args.length != 0) {
            respond(player, "spawn-usage", "<red>Usage: " + ClickArguments.suggest("/spawn ", "/spawn [player]")
                    + "</red>");
            return;
        }
        if (same(subject, player)) {
            teleports.travel(player, () -> spawnPosition(player), SPAWN_MISSING, TELEPORTED_SPAWN);
        } else if (teleports.move(subject, spawnPosition(subject), SPAWN_MISSING, TELEPORTED_SPAWN)) {
            respond(player, "teleported-other-spawn", "<green>Teleported <player> to spawn.</green>",
                    Map.of("player", platform.name(subject)));
        }
    }

    private Position spawnPosition(P player) {
        Position configured = locations.get("spawn");
        return configured == null ? platform.spawn(player) : configured;
    }

    private boolean canVisit(P player, P owner) {
        return accessible(player, "home") && (owner == player || platform.find(platform.id(owner)) == owner
                && platform.canSee(player, owner) && platform.allowed(player, "moonbase.command.home.others"));
    }

    private void destinations(P player, P owner, boolean home, List<String> saved, String[] args) {
        String kind = home ? "home" : "warp";
        String prefix = home && !platform.id(owner).equals(platform.id(player)) ? platform.name(owner) + ":" : "";
        String requested = args.length == 0 ? "1" : args[args.length - 1];
        var page = ChatPage.of(saved, requested);
        Dashboard.Output out = (key, fallback, values) -> respond(player, key, fallback, values);
        respond(player, kind + "-list", home ? "<gold>Homes</gold> <gray>· <player> · <count></gray>"
                        : "<gold>Warps</gold> <gray>· <count></gray>",
                Map.of("player", platform.name(owner), "count", Integer.toString(saved.size()),
                        "destinations", saved.isEmpty() ? "none" : String.join(", ", page.entries())));
        Dashboard row = Dashboard.LABEL;
        if (offers(player, kind) && (prefix.isEmpty() || platform.allowed(player, "moonbase.command.home.others"))) {
            row = Dashboard.DESTINATION;
            if (home && prefix.isEmpty()) {
                boolean rename = offers(player, "renamehome");
                if (offers(player, "delhome")) {
                    row = rename ? Dashboard.MANAGE : Dashboard.REMOVE;
                } else if (rename) {
                    row = Dashboard.RENAME;
                }
            } else if (!home && offers(player, "warpinfo")) {
                row = Dashboard.INFO;
            }
        }
        for (String name : page.entries()) {
            String target = prefix + name;
            row.send(out, Map.of("destination", name, "target", target, "travel", "/" + kind + " " + target));
        }
        page.controls(out, "/" + kind + "s" + (prefix.isEmpty() ? "" : " " + prefix));
        if (home && prefix.isEmpty()) {
            if (offers(player, "sharehome")) {
                respond(player, "shares-manage", ClickArguments.run("/sharehome", "[Manage shares]", "green"));
            }
            if (offers(player, "sharedhomes")) {
                respond(player, "shares-open", ClickArguments.run("/sharedhomes", "[Shared with me]", "green"));
            }
        }
        if (prefix.isEmpty() && offers(player, "set" + kind)) {
            (home ? Dashboard.NEW_HOME : Dashboard.NEW_WARP).send(out);
        }
    }

    private boolean warpAllowed(P player, String warp) {
        return !utilities().perWarpPermissions()
                || platform.allowed(player, "moonbase.warps." + warp.toLowerCase(Locale.ROOT));
    }

    /**
     * Saves the player's position under {@code key}. When it replaces an existing destination, the
     * {@code -moved} variant of the feedback key reports the new location.
     */
    void save(P player, String key, Feedback saved) throws IOException {
        Position previous = locations.get(key);
        Position current = platform.position(player);
        locations.put(key, current);
        if (previous == null) {
            respond(player, saved.key(), saved.fallback(), with(saved.values(), place(current)));
            return;
        }
        String kind = saved.key().substring(0, saved.key().length() - "-set".length());
        String subject = switch (kind) {
            case "home" -> "Home <home>";
            case "warp" -> "Warp <warp>";
            default -> "Spawn location";
        };
        respond(player, kind + "-moved", "<green>" + subject + " moved to <coords> in <world>.</green>",
                with(saved.values(), place(current)));
    }
}
