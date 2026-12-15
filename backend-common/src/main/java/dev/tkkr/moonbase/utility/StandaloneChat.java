package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.PlayerSettings;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.StandaloneSocialRepository;
import dev.tkkr.moonbase.link.BackendLink;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

public final class StandaloneChat<P> {
    private static final String PREFIX = "moonbase.command.";
    private static final Set<String> CHANNELS = Set.of("local", "global");
    private final UtilityCommands.Platform<P> platform;
    private final BackendLink link;
    private final Path directory;
    private final Clock clock;
    private final StandaloneSocialRepository state;
    private final Consumer<String> logger;
    private final Set<UUID> spies = new HashSet<>();
    private final Map<UUID, UUID> replies = new HashMap<>();
    private final MailCommands mail;
    /** Finds a player who has joined this server before by name, for mail to offline players. */
    private final java.util.function.Function<String, MailCommands.Recipient> known;

    public StandaloneChat(UtilityCommands.Platform<P> platform, BackendLink link, Path directory,
                          Clock clock, Consumer<String> logger) throws IOException {
        this(platform, link, directory, clock, logger, name -> null);
    }

    public StandaloneChat(UtilityCommands.Platform<P> platform, BackendLink link, Path directory,
                          Clock clock, Consumer<String> logger,
                          java.util.function.Function<String, MailCommands.Recipient> known) throws IOException {
        this.platform = platform;
        this.link = link;
        this.directory = directory;
        this.clock = clock;
        this.logger = logger;
        this.known = known;
        state = new StandaloneSocialRepository(directory.resolve("chat-state.properties"));
        // Mail operations run in place: they are small and each one is written to disk before it returns.
        mail = new MailCommands(new FileMailStore(directory.resolve("mail.properties"), clock, Runnable::run), clock,
                () -> link.settings().utilities().mail(), logger);
    }

    public static String permission(String alias) {
        return ChatCommandNames.permission(alias);
    }

    public static boolean publiclyAvailable(String permission) {
        return switch (permission) {
            case PREFIX + "moonbase", PREFIX + "channel", PREFIX + "message", PREFIX + "reply", PREFIX + "me",
                    PREFIX + "group", PREFIX + "groupchat", PREFIX + "ignore", PREFIX + "dmtoggle", PREFIX + "mail",
                    "moonbase.channel.local.send", "moonbase.channel.local.receive", "moonbase.channel.global.send",
                    "moonbase.channel.global.receive", "moonbase.channel.group.send", "moonbase.channel.group.receive" -> true;
            default -> false;
        };
    }

    public void joined(P player) {
        if (platform.allowed(player, "moonbase.socialspy.default") && platform.allowed(player, PREFIX + "socialspy")) {
            spies.add(platform.id(player));
        }
        if (link.settings().utilitiesEnabled() && platform.allowed(player, PREFIX + "mail")) {
            mail.joined(platform.id(player), mailSender(player));
        }
    }

    public void disconnected(P player) {
        UUID id = platform.id(player);
        spies.remove(id);
        replies.remove(id);
        replies.values().removeIf(id::equals);
    }

    public boolean intercept(P sender, String text) {
        if (!link.settings().utilitiesEnabled()) {
            return false;
        }
        send(sender, settings(sender).activeChannel(), "standalone-chat", text, false);
        return true;
    }

    public void checkpoint() {
        try {
            state.save();
        } catch (IOException error) {
            logger.accept("Could not save standalone Moonbase chat state: " + error.getMessage());
        }
    }

