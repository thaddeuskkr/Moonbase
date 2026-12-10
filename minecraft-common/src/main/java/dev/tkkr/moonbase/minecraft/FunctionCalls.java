package dev.tkkr.moonbase.minecraft;

import net.minecraft.commands.Commands;
import net.minecraft.commands.execution.ExecutionContext;
import org.slf4j.LoggerFactory;

import java.lang.reflect.Field;

/**
 * Tells whether the command being executed comes from a function. Vanilla runs a typed command at frame depth 0 and
 * each function body one frame deeper, so a deeper frame means a function, whoever runs it. Neither value is public,
 * so both are read reflectively; if they cannot be read, every command counts as typed.
 */
final class FunctionCalls {
    private static final ThreadLocal<?> CURRENT;
    private static final Field DEPTH;

    static {
        ThreadLocal<?> current = null;
        Field depth = null;
        try {
            Field field = Commands.class.getDeclaredField("CURRENT_EXECUTION_CONTEXT");
            field.setAccessible(true);
            current = (ThreadLocal<?>) field.get(null);
            depth = ExecutionContext.class.getDeclaredField("currentFrameDepth");
            depth.setAccessible(true);
        } catch (ReflectiveOperationException | RuntimeException unavailable) {
            LoggerFactory.getLogger("Moonbase").warn("Moonbase cannot tell functions apart from typed commands; "
                    + "functions run by players may use Moonbase's versions of vanilla commands", unavailable);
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
