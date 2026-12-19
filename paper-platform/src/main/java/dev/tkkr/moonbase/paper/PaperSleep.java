package dev.tkkr.moonbase.paper;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import org.bukkit.World;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Paper's sleepingIgnored adds a sleeper, which can skip the night too early below 100%.
 * Filter both native checks instead. Keep the world's original tracker while anyone is AFK
 * and put it back when the last one returns. All calls run on the game thread.
 */
final class PaperSleep extends SleepStatus {
    private final SleepStatus original;
    private final Set<UUID> away = new HashSet<>();

    private PaperSleep(SleepStatus original) {
        this.original = original;
    }

    static void change(World world, UUID id, boolean afk) throws ReflectiveOperationException {
        Object level = world.getClass().getMethod("getHandle").invoke(world);
        Class<?> serverLevel = Class.forName("net.minecraft.server.level.ServerLevel");
        Field field = serverLevel.getDeclaredField("sleepStatus");
        field.setAccessible(true);
        SleepStatus current = (SleepStatus) field.get(level);
        if (current instanceof PaperSleep sleep) {
            if (afk) sleep.away.add(id);
            else sleep.away.remove(id);
            if (sleep.away.isEmpty()) field.set(level, sleep.original);
        } else if (afk) {
            if (current.getClass() != SleepStatus.class) {
                throw new IllegalStateException("Another plugin replaced the sleep tracker");
            }
            PaperSleep sleep = new PaperSleep(current);
            sleep.away.add(id);
            field.set(level, sleep);
        } else {
            return;
        }
        serverLevel.getMethod("updateSleepingPlayerList").invoke(level);
    }

    private List<ServerPlayer> eligible(List<ServerPlayer> players) {
        return players.stream().filter(player -> !away.contains(player.getUUID())).toList();
    }

    @Override
    public boolean update(List<ServerPlayer> players) {
        return super.update(eligible(players));
    }

    @Override
    public boolean areEnoughDeepSleeping(int percentage, List<ServerPlayer> players) {
        return super.areEnoughDeepSleeping(percentage, eligible(players));
    }
}
