package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.Command;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigReloadResult;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.MailService;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

public final class CommandRegistrar {
    /** A command, its aliases, and the {@link dev.tkkr.moonbase.utility.CommandSyntax} alias naming its arguments. */
    private record CommandSpec(
            String name,
            String permission,
            SimpleCommand command,
            List<String> aliases,
            String syntax
    ) {
    }

    private record RegisteredCommand(CommandMeta meta, Command command) {
    }

    private final Object plugin;
    private final CommandManager commands;
    private final String version;
    private List<RegisteredCommand> registered = List.of();

    public CommandRegistrar(Object plugin, ProxyServer proxy, String version) {
        this.plugin = plugin;
        this.commands = proxy.getCommandManager();
        this.version = Objects.requireNonNull(version, "version");
    }

    public synchronized void register(
            ProxyServer proxy,
            ChannelRegistry channels,
            PlayerStateService states,
            SocialRepository repository,
            VelocityChatService chat,
            VelocityAccessController access,
            NetworkMessageService networkMessages,
            SocialSpyService spies,
            ResponseService responses,
            MailService mail,
            AppConfig config,
            Supplier<CompletionStage<ConfigReloadResult>> reload
    ) {
        List<CommandSpec> specs = specifications(
                proxy, channels, states, repository, chat, access, networkMessages,
                spies, responses, mail, config, reload);
        List<RegisteredCommand> previous = registered;
        previous.forEach(entry -> commands.unregister(entry.meta()));

        ArrayList<RegisteredCommand> replacement = new ArrayList<>();
        try {
            for (CommandSpec spec : specs) {
                SimpleCommand command = permission(spec.permission(), spec.command(), responses);
                // Each label is its own Brigadier command so the command still learns which alias was used.
                for (String label : labels(spec)) {
                    BrigadierCommand brigadier = SyntaxCommands.brigadier(label, spec.syntax(), command);
                    CommandMeta meta = commands.metaBuilder(brigadier).plugin(plugin).build();
                    commands.register(meta, brigadier);
                    replacement.add(new RegisteredCommand(meta, brigadier));
                }
            }
            for (var alias : config.aliases().all()) {
                for (String label : AliasCommands.labels(alias)) {
                    BrigadierCommand brigadier = AliasCommands.brigadier(label, alias, proxy, responses);
                    CommandMeta meta = commands.metaBuilder(brigadier).plugin(plugin).build();
                    commands.register(meta, brigadier);
                    replacement.add(new RegisteredCommand(meta, brigadier));
                }
            }
            registered = List.copyOf(replacement);
        } catch (RuntimeException error) {
            replacement.forEach(entry -> commands.unregister(entry.meta()));
            previous.forEach(entry -> commands.register(entry.meta(), entry.command()));
            registered = previous;
            throw error;
        }
    }

    public synchronized void unregister() {
        registered.forEach(entry -> commands.unregister(entry.meta()));
        registered = List.of();
    }

