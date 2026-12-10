package dev.tkkr.moonbase.link;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.LongSupplier;

/** Platform-neutral log sink with per-topic rate limiting for repeated link diagnostics. */
public final class MoonbaseLog {
    public static final MoonbaseLog NONE = new MoonbaseLog(message -> {}, message -> {});
    private static final long INTERVAL_NANOS = Duration.ofMinutes(1).toNanos();

    private final Consumer<String> info;
    private final Consumer<String> warn;
    private final LongSupplier clock;
    private final Map<String, Long> lastWarned = new ConcurrentHashMap<>();

    public MoonbaseLog(Consumer<String> info, Consumer<String> warn) {
        this(info, warn, System::nanoTime);
    }

    MoonbaseLog(Consumer<String> info, Consumer<String> warn, LongSupplier clock) {
        this.info = info;
        this.warn = warn;
        this.clock = clock;
    }

    public void info(String message) {
        info.accept(message);
    }

    public void warn(String message) {
        warn.accept(message);
    }

    /** Logs a warning at most once a minute for {@code topic}, so a misconfigured peer cannot flood the console. */
    public void warnLimited(String topic, String message) {
        long now = clock.getAsLong();
        Long previous = lastWarned.get(topic);
        if (previous != null && now - previous < INTERVAL_NANOS) {
            return;
        }
        if (lastWarned.size() >= 256) {
            lastWarned.values().removeIf(at -> now - at >= INTERVAL_NANOS);
        }
        lastWarned.put(topic, now);
        warn.accept(message);
    }
}
