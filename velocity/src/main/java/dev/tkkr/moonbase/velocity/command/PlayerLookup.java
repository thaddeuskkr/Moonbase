package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;

import java.util.List;
import java.util.Optional;
import java.util.function.BiPredicate;
import java.util.function.Predicate;

/** Online name lookup and completion. Offline-capable commands fall back to their own persistent records. */
final class PlayerLookup {
    private PlayerLookup() {}

    static Optional<Player> visible(ProxyServer proxy, CommandSource viewer, String name,
                                    BiPredicate<Player, Player> canSee) {
        return proxy.getPlayer(name).filter(target -> !(viewer instanceof Player player) || canSee.test(player, target));
    }

    static List<String> suggestions(ProxyServer proxy, String prefix, Predicate<Player> eligible) {
        return proxy.getAllPlayers().stream()
                .filter(target -> target.getUsername().regionMatches(true, 0, prefix, 0, prefix.length()))
                .filter(eligible)
                .map(Player::getUsername)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }
}
