package dev.tkkr.moonbase.velocity.service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.function.Supplier;

/** Runs asynchronous outbound chat work in submission order for each sender. */
final class PerSenderTaskQueue {
    enum RejectionReason {
        FULL,
        EXPIRED
    }

    static final class QueueRejectedException extends RuntimeException {
        private final RejectionReason reason;

        private QueueRejectedException(RejectionReason reason, String message) {
            super(message);
            this.reason = reason;
        }

        RejectionReason reason() {
            return reason;
        }
    }

    /** The running operation's hold on its sender's queue. */
    interface Lease {
        /** Returns false once the operation has expired and the queue has moved on. */
        boolean active();

        /**
         * Stops the expiry timer before an irreversible step such as publishing. Returns false if the operation has
         * already expired, in which case the step must not run.
         */
        boolean commit();
    }

    private static final int RUNNING = 0;
    private static final int COMMITTED = 1;
    private static final int EXPIRED = 2;

    private enum Admission {
        START, WAIT, FULL, RETIRED
    }

    private static final class SerialQueue {
        private final ArrayDeque<Runnable> waiting = new ArrayDeque<>();
        private boolean running;
        private boolean removeWhenIdle;
        private boolean retired;

        private synchronized Admission submit(Runnable task, int maxPending) {
            if (retired) {
                return Admission.RETIRED;
            }
            if (!running) {
                running = true;
                return Admission.START;
            }
            if (waiting.size() >= maxPending) {
                return Admission.FULL;
            }
            waiting.addLast(task);
            return Admission.WAIT;
        }

        private boolean finished() {
            Runnable next;
            synchronized (this) {
                next = waiting.pollFirst();
                if (next == null) {
                    running = false;
                    retired = removeWhenIdle;
                    return retired;
                }
            }
            next.run();
            return false;
        }

        private synchronized boolean removeWhenIdle() {
            removeWhenIdle = true;
            if (!running) {
                retired = true;
            }
            return retired;
        }
    }

    private final Map<UUID, SerialQueue> queues = new ConcurrentHashMap<>();
    private final Clock clock;
    private volatile int maxPending;
    private volatile Duration maxAge;

    PerSenderTaskQueue() {
        this(8, Duration.ofSeconds(5), Clock.systemUTC());
    }

    PerSenderTaskQueue(int maxPending, Duration maxAge, Clock clock) {
        this.clock = java.util.Objects.requireNonNull(clock, "clock");
        reconfigure(maxPending, maxAge);
    }

    void reconfigure(int maxPending, Duration maxAge) {
        if (maxPending < 1) {
            throw new IllegalArgumentException("maxPending must be positive");
        }
        if (maxAge.isZero() || maxAge.isNegative()) {
            throw new IllegalArgumentException("maxAge must be positive");
        }
        this.maxPending = maxPending;
        this.maxAge = maxAge;
    }

    <T> CompletionStage<T> submit(UUID senderId, Supplier<? extends CompletionStage<T>> operation) {
        return submit(senderId, lease -> operation.get());
    }

    <T> CompletionStage<T> submit(UUID senderId, Function<Lease, ? extends CompletionStage<T>> operation) {
        CompletableFuture<T> result = new CompletableFuture<>();
        Instant submittedAt = clock.instant();
        while (true) {
            SerialQueue queue = queues.computeIfAbsent(senderId, ignored -> new SerialQueue());
            Runnable work = () -> run(senderId, queue, operation, submittedAt, result);
            switch (queue.submit(work, maxPending)) {
                case START -> work.run();
                case WAIT -> { }
                case FULL -> result.completeExceptionally(new QueueRejectedException(
                        RejectionReason.FULL, "Too many chat messages are already queued for this sender"));
                case RETIRED -> {
                    queues.remove(senderId, queue);
                    continue;
                }
            }
            return result;
        }
    }

    private <T> void run(UUID senderId, SerialQueue queue, Function<Lease, ? extends CompletionStage<T>> operation,
                         Instant submittedAt, CompletableFuture<T> result) {
        Instant deadline = submittedAt.plus(maxAge);
        Duration remaining = Duration.between(clock.instant(), deadline);
        if (!remaining.isPositive()) {
            result.completeExceptionally(expired());
            finish(senderId, queue);
            return;
        }
        // Own the timeout independently of both the caller and the upstream stage. Only the winner advances
        // the queue, even if a timed-out lookup eventually completes. Once the operation commits, for example by
        // publishing, it runs to completion so the sender is never told a delivered message failed.
        CompletableFuture<T> running = new CompletableFuture<>();
        AtomicInteger state = new AtomicInteger(RUNNING);
        Runnable expire = () -> {
            if (state.compareAndSet(RUNNING, EXPIRED)) running.completeExceptionally(expired());
        };
        Lease lease = new Lease() {
            @Override
            public boolean active() {
                // A busy executor may run the timeout late. Still enforce the deadline before publishing.
                if (state.get() == RUNNING && !clock.instant().isBefore(deadline)) expire.run();
                return state.get() != EXPIRED;
            }

            @Override
            public boolean commit() {
                return active() && (state.compareAndSet(RUNNING, COMMITTED) || state.get() == COMMITTED);
            }
        };
        running.whenComplete((value, error) -> {
            if (error == null) {
                result.complete(value);
            } else {
                result.completeExceptionally(AsyncFailures.unwrap(error));
            }
            finish(senderId, queue);
        });
        CompletableFuture.delayedExecutor(remaining.toNanos(), TimeUnit.NANOSECONDS).execute(expire);
        try {
            operation.apply(lease).whenComplete((value, error) -> {
                if (!lease.commit()) return;
                if (error == null) {
                    running.complete(value);
                } else {
                    running.completeExceptionally(error);
                }
            });
        } catch (Throwable error) {
            if (lease.commit()) running.completeExceptionally(error);
        }
    }

    private static QueueRejectedException expired() {
        return new QueueRejectedException(RejectionReason.EXPIRED, "Chat message expired during processing");
    }

    void remove(UUID senderId) {
        queues.computeIfPresent(senderId,
                (ignored, queue) -> queue.removeWhenIdle() ? null : queue);
    }

    private void finish(UUID senderId, SerialQueue queue) {
        if (queue.finished()) {
            queues.remove(senderId, queue);
        }
    }
}
