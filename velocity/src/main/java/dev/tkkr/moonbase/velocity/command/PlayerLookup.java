package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import java.util.Optional;
import java.util.function.BiPredicate;

/** An exact online lookup. Offline-capable commands fall back to their own persistent records. */
final class PlayerLookup {
    private PlayerLookup() {}

    static Optional<Player> visible(ProxyServer proxy, CommandSource viewer, String name,
                                    BiPredicate<Player, Player> canSee) {
        return proxy.getPlayer(name).filter(target -> !(viewer instanceof Player player) || canSee.test(player, target));
    }
}
