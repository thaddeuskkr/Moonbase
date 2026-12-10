package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.AccessDecision;
import dev.tkkr.moonbase.core.model.SenderContext;

import java.util.concurrent.CompletionStage;

@FunctionalInterface
public interface AccessController {
    CompletionStage<AccessDecision> authorize(
            SenderContext sender,
            String permission,
            String bypassPermission,
            boolean containsLink
    );
}