    private List<CommandSpec> specifications(
            ProxyServer proxy,
            ChannelRegistry channels,
            PlayerStateService states,
            SocialRepository repository,
            VelocityChatService chat,
            VelocityAccessController access,
            NetworkMessageService networkMessages,
            SocialSpyService spies,
            ResponseService responses,
            MailService mail,
            AppConfig config,
            Supplier<CompletionStage<ConfigReloadResult>> reload
    ) {
        ChannelCommand channelCommand = new ChannelCommand(proxy, channels, states, access, responses);
        LinkedHashMap<String, MoonbaseCommand.Child> rootChildren = new LinkedHashMap<>();
        ArrayList<CommandSpec> specs = new ArrayList<>();

        add(specs, rootChildren, "channel", "channel", Permissions.command("channel"),
                channelCommand,
                "/moonbase channel [channel] [player]",
                "View or choose an active channel; targeting another player requires "
                        + Permissions.CHANNEL_OTHERS + ".",
                "ch");
        add(specs, rootChildren, "msg", "message", Permissions.command("message"),
                new MessageCommand(proxy, chat, responses),
                "/moonbase message <player> <message>",
                "Send a private message to an online player.",
                "tell", "w", "message", "m", "t", "pm", "whisper");
        add(specs, rootChildren, "reply", "reply", Permissions.command("reply"),
                new ReplyCommand(chat, responses),
                "/moonbase reply <message>",
                "Reply to the last player you privately messaged.",
                "r");
        add(specs, rootChildren, "me", "me", Permissions.command("me"),
                new MeCommand(chat, states, responses, config.chat),
                "/moonbase me <action>",
                "Send an action to your active chat channel.",
                "action", "describe");
        add(specs, rootChildren, "group", "group", Permissions.command("group"),
                new GroupCommand(proxy, repository, chat, states, channels, access, responses),
                "/moonbase group <create|list|join|invite|accept|leave|chat>",
                "Create, browse, join, and manage chat groups.",
                "party");
        SimpleCommand groupChat = invocation -> {
            if (!(invocation.source() instanceof com.velocitypowered.api.proxy.Player player)) {
                invocation.source().sendMessage(responses.message(
                        ResponseKey.GROUP_CHAT_PLAYER_ONLY));
                return;
            }
            if (!states.isLoaded(player.getUniqueId())) {
                player.sendMessage(responses.denial(
                        dev.tkkr.moonbase.core.model.DenialReason.NOT_READY));
                return;
            }
            if (invocation.arguments().length == 0) {
                var group = states.group(player.getUniqueId()).orElse(null);
                if (group == null) {
                    player.sendMessage(responses.message(ResponseKey.GROUP_NOT_MEMBER));
                } else {
                    states.setActiveGroup(player.getUniqueId(), group).whenComplete((ignored, error) ->
                            player.sendMessage(error == null
                                    ? responses.message(ResponseKey.CHANNEL_ACTIVE_SET,
                                    ResponseService.text("channel", group.name()))
                                    : responses.message(ResponseKey.CHANNEL_GROUP_SAVE_FAILED)));
                }
            } else {
                chat.group(player, String.join(" ", invocation.arguments()));
            }
        };
        add(specs, rootChildren, "groupchat", "groupchat", Permissions.command("groupchat"),
                groupChat,
                "/moonbase groupchat [message]",
                "Switch to your group channel or send one group message.",
                "gc", "pc");
        add(specs, rootChildren, "ignore", "ignore", Permissions.command("ignore"),
                new IgnoreCommand(proxy, states, responses),
                "/moonbase ignore <player>",
                "Toggle whether you ignore messages from a player.",
                "block");
        add(specs, rootChildren, "dmtoggle", "dmtoggle", Permissions.command("dmtoggle"),
                new DirectMessagesToggleCommand(states, responses),
                "/moonbase dmtoggle",
                "Toggle whether you accept private messages.",
                "msgtoggle");
        add(specs, rootChildren, "mail", "mail", Permissions.command("mail"),
                mail.command(),
                "/moonbase mail [read [page]|send <player> <message>|clear [all|read|number]]",
                "Read your mail, send mail to any player who has joined before, or delete mail.");
        add(specs, rootChildren, "broadcast", "broadcast", Permissions.command("broadcast"),
                new BroadcastCommand(networkMessages, config.chat, responses),
                "/moonbase broadcast <message>",
                "Broadcast a message across the network.",
                "bc", "bcast", "shout");
        add(specs, rootChildren, "serverbroadcast", "serverbroadcast", Permissions.command("serverbroadcast"),
                new ServerBroadcastCommand(proxy, networkMessages, config.chat, responses),
                "/moonbase serverbroadcast <server[,server...]> <message>",
                "Broadcast a message to the players on one or more servers.",
                "sbc", "sbcast");
        add(specs, rootChildren, "clearchat", "clearchat", Permissions.command("clearchat"),
                new ClearChatCommand(networkMessages, channels, access, responses),
                "/moonbase clearchat <channel>",
                "Clear chat on your server or across the network.");
        add(specs, rootChildren, "socialspy", "socialspy", Permissions.command("socialspy"),
                new SocialSpyCommand(spies, responses),
                "/moonbase socialspy [on|off]",
                "Toggle social spy to view eligible messages you would otherwise miss. Use on or off to set it explicitly.",
                "spy");

        for (var channel : channels.all()) {
            if (UtilityCommands.COMMANDS.contains(channel.id())
                    || channel.aliases().stream().anyMatch(UtilityCommands.COMMANDS::contains)) {
                throw new IllegalArgumentException("Configured channel " + channel.id()
                        + " conflicts with an Moonbase utility command");
            }
            add(specs, rootChildren, "global", channel.id(), channel.id(), Permissions.command("channel"),
                    new QuickChannelCommand(channel, channelCommand, chat, responses),
                    "/moonbase " + channel.id() + " [message]",
                    "Switch to the " + channel.displayName()
                            + " channel or send one message without switching.",
                    channel.aliases().toArray(String[]::new));
        }

        putRoot(rootChildren, new MoonbaseCommand.Child(
                "reload",
                Permissions.command("reload"),
                new ReloadCommand(reload, responses),
                new MoonbaseCommand.Help(
                        "/moonbase reload",
                        "Reload Moonbase's runtime configuration.",
                        List.of())));
        specs.add(new CommandSpec("moonbase", "", new MoonbaseCommand(
                List.copyOf(rootChildren.values()), version, responses), List.of(), "moonbase"));
        return List.copyOf(specs);
    }

