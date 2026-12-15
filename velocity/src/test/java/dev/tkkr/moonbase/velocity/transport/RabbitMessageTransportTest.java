package dev.tkkr.moonbase.velocity.transport;

import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConfirmCallback;
import com.rabbitmq.client.ShutdownSignalException;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.RouteKind;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class RabbitMessageTransportTest {
    private final ArrayDeque<Channel> channels = new ArrayDeque<>();
    private final List<String> events = new ArrayList<>();
    private final Connection connection = stub(Connection.class, (proxy, method, args) -> switch (method.getName()) {
        case "createChannel" -> channels.remove();
        case "isOpen" -> true;
        case "close" -> events.add("closed");
        default -> null;
    });
    private ConfirmCallback ack;
    private ConfirmCallback nack;
    private boolean automatic = true;
    private final AppConfig.RabbitMq config = new AppConfig.RabbitMq();
    private final RabbitMessageTransport transport =
            new RabbitMessageTransport(config, "velocity-1", Runnable::run);

    @Test
    void replacesClosedPublisherWithoutRetryingAnUncertainMessage() throws Exception {
        channels.add(publisher("first", true));
        channels.add(consumer(false));
        channels.add(publisher("second", false));
        transport.start(connection, message -> {});
        assertThrows(CompletionException.class, () -> transport.publish(message()).toCompletableFuture().join());
        transport.publish(message()).toCompletableFuture().join();
        assertEquals(List.of("first confirms", "first publish", "second confirms", "second publish"), events);
        transport.close();
    }

    @Test
    void pipelinesPublishesAndMatchesIndividualAndMultipleConfirms() throws Exception {
        automatic = false;
        channels.add(publisher("first", false));
        channels.add(consumer(false));
        transport.start(connection, message -> {});
        var first = transport.publish(message()).toCompletableFuture();
        var second = transport.publish(message()).toCompletableFuture();
        var third = transport.publish(message()).toCompletableFuture();
        assertFalse(first.isDone());
        assertEquals(4, events.size());
        nack.handle(2, false);
        assertThrows(CompletionException.class, second::join);
        assertFalse(first.isDone());
        assertFalse(third.isDone());
        ack.handle(3, true);
        first.get(1, TimeUnit.SECONDS);
        third.get(1, TimeUnit.SECONDS);
        transport.close();
    }

    @Test
    void lateConfirmationDoesNotCompleteTheNextPublish() throws Exception {
        automatic = false;
        channels.add(publisher("first", false));
        channels.add(consumer(false));
        transport.start(connection, message -> {});
        config.publishConfirmTimeoutMillis = 50;
        var first = transport.publish(message()).toCompletableFuture();
        assertThrows(CompletionException.class, first::join);
        config.publishConfirmTimeoutMillis = 5000;
        var second = transport.publish(message()).toCompletableFuture();
        ack.handle(1, false);
        assertFalse(second.isDone());
        ack.handle(2, false);
        second.get(1, TimeUnit.SECONDS);
        transport.close();
    }

    @Test
    void reportsExclusiveConsumerConflictAndClosesPartialStartup() {
        channels.add(publisher("first", false));
        channels.add(consumer(true));
        var error = assertThrows(RabbitMessageTransport.ConsumerConflict.class,
                () -> transport.start(connection, message -> {}));
        assertTrue(error.getMessage().contains("instance-id"));
        assertTrue(error.getMessage().contains("velocity-1"));
        assertEquals("closed", events.getLast());
    }

    @Test
    void retriesConsumerRecoveryOnlyWhileTheOldExclusiveConsumerLingers() {
        var refused = new AMQP.Channel.Close.Builder().replyCode(AMQP.ACCESS_REFUSED)
                .replyText("queue in exclusive use").classId(60).methodId(20).build();
        var missing = new AMQP.Channel.Close.Builder().replyCode(AMQP.NOT_FOUND)
                .replyText("no queue").classId(60).methodId(20).build();
        assertTrue(RabbitMessageTransport.accessRefused(
                new IOException(new ShutdownSignalException(false, false, refused, null))));
        assertFalse(RabbitMessageTransport.accessRefused(
                new IOException(new ShutdownSignalException(false, false, missing, null))));
        assertFalse(RabbitMessageTransport.accessRefused(new IOException("connection reset")));
        // Recovery must outlast the broker's detection of the dead connection: two missed 30-second heartbeats.
        assertTrue(RabbitMessageTransport.CONSUMER_RECOVERY_ATTEMPTS
                * RabbitMessageTransport.CONSUMER_RECOVERY_BACKOFF_MILLIS > 60_000);
    }

    private Channel publisher(String name, boolean close) {
        return stub(Channel.class, new InvocationHandler() {
            boolean open = true;
            long sequence = 1;

            @Override
            public Object invoke(Object proxy, java.lang.reflect.Method method, Object[] args) throws Exception {
                switch (method.getName()) {
                    case "isOpen" -> { return open; }
                    case "confirmSelect" -> events.add(name + " confirms");
                    case "addConfirmListener" -> {
                        ack = (ConfirmCallback) args[0];
                        nack = (ConfirmCallback) args[1];
                    }
                    case "getNextPublishSeqNo" -> { return sequence; }
                    case "basicPublish" -> {
                        events.add(name + " publish");
                        if (close) {
                            open = false;
                            throw new IOException("Channel closed");
                        }
                        if (automatic) {
                            ack.handle(sequence, false);
                        }
                        sequence++;
                    }
                }
                return null;
            }
        });
    }

    private Channel consumer(boolean conflict) {
        return stub(Channel.class, (proxy, method, args) -> {
            if (method.getName().equals("basicConsume")) {
                assertEquals("moonbase.velocity.velocity-1", args[0]);
                assertEquals(false, args[1]);
                assertEquals(true, args[4]);
                if (conflict) {
                    var close = new AMQP.Channel.Close.Builder().replyCode(AMQP.ACCESS_REFUSED)
                            .replyText("queue in exclusive use").classId(60).methodId(20).build();
                    throw new IOException(new ShutdownSignalException(false, false, close, proxy));
                }
            }
            return null;
        });
    }

    private static <T> T stub(Class<T> type, InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type}, handler));
    }

    private static ApprovedMessage message() {
        return new ApprovedMessage(UUID.randomUUID(), Instant.now(), RouteKind.CHANNEL,
                "global", "Global", "global", ChannelScope.GLOBAL, UUID.randomUUID(),
                "Alice", "origin", "", "", "hello", Set.of(), null, Set.of());
    }
}
