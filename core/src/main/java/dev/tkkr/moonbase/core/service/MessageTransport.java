package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.ApprovedMessage;

import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

public interface MessageTransport extends AutoCloseable {
    void start(Consumer<ApprovedMessage> listener) throws Exception;

    CompletionStage<Void> publish(ApprovedMessage message);

    @Override
    void close();
}