    public void execute(P sender, String alias, String[] args, java.util.List<String> utilities) {
        String command = ChatCommandNames.canonical(alias);
        if (!platform.allowed(sender, permission(command))) {
            tell(sender, "no-permission", "<red>You do not have permission to do that.</red>", Map.of());
            return;
        }
        if (command.equals("moonbase")) {
            root(sender, args, utilities);
            return;
        }
        if (!link.settings().utilitiesEnabled()) {
            tell(sender, "disabled", "<red>Moonbase utilities are currently unavailable on this server.</red>", Map.of());
            return;
        }
        try {
            switch (command) {
                case "local", "global" -> quick(sender, command, args);
                case "channel" -> channel(sender, args);
                case "message" -> {
                    if (args.length < 2) {
                        usage(sender, "/msg [player] [message]");
                    } else {
                        direct(sender, target(sender, args[0]), words(args, 1));
                    }
                }
                case "reply" -> direct(sender, platform.find(replies.getOrDefault(platform.id(sender), platform.id(sender))),
                        words(args, 0));
                case "me" -> send(sender, settings(sender).activeChannel(), "standalone-action", words(args, 0), false);
                case "ignore" -> ignore(sender, args);
                case "dmtoggle" -> {
                    boolean enabled = !settings(sender).directMessagesEnabled();
                    done(state.setDirectMessagesEnabled(platform.id(sender), enabled));
                    if (enabled) {
                        tell(sender, "dmtoggle-enabled",
                                "<green>Direct messages are now enabled. Other players can message you.</green>", Map.of());
                    } else {
                        tell(sender, "dmtoggle-disabled",
                                "<yellow>Direct messages are now disabled. Use "
                                + ClickArguments.run("/dmtoggle", "green") + " to turn them back on.</yellow>",
                                Map.of());
                    }
                }
                case "socialspy" -> spy(sender, args);
                case "mail" -> mail.execute(mailSender(sender), args);
                case "broadcast" -> send(sender, "global", "standalone-broadcast", words(args, 0), true);
                case "clearchat" -> clearChat(sender, args);
                case "group" -> group(sender, args);
                case "groupchat" -> groupChat(sender, words(args, 0));
                default -> throw new IllegalArgumentException("Unknown chat command: " + command);
            }
        } catch (CompletionException failure) {
            String message = failure.getCause() instanceof GroupException groupFailure
                    ? groupFailure.getMessage() : "Moonbase could not complete that action.";
            tell(sender, "standalone-chat-error", "<red><message></red>", Map.of("message", message));
        } catch (IllegalArgumentException invalid) {
            tell(sender, "standalone-chat-error", "<red><message></red>", Map.of("message", invalid.getMessage()));
        }
    }

    private void clearChat(P sender, String[] args) {
        if (args.length != 1) {
            usage(sender, "/clearchat <channel>");
            return;
        }
        String channel = ChatCommandNames.canonical(args[0].toLowerCase(Locale.ROOT));
        if (!CHANNELS.contains(channel)) {
            tell(sender, "standalone-chat-error", "<red><message></red>", Map.of("message", "Unknown channel."));
            return;
        }
        String target = channel.equals("local") ? "Local" : "Global";
        for (P viewer : platform.players()) {
            if (!platform.allowed(viewer, "moonbase.bypass.chat_clear")) {
                for (int line = 0; line < 50; line++) {
                    platform.message(viewer, "", "", Map.of());
                }
            }
            tell(viewer, "standalone-chat-clear", "<gray><target> chat was cleared by <name>.</gray>",
                    Map.of("name", platform.name(sender), "target", target));
        }
    }

