package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.link.BackendActions.Type;
import dev.tkkr.moonbase.utility.TeleportRequests.Request;
import dev.tkkr.moonbase.utility.UtilityCommands.Position;
import dev.tkkr.moonbase.utility.UtilityCommands.Previous;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

import static dev.tkkr.moonbase.utility.UtilityCommands.VANISH_SEE;
import static dev.tkkr.moonbase.utility.UtilityCommands.place;
import static dev.tkkr.moonbase.utility.UtilityCommands.toggleFallback;

/** Teleport requests, movement, saved positions and the warmup protocol shared by all backends. */
final class TeleportCommands<P> extends UtilityContext<P> {
    private final TeleportRequests requests;
    private final PlayerActivity activity;
    private final LogoutPositions logout;
    private final java.util.function.Consumer<String> logger;
    private final Map<UUID, Previous> previous = new HashMap<>();
    private final TeleportPreferences preferences;
    private final SocialRepository social;
    /** When each player's teleport cooldown ends, in epoch milliseconds. Kept across reconnects. */
    private final Map<UUID, Long> cooldowns = new java.util.concurrent.ConcurrentHashMap<>();
    private final Map<UUID, Warmup> warmups = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * A pending teleport. {@code complete} moves the player when the warmup ends; it is null for a warmup Velocity
     * started, which Velocity confirms with {@link Type#TRAVEL_CHECK} before it moves the player.
     */
    private record Warmup(String token, Position start, long deadline, Runnable complete) {
    }

    TeleportCommands(UtilityContext<P> context, Path directory, PlayerActivity activity,
                     java.util.function.Consumer<String> logger,
                     SocialRepository social) throws IOException {
        super(context);
        this.social = social;
        this.activity = activity;
        logout = new LogoutPositions(directory.resolve("logout-positions"));
        preferences = networked ? null : new TeleportPreferences(directory.resolve("teleport-preferences.properties"));
        this.logger = logger;
        this.requests = new TeleportRequests(clock);
    }

    void disconnect(P player) {
        UUID id = platform.id(player);
        savePosition(player, platform.concealed(player));
        requests.disconnect(id);
        warmups.remove(id);
        previous.remove(id);
    }

    public UUID recordPrevious(P player, Position position) {
        UUID token = UUID.randomUUID();
        previous.put(platform.id(player), new Previous(token, position));
        return token;
    }

    public Previous previous(P player) {
        return previous.get(platform.id(player));
    }

    public UUID teleport(P player, Position destination) {
        if (destination == null) {
            return null;
        }
        Position original = platform.position(player);
        return platform.teleport(player, destination) ? recordPrevious(player, original) : null;
    }

    /** Freeze the last public position once, never on a hidden arrival or a retry. */
    public void beforeVanish(P player) {
        if (!platform.concealed(player)) savePosition(player, false);
    }

    private void savePosition(P player, boolean concealed) {
        UUID id = platform.id(player);
        try {
            logout.write(id, platform.position(player), concealed);
        } catch (IOException failure) {
            logger.accept("Could not store Moonbase logout position for " + id + ": " + failure.getMessage());
        }
    }

    public UUID teleportOffline(P player, UUID offline) throws IOException {
        return platform.find(offline) == null ? teleport(player, logout.publicPosition(offline, true)) : null;
    }

    TeleportPreferences teleportPreferences() {
        return preferences;
    }

    boolean teleportPreference(P player, String key) {
        return key.equals("tpauto") ? preferences.autoAccept(platform.id(player)) : preferences.allowsTeleport(platform.id(player));
    }

    void setTeleportPreference(P player, String key, boolean on) throws IOException {
        preferences.update(platform.id(player), key.equals("tpauto"), on);
    }

    public String teleportAction(P player, Type type, String value) {
        try {
            UUID token;
            switch (type) {
                case POSITION -> {
                    return platform.position(player).encode();
                }
                case PREVIOUS -> {
                    Previous saved = previous(player);
                    return saved == null ? "" : saved.token().toString();
                }
                case TELEPORT -> {
                    P target = platform.find(UUID.fromString(value));
                    token = target == null ? null : teleport(player, platform.position(target));
                }
                case TELEPORT_SAFE -> {
                    P target = platform.find(UUID.fromString(value));
                    if (target == null) {
                        return null;
                    }
                    Position destination = platform.position(target);
                    Landing landing = landing(player, destination);
                    if (landing == null) {
                        respond(player, LANDING_UNSAFE.key(), LANDING_UNSAFE.fallback());
                        return dev.tkkr.moonbase.link.BackendActions.UNSAFE;
                    }
                    token = teleport(player, landing.position());
                    if (token != null) {
                        landed(player, destination, landing);
                    }
                }
                case LANDING -> {
                    // Velocity asks before moving someone here from another server. The arrival check, which knows the
                    // moving player's game mode and flight, decides; this only spares them a pointless server switch.
                    Position here = platform.position(player);
                    var teleport = utilities().teleport();
                    return !teleport.safeLanding() || platform.safe(player, here, false)
                            || platform.nearestSafe(player, here, teleport.safeLandingRadius()) != null ? "" : null;
                }
                case TELEPORT_POSITION -> token = teleport(player, Position.decode(value));
                case TELEPORT_COORDINATES -> {
                    coordinates(player, value.split(" "));
                    return "";
                }
                case TELEPORT_OFFLINE -> token = teleportOffline(player, UUID.fromString(value));
                case TELEPORT_PRIVATE_LOGOUT -> {
                    UUID target = UUID.fromString(value);
                    token = platform.find(target) == null ? teleport(player, logout.read(target)) : null;
                }
                case TELEPORT_PUBLIC_LOGOUT -> {
                    UUID target = UUID.fromString(value);
                    P online = platform.find(target);
                    token = online == null || platform.concealed(online)
                            ? teleport(player, logout.publicPosition(target, false)) : null;
                }
                case TRAVEL_START -> {
                    if (!cooledDown(player)) {
                        return null;
                    }
                    int delay = warmupSeconds(player);
                    return delay == 0 ? "" : warmup(player, delay, null) + " " + delay * 1000L;
                }
                case TRAVEL_CHECK -> {
                    Warmup warmup = warmups.get(platform.id(player));
                    if (warmup == null || warmup.complete() != null || !warmup.token().equals(value)
                            || cancelled(player, warmup)) {
                        return null;
                    }
                    warmups.remove(platform.id(player), warmup);
                    return "";
                }
                case TRAVEL_DONE -> {
                    startCooldown(player);
                    return "";
                }
                case BACK -> {
                    Previous saved = previous(player);
                    token = saved != null && saved.token().toString().equals(value) ? teleport(player, saved.position()) : null;
                }
                default -> {
                    return null;
                }
            }
            return token == null ? null : token.toString();
        } catch (IOException failure) {
            logger.accept("Could not read Moonbase logout position: " + failure.getMessage());
            return null;
        }
    }

    boolean reserveRequest(P player) {
        long wait = requests.reserve(platform.id(player), platform.allowed(player, TeleportRequests.BYPASS)
                ? 0 : utilities().teleport().requestCooldownSeconds());
        if (wait > 0) {
            respond(player, "request-cooldown", TeleportRequests.COOLDOWN, Map.of("seconds", Long.toString(wait)));
        }
        return wait == 0;
    }

    void request(P player, String name, boolean here, boolean confirm) {
        requestTo(player, target(player, name), here, confirm);
    }

    void requestTo(P player, P recipient, boolean here, boolean confirm) {
        if (recipient == null || !platform.canSee(player, recipient)) return;
        UUID senderId = platform.id(player);
        UUID targetId = platform.id(recipient);
        if (senderId.equals(targetId) || !platform.canSee(recipient, player)) {
            respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return;
        }
        if (blocked(recipient, senderId, here)) {
            respond(player, "teleport-disabled", "<red><player> has teleportation disabled.</red>",
                    Map.of("player", platform.name(recipient)));
            return;
        }
        if (confirm && !reserveRequest(player)) {
            return;
        }
        int timeout = utilities().teleport().requestTimeoutSeconds();
        Request request = requests.create(senderId, targetId, here, timeout);
        if (!utilities().disabled("tpauto") && platform.allowed(recipient, "moonbase.command.tpauto")
                && !(here && confirmTravel(targetId)) && preferences.get(targetId).accepts(senderId, here)) {
            finish(recipient, request, true, true, true);
            return;
        }
        if (confirm) {
            respond(player, "request-sent", "<green>Request sent to <player>.</green>",
                    Map.of("player", platform.name(recipient)));
            respond(player, "request-cancel-hint", "<gray>To cancel this request, type "
                    + ClickArguments.run("/tpacancel <player>", "/tpacancel", "green") + ".</gray>",
                    Map.of("player", platform.name(recipient)));
        }
        respond(recipient, here ? "request-received-here" : "request-received",
                here ? "<yellow><player> has requested that you teleport to them.</yellow>"
                        : "<yellow><player> has requested to teleport to you.</yellow>",
                Map.of("player", platform.name(player)));
        respond(recipient, "request-accept-hint", "<gray>To teleport, type "
                + ClickArguments.run("/tpaccept <player>", "/tpaccept", "green") + ".</gray>",
                Map.of("player", platform.name(player)));
        respond(recipient, "request-deny-hint", "<gray>To deny this request, type "
                + ClickArguments.run("/tpdeny <player>", "/tpdeny", "green") + ".</gray>",
                Map.of("player", platform.name(player)));
        respond(recipient, "request-timeout", "<gray>This request will timeout after <seconds> seconds.</gray>",
                Map.of("seconds", Integer.toString(timeout)));
    }

    void answer(P player, String sender, boolean accept, boolean confirmed) {
        List<Request> incoming = requests.incoming(platform.id(player)).stream()
                .filter(request -> {
                    P found = platform.find(request.sender());
                    return found != null && platform.canSee(player, found) && (sender.isEmpty() || sender.equals("*")
                            || platform.name(found).equalsIgnoreCase(sender));
                }).toList();
        if (incoming.isEmpty()) {
            respond(player, "no-request", "<red>You do not have a pending request.</red>");
            return;
        }
        if (accept && !confirmed && confirmTravel(platform.id(player))
                && (sender.equals("*") ? incoming.stream().anyMatch(Request::here) : incoming.getFirst().here())) {
            String target = sender.equals("*") ? sender : platform.name(platform.find(incoming.getFirst().sender()));
            confirm(player, TravelDialogs.confirmation("tpaccept", target),
                    social.preferences(platform.id(player)).toCompletableFuture().join().getOrDefault("textmode", false));
            return;
        }
        if (!sender.equals("*")) {
            finish(player, incoming.getFirst(), accept, false, true);
            return;
        }
        long answered = incoming.stream().filter(request -> finish(player, request, accept, false, false)).count();
        Map<String, String> count = Map.of("count", Long.toString(answered));
        if (accept) {
            respond(player, "request-accepted-all", "<green>Accepted <count> pending teleport request(s).</green>", count);
        } else {
            respond(player, "request-denied-all", "<yellow>Denied <count> pending teleport request(s).</yellow>", count);
        }
    }

    /**
     * Answers a request, telling the requester and, when {@code confirm} is set, the recipient. Returns whether
     * the request was still pending and its requester still available.
     */
    private boolean finish(P recipient, Request request, boolean accept, boolean automatic, boolean confirm) {
        if (!requests.take(request)) {
            return false;
        }
        P requester = platform.find(request.sender());
        if (requester == null || !platform.canSee(requester, recipient) || !platform.canSee(recipient, requester)) {
            respond(recipient, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            return false;
        }
        Map<String, String> from = Map.of("player", platform.name(requester));
        Map<String, String> by = Map.of("player", platform.name(recipient));
        if (!accept || blocked(recipient, request.sender(), request.here())) {
            if (confirm) {
                respond(recipient, "request-denied", "<yellow>Teleport request denied.</yellow>");
            }
            respond(requester, "request-denied-sender", "<yellow><player> denied your teleport request.</yellow>", by);
            return true;
        }
        if (automatic) {
            respond(recipient, "request-accepted-auto",
                    "<green>Automatically accepted a teleport request from <player>.</green>", from);
            respond(requester, "request-accepted-sender-auto",
                    "<green><player> accepted your teleport request automatically.</green>", by);
        } else {
            if (confirm) {
                respond(recipient, "request-accepted", "<green>Teleport request accepted.</green>");
            }
            respond(requester, "request-accepted-sender", "<green><player> accepted your teleport request.</green>", by);
        }
        P moving = request.here() ? recipient : requester;
        P destination = request.here() ? requester : recipient;
        UUID destinationId = platform.id(destination);
        String movingName = platform.name(moving);
        travel(moving, () -> {
            P current = platform.find(destinationId);
            if (current != destination || !platform.canSee(moving, current)
                    || !platform.canSee(current, moving) || blocked(recipient, request.sender(), request.here())) return null;
            return platform.position(current);
        }, new Feedback("target-unavailable", "<red>That player is not online or cannot be targeted.</red>"),
                new Feedback("teleported-to-player", "<green>Teleported you to <player>.</green>",
                        Map.of("player", platform.name(destination))), () -> {
                    P current = platform.find(destinationId);
                    if (current != null) {
                        respond(current, "landing-unsafe-to-you",
                                "<red><player> could not teleport to you because there is no safe place to land near you.</red>",
                                Map.of("player", movingName));
                    }
                });
        return true;
    }

    private boolean moveToPlayer(P moving, P destination) {
        return move(moving, platform.position(destination),
                new Feedback("target-unavailable", "<red>That player is not online or cannot be targeted.</red>"),
                new Feedback("teleported-to-player", "<green>Teleported you to <player>.</green>",
                        Map.of("player", platform.name(destination))));
    }

    void cancel(P player, String name) {
        P selected = name.isEmpty() ? null : target(player, name);
        if (!name.isEmpty() && selected == null) {
            return;
        }
        List<Request> cancelled = requests.cancel(platform.id(player), selected == null ? null : platform.id(selected));
        if (cancelled.isEmpty()) {
            respond(player, "no-request", "<red>You do not have a pending request.</red>");
            return;
        }
        if (selected == null) {
            respond(player, "request-cancelled-all", "<yellow>All outstanding teleport requests cancelled.</yellow>");
        } else {
            respond(player, "request-cancelled-specific", "<yellow>Outstanding teleport request with <player> cancelled.</yellow>",
                    Map.of("player", platform.name(selected)));
        }
        for (Request request : cancelled) {
            P recipient = platform.find(request.target());
            if (recipient != null && platform.canSee(recipient, player)) {
                respond(recipient, "request-cancelled-receiver", "<yellow><player> cancelled their teleport request.</yellow>",
                        Map.of("player", platform.name(player)));
            }
        }
    }

    boolean confirmTravel(UUID player) {
        return social.preferences(player).toCompletableFuture().join().getOrDefault("tpconfirm", false);
    }

    private boolean blocked(P player, UUID sender, boolean here) {
        UUID recipient = platform.id(player);
        return teleportDisabled(player) || !accepts(recipient, sender, social.preferences(recipient).toCompletableFuture().join(), here);
    }

    boolean accepts(UUID recipient, UUID sender, Map<String, Boolean> prefs, boolean here) {
        String key = here ? "summons" : "visits";
        return prefs.getOrDefault(key, true) && RequestAudience.read(prefs, key).allows(prefs, sender,
                () -> RequestAudience.shared(social.memberships(recipient).toCompletableFuture().join(),
                        social.memberships(sender).toCompletableFuture().join()));
    }

    boolean teleportDisabled(P player) {
        return preferences != null && !preferences.allowsTeleport(platform.id(player));
    }

    void toggle(P player, String[] args, String command) throws IOException {
        var toggle = UtilityArguments.TeleportToggle.parse(args);
        if (toggle == null) {
            respond(player, "toggle-usage", "<red>Add on or off, or leave it out to toggle the current setting.</red>");
            return;
        }
        P target = player;
        if (toggle.player() != null) {
            if (!platform.allowed(player, "moonbase.command." + command + ".others")) {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                return;
            }
            target = target(player, toggle.player());
            if (target == null) {
                return;
            }
        }
        boolean next = preferences.update(platform.id(target), command.equals("tpauto"), toggle.value());
        toggled(target, command, next);
        if (!platform.id(target).equals(platform.id(player))) {
            String key = command + (next ? "-enabled" : "-disabled") + "-other";
            respond(player, key, toggleFallback(key), Map.of("player", platform.name(target)));
        }
    }

    /**
     * Moves {@code player} with one of their own travel commands, such as {@code /home}, after the teleport cooldown
     * and warmup. {@code destination} is read again when the warmup ends.
     */
    void travel(P player, Supplier<Position> destination, Feedback missing, Feedback arrived) {
        travel(player, destination, missing, arrived, null);
    }

    /**
     * Moves {@code player} like {@link #travel(Object, Supplier, Feedback, Feedback)}. When {@code unsafe} is not
     * null, the safe-landing check applies: before a warmup starts, so the player does not wait for nothing, and
     * again when it ends. {@code unsafe} runs after the player hears there is nowhere safe to land.
     */
    void travel(P player, Supplier<Position> destination, Feedback missing, Feedback arrived, Runnable unsafe) {
        if (!cooledDown(player)) {
            return;
        }
        Position planned = destination.get();
        if (planned == null) {
            respond(player, missing.key(), missing.fallback(), missing.values());
            return;
        }
        int delay = warmupSeconds(player);
        if (delay > 0 && unsafe != null && landing(player, planned) == null) {
            respond(player, LANDING_UNSAFE.key(), LANDING_UNSAFE.fallback());
            unsafe.run();
            return;
        }
        Runnable go = () -> {
            if (move(player, delay == 0 ? planned : destination.get(), missing, arrived, unsafe, true)) {
                startCooldown(player);
            }
        };
        if (delay == 0) {
            go.run();
        } else {
            warmup(player, delay, go);
        }
    }

    /** The {@code unsafe} action for a player's own trip, who hears about it themselves. */
    static final Runnable QUIETLY = () -> {
    };

    /** A destination that passed the safe-landing check, and whether the player must start flying to stay there. */
    private record Landing(Position position, boolean hover) {
    }

    /**
     * Applies the safe-landing check to {@code destination}: returns it when the player can stand there, or float
     * there because they may fly, else the nearest safe spot, else null. Players in creative or spectator mode, and
     * every player while the check is off, go to the destination unchanged.
     */
    private Landing landing(P player, Position destination) {
        var teleport = utilities().teleport();
        String mode = platform.current(player, "gamemode");
        if (!teleport.safeLanding() || "creative".equals(mode) || "spectator".equals(mode)
                || platform.safe(player, destination, true)) {
            return new Landing(destination, false);
        }
        if (platform.ability(player, "fly") && platform.safe(player, destination, false)) {
            return new Landing(destination, true);
        }
        Position nearest = platform.nearestSafe(player, destination, teleport.safeLandingRadius());
        return nearest == null ? null : new Landing(nearest, false);
    }

    /** Finishes a safe landing: starts the player flying when they need to, and says when the spot moved. */
    private void landed(P player, Position destination, Landing landing) {
        if (landing.hover()) {
            platform.gameplay(player, "hover", 0);
        }
        if (!landing.position().equals(destination)) {
            respond(player, LANDING_ADJUSTED.key(), LANDING_ADJUSTED.fallback());
        }
    }

    /** Tells the player and returns false while their teleport cooldown is running. */
    private boolean cooledDown(P player) {
        Long until = cooldowns.get(platform.id(player));
        long remaining = until == null ? 0 : until - clock.millis();
        if (remaining <= 0 || platform.allowed(player, "moonbase.bypass.teleport_cooldown")) {
            return true;
        }
        respond(player, "teleport-cooldown", "<red>You must wait <seconds> more second(s) before teleporting again.</red>",
                Map.of("seconds", Long.toString((remaining + 999) / 1000)));
        return false;
    }

    private void startCooldown(P player) {
        int seconds = utilities().teleport().cooldownSeconds();
        if (seconds == 0 || platform.allowed(player, "moonbase.bypass.teleport_cooldown")) {
            return;
        }
        long now = clock.millis();
        if (cooldowns.size() >= 256) {
            cooldowns.values().removeIf(until -> until <= now);
        }
        cooldowns.put(platform.id(player), now + seconds * 1000L);
    }

    private int warmupSeconds(P player) {
        int delay = utilities().teleport().delaySeconds();
        return delay == 0 || platform.allowed(player, "moonbase.bypass.teleport_delay") ? 0 : delay;
    }

    /** Starts a warmup, replacing any the player already has, and returns its token. */
    private String warmup(P player, int seconds, Runnable complete) {
        UUID id = platform.id(player);
        Warmup warmup = new Warmup(UUID.randomUUID().toString(), platform.position(player),
                clock.millis() + seconds * 1000L, complete);
        warmups.put(id, warmup);
        Map<String, String> values = Map.of("seconds", Integer.toString(seconds));
        if (utilities().teleport().cancelOnMove()) {
            respond(player, "teleport-warmup-still", "<gray>Teleporting in <seconds> second(s). Don't move.</gray>", values);
        } else {
            respond(player, "teleport-warmup", "<gray>Teleporting in <seconds> second(s).</gray>", values);
        }
        platform.schedule(Math.min(250, seconds * 1000L), () -> sample(id, warmup));
        return warmup.token();
    }

    /** Checks a warmup for movement, finishing it at its deadline. Velocity confirms its own warmups. */
    private void sample(UUID id, Warmup warmup) {
        if (warmups.get(id) != warmup) {
            return;
        }
        P player = platform.find(id);
        if (player == null) {
            warmups.remove(id, warmup);
            return;
        }
        if (cancelled(player, warmup)) {
            return;
        }
        long now = clock.millis();
        if (now < warmup.deadline()) {
            platform.schedule(Math.min(250, warmup.deadline() - now), () -> sample(id, warmup));
        } else if (warmup.complete() != null) {
            warmups.remove(id, warmup);
            warmup.complete().run();
        } else if (now < warmup.deadline() + 10_000) {
            platform.schedule(250, () -> sample(id, warmup));
        } else {
            warmups.remove(id, warmup);
        }
    }

    /** Cancels the warmup and tells the player when they moved during it. */
    private boolean cancelled(P player, Warmup warmup) {
        if (!utilities().teleport().cancelOnMove() || !moved(warmup.start(), platform.position(player))) {
            return false;
        }
        warmups.remove(platform.id(player), warmup);
        respond(player, "teleport-warmup-cancelled", "<red>Teleport cancelled because you moved.</red>");
        return true;
    }

    /** Reports a move off the spot, allowing a jump in place and turning the head. */
    private static boolean moved(Position from, Position to) {
        double x = from.x() - to.x();
        double z = from.z() - to.z();
        return !from.world().equals(to.world()) || x * x + z * z > 0.25 || Math.abs(from.y() - to.y()) > 1.5;
    }

    /** Teleports the player and reports the destination, or the {@code missing} feedback when there is none. */
    boolean move(P player, Position position, Feedback missing, Feedback arrived) {
        return move(player, position, missing, arrived, null, true);
    }

    /**
     * Teleports the player like {@link #move(Object, Position, Feedback, Feedback)}, applying the safe-landing check
     * when {@code unsafe} is not null. When there is nowhere safe to land, the player hears so if {@code tell} is
     * set, and then {@code unsafe} runs. Leave {@code tell} unset when someone else is moving the player.
     */
    boolean move(P player, Position position, Feedback missing, Feedback arrived, Runnable unsafe,
                         boolean tell) {
        if (position == null) {
            respond(player, missing.key(), missing.fallback(), missing.values());
            return false;
        }
        Landing landing = unsafe == null ? new Landing(position, false) : landing(player, position);
        if (landing == null) {
            if (tell) {
                respond(player, LANDING_UNSAFE.key(), LANDING_UNSAFE.fallback());
            }
            unsafe.run();
            return false;
        }
        if (teleport(player, landing.position()) != null) {
            respond(player, arrived.key(), arrived.fallback(), with(arrived.values(), place(landing.position())));
            landed(player, position, landing);
            return true;
        }
        respond(player, "teleport-failed", "<red>Unable to teleport to that destination.</red>");
        return false;
    }

    void direct(P player, String command, String[] args) {
        if (command.equals("tp") && args.length >= 3) {
            if (platform.allowed(player, "moonbase.command.tppos")) {
                coordinates(player, args);
            } else {
                respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
            }
            return;
        }
        PlayerActivity.View known = activity != null && command.equals("tp") && args.length == 1
                ? activity.find(args[0]) : null;
        if (known != null && offlineView(player, known) != null
                && platform.allowed(player, "moonbase.command.tpoffline")) {
            try {
                offline(player, args);
            } catch (IOException failure) {
                respond(player, "storage-error", "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>");
            }
            return;
        }
        if (command.equals("tpall")) {
            respond(player, "teleporting-all", "<green>Teleporting all players...</green>");
        }
        DirectTeleports.execute(player, command, args, platform.players(), name -> {
            List<P> found = matches(player, name);
            return found.size() == 1 ? found.getFirst() : null;
        }, platform::canSee, this::teleportDisabled,
                platform.allowed(player, "moonbase.command." + command + ".others"), (moving, destination) -> {
                    if (moveToPlayer(moving, destination) && !same(moving, player) && !command.equals("tpall")) {
                        respond(player, "teleported-other-to-player", "<green>Teleported <player> to <target>.</green>",
                                Map.of("player", platform.name(moving), "target", platform.name(destination)));
                    }
                }, reason -> {
            switch (reason) {
                case USAGE -> respond(player, "direct-teleport-usage",
                        "<red>Name the destination player and, for commands that move someone else, the player to move.</red>");
                case NO_PERMISSION -> respond(player, "no-permission", "<red>You do not have permission to do that.</red>");
                case UNAVAILABLE -> respond(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>");
            }
        });
    }

    public boolean coordinates(P player, String[] args) {
        if (args.length >= 3 && args.length <= 6) {
            Position here = platform.position(player);
            try {
                double x = coordinate(args[0], here.x());
                double y = coordinate(args[1], here.y());
                double z = coordinate(args[2], here.z());
                float yaw = args.length >= 5 ? (float) coordinate(args[3], here.yaw()) : here.yaw();
                float pitch = args.length >= 5 ? (float) coordinate(args[4], here.pitch()) : here.pitch();
                if (args.length == 4 || args.length == 6) {
                    Position destination = platform.world(player, args[args.length - 1], false);
                    if (destination == null) {
                        respond(player, "world-missing", "<red>That world does not exist or has no safe place to land.</red>");
                        return false;
                    }
                    here = destination;
                }
                if (Math.abs(x) <= 30_000_000 && Math.abs(y) <= 30_000_000 && Math.abs(z) <= 30_000_000) {
                    return move(player, new Position(here.world(), x, y, z, yaw, Math.clamp(pitch, -90, 90)),
                            new Feedback("world-missing", "<red>That world does not exist or has no safe place to land.</red>"),
                            new Feedback("teleported-coordinates", "<green>Teleported you to <coords> in <world>.</green>"));
                }
            } catch (IllegalArgumentException ignored) {
            }
        }
        respond(player, "coordinate-usage", "<red>Usage: "
                + ClickArguments.suggest("/tppos ", "/tppos [x y z] [yaw pitch] [world]") + "</red>");
        return false;
    }

    private static double coordinate(String argument, double current) {
        if (!argument.startsWith("~")) {
            return Double.parseDouble(argument);
        }
        return current + (argument.length() == 1 ? 0 : Double.parseDouble(argument.substring(1)));
    }

    private PlayerActivity.View offlineView(P player, PlayerActivity.View known) {
        P target = platform.find(known.id());
        boolean visible = target == null ? platform.allowed(player, VANISH_SEE) : platform.canSee(player, target);
        return known.logout(target != null, visible);
    }

    void offline(P player, String[] args) throws IOException {
        PlayerActivity.View known = activity == null || args.length != 1 ? null : activity.find(args[0]);
        PlayerActivity.View view = known == null ? null : offlineView(player, known);
        Position saved = null;
        if (view != null) {
            saved = view.hidden() ? logout.read(view.id()) : logout.publicPosition(view.id(), !known.hidden());
        }
        move(player, saved,
                new Feedback("offline-location-missing", "<red>Unable to find the last known position of <player>.</red>",
                        Map.of("player", args.length == 0 ? "" : args[0])),
                new Feedback("teleported-offline", "<green>Teleported you to <player>'s logout location at <coords> in <world>.</green>",
                        Map.of("player", view == null ? "" : view.name())));
    }
}
