package dev.tkkr.moonbase.core.model;

import java.time.Instant;
import java.util.UUID;

public record GroupInvitation(Group group, UUID inviter, Instant expiresAt) {
}
