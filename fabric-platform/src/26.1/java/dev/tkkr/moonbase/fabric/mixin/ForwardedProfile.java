package dev.tkkr.moonbase.fabric.mixin;

import com.mojang.authlib.GameProfile;
import dev.tkkr.moonbase.fabric.forwarding.ForwardedLogin;
import net.minecraft.network.Connection;
import net.minecraft.server.network.ServerLoginPacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ServerLoginPacketListenerImpl.class)
public interface ForwardedProfile extends ForwardedLogin {
    @Override
    @Accessor("connection")
    Connection moonbase$connection();

    @Override
    @Accessor("authenticatedProfile")
    GameProfile moonbase$profile();

    @Override
    @Accessor("authenticatedProfile")
    void moonbase$setProfile(GameProfile profile);
}
