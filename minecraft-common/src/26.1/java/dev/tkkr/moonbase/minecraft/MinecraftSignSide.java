package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.utility.SignEditor.Target;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.SignBlockEntity;

public final class MinecraftSignSide {
    private MinecraftSignSide() {}

    static Target facing(ServerPlayer player, SignBlockEntity sign) {
        return snapshot(player, sign, sign.isFacingFrontText(player));
    }

    public static Target snapshot(ServerPlayer player, SignBlockEntity sign, boolean side) {
        var before = sign.getText(side);
        return MinecraftSigns.snapshot(player, sign, java.util.Arrays.asList(before.getMessages(player.isTextFilteringEnabled())),
                () -> sign.getText(side) == before,
                values -> new ServerboundSignUpdatePacket(sign.getBlockPos(), side, values.get(0), values.get(1), values.get(2), values.get(3)));
    }
}
