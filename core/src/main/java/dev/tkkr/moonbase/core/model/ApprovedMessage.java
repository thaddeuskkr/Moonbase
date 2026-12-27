package dev.tkkr.moonbase.core.model;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

public record ApprovedMessage(
        UUID messageId,
        Instant createdAt,
        RouteKind routeKind,
        String routeId,
        String routeDisplayName,
        String channelId,
        ChannelScope channelScope,
        UUID senderId,
        String senderName,
        String senderServerId,
        String senderPrefix,
        String senderSuffix,
        String content,
        Set<String> formatting,
        ItemLink itemLink,
        Set<UUID> recipients
) {
    /**
     * Stored in the existing formatting collection so presentation variants remain wire-compatible
     * with 0.3.x proxies during a rolling upgrade. Older proxies safely ignore unknown keys.
     */
    private static final String ACTION_MARKER = "moonbase:action";
    private static final String JOIN_MARKER = "moonbase:join";
    private static final String LEAVE_MARKER = "moonbase:leave";
    private static final String GLOBAL_JOIN_MARKER = "moonbase:global_join";
    private static final String GLOBAL_LEAVE_MARKER = "moonbase:global_leave";
    private static final String LOCAL_PRESENCE_COPY = "moonbase:local_presence_copy";
    private static final String SERVER_SWITCH_MARKER = "moonbase:server_switch";
    private static final String COORDINATES_MARKER_PREFIX = "moonbase:coords:";

    public ApprovedMessage {
        messageId = Objects.requireNonNull(messageId, "messageId");
        createdAt = Objects.requireNonNull(createdAt, "createdAt");
        routeKind = Objects.requireNonNull(routeKind, "routeKind");
        routeId = Objects.requireNonNull(routeId, "routeId");
        routeDisplayName = Objects.requireNonNull(routeDisplayName, "routeDisplayName");
        channelId = Objects.requireNonNull(channelId, "channelId");
        channelScope = Objects.requireNonNull(channelScope, "channelScope");
        senderId = Objects.requireNonNull(senderId, "senderId");
        senderName = Objects.requireNonNull(senderName, "senderName");
        senderServerId = Objects.requireNonNull(senderServerId, "senderServerId");
        senderPrefix = senderPrefix == null ? "" : senderPrefix;
        senderSuffix = senderSuffix == null ? "" : senderSuffix;
        content = Objects.requireNonNull(content, "content");
        formatting = Set.copyOf(formatting == null ? Set.of() : formatting);
        recipients = Set.copyOf(recipients == null ? Set.of() : recipients);
    }

    public ApprovedMessage withGroupStyle(Group group) {
        if (group == null || (routeKind == RouteKind.CHANNEL && group.tag().isEmpty())) {
            return this;
        }
        ApprovedMessage result = this;
        if (routeKind == RouteKind.CHANNEL) {
            result = result.withMarker("moonbase:tag:" + group.tag());
        }
        return group.colour().isEmpty() ? result : result.withMarker("moonbase:colour:" + group.colour());
    }

    public String groupTag() {
        return formatting.stream().filter(value -> value.matches("moonbase:tag:[a-zA-Z0-9_]{1,6}"))
                .map(value -> value.substring("moonbase:tag:".length())).findFirst().orElse("");
    }

    public Optional<String> groupColour() {
        return formatting.stream().filter(value -> value.startsWith("moonbase:colour:"))
                .map(value -> value.substring("moonbase:colour:".length())).filter(Group.COLOURS::contains).findFirst();
    }

    public ApprovedMessage withItemLink(ItemLink replacement) {
        return new ApprovedMessage(
                messageId, createdAt, routeKind, routeId, routeDisplayName, channelId, channelScope,
                senderId, senderName, senderServerId, senderPrefix, senderSuffix, content,
                formatting, replacement, recipients);
    }

    public ApprovedMessage withResolvedPlaceholders(List<ResolvedPlaceholder> resolved) {
        if (resolved.isEmpty()) {
            return this;
        }
        // Carry snapshots through the existing presentation field for rolling proxy upgrades.
        HashSet<String> replacement = new HashSet<>(formatting);
        replacement.removeIf(value -> value.startsWith(ResolvedPlaceholder.MARKER_PREFIX));
        resolved.forEach(value -> replacement.add(value.marker()));
        return withFormatting(replacement);
    }

    public List<ResolvedPlaceholder> resolvedPlaceholders() {
        return formatting.stream()
                .filter(value -> value.startsWith(ResolvedPlaceholder.MARKER_PREFIX))
                .map(ResolvedPlaceholder::fromMarker)
                .filter(Objects::nonNull)
                .toList();
    }

    /**
     * Coordinates use the existing formatting collection rather than a new record component. This
     * keeps the JSON wire shape readable by older proxies during a rolling upgrade; they ignore the
     * marker and leave the visible placeholder unchanged.
     */
    public ApprovedMessage withCoordinates(Coordinates coordinates) {
        Objects.requireNonNull(coordinates, "coordinates");
        HashSet<String> replacement = new HashSet<>(formatting);
        replacement.removeIf(value -> value.startsWith(COORDINATES_MARKER_PREFIX));
        String encodedWorld = Base64.getUrlEncoder().withoutPadding().encodeToString(
                coordinates.world().getBytes(StandardCharsets.UTF_8));
        replacement.add(COORDINATES_MARKER_PREFIX
                + coordinates.x() + ":" + coordinates.y() + ":" + coordinates.z()
                + ":" + encodedWorld);
        return withFormatting(replacement);
    }

    public Optional<Coordinates> findCoordinates() {
        for (String marker : formatting) {
            if (!marker.startsWith(COORDINATES_MARKER_PREFIX)) {
                continue;
            }
            String[] values = marker.substring(COORDINATES_MARKER_PREFIX.length()).split(":", 4);
            if (values.length != 4) {
                continue;
            }
            try {
                String world = new String(
                        Base64.getUrlDecoder().decode(values[3]), StandardCharsets.UTF_8);
                return Optional.of(new Coordinates(
                        Integer.parseInt(values[0]), Integer.parseInt(values[1]),
                        Integer.parseInt(values[2]), world));
            } catch (IllegalArgumentException malformedMarker) {
                // Unknown or damaged compatibility markers must not stop message delivery.
            }
        }
        return Optional.empty();
    }

    public ApprovedMessage withContent(String text) {
        if (content.equals(text)) return this;
        return new ApprovedMessage(
                messageId, createdAt, routeKind, routeId, routeDisplayName, channelId, channelScope,
                senderId, senderName, senderServerId, senderPrefix, senderSuffix, text,
                formatting, itemLink, recipients);
    }

    public ApprovedMessage withFormatting(Set<String> replacement) {
        return new ApprovedMessage(
                messageId, createdAt, routeKind, routeId, routeDisplayName, channelId, channelScope,
                senderId, senderName, senderServerId, senderPrefix, senderSuffix, content,
                replacement, itemLink, recipients);
    }

    public ApprovedMessage asAction() {
        return withMarker(ACTION_MARKER);
    }

    public boolean hasActionMarker() {
        return formatting.contains(ACTION_MARKER);
    }

    public ApprovedMessage asJoinMessage() {
        return withMarker(JOIN_MARKER);
    }

    public boolean hasJoinMarker() {
        return formatting.contains(JOIN_MARKER);
    }

    public ApprovedMessage asLeaveMessage() {
        return withMarker(LEAVE_MARKER);
    }

    public boolean hasLeaveMarker() {
        return formatting.contains(LEAVE_MARKER);
    }

    public ApprovedMessage asGlobalJoinMessage() {
        return withMarker(GLOBAL_JOIN_MARKER);
    }

    public boolean hasGlobalJoinMarker() {
        return formatting.contains(GLOBAL_JOIN_MARKER);
    }

    public ApprovedMessage asGlobalLeaveMessage() {
        return withMarker(GLOBAL_LEAVE_MARKER);
    }

    public boolean hasGlobalLeaveMarker() {
        return formatting.contains(GLOBAL_LEAVE_MARKER);
    }

    /** Distinguishes the local copy of a network login or logout from a move between servers. */
    public ApprovedMessage asLocalPresenceCopy() {
        return withMarker(LOCAL_PRESENCE_COPY);
    }

    public boolean hasLocalPresenceCopyMarker() {
        return formatting.contains(LOCAL_PRESENCE_COPY);
    }

    public ApprovedMessage asServerSwitchMessage() {
        return withMarker(SERVER_SWITCH_MARKER);
    }

    public boolean hasServerSwitchMarker() {
        return formatting.contains(SERVER_SWITCH_MARKER);
    }

    /**
     * Server broadcasts and targeted alerts list their destinations in the route ID, separated by commas.
     */
    public List<String> targetServers() {
        if (routeKind != RouteKind.SERVER_BROADCAST && !(routeKind == RouteKind.ALERT && channelScope == ChannelScope.SERVER)) {
            return List.of();
        }
        return java.util.Arrays.stream(routeId.split(","))
                .filter(server -> !server.isEmpty())
                .toList();
    }

    private ApprovedMessage withMarker(String marker) {
        if (formatting.contains(marker)) {
            return this;
        }
        HashSet<String> replacement = new HashSet<>(formatting);
        replacement.add(marker);
        return withFormatting(replacement);
    }
}
