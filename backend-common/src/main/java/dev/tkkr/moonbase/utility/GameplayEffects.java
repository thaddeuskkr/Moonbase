package dev.tkkr.moonbase.utility;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Applied on the backend game thread. Only personal effects and active combat timers need updates. */
final class GameplayEffects<P> {
    private static final class State {
        Gameplay options = Gameplay.DEFAULT;
        Map<String, String> low = Map.of();
        String world;
        long combatUntil;
    }

    private final Map<UUID, State> active = new HashMap<>();
    private final UtilityCommands<P> commands;

    GameplayEffects(UtilityCommands<P> commands) {
        this.commands = commands;
    }

    void apply(P player, Gameplay next) {
        var platform = commands.platform;
        UUID id = platform.id(player);
        State state = active.get(id);
        if (state == null && next.equals(Gameplay.DEFAULT)) return;
        if (state == null) {
            state = new State();
            active.put(id, state);
        }
        Gameplay before = state.options;
        if (before.equals(next)) return;
        state.options = next;
        if (before.time() != next.time() || before.weather() != next.weather()) {
            state.world = platform.position(player).world();
            platform.environment(player, before, next);
        }
        if (before.coordinates() != next.coordinates() || !before.extras().equals(next.extras()) && (before.hasHud() || next.hasHud())
                || (before.combat() != next.combat() && state.combatUntil != 0)) {
            hud(player, state);
        }
        if (before.warnAt() != next.warnAt()) state.low = Map.of();
        if (next.equals(Gameplay.DEFAULT) && state.combatUntil == 0) active.remove(id);
    }

    void countdown(P player, long expires) {
        UUID id = commands.platform.id(player);
        var state = active.computeIfAbsent(id, ignored -> new State());
        state.combatUntil = expires;
        if (state.options.combat() == Gameplay.Combat.SHOW) hud(player, state);
        if (expires == 0 && state.options.equals(Gameplay.DEFAULT)) active.remove(id);
    }

    boolean enabled(UUID id, String key) {
        State state = active.get(id);
        return state != null && state.options.extras().contains(key);
    }

    private static final String[] DIRECTIONS = {"S", "SW", "W", "NW", "N", "NE", "E", "SE"};

    static String heading(float yaw) {
        return DIRECTIONS[Math.floorMod(Math.round(yaw / 45), DIRECTIONS.length)];
    }

    static String clock(long ticks) {
        int minutes = (Math.floorMod(ticks, 24000) + 6000) % 24000 * 60 / 1000;
        return (minutes < 600 ? "0" : "") + minutes / 60 + ":" + (minutes % 60 < 10 ? "0" : "") + minutes % 60;
    }

    private void hud(P player, State state) {
        var options = state.options;
        var fields = options.extras();
        boolean compact = fields.contains("direction") || fields.contains("biome") || fields.contains("clock");
        var line = new java.util.StringJoiner(compact ? " · " : "   ·   ");
        if (options.coordinates() || fields.contains("direction")) {
            var pos = commands.platform.position(player);
            if (options.coordinates()) {
                String separator = compact ? "/" : "  /  ";
                String xyz = (int) Math.floor(pos.x()) + separator + (int) Math.floor(pos.y())
                        + separator + (int) Math.floor(pos.z());
                line.add(compact ? xyz : "X/Y/Z   " + xyz);
            }
            if (fields.contains("direction")) line.add(heading(pos.yaw()));
        }
        if (fields.contains("biome")) {
            String biome = commands.platform.biome(player).replace('_', ' ');
            if (!biome.isEmpty()) line.add(Character.toUpperCase(biome.charAt(0)) + biome.substring(1));
        }
        if (fields.contains("clock")) line.add(clock(commands.platform.time(player)));
        if (state.combatUntil != 0 && state.options.combat() == Gameplay.Combat.SHOW) {
            long seconds = Math.ceilDiv(state.combatUntil - commands.clock.millis(), 1000L);
            if (seconds > 0) line.add("Combat: " + seconds + "s");
        }
        commands.platform.actionBar(player, line.toString());
    }

    void tick() {
        if (active.isEmpty()) return;
        var platform = commands.platform;
        for (var entry : active.entrySet()) {
            P player = platform.find(entry.getKey());
            if (player == null) continue;
            State state = entry.getValue();
            Gameplay options = state.options;
            if (options.hasHud() || (state.combatUntil != 0 && options.combat() == Gameplay.Combat.SHOW)) {
                hud(player, state);
            }
            if (options.time() != Gameplay.Time.SERVER || options.weather() != Gameplay.Weather.SERVER) {
                var pos = platform.position(player);
                if (state.world != null && !state.world.equals(pos.world())) {
                    state.world = pos.world();
                    platform.environment(player, Gameplay.DEFAULT, options);
                }
            }
            if (options.warnAt() > 0) {
                Map<String, String> low = null;
                for (var gear : platform.gear(player)) {
                    if (gear.max() <= 0 || 100L * gear.remaining() > (long) options.warnAt() * gear.max()) continue;
                    if (low == null) low = new HashMap<>();
                    low.put(gear.slot(), gear.item());
                    if (gear.item().equals(state.low.get(gear.slot()))) continue;
                    long percent = Math.ceilDiv(100L * gear.remaining(), gear.max());
                    commands.respond(player, "durability-warning",
                            "<yellow><item> has <percent>% durability left (<remaining>/<max>).</yellow>",
                            Map.of("item", gear.name(), "percent", Long.toString(percent),
                                    "remaining", Integer.toString(gear.remaining()), "max", Integer.toString(gear.max())));
                }
                state.low = low == null ? Map.of() : low;
            }
        }
    }

    void forget(UUID id) {
        active.remove(id);
    }

    void clear() {
        for (UUID id : java.util.List.copyOf(active.keySet())) {
            P player = commands.platform.find(id);
            if (player != null) apply(player, Gameplay.DEFAULT);
        }
        active.clear();
    }
}
