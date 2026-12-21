package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.DialogSettings;

import java.util.List;
import java.util.concurrent.CompletableFuture;

record FriendsCommand(SettingsCommand settings) implements SimpleCommand {
    boolean available(CommandSource source) {
        return source instanceof Player player && DialogSettings.permitted("friends",
                node -> settings.access().hasPermission(player, node, true));
    }

    @Override
    public boolean hasPermission(Invocation invocation) {
        return available(invocation.source());
    }

    @Override
    public void execute(Invocation invocation) {
        if (invocation.source() instanceof Player player && available(player)) {
            settings.run(player, panel -> panel.friends(invocation.arguments()));
        }
    }

    @Override
    public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length != 2 || !(invocation.source() instanceof Player player)
                || !available(player) || !settings.states().isLoaded(player.getUniqueId())) {
            return CompletableFuture.completedFuture(List.of());
        }
        var slot = CommandSyntax.slot("friends", List.of(args[0]));
        if (slot == null || slot.kind() != CommandSyntax.Kind.FRIEND_PLAYER) {
            return CompletableFuture.completedFuture(List.of());
        }
        return settings.panel(player).friendTargets(args[0]).exceptionally(error -> List.of()).toCompletableFuture();
    }
}
