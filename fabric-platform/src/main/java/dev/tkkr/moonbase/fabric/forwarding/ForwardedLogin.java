package dev.tkkr.moonbase.fabric.forwarding;

import com.mojang.authlib.GameProfile;
import net.minecraft.network.Connection;

public interface ForwardedLogin {
    ForwardingQuery moonbase$forwarding();

    Connection moonbase$connection();

    GameProfile moonbase$profile();

    void moonbase$setProfile(GameProfile profile);
}
