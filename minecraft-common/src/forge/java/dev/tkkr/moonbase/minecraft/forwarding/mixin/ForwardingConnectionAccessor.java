package dev.tkkr.moonbase.minecraft.forwarding.mixin;

import net.minecraft.network.Connection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.net.SocketAddress;

@Mixin(Connection.class)
interface ForwardingConnectionAccessor {
    @Accessor("address")
    void moonbase$address(SocketAddress address);
}
