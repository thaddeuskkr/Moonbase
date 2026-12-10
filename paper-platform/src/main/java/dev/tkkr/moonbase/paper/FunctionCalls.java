package dev.tkkr.moonbase.paper;

import org.bukkit.Bukkit;

import java.lang.reflect.Field;

/**
 * Tells whether the command being executed comes from a function. Vanilla runs a typed command at frame depth 0 and
 * each function body one frame deeper, so a deeper frame means a function, whoever runs it. The server's command
 * execution state is not part of the Paper API, so it is read reflectively; if it cannot be read, every command counts
 * as typed.
 */
final class FunctionCalls {
    private static final ThreadLocal<?> CURRENT;
    private static final Field DEPTH;

    static {
        ThreadLocal<?> current = null;
        Field depth = null;
        try {
            ClassLoader server = Bukkit.getServer().getClass().getClassLoader();
            Field field = Class.forName("net.minecraft.commands.Commands", false, server)
                    .getDeclaredField("CURRENT_EXECUTION_CONTEXT");
            field.setAccessible(true);
            current = (ThreadLocal<?>) field.get(null);
            depth = Class.forName("net.minecraft.commands.execution.ExecutionContext", false, server)
                    .getDeclaredField("currentFrameDepth");
            depth.setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            Bukkit.getLogger().warning("[Moonbase] Moonbase cannot tell functions apart from typed commands; "
                    + "functions run by players may use Moonbase's versions of vanilla commands: " + unavailable);
            current = null;
            depth = null;
        }
        CURRENT = current;
        DEPTH = depth;
    }

    private FunctionCalls() {
    }

    static boolean running() {
        if (CURRENT == null) {
            return false;
        }
        Object context = CURRENT.get();
        try {
            return context != null && DEPTH.getInt(context) > 0;
        } catch (IllegalAccessException unavailable) {
            return false;
        }
    }
}
