package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.BrigadierCommand;
import com.velocitypowered.api.command.Command;
import com.velocitypowered.api.command.CommandManager;
import com.velocitypowered.api.command.CommandMeta;
import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.utility.Alert;
import dev.tkkr.moonbase.utility.GroupVoice;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigReloadResult;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.MailService;
import dev.tkkr.moonbase.velocity.service.NetworkMessageService;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import dev.tkkr.moonbase.velocity.state.SocialSpyService;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiFunction;
import java.util.function.Supplier;

public final class CommandRegistrar {
    /**
     * A command, its aliases, and the {@link dev.tkkr.moonbase.utility.CommandSyntax} alias naming its arguments.
     * {@code subcommands}, when not empty, replaces {@code syntax} with a literal per subcommand and the syntax of its
     * arguments. The root command decides which subcommands each source can use.
     */
    private record CommandSpec(
            String name,
            String permission,
            SimpleCommand command,
            List<String> aliases,
            String syntax,
            Map<String, String> subcommands
    ) {
        CommandSpec(String name, String permission, SimpleCommand command, List<String> aliases, String syntax) {
            this(name, permission, command, aliases, syntax, Map.of());
        }
    }

    private record RegisteredCommand(CommandMeta meta, Command command) {
    }

    private Supplier<dev.tkkr.moonbase.velocity.link.NetworkUtilities> network = () -> null;

    public void network(Supplier<dev.tkkr.moonbase.velocity.link.NetworkUtilities> network) {
        this.network = network;
    }

    private Supplier<dev.tkkr.moonbase.velocity.discord.DiscordIntegration> discord = () -> null;

    public void discord(Supplier<dev.tkkr.moonbase.velocity.discord.DiscordIntegration> discord) {
        this.discord = discord;
    }

    private Supplier<dev.tkkr.moonbase.velocity.link.ConfigAuthority> authority = () -> null;
    private java.nio.file.Path directory;

    public void diagnostics(Supplier<dev.tkkr.moonbase.velocity.link.ConfigAuthority> authority, java.nio.file.Path directory) {
        this.authority = authority;
        this.directory = directory;
    }

    private final GroupVoice voice;

    private final Object plugin;
    private final CommandManager commands;
    private final String version;
    private final BiFunction<CommandSource, String, List<String>> mentions;
    private volatile MoonbaseCommand dialogRoot;

    public void dialogClick(com.velocitypowered.api.proxy.Player player, dev.tkkr.moonbase.utility.DialogActions.Selection selection) {
        MoonbaseCommand root = dialogRoot;
        if (root != null && selection.name().equals("settings")) {
            root.dialogSettings(player, selection);
        } else if (root != null && selection.chat()) {
            root.execute(new SyntaxCommands.Call(player, "moonbase", selection.encode().split(" ")));
        }
    }

    private List<RegisteredCommand> registered = List.of();

