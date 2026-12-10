package dev.tkkr.moonbase.velocity.integration;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerJoinGame;

import java.util.function.BooleanSupplier;

public final class ChatWarningSuppression extends PacketListenerAbstract {
    private final BooleanSupplier enabled;

    private ChatWarningSuppression(BooleanSupplier enabled) {
        this.enabled = enabled;
    }

    public static Runnable register(BooleanSupplier enabled) {
        var events = PacketEvents.getAPI().getEventManager();
        var listener = events.registerListener(new ChatWarningSuppression(enabled));
        return () -> events.unregisterListener(listener);
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (!enabled.getAsBoolean() || event.getPacketType() != PacketType.Play.Server.JOIN_GAME
                || event.getServerVersion().isOlderThan(ServerVersion.V_1_20_5)) {
            return;
        }
        // Velocity sends Join Game on the initial connection and on every backend switch.
        var packet = new WrapperPlayServerJoinGame(event);
        if (!packet.isEnforcesSecureChat()) {
            packet.setEnforcesSecureChat(true);
            event.markForReEncode(true);
        }
    }
}
