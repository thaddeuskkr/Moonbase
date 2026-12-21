package dev.tkkr.moonbase.core.model;

public enum RouteKind {
    CHANNEL,
    GROUP,
    DIRECT,
    BROADCAST,
    CHAT_CLEAR,
    /**
     * A broadcast to the players on the servers {@link ApprovedMessage#targetServers()} names. Proxies that predate it
     * cannot read the route and drop the message instead of showing it network-wide.
     */
    SERVER_BROADCAST,
    ALERT
}
