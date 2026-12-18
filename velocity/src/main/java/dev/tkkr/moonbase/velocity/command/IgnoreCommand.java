package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;

import java.util.List;

public final class IgnoreCommand implements SimpleCommand {
    private final ProxyServer proxy;
    private final PlayerStateService states;
    private final ResponseService responses;
    private final java.util.function.BiPredicate<Player, Player> visible;

    /** {@code visible} decides which players a viewer is offered, so vanished players stay hidden. */
    public IgnoreCommand(ProxyServer proxy, PlayerStateService states, ResponseService responses,
                         java.util.function.BiPredicate<Player, Player> visible) {
        this.proxy = proxy;
        this.states = states;
        this.responses = responses;
        this.visible = visible;
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player player) || invocation.arguments().length != 1) {
            invocation.source().sendMessage(responses.message(ResponseKey.IGNORE_USAGE));
            return;
        }
        if (!states.isLoaded(player.getUniqueId())) {
            player.sendMessage(responses.denial(dev.tkkr.moonbase.core.model.DenialReason.NOT_READY));
            return;
        }
        Player target = PlayerLookup.visible(proxy, player, invocation.arguments()[0], visible).orElse(null);
        if (target == null || target.equals(player)) {
            player.sendMessage(responses.message(ResponseKey.IGNORE_UNAVAILABLE));
            return;
        }
        boolean ignored = !states.isIgnoring(player.getUniqueId(), target.getUniqueId());
        states.setIgnoring(player.getUniqueId(), target.getUniqueId(), ignored).whenComplete((saved, error) -> {
            if (error != null) {
                player.sendMessage(responses.message(ResponseKey.IGNORE_FAILED));
            } else {
                player.sendMessage(responses.message(
                        saved ? ResponseKey.IGNORE_ENABLED : ResponseKey.IGNORE_DISABLED,
                        ResponseService.text("player", target.getUsername())));
            }
        });
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        if (invocation.arguments().length > 1 || !(invocation.source() instanceof Player viewer)) {
            return List.of();
        }
        String prefix = invocation.arguments().length == 0 ? "" : invocation.arguments()[0].toLowerCase(java.util.Locale.ROOT);
        return proxy.getAllPlayers().stream().filter(target -> target != viewer && visible.test(viewer, target))
                .map(Player::getUsername).filter(name -> name.toLowerCase(java.util.Locale.ROOT).startsWith(prefix))
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }
}
