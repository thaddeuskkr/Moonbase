package dev.tkkr.moonbase.velocity.service;

import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.format.PlayerFormats;
import net.kyori.adventure.text.Component;

import java.util.HashSet;
import java.util.Set;

public final class PlayerFormattingService {
    public Set<String> allowed(Player player) {
        HashSet<String> allowed = new HashSet<>();
        for (String format : PlayerFormats.KNOWN_FORMATS) {
            if (player.hasPermission(Permissions.format(format))) {
                allowed.add(format);
            }
        }
        return Set.copyOf(allowed);
    }

    public Component render(String input, Set<String> allowed) {
        return PlayerFormats.render(input, allowed);
    }
}
