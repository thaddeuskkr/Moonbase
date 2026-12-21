package dev.tkkr.moonbase.velocity.listener;

import com.mojang.brigadier.tree.CommandNode;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.event.Subscribe;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.command.PlayerAvailableCommandsEvent;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Applies {@code command-restrictions} to the commands Velocity registers itself. Each linked backend applies them to
 * its own commands, because only it knows which plugin or mod owns one. A disabled command is refused as if it did not
 * exist and left out of the command list a player's client receives; a hidden command is only left out of it.
 */
public final class CommandRestrictionListener {
    /** Vanilla names Velocity runs for Moonbase or hands to the player's server, depending on the server and player. */
    private static final Set<String> FORWARDABLE = Set.of("tp", "teleport", "list");
    /** Vanilla commands {@link VanillaCommandBypassListener} answers on the proxy. */
    private static final Set<String> INTERCEPTED = Set.of("minecraft:me", "minecraft:msg", "minecraft:tell", "minecraft:w");

    private final Function<String, Optional<String>> proxyOwner;
    private final BiPredicate<Player, String> permission;
    private volatile CommandRestrictions restrictions;

    /**
     * {@code proxyOwner} returns the ID of the proxy plugin that registers a command, {@code velocity} for Velocity's
     * own, or nothing when the command belongs to a backend.
     */
    public CommandRestrictionListener(Function<String, Optional<String>> proxyOwner,
                                      BiPredicate<Player, String> permission, CommandRestrictions restrictions) {
        this.proxyOwner = Objects.requireNonNull(proxyOwner, "proxyOwner");
        this.permission = Objects.requireNonNull(permission, "permission");
        this.restrictions = Objects.requireNonNull(restrictions, "restrictions");
    }

    /**
     * Looks up the plugin that registered a proxy command. Velocity answers vanilla's {@code minecraft:me} and
     * {@code minecraft:msg} family itself, so those belong to {@code minecraft} here as they do on a backend.
     */
    public static Function<String, Optional<String>> owners(ProxyServer proxy) {
        return name -> {
            if (INTERCEPTED.contains(name.toLowerCase(Locale.ROOT))) {
                return Optional.of("minecraft");
            }
            CommandMeta meta = proxy.getCommandManager().getCommandMeta(name);
            if (meta == null) {
                return Optional.empty();
            }
            Object plugin = meta.getPlugin();
            return Optional.of(plugin == null ? "velocity" : proxy.getPluginManager().fromInstance(plugin)
                    .map(container -> container.getDescription().getId()).orElse("velocity"));
        };
    }

    public boolean blocksMoonbase(Player player, String name) {
        return restrictions.blocks("moonbase:" + name, List.of("moonbase"), node -> permission.test(player, node));
    }

    public void reconfigure(CommandRestrictions restrictions) {
        this.restrictions = Objects.requireNonNull(restrictions, "restrictions");
    }

    /**
     * Runs before Moonbase's other command handlers, which leave a denied command alone. A vanilla name that Moonbase
     * may hand to the backend waits for {@link #refuseHandled}.
     */
    @Subscribe(priority = Short.MAX_VALUE)
    public void refuseDisabled(CommandExecuteEvent event) {
        String root = root(event.getCommand());
        if (!forwardable(root)) {
            refuse(event, root);
        }
    }

    /**
     * Decides {@code tp}, {@code teleport}, and {@code list} once Moonbase has chosen where they run. A command handed
     * to the backend is the backend's to refuse; one Velocity keeps is checked here. Runs before the signed-input
     * bridge, which needs the final result.
     */
    @Subscribe(priority = Short.MIN_VALUE + 1)
    public void refuseHandled(CommandExecuteEvent event) {
        String root = root(event.getCommand());
        if (forwardable(root) && !event.getResult().isForwardToServer()) {
            refuse(event, root);
        }
    }

    private void refuse(CommandExecuteEvent event, String root) {
        CommandRestrictions current = restrictions;
        if (!current.active() || !(event.getCommandSource() instanceof Player player)
                || !event.getResult().isAllowed()) {
            return;
        }
        Optional<String> owner = proxyOwner.apply(root);
        if (owner.isEmpty() || !current.blocks(root, List.of(owner.get()), node -> permission.test(player, node))) {
            return;
        }
        // Moonbase's signed-input bridge cancels a denied signed command on the backend, keeping the chain intact.
        event.setResult(CommandExecuteEvent.CommandResult.denied());
        player.sendMessage(unknownCommand(event.getCommand()));
    }

    /** Leaves out the vanilla names Moonbase may hand to the backend, which lists or hides its own command. */
    @Subscribe(priority = Short.MIN_VALUE)
    public void hide(PlayerAvailableCommandsEvent event) {
        CommandRestrictions current = restrictions;
        if (!current.active()) {
            return;
        }
        Player player = event.getPlayer();
        Predicate<String> permitted = node -> permission.test(player, node);
        event.getRootNode().getChildren().removeIf((CommandNode<?> node) -> !forwardable(node.getName())
                && proxyOwner.apply(node.getName())
                .map(owner -> current.hides(node.getName(), List.of(owner), permitted)).orElse(false));
    }

    /** The two lines vanilla sends for a command it does not know, so a disabled command looks the same. */
    public static Component unknownCommand(String command) {
        String typed = command.strip();
        return Component.translatable("command.unknown.command", NamedTextColor.RED)
                .appendNewline()
                .append(Component.text().color(NamedTextColor.GRAY)
                        .clickEvent(ClickEvent.suggestCommand("/" + typed))
                        .append(Component.text(typed, NamedTextColor.RED, TextDecoration.UNDERLINED))
                        .append(Component.translatable("command.context.here", NamedTextColor.RED, TextDecoration.ITALIC)));
    }

    private static boolean forwardable(String root) {
        return FORWARDABLE.contains(root.toLowerCase(Locale.ROOT));
    }

    /**
     * The command name without its arguments. Velocity has already removed the slash a player types, so WorldEdit's
     * {@code //br} arrives as {@code /br}.
     */
    static String root(String command) {
        String stripped = command.stripLeading();
        int end = stripped.indexOf(' ');
        return end < 0 ? stripped : stripped.substring(0, end);
    }
}
