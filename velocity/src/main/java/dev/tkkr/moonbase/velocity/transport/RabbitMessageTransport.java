package dev.tkkr.moonbase.velocity.transport;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;
import com.rabbitmq.client.DeliverCallback;
import com.rabbitmq.client.ShutdownSignalException;
import com.rabbitmq.client.impl.recovery.TopologyRecoveryRetryHandlerBuilder;
import com.rabbitmq.client.impl.recovery.TopologyRecoveryRetryLogic;
import dev.tkkr.moonbase.core.model.ApprovedMessage;
import dev.tkkr.moonbase.core.service.MessageTransport;
import dev.tkkr.moonbase.velocity.config.AppConfig;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Consumer;

public final class RabbitMessageTransport implements MessageTransport {
    /**
     * After a network failure, RabbitMQ keeps the old exclusive consumer until it notices the dead connection, which
     * takes up to two missed heartbeats. Recovery retries the consumer for longer than that.
     */
    static final int CONSUMER_RECOVERY_ATTEMPTS = 24;
    static final long CONSUMER_RECOVERY_BACKOFF_MILLIS = 5_000;

    public static final class ConsumerConflict extends IOException {
        ConsumerConflict(String queue, IOException cause) {
            super("RabbitMQ refused exclusive consumption of " + queue
                    + ". Give each Velocity proxy a unique instance-id and check queue permissions.", cause);
        }
    }

    private final AppConfig.RabbitMq config;
    private final String instanceId;
    private final Executor executor;
    private final ObjectMapper mapper = new ObjectMapper().registerModule(new JavaTimeModule());

    private Connection connection;
    private Publisher publisher;
    private Channel consumer;

    public RabbitMessageTransport(AppConfig.RabbitMq config, String instanceId, Executor executor) {
        this.config = config;
        this.instanceId = instanceId;
        this.executor = executor;
    }

    @Override
    public void start(Consumer<ApprovedMessage> listener) throws Exception {
        ConnectionFactory factory = new ConnectionFactory();
        factory.setUri(config.uri);
        factory.setAutomaticRecoveryEnabled(true);
        factory.setTopologyRecoveryEnabled(true);
        factory.setConnectionTimeout(10_000);
        factory.setRequestedHeartbeat(30);
        factory.setTopologyRecoveryRetryHandler(TopologyRecoveryRetryHandlerBuilder.builder()
                .consumerRecoveryRetryCondition((consumer, failure) -> accessRefused(failure))
                .consumerRecoveryRetryOperation(TopologyRecoveryRetryLogic.RECOVER_CHANNEL
                        .andThen(TopologyRecoveryRetryLogic.RECOVER_CONSUMER))
                .retryAttempts(CONSUMER_RECOVERY_ATTEMPTS)
                .backoffPolicy(attempt -> Thread.sleep(CONSUMER_RECOVERY_BACKOFF_MILLIS))
                .build());
        start(factory.newConnection("Moonbase-" + instanceId), listener);
    }

    void start(Connection connection, Consumer<ApprovedMessage> listener) throws IOException {
        this.connection = connection;
        try {
            initialize(listener);
        } catch (Exception failure) {
            close();
            throw failure;
        }
    }

    private void initialize(Consumer<ApprovedMessage> listener) throws IOException {
        publisher = openPublisher();
        consumer = connection.createChannel();

        consumer.exchangeDeclare(config.exchange, "topic", true);

        String queue = config.queuePrefix + "." + instanceId;
        consumer.queueDeclare(queue, true, false, false, Map.of(
                "x-message-ttl", 60_000,
                "x-queue-type", "classic"
        ));
        consumer.queueBind(queue, config.exchange, "chat.#");
        consumer.queueBind(queue, config.exchange, "network.#");
        consumer.basicQos(100);

        DeliverCallback callback = (tag, delivery) -> {
            long deliveryTag = delivery.getEnvelope().getDeliveryTag();
            try {
                ApprovedMessage message = mapper.readValue(delivery.getBody(), ApprovedMessage.class);
                listener.accept(message);
                consumer.basicAck(deliveryTag, false);
            } catch (Exception error) {
                consumer.basicNack(deliveryTag, false, false);
            }
        };
        try {
            consumer.basicConsume(queue, false, "", false, true, Map.of(), callback, tag -> {});
        } catch (IOException failure) {
            if (accessRefused(failure)) {
                throw new ConsumerConflict(queue, failure);
            }
            throw failure;
        }
    }