    private static List<String> labels(CommandSpec spec) {
        var aliases = new ArrayList<String>();
        aliases.add(spec.name());
        aliases.addAll(spec.aliases());
        aliases.add("moonbase:" + spec.name());
        spec.aliases().forEach(alias -> aliases.add("moonbase:" + alias));
        return aliases;
    }

    private static void add(
            List<CommandSpec> specs,
            Map<String, MoonbaseCommand.Child> rootChildren,
            String standaloneName,
            String rootName,
            String permission,
            SimpleCommand command,
            String usage,
            String description,
            String... aliases
    ) {
        add(specs, rootChildren, standaloneName, standaloneName, rootName, permission, command, usage, description,
                aliases);
    }

    private static void add(
            List<CommandSpec> specs,
            Map<String, MoonbaseCommand.Child> rootChildren,
            String syntax,
            String standaloneName,
            String rootName,
            String permission,
            SimpleCommand command,
            String usage,
            String description,
            String... aliases
    ) {
        specs.add(new CommandSpec(standaloneName, permission, command, List.of(aliases), syntax));
        ArrayList<String> helpAliases = new ArrayList<>();
        helpAliases.add(standaloneName);
        helpAliases.addAll(List.of(aliases));
        putRoot(rootChildren, new MoonbaseCommand.Child(
                rootName,
                permission,
                command,
                new MoonbaseCommand.Help(usage, description, helpAliases)));
    }

    private static void putRoot(
            Map<String, MoonbaseCommand.Child> children,
            MoonbaseCommand.Child child
    ) {
        if (children.put(child.name(), child) != null) {
            throw new IllegalArgumentException(
                    "Configured channel conflicts with /moonbase " + child.name());
        }
    }

    private static SimpleCommand permission(
            String permission,
            SimpleCommand command,
            ResponseService responses
    ) {
        if (permission == null || permission.isBlank()) {
            return command;
        }
        return new SimpleCommand() {
            @Override
            public void execute(Invocation invocation) {
                if (!invocation.source().hasPermission(permission)) {
                    invocation.source().sendMessage(responses.message(
                            ResponseKey.GENERAL_NO_PERMISSION));
                    return;
                }
                command.execute(invocation);
            }

            @Override
            public List<String> suggest(Invocation invocation) {
                return invocation.source().hasPermission(permission)
                        ? command.suggest(invocation)
                        : List.of();
            }
        };
    }
}
