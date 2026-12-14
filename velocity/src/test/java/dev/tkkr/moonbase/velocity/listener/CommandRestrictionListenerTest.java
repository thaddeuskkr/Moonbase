package dev.tkkr.moonbase.velocity.listener;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.tree.CommandNode;
import com.mojang.brigadier.tree.RootCommandNode;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.event.command.CommandExecuteEvent;
import com.velocitypowered.api.event.command.PlayerAvailableCommandsEvent;
import com.velocitypowered.api.proxy.Player;
import dev.tkkr.moonbase.utility.CommandRestrictions;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandRestrictionListenerTest {
    /** Velocity registers glist and server itself, proxytools registers ptools, and Moonbase registers tp and list. */
    private static final Function<String, Optional<String>> PROXY = name -> Optional.ofNullable(Map.of(
            "glist", "velocity", "server", "velocity", "ptools", "proxytools", "tp", "moonbase", "list", "moonbase",
            "rules", "moonbase").get(name));

    private static CommandRestrictions rules(String disabled, String plugins, String hidden) {
        Properties values = new Properties();
        values.setProperty("command-restrictions.disabled", disabled);
        values.setProperty("command-restrictions.disabled-plugins", plugins);
        values.setProperty("command-restrictions.hidden", hidden);
        return CommandRestrictions.read(values);
    }

    private static Player player(AtomicInteger messages) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("sendMessage")) {
                        messages.incrementAndGet();
                        return null;
                    }
                    Class<?> type = method.getReturnType();
                    return type == boolean.class ? false : type == int.class ? 0 : type == long.class ? 0L : null;
                });
    }

    private static List<String> hide(CommandRestrictionListener listener, String... names) {
        RootCommandNode<Object> root = new RootCommandNode<>();
        for (String name : names) {
            root.addChild(LiteralArgumentBuilder.literal(name).build());
        }
        listener.hide(new PlayerAvailableCommandsEvent(player(new AtomicInteger()), root));
        return root.getChildren().stream().map(CommandNode::getName).toList();
    }

    @Test
    void refusesDisabledProxyCommandsAndLeavesBackendCommandsToTheBackend() {
        AtomicInteger messages = new AtomicInteger();
        var listener = new CommandRestrictionListener(PROXY, (player, node) -> false, rules("glist,help", "", ""));

        var glist = new CommandExecuteEvent(player(messages), "glist all");
        listener.refuseDisabled(glist);
        assertFalse(glist.getResult().isAllowed());
        assertEquals(1, messages.get());

        var help = new CommandExecuteEvent(player(messages), "help");
        listener.refuseDisabled(help);
        assertTrue(help.getResult().isAllowed());
        assertEquals(1, messages.get());
    }

    @Test
    void permissionsAllowDisabledCommandsAndPlugins() {
        var rules = rules("glist", "proxytools", "");
        var allowed = new CommandRestrictionListener(PROXY, (player, node) ->
                node.equals("moonbase.allow.command.glist") || node.equals("moonbase.allow.plugin.proxytools"), rules);
        var glist = new CommandExecuteEvent(player(new AtomicInteger()), "glist");
        var ptools = new CommandExecuteEvent(player(new AtomicInteger()), "ptools reload");
        allowed.refuseDisabled(glist);
        allowed.refuseDisabled(ptools);
        assertTrue(glist.getResult().isAllowed() && ptools.getResult().isAllowed());

        var denied = new CommandExecuteEvent(player(new AtomicInteger()), "ptools reload");
        new CommandRestrictionListener(PROXY, (player, node) -> false, rules).refuseDisabled(denied);
        assertFalse(denied.getResult().isAllowed());
    }

    @Test
    void leavesTheConsoleAlone() {
        CommandSource console = (CommandSource) Proxy.newProxyInstance(CommandSource.class.getClassLoader(),
                new Class<?>[]{CommandSource.class}, (proxy, method, arguments) -> null);
        var event = new CommandExecuteEvent(console, "glist");

        new CommandRestrictionListener(PROXY, (player, node) -> false, rules("glist", "", "")).refuseDisabled(event);

        assertTrue(event.getResult().isAllowed());
    }

    @Test
    void hidesOnlyProxyCommands() {
        var rules = rules("glist", "proxytools", "server");

        assertEquals(List.of("help", "spawn"), hide(new CommandRestrictionListener(PROXY, (player, node) -> false, rules),
                "glist", "server", "ptools", "help", "spawn"));
        assertEquals(List.of("server", "help", "spawn"), hide(new CommandRestrictionListener(PROXY,
                (player, node) -> node.equals(CommandRestrictions.SEE_HIDDEN), rules),
                "glist", "server", "ptools", "help", "spawn"));
    }

    @Test
    void leavesForwardedVanillaCommandsToTheBackend() {
        var listener = new CommandRestrictionListener(PROXY, (player, node) -> false, rules("", "moonbase", ""));

        var forwarded = new CommandExecuteEvent(player(new AtomicInteger()), "tp 0 64 0");
        listener.refuseDisabled(forwarded);
        forwarded.setResult(CommandExecuteEvent.CommandResult.forwardToServer());
        listener.refuseHandled(forwarded);
        assertTrue(forwarded.getResult().isForwardToServer());

        var kept = new CommandExecuteEvent(player(new AtomicInteger()), "tp Other");
        listener.refuseDisabled(kept);
        assertTrue(kept.getResult().isAllowed());
        listener.refuseHandled(kept);
        assertFalse(kept.getResult().isAllowed());

        var rules = new CommandExecuteEvent(player(new AtomicInteger()), "rules");
        listener.refuseHandled(rules);
        assertTrue(rules.getResult().isAllowed());
        listener.refuseDisabled(rules);
        assertFalse(rules.getResult().isAllowed());

        assertEquals(List.of("tp", "list"), hide(listener, "tp", "list", "rules"));
    }

    @Test
    void refusesLikeAnUnknownCommand() {
        assertEquals("command.unknown.command", ((net.kyori.adventure.text.TranslatableComponent)
                CommandRestrictionListener.unknownCommand("help me")).key());
        var context = CommandRestrictionListener.unknownCommand("help me").children().get(1);
        assertEquals(net.kyori.adventure.text.event.ClickEvent.suggestCommand("/help me"), context.clickEvent());
        assertEquals("help me", ((net.kyori.adventure.text.TextComponent) context.children().get(0)).content());
    }
}