    /** Reports whether RabbitMQ closed the channel with ACCESS_REFUSED, as it does for a second exclusive consumer. */
    static boolean accessRefused(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause()) {
            if (cause instanceof ShutdownSignalException shutdown
                    && shutdown.getReason() instanceof AMQP.Channel.Close close
                    && close.getReplyCode() == AMQP.ACCESS_REFUSED) {
                return true;
            }
            if (cause.getCause() == cause) {
                break;
            }
        }
        return false;
    }

    /** Confirm delivery tags are scoped to one channel. Callbacks must never wait on the publishing lock. */
    private static final class Publisher {
        final Channel channel;
        final ConcurrentSkipListMap<Long, CompletableFuture<Void>> pending = new ConcurrentSkipListMap<>();

        Publisher(Channel channel) {
            this.channel = channel;
            channel.addConfirmListener((tag, multiple) -> confirm(tag, multiple, null),
                    (tag, multiple) -> confirm(tag, multiple, new IOException("RabbitMQ rejected the publish")));
            channel.addShutdownListener(reason -> confirm(Long.MAX_VALUE, true, reason));
        }

        private void confirm(long tag, boolean multiple, Throwable error) {
            if (multiple) {
                pending.headMap(tag, true).forEach((sequence, future) -> {
                    if (pending.remove(sequence, future)) {
                        complete(future, error);
                    }
                });
            } else {
                complete(pending.remove(tag), error);
            }
        }

        private static void complete(CompletableFuture<Void> future, Throwable error) {
            if (future != null) {
                if (error == null) {
                    future.complete(null);
                } else {
                    future.completeExceptionally(error);
                }
            }
        }

        CompletableFuture<Void> send(AppConfig.RabbitMq config, String key, AMQP.BasicProperties properties,
                                     byte[] body) throws IOException {
            if (pending.size() >= 4096) {
                throw new IOException("Too many unconfirmed RabbitMQ publishes");
            }
            long sequence = channel.getNextPublishSeqNo();
            CompletableFuture<Void> result = new CompletableFuture<>();
            pending.put(sequence, result);
            try {
                channel.basicPublish(config.exchange, key, true, properties, body);
            } catch (IOException | RuntimeException failure) {
                pending.remove(sequence, result);
                throw failure;
            }
            return result.orTimeout(config.publishConfirmTimeoutMillis, TimeUnit.MILLISECONDS)
                    .whenComplete((ignored, failure) -> {
                        if (failure != null) {
                            pending.remove(sequence, result);
                        }
                    });
        }
    }

    private Publisher openPublisher() throws IOException {
        Channel channel = connection.createChannel();
        try {
            channel.exchangeDeclare(config.exchange, "topic", true);
            channel.confirmSelect();
            return new Publisher(channel);
        } catch (IOException | RuntimeException failure) {
            closeQuietly(channel);
            throw failure;
        }
    }

    @Override
    public CompletionStage<Void> publish(ApprovedMessage message) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                byte[] body = mapper.writeValueAsBytes(message);
                String routingKey = switch (message.routeKind()) {
                    case CHANNEL -> "chat.channel." + message.channelId();
                    case GROUP -> "chat.group." + message.routeId();
                    case DIRECT -> "chat.direct." + message.routeId();
                    case ALERT -> "network.alert";
                    case BROADCAST -> "network.broadcast";
                    case SERVER_BROADCAST -> "network.server_broadcast";
                    case CHAT_CLEAR -> "network.chat_clear." + message.channelId();
                };
                AMQP.BasicProperties properties = new AMQP.BasicProperties.Builder()
                        .contentType("application/json")
                        .contentEncoding("utf-8")
                        .deliveryMode(2)
                        .messageId(message.messageId().toString())
                        .timestamp(java.util.Date.from(message.createdAt()))
                        .build();
                synchronized (this) {
                    // A failed confirm can close just this channel. Never replay an uncertain publish. While the
                    // connection recovers, the channel is closed too, but recovery reopens it.
                    if (!publisher.channel.isOpen() && connection.isOpen()) {
                        closeQuietly(publisher.channel);
                        publisher = openPublisher();
                    }
                    return publisher.send(config, routingKey, properties, body);
                }
            } catch (IOException error) {
                throw new IllegalStateException("Unable to publish chat message", error);
            }
        }, executor).thenCompose(confirmation -> confirmation)
                // Keep downstream chat work off RabbitMQ's connection reader.
                .whenCompleteAsync((ignored, error) -> { }, executor);
    }

    @Override
    public synchronized void close() {
        closeQuietly(consumer);
        if (publisher != null) {
            publisher.confirm(Long.MAX_VALUE, true, new IOException("RabbitMQ transport closed"));
            closeQuietly(publisher.channel);
        }
        if (connection != null) {
            try {
                connection.close();
            } catch (IOException | ShutdownSignalException ignored) {
            }
        }
    }

    private static void closeQuietly(Channel channel) {
        if (channel == null) {
            return;
        }
        try {
            channel.close();
        } catch (IOException | TimeoutException | ShutdownSignalException ignored) {
        }
    }
}
