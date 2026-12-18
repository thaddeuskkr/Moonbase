package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.utility.Gameplay;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundGameEventPacket;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.clock.ClockNetworkState;
import net.minecraft.world.clock.WorldClocks;

import java.util.HashMap;
import java.util.concurrent.ConcurrentHashMap;

/** Keep the world authoritative. Replace only the recipient's clock or precipitation packets. */
public final class PlayerEnvironment {
    private static final ConcurrentHashMap<ServerGamePacketListenerImpl, Gameplay> OVERRIDES = new ConcurrentHashMap<>();

    private PlayerEnvironment() {}

    public static void forget(ServerPlayer player) {
        OVERRIDES.remove(player.connection);
    }

    static void apply(ServerPlayer player, Gameplay previous, Gameplay next) {
        if (next.time() == Gameplay.Time.SERVER && next.weather() == Gameplay.Weather.SERVER) forget(player);
        else OVERRIDES.put(player.connection, next);
        var level = player.level();
        if (previous.time() != next.time()) player.connection.send(level.clockManager().createFullSyncPacket());
        if (previous.weather() != next.weather()) {
            player.connection.send(new ClientboundGameEventPacket(level.isRaining()
                    ? ClientboundGameEventPacket.START_RAINING : ClientboundGameEventPacket.STOP_RAINING, 0));
            player.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.RAIN_LEVEL_CHANGE, level.getRainLevel(1)));
            player.connection.send(new ClientboundGameEventPacket(ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE, level.getThunderLevel(1)));
        }
    }

    public static Packet<?> outgoing(ServerGamePacketListenerImpl connection, Packet<?> packet) {
        Gameplay options = OVERRIDES.get(connection);
        if (options == null) return packet;
        if (packet instanceof ClientboundSetTimePacket time && options.time() != Gameplay.Time.SERVER) {
            var clocks = new HashMap<>(time.clockUpdates());
            clocks.replaceAll((clock, state) -> clock.is(WorldClocks.OVERWORLD)
                    ? new ClockNetworkState(Math.floorDiv(state.totalTicks(), 24000L) * 24000L + options.time().ticks, 0, 0)
                    : state);
            return new ClientboundSetTimePacket(time.gameTime(), clocks);
        }
        if (packet instanceof ClientboundGameEventPacket event && options.weather() != Gameplay.Weather.SERVER) {
            var type = event.getEvent();
            boolean rain = options.weather() == Gameplay.Weather.RAIN;
            if (type == ClientboundGameEventPacket.START_RAINING || type == ClientboundGameEventPacket.STOP_RAINING) {
                return new ClientboundGameEventPacket(rain ? ClientboundGameEventPacket.START_RAINING
                        : ClientboundGameEventPacket.STOP_RAINING, 0);
            }
            if (type == ClientboundGameEventPacket.RAIN_LEVEL_CHANGE) return new ClientboundGameEventPacket(type, rain ? 1 : 0);
            if (type == ClientboundGameEventPacket.THUNDER_LEVEL_CHANGE) return new ClientboundGameEventPacket(type, 0);
        }
        return packet;
    }
}
