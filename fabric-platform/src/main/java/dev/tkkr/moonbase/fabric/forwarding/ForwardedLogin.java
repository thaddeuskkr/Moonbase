package dev.tkkr.apolune.fabric.forwarding;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;

public interface ForwardedLogin {
    Connection apolune$connection();

    GameProfile apolune$profile();

    void apolune$setProfile(GameProfile profile);
}
