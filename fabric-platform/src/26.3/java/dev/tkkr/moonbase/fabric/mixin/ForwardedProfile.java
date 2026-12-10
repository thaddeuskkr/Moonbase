package dev.tkkr.apolune.fabric.mixin;

import com.mojang.authlib.GameProfile;
import dev.tkkr.apolune.fabric.forwarding.ForwardedLogin;
import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerLoginPacketListenerImpl.class)
public interface ForwardedProfile extends ForwardedLogin {
    @Override
    @Accessor("connection")
    Connection apolune$connection();

    @Override
    @Accessor("authenticatedProfile")
    GameProfile apolune$profile();

    @Override
    @Accessor("authenticatedProfile")
    void apolune$setProfile(GameProfile profile);
}
