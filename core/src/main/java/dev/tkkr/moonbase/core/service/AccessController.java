package dev.tkkr.apolune.core.service;

import dev.tkkr.apolune.core.model.AccessDecision;
import dev.tkkr.apolune.core.model.SenderContext;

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