    /** {@code mentions} completes the word being typed in a chat command's message, such as {@code @Al}. */
    public CommandRegistrar(Object plugin, ProxyServer proxy, String version,
                            BiFunction<CommandSource, String, List<String>> mentions, GroupVoice voice) {
        this.voice = voice;
        this.plugin = plugin;
        this.commands = proxy.getCommandManager();
        this.version = Objects.requireNonNull(version, "version");
        this.mentions = Objects.requireNonNull(mentions, "mentions");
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
                    BrigadierCommand brigadier = command instanceof MoonbaseCommand root
                            ? SyntaxCommands.brigadier(label, spec.subcommands(),
                                    name -> source -> root.childAvailable(source, name), command, mentions)
                            : SyntaxCommands.brigadier(label, spec.syntax(), command, mentions);
                    CommandMeta meta = commands.metaBuilder(brigadier).plugin(plugin).build();
                    commands.register(meta, brigadier);
                    replacement.add(new RegisteredCommand(meta, brigadier));
                }
            }
            for (var alias : config.aliases().all()) {
                for (String label : AliasCommands.labels(alias)) {
                    BrigadierCommand brigadier = AliasCommands.brigadier(label, alias, proxy, responses, chat::canSee);
                    CommandMeta meta = commands.metaBuilder(brigadier).plugin(plugin).build();
                    commands.register(meta, brigadier);
                    replacement.add(new RegisteredCommand(meta, brigadier));
                }
            }
            registered = List.copyOf(replacement);
            dialogRoot = specs.stream().map(CommandSpec::command).filter(MoonbaseCommand.class::isInstance)
                    .map(MoonbaseCommand.class::cast).findFirst().orElseThrow();
        } catch (RuntimeException error) {
            replacement.forEach(entry -> commands.unregister(entry.meta()));
            previous.forEach(entry -> commands.register(entry.meta(), entry.command()));
            registered = previous;
            throw error;
        }
    }

    public synchronized void unregister() {
        dialogRoot = null;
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
        ChannelCommand channelCommand = new ChannelCommand(proxy, channels, states, access, responses, chat::canSee);
        LinkedHashMap<String, MoonbaseCommand.Child> rootChildren = new LinkedHashMap<>();
        LinkedHashMap<String, String> rootSyntax = new LinkedHashMap<>();
        rootSyntax.put("help", dev.tkkr.moonbase.utility.CommandSyntax.MOONBASE_HELP);
        ArrayList<CommandSpec> specs = new ArrayList<>();

        add(specs, rootChildren, rootSyntax, "channel", "channel", Permissions.command("channel"),
                channelCommand,
                "/moonbase channel [channel] [player]",
                "View or choose an active channel. Targeting a player requires "
                        + Permissions.CHANNEL_OTHERS + ". Use * for all visible players with " + Permissions.CHANNEL_ALL + ".",
                "ch");
        add(specs, rootChildren, rootSyntax, "msg", "message", Permissions.command("message"),
                new MessageCommand(proxy, chat, responses),
                "/moonbase message <player> <message>",
                "Send a private message to an online player.",
                "tell", "w", "message", "m", "t", "pm", "whisper");
        add(specs, rootChildren, rootSyntax, "reply", "reply", Permissions.command("reply"),
                new ReplyCommand(chat, responses),
                "/moonbase reply <message>",
                "Reply to the last player you privately messaged.",
                "r");
        add(specs, rootChildren, rootSyntax, "me", "me", Permissions.command("me"),
                new MeCommand(chat, states, responses, config.chat),
                "/moonbase me <action>",
                "Send an action to your active chat channel.",
                "action", "describe");
        var groupCommand = new GroupCommand(proxy, repository, chat, states, channels, access, responses, config.utilities.settings().groupInviteMinutes(), network, voice);
        add(specs, rootChildren, rootSyntax, "group", "group", Permissions.command("group"),
                groupCommand,
                "/moonbase group <create|list|mine|members|settings|voice|homes|home|sethome|delhome|tag|colour|switch|join|invite|invites|accept|decline|revoke|leave|chat|send|kick|ban|unban|bans|promote|demote|transfer|rename|privacy|password|listing|disband>",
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
            var group = states.group(player.getUniqueId()).orElse(null);
            if (group == null) {
                player.sendMessage(responses.message(states.groups(player.getUniqueId()).isEmpty()
                        ? ResponseKey.GROUP_NOT_MEMBER : ResponseKey.GROUP_NO_SELECTION));
            } else if (invocation.arguments().length == 0) {
                states.setActiveGroup(player.getUniqueId(), group).whenComplete((ignored, error) ->
                        player.sendMessage(error == null
                                ? responses.message(ResponseKey.CHANNEL_ACTIVE_SET,
                                ResponseService.text("channel", group.name()))
                                : responses.message(ResponseKey.CHANNEL_GROUP_SAVE_FAILED)));
            } else {
                chat.group(player, group.id(), String.join(" ", invocation.arguments()));
            }
        };
        add(specs, rootChildren, rootSyntax, "groupchat", "groupchat", Permissions.command("groupchat"),
                groupChat,
                "/moonbase groupchat [message]",
                "Switch to your group channel or send one group message.",
                "gc", "pc");
        add(specs, rootChildren, rootSyntax, "ignore", "ignore", Permissions.command("ignore"),
                new IgnoreCommand(proxy, states, responses, chat::canSee),
                "/moonbase ignore <player>",
                "Toggle whether you ignore messages from a player.",
                "block");
        add(specs, rootChildren, rootSyntax, "dmtoggle", "dmtoggle", Permissions.command("dmtoggle"),
                new DirectMessagesToggleCommand(states, responses),
                "/moonbase dmtoggle",
                "Toggle whether you accept private messages.",
                "msgtoggle");
        add(specs, rootChildren, rootSyntax, "mail", "mail", Permissions.command("mail"),
                mail.command(),
                "/moonbase mail [read [page]|send <player> <message>|clear [all|read|number]]",
                "Read your mail, send mail to any player who has joined before, or delete mail.");
        add(specs, rootChildren, rootSyntax, "alert", "alert", Permissions.command("alert"), invocation -> {
            var alert = Alert.parse(invocation.arguments(), true);
            var source = invocation.source();
            if (alert == null) {
                source.sendMessage(responses.backend("alert-usage", Alert.USAGE));
                return;
            }
            networkMessages.alert(source, alert).whenComplete((ignored, error) -> source.sendMessage(error == null
                    ? responses.backend("alert-updated", "<green>Alert updated.</green>")
                    : responses.deliveryFailure(error, dev.tkkr.moonbase.velocity.config.ResponseKey.BROADCAST_FAILED)));
        }, "/moonbase alert <show|countdown> <seconds> <colour> <outputs> <message> | stop",
                "Show a notice or countdown across the network.");
        add(specs, rootChildren, rootSyntax, "broadcast", "broadcast", Permissions.command("broadcast"),
                new BroadcastCommand(networkMessages, config.chat, responses),
                "/moonbase broadcast <message>",
                "Broadcast a message across the network.",
                "bc", "bcast", "shout");
        add(specs, rootChildren, rootSyntax, "serverbroadcast", "serverbroadcast", Permissions.command("serverbroadcast"),
                new ServerBroadcastCommand(proxy, networkMessages, config.chat, responses),
                "/moonbase serverbroadcast <server[,server...]> <message>",
                "Broadcast a message to the players on one or more servers.",
                "sbc", "sbcast");
        add(specs, rootChildren, rootSyntax, "clearchat", "clearchat", Permissions.command("clearchat"),
                new ClearChatCommand(networkMessages, channels, access, responses),
                "/moonbase clearchat <channel>",
                "Clear chat on your server or across the network.");
        add(specs, rootChildren, rootSyntax, "socialspy", "socialspy", Permissions.command("socialspy"),
                new SocialSpyCommand(spies, responses),
                "/moonbase socialspy [on|off]",
                "Toggle social spy to view eligible messages you would otherwise miss. Use on or off to set it explicitly.",
                "spy");

        for (var channel : channels.all()) {
            add(specs, rootChildren, rootSyntax, "global", channel.id(), channel.id(), Permissions.command("channel"),
                    new QuickChannelCommand(channel, channelCommand, chat, responses),
                    "/moonbase " + channel.id() + " [message]",
                    "Switch to the " + channel.displayName()
                            + " channel or send one message without switching.",
                    channel.aliases().toArray(String[]::new));
        }

        for (String panel : List.of("settings", "staff")) {
            rootSyntax.put(panel, panel);
            var settings = new SettingsCommand(panel.equals("staff"), proxy, network, repository, states, spies,
                    access, config, responses, mail, groupCommand, chat);
            if (!settings.staff()) {
                add(specs, rootChildren, rootSyntax, "friends", "friends", "", new FriendsCommand(settings),
                        "/moonbase friends [action] [player|page]", "View friends and manage friend requests.", "friend");
            }
            putRoot(rootChildren, new MoonbaseCommand.Child(panel, "", settings,
                    new MoonbaseCommand.Help(panel.equals("staff") ? "/moonbase staff" : "/moonbase settings [text|setting] [value]", panel.equals("staff")
                            ? "Manage your staff controls." : "Use /moonbase settings text for chat controls or /moonbase settings textmode on to keep using chat.", List.of())));
        }
        if (config.discord.botEnabled) {
            specs.add(new CommandSpec("discord", Permissions.command("discord"), invocation -> {
                var bridge = discord.get();
                if (bridge == null) {
                    invocation.source().sendMessage(responses.message(ResponseKey.DISCORD_UNAVAILABLE));
                } else {
                    bridge.linkCommand(invocation);
                }
            }, List.of(), "discord"));
        }
        for (String name : List.of("doctor", "network", "debug")) {
            rootSyntax.put(name, name);
            var diagnostic = new DiagnosticCommand(name, proxy, version, responses, states, repository, access, network,
                    authority, () -> {
                        var bridge = discord.get();
                        return bridge == null ? null : bridge.health();
                    }, directory);
            var help = switch (name) {
                case "doctor" -> new MoonbaseCommand.Help("/moonbase doctor", "Check storage, integrations and backend links.", List.of());
                case "network" -> new MoonbaseCommand.Help("/moonbase network [page]", "Inspect backend reports and settings.", List.of());
                default -> new MoonbaseCommand.Help("/moonbase debug <player>", "Inspect a visible player's routing and permissions.", List.of());
            };
            putRoot(rootChildren, new MoonbaseCommand.Child(name, Permissions.command(name), diagnostic, help));
        }
        rootSyntax.put("reload", "reload");
        putRoot(rootChildren, new MoonbaseCommand.Child(
                "reload",
                Permissions.command("reload"),
                new ReloadCommand(reload, responses),
                new MoonbaseCommand.Help(
                        "/moonbase reload",
                        "Reload Moonbase's runtime configuration.",
                        List.of())));
        specs.add(new CommandSpec("moonbase", "", new MoonbaseCommand(
                List.copyOf(rootChildren.values()), version, responses, config.commandRestrictions.settings(), config.discord.botEnabled), List.of(), "moonbase",
                java.util.Collections.unmodifiableMap(rootSyntax)));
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
            Map<String, String> rootSyntax,
            String standaloneName,
            String rootName,
            String permission,
            SimpleCommand command,
            String usage,
            String description,
            String... aliases
    ) {
        add(specs, rootChildren, rootSyntax, standaloneName, standaloneName, rootName, permission, command, usage,
                description, aliases);
    }

    private static void add(
            List<CommandSpec> specs,
            Map<String, MoonbaseCommand.Child> rootChildren,
            Map<String, String> rootSyntax,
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
        rootSyntax.put(rootName.toLowerCase(java.util.Locale.ROOT), syntax);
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
            public boolean hasPermission(Invocation invocation) {
                return invocation.source().hasPermission(permission) && command.hasPermission(invocation);
            }

            @Override
            public void execute(Invocation invocation) {
                if (!hasPermission(invocation)) {
                    invocation.source().sendMessage(responses.message(
                            ResponseKey.GENERAL_NO_PERMISSION));
                    return;
                }
                command.execute(invocation);
            }

            @Override
            public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
                return hasPermission(invocation)
                        ? command.suggestAsync(invocation)
                        : CompletableFuture.completedFuture(List.of());
            }
        };
    }
}
