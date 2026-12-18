package dev.tkkr.moonbase.velocity.state;

import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class ConversationTracker {
    private final Map<UUID, UUID> lastPartner = new ConcurrentHashMap<>();

    /** Only a delivered direct message changes the viewer's reply target. */
    public void delivered(UUID viewer, UUID sender, Set<UUID> recipients) {
        if (!recipients.contains(viewer)) return;
        if (!viewer.equals(sender)) {
            lastPartner.put(viewer, sender);
        } else {
            recipients.stream().filter(id -> !id.equals(sender)).findFirst()
                    .ifPresent(target -> lastPartner.put(viewer, target));
        }
    }

    public Optional<UUID> partner(UUID playerId) {
        return Optional.ofNullable(lastPartner.get(playerId));
    }

    public void remove(UUID playerId) {
        lastPartner.remove(playerId);
    }
}
