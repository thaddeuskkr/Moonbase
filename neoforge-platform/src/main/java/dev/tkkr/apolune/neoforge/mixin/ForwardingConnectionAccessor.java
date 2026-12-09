package dev.tkkr.apolune.neoforge.mixin;

import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.net.SocketAddress;

@Mixin(Connection.class)
interface ForwardingConnectionAccessor {
    @Accessor("address")
    void apolune$address(SocketAddress address);
}