    private void root(P sender, String[] args, java.util.List<String> utilities) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            if (!platform.allowed(sender, PREFIX + "reload")) {
                tell(sender, "no-permission", "<red>You do not have permission to do that.</red>", Map.of());
                return;
            }
            try {
                link.reloadStandalone(UtilityDefaults.standalone(directory));
                tell(sender, "standalone-reload", "<green>Moonbase configuration reloaded.</green>", Map.of());
            } catch (IOException | RuntimeException failure) {
                logger.accept("Could not reload standalone Moonbase configuration: " + failure.getMessage());
                tell(sender, "standalone-reload-failed",
                        "<red>Moonbase could not reload config.properties. Check the server console for details.</red>", Map.of());
            }
            return;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("help")) {
            String names = java.util.stream.Stream.concat(
                    ChatCommandNames.COMMANDS.stream().filter(alias -> platform.allowed(sender, permission(alias))),
                    utilities.stream().filter(alias -> platform.allowed(sender, PREFIX + UtilityCommands.canonical(alias))))
                    .filter(alias -> !alias.equals("moonbase"))
                    .map(alias -> "/moonbase:" + alias).sorted().collect(java.util.stream.Collectors.joining(", "));
            tell(sender, "standalone-help", "<gray>Available commands: <commands></gray>", Map.of("commands", names));
            return;
        }
        String alias = args[0].toLowerCase(Locale.ROOT);
        if (ChatCommandNames.COMMANDS.contains(alias) && !alias.equals("moonbase")) {
            execute(sender, alias, Arrays.copyOfRange(args, 1, args.length), utilities);
        } else {
            usage(sender, "/moonbase help");
        }
    }

    private void quick(P sender, String name, String[] args) {
        if (args.length == 0) {
            select(sender, sender, name);
        } else {
            send(sender, name, "standalone-chat", words(args, 0), false);
        }
    }

    private void channel(P sender, String[] args) {
        if (args.length == 0) {
            tell(sender, "standalone-channel", "<gray>Current channel: <channel>.</gray>",
                    Map.of("channel", channelName(settings(sender).activeChannel())));
            return;
        }
        P subject = sender;
        if (args.length == 2 && platform.allowed(sender, PREFIX + "channel.others")) {
            subject = target(sender, args[1]);
            if (subject == null) {
                unavailable(sender);
                return;
            }
        } else if (args.length != 1) {
            usage(sender, "/channel [local|global|group] [player]");
            return;
        }
        select(sender, subject, ChatCommandNames.canonical(args[0].toLowerCase(Locale.ROOT)));
    }

    private void select(P sender, P subject, String name) {
        if (name.equals("group")) {
            Group group = groupOf(subject);
            if (group == null || !channelAllowed(subject, "group", "send")) {
                unavailable(sender);
                return;
            }
            done(state.setActiveGroupChannel(platform.id(subject), group.id()));
        } else if (CHANNELS.contains(name) && channelAllowed(subject, name, "send")) {
            done(state.setActiveChannel(platform.id(subject), name));
        } else {
            unavailable(sender);
            return;
        }
        Map<String, String> values = Map.of("channel", name);
        tell(subject, "standalone-channel", "<gray>Current channel: <channel>.</gray>", values);
        if (subject != sender) {
            tell(sender, "standalone-channel", "<gray>Current channel: <channel>.</gray>", values);
        }
    }

    private void direct(P sender, P recipient, String text) {
        if (recipient == null || !platform.canSee(sender, recipient)
                || platform.id(recipient).equals(platform.id(sender))) {
            unavailable(sender);
            return;
        }
        if (!valid(sender, text)) {
            return;
        }
        if (!settings(recipient).directMessagesEnabled() || ignored(recipient, sender)) {
            unavailable(sender);
            return;
        }
        Map<String, String> values = Map.of("sender", platform.name(sender), "target", platform.name(recipient), "message", text);
        tell(sender, "standalone-dm-out", "<gray>[You → <target>]</gray> <message>", values);
        tell(recipient, "standalone-dm-in", "<gray>[You ← <sender>]</gray> <message>", values);
        replies.put(platform.id(sender), platform.id(recipient));
        replies.put(platform.id(recipient), platform.id(sender));
        for (P viewer : platform.players()) {
            if (viewer != sender && viewer != recipient && spies.contains(platform.id(viewer))
                    && platform.allowed(viewer, PREFIX + "socialspy")
                    && platform.canSee(viewer, sender) && platform.canSee(viewer, recipient)) {
                tell(viewer, "standalone-dm-spy", "<gray>[Spy] <sender> → <target>:</gray> <message>", values);
            }
        }
    }

    /** Mail for players who have joined this server: the same rules as {@code /msg}, without needing them online. */
    private MailCommands.Sender mailSender(P player) {
        UUID id = platform.id(player);
        String name = platform.name(player);
        return new MailCommands.Sender() {
            @Override
            public UUID id() {
                return id;
            }

            @Override
            public String name() {
                return name;
            }

            @Override
            public void send(String key, String fallback, Map<String, String> values) {
                tell(player, key, fallback, values);
            }

            @Override
            public boolean allowed(String permission) {
                return platform.allowed(player, permission);
            }

            @Override
            public CompletionStage<MailCommands.Recipient> find(String recipient) {
                P online = platform.find(recipient);
                return java.util.concurrent.CompletableFuture.completedFuture(online != null
                        ? new MailCommands.Recipient(platform.id(online), platform.name(online))
                        : known.apply(recipient));
            }

            @Override
            public CompletionStage<Boolean> authorize(MailCommands.Recipient recipient, String text) {
                if (!valid(player, text)) {
                    return java.util.concurrent.CompletableFuture.completedFuture(false);
                }
                boolean accepted = done(state.settings(recipient.id(), "local")).directMessagesEnabled()
                        && !done(state.isIgnoring(recipient.id(), id));
                if (!accepted) {
                    tell(player, "mail-refused", "<red><player> is not accepting mail from you.</red>",
                            Map.of("player", recipient.name()));
                }
                return java.util.concurrent.CompletableFuture.completedFuture(accepted);
            }

            @Override
            public void delivered(MailCommands.Recipient recipient) {
                P online = platform.find(recipient.id());
                if (online != null) {
                    tell(online, "mail-received", "<yellow>You have new mail from <player>. Use "
                            + ClickArguments.run("/mail read", "green") + " to read it.</yellow>",
                            Map.of("player", name));
                }
            }
        };
    }

    private void ignore(P sender, String[] args) {
        P target = args.length == 1 ? target(sender, args[0]) : null;
        if (target == null || platform.id(sender).equals(platform.id(target))) {
            unavailable(sender);
            return;
        }
        boolean next = !ignored(sender, target);
        done(state.setIgnoring(platform.id(sender), platform.id(target), next));
        Map<String, String> values = Map.of("player", platform.name(target));
        if (next) {
            tell(sender, "ignore-enabled",
                    "<green>You are now ignoring <player>. Their chat and direct messages will be hidden from you.</green>", values);
        } else {
            tell(sender, "ignore-disabled", "<green>You are no longer ignoring <player>.</green>", values);
        }
    }

    private void spy(P sender, String[] args) {
        if (args.length > 1 || (args.length == 1 && !Set.of("on", "off").contains(args[0].toLowerCase(Locale.ROOT)))) {
            usage(sender, "/socialspy [on|off]");
            return;
        }
        UUID id = platform.id(sender);
        boolean enabled = args.length == 0 ? !spies.contains(id) : args[0].equalsIgnoreCase("on");
        if (enabled) {
            spies.add(id);
        } else {
            spies.remove(id);
        }
        if (enabled) {
            tell(sender, "socialspy-enabled",
                    "<green>Social spy is now on. You will see eligible messages you would otherwise miss.</green>", Map.of());
        } else {
            tell(sender, "socialspy-disabled", "<yellow>Social spy is now off.</yellow>", Map.of());
        }
    }

    private void group(P sender, String[] args) {
        UUID actor = platform.id(sender);
        String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        switch (action) {
            case "status" -> {
                Group group = groupOf(sender);
                groupNotice(sender, group == null ? "You are not in a group." : "Group: " + group.name());
            }
            case "list" -> groupNotice(sender, "Groups: " + done(state.listGroups(
                    platform.allowed(sender, "moonbase.bypass.private_groups"))).stream()
                    .map(Group::name).collect(java.util.stream.Collectors.joining(", ")));
            case "create" -> {
                if (args.length < 2 || args.length > 3 || CHANNELS.contains(args[1].toLowerCase(Locale.ROOT))
                        || args[1].equalsIgnoreCase("group")) {
                    usage(sender, "/group create [name] [password]");
                    return;
                }
                Group group = done(state.createGroup(actor, args[1],
                        args.length == 3 ? GroupVisibility.PRIVATE : GroupVisibility.PUBLIC,
                        args.length == 3 ? args[2] : null));
                groupNotice(sender, "Created " + group.name() + ".");
            }
            case "join", "accept" -> {
                if (args.length < 2 || args.length > (action.equals("join") ? 3 : 2)) {
                    usage(sender, "/group " + action + " [name]");
                    return;
                }
                Group group = action.equals("accept") ? done(state.acceptInvite(actor, args[1], clock.instant()))
                        : done(state.joinGroup(actor, args[1], args.length == 3 ? args[2] : null,
                        platform.allowed(sender, "moonbase.bypass.private_groups"), clock.instant()));
                groupNotice(sender, "Joined " + group.name() + ".");
            }
            case "invite" -> {
                P invited = args.length == 2 ? target(sender, args[1]) : null;
                Group group = groupOf(sender);
                if (invited == null || invited == sender || group == null) {
                    unavailable(sender);
                    return;
                }
                done(state.invite(group.id(), actor, platform.id(invited), clock.instant().plus(Duration.ofMinutes(5))));
                tell(invited, "standalone-invite", "<yellow><sender> invited you to <group>. Use "
                        + ClickArguments.run("/group accept <group>", "green") + ".</yellow>",
                        Map.of("sender", platform.name(sender), "group", group.name()));
                groupNotice(sender, "Invitation sent to " + platform.name(invited) + ".");
            }
            case "leave" -> {
                var result = done(state.leaveGroup(actor));
                groupNotice(sender, result.deleted() ? "Disbanded " + result.group().name() + "."
                        : "Left " + result.group().name() + ".");
            }
            case "chat" -> groupChat(sender, words(args, 1));
            default -> usage(sender, "/group [create|list|join|invite|accept|leave|chat]");
        }
    }

    /** Returns the names of the groups {@code sender} can see, for {@code /group join} suggestions. */
    public java.util.List<String> groupNames(P sender) {
        try {
            return done(state.listGroups(platform.allowed(sender, "moonbase.bypass.private_groups"))).stream()
                    .map(Group::name).sorted(String.CASE_INSENSITIVE_ORDER).toList();
        } catch (RuntimeException unavailable) {
            return java.util.List.of();
        }
    }

    private void groupChat(P sender, String text) {
        Group group = groupOf(sender);
        if (group == null) {
            groupNotice(sender, "You are not in a group.");
        } else if (text.isEmpty()) {
            select(sender, sender, "group");
        } else {
            send(sender, GroupChannels.id(group.id()), "standalone-chat", text, false);
        }
    }

    private void send(P sender, String channel, String key, String text, boolean broadcast) {
        if (!valid(sender, text)) {
            return;
        }
        var groupId = GroupChannels.groupId(channel);
        String route = channelName(channel);
        if (!broadcast && !channelAllowed(sender, route, "send")) {
            tell(sender, "no-permission", "<red>You do not have permission to do that.</red>", Map.of());
            return;
        }
        Set<UUID> members = groupId.map(id -> done(state.groupMembers(id))).orElse(Set.of());
        if (groupId.isPresent() && !members.contains(platform.id(sender))) {
            groupNotice(sender, "You are not in a group.");
            return;
        }
        Group group = groupId.isPresent() ? groupOf(sender) : null;
        String display = group == null ? route : group.name();
        Map<String, String> values = Map.of("sender", platform.name(sender), "channel", display, "message", text);
        for (P viewer : platform.players()) {
            if (broadcast || (platform.canSee(viewer, sender) && !ignored(viewer, sender)
                    && channelAllowed(viewer, route, "receive")
                    && (groupId.isEmpty() || members.contains(platform.id(viewer))))) {
                tell(viewer, key, switch (key) {
                    case "standalone-action" -> "<gray>* <sender></gray> <message>";
                    case "standalone-broadcast" -> "<gold>[Broadcast]</gold> <message>";
                    default -> "<gray>[<channel>] <sender> »</gray> <message>";
                }, values);
            } else if (groupId.isPresent() && platform.canSee(viewer, sender) && spies.contains(platform.id(viewer))
                    && platform.allowed(viewer, PREFIX + "socialspy")) {
                tell(viewer, "standalone-group-spy", "<gray>[Spy] [<channel>] <sender> »</gray> <message>", values);
            }
        }
    }

    private boolean channelAllowed(P player, String route, String direction) {
        return platform.allowed(player, "moonbase.channel." + route + "." + direction)
                || platform.allowed(player, "moonbase.bypass.channel_restrictions");
    }

    private boolean ignored(P viewer, P sender) {
        return done(state.isIgnoring(platform.id(viewer), platform.id(sender)));
    }

    private boolean valid(P sender, String text) {
        if (!text.isBlank() && text.length() <= 256 && text.chars().noneMatch(Character::isISOControl)) {
            return true;
        }
        tell(sender, "standalone-chat-error", "<red><message></red>", Map.of("message", "Enter a valid message up to 256 characters."));
        return false;
    }

    private static String channelName(String channel) {
        return GroupChannels.groupId(channel).isPresent() ? "group" : channel;
    }

    private P target(P sender, String name) {
        P target = platform.find(name);
        return target != null && platform.canSee(sender, target) ? target : null;
    }

    private Group groupOf(P player) {
        return done(state.groupForMember(platform.id(player))).map(member -> member.group()).orElse(null);
    }

    private PlayerSettings settings(P player) {
        return done(state.settings(platform.id(player), "local"));
    }

    private void groupNotice(P player, String message) {
        tell(player, "standalone-group", "<gray><message></gray>", Map.of("message", message));
    }


    private void usage(P player, String command) {
        tell(player, "standalone-usage", "<gray>Usage: " + ClickArguments.suggest("<suggestion>", "<command>")
                + "</gray>",
                Map.of("command", command, "suggestion", ClickArguments.suggestion(command)));
    }

    private void unavailable(P player) {
        tell(player, "target-unavailable", "<red>That player is not online or cannot be targeted.</red>", Map.of());
    }

    /** Chat lines carry their own formatting, so only command responses get the response prefix. */
    private static final Set<String> CHAT_LINES = Set.of("standalone-chat", "standalone-action", "standalone-broadcast",
            "standalone-dm-in", "standalone-dm-out", "standalone-dm-spy", "standalone-group-spy");

    private void tell(P player, String key, String fallback, Map<String, String> values) {
        var settings = link.settings();
        platform.message(player, CHAT_LINES.contains(key) ? "" : settings.prefix(),
                settings.messages().getOrDefault(key, fallback), values);
    }

    private static String words(String[] args, int start) {
        return String.join(" ", Arrays.copyOfRange(args, start, args.length));
    }

    private static <T> T done(CompletionStage<T> operation) {
        return operation.toCompletableFuture().join();
    }
}
