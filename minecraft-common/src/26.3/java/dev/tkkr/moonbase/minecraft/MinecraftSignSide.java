package dev.tkkr.moonbase.minecraft;

import dev.tkkr.moonbase.utility.SignEditor.Target;
import net.minecraft.network.protocol.game.ServerboundSignUpdatePacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.entity.SignBlockEntity;
import net.minecraft.world.level.block.entity.SignTextSlot;

public final class MinecraftSignSide {
    private MinecraftSignSide() {}

    static Target facing(ServerPlayer player, SignBlockEntity sign) {
        return snapshot(player, sign, sign.getSlotPlayerIsFacing(player));
    }

    public static Target snapshot(ServerPlayer player, SignBlockEntity sign, SignTextSlot side) {
        var before = sign.getText(side);
        return MinecraftSigns.snapshot(player, sign, before.getMessages(player.isTextFilteringEnabled()),
                () -> sign.getText(side) == before,
                values -> new ServerboundSignUpdatePacket(sign.getBlockPos(), values, side));
    }
}
