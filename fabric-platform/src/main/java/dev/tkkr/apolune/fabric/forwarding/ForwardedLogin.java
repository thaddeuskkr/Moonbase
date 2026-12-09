package dev.tkkr.apolune.fabric.forwarding;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;

public interface ForwardedLogin {
    Connection apolune$connection();

    void apolune$setProfile(GameProfile profile);
}
