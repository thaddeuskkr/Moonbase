package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.Friendship;
import dev.tkkr.moonbase.core.service.RequestAudience;
import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupChange;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.PlayerSettings;
import dev.tkkr.moonbase.core.service.GroupChannels;
import dev.tkkr.moonbase.core.service.GroupNames;
import dev.tkkr.moonbase.core.service.GroupPrivacy;
import dev.tkkr.moonbase.core.service.GroupUpdate;
import dev.tkkr.moonbase.core.service.StandaloneSocialRepository;
import dev.tkkr.moonbase.link.BackendLink;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.function.Consumer;

public final class StandaloneChat<P> {
    private static final MentionMatcher MENTIONS = new MentionMatcher("@");
    private static final String PREFIX = "moonbase.command.";
    private static final Set<String> CHANNELS = Set.of("local", "global");
    private final UtilityCommands.Platform<P> platform;
    private final BackendLink link;
    private final Path directory;
    private Alert alert;
    private long alertStart;
    private final Clock clock;
    private final StandaloneSocialRepository state;
    private final Consumer<String> logger;
    private final Set<UUID> spies = new HashSet<>();
    private final Map<UUID, UUID> replies = new HashMap<>();
    /** A platform dialog returns the secret directly, without ever dispatching or logging a password command. */
    @FunctionalInterface
    public interface PasswordPrompt<P> {
        void open(P sender, String title, Consumer<String> submitted);
    }

    private PasswordPrompt<P> passwordPrompt;

    public void passwordPrompt(PasswordPrompt<P> prompt) {
        passwordPrompt = prompt;
    }

    final GroupVoice voice;
    private final MailCommands mail;
    private final UtilityCommands<P> utilities;
    /** Finds a player who has joined this server before by name, for mail to offline players. */
    private final java.util.function.Function<String, MailCommands.Recipient> known;

    public StandaloneChat(UtilityCommands.Platform<P> platform, BackendLink link, Path directory,
                          Clock clock, Consumer<String> logger) throws IOException {
        this(platform, link, directory, clock, logger, name -> null);
    }

    public StandaloneChat(UtilityCommands.Platform<P> platform, BackendLink link, Path directory,
                          Clock clock, Consumer<String> logger,
                          java.util.function.Function<String, MailCommands.Recipient> known) throws IOException {
        this(platform, link, directory, clock, logger, known, null);
    }

    public StandaloneChat(UtilityCommands.Platform<P> platform, BackendLink link, Path directory,
                          Clock clock, Consumer<String> logger,
                          java.util.function.Function<String, MailCommands.Recipient> known, UtilityCommands<P> utilities)
            throws IOException {
        this.utilities = utilities;
        this.platform = platform;
        this.link = link;
        this.directory = directory;
        this.clock = clock;
        this.logger = logger;
        this.known = known;
        state = utilities == null
                ? new StandaloneSocialRepository(directory.resolve("chat-state.properties")) : utilities.social;
        // Mail operations run in place: they are small and each one is written to disk before it returns.
        mail = new MailCommands(new FileMailStore(directory.resolve("mail.properties"), clock, Runnable::run), clock,
                () -> link.settings().utilities().mail(), () -> link.settings().utilities().timezone(), logger);
        voice = GroupVoice.start(state, logger);
    }

    public void close() {
        if (alert != null) platform.alert(null);
        alert = null;
        voice.close();
        checkpoint();
    }

    public void visibilityChanged(P player, boolean vanished) {
        if (vanished) voice.disconnect(platform.id(player));
        else joinGroupVoice(player);
    }

    private void joinGroupVoice(P player) {
        if (voice.available() && autoJoin(player)) {
            voice.login(platform.id(player), groupOf(player), () -> autoJoin(player),
                    task -> platform.schedule(50, task), dashboard(player));
        }
    }

    public static String permission(String alias) {
        return ChatCommandNames.permission(alias);
    }

    public static boolean publiclyAvailable(String permission) {
        if (DialogSettings.PERMISSIONS.contains(permission)) return true;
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
        if (!link.settings().utilitiesEnabled()) {
            return;
        }
        UUID id = platform.id(player);
        done(state.recordPlayerName(id, platform.name(player)));
        joinGroupVoice(player);
        if (platform.allowed(player, PREFIX + "group")) {
            int count = done(state.invitations(platform.id(player), clock.instant())).size();
            if (count > 0) {
                tell(player, "standalone-invite-reminder", "<yellow>Pending group invitations: <count>. "
                        + ClickArguments.run("/group invites", "[View invites]", "green") + "</yellow>",
                        Map.of("count", Integer.toString(count)));
            }
        }
        if (platform.allowed(player, PREFIX + "mail")) {
            mail.joined(platform.id(player), mailSender(player));
        }
    }

    private boolean autoJoin(P player) {
        UUID id = platform.id(player);
        return receives(id, GroupVoice.AUTO_JOIN)
                && platform.find(id) == player && !platform.vanished(player)
                && link.settings().utilitiesEnabled() && link.settings().available("group")
                && platform.allowed(player, PREFIX + "group")
                && !link.settings().commands().blocks("moonbase:group", java.util.List.of("moonbase"), p -> platform.allowed(player, p));
    }

    private CompletionStage<Void> selectDefaultGroup(P player, Group group) {
        UUID id = platform.id(player);
        boolean follow = voice.available() && autoJoin(player)
                && done(state.groupForMember(id)).filter(m -> m.group().id().equals(group.id())).isEmpty();
        var saved = state.selectGroup(id, group.id(), false);
        if (follow) {
            voice.switchGroup(id, group, saved, () -> autoJoin(player), task -> platform.schedule(50, task), dashboard(player));
        }
        return saved;
    }

    public void disconnected(P player) {
        UUID id = platform.id(player);
        voice.disconnect(id);
        spies.remove(id);
        replies.remove(id);
        replies.values().removeIf(id::equals);
    }

    public boolean intercept(P sender, String text) {
        if (!link.settings().utilitiesEnabled()) {
            return false;
        }
        if (utilities != null) utilities.recordInput(sender);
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

    public boolean canRun(P player, String alias) {
        return ChatCommandNames.canonical(alias).equals("friends")
                ? DialogSettings.permitted("friends", node -> platform.allowed(player, node))
                : platform.allowed(player, permission(alias));
    }

    public void execute(P sender, String alias, String[] args, java.util.List<String> utilities) {
        String command = ChatCommandNames.canonical(alias);
        if (!canRun(sender, command)) {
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
                case "friends" -> done(panel(sender).friends(args));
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
                case "alert" -> alert(sender, args);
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

    public boolean receives(UUID id, String key) {
        boolean defaultOn = !key.equals(Friendship.JOIN_ALERTS) && !key.equals(Friendship.LEAVE_ALERTS)
                && !link.settings().utilities().preferencesOff().contains(key);
        return done(state.preferences(id)).getOrDefault(key, defaultOn);
    }

    /** Called only for public presence changes. Skip these viewers in the ordinary announcement. */
    public Set<UUID> friendPresence(UUID subject, String name, boolean joined) {
        if (!link.settings().utilitiesEnabled()) return Set.of();
        var friends = Friendship.ListKind.FRIENDS.players(done(state.preferences(subject)));
        if (friends.isEmpty()) return Set.of();
        String key = joined ? Friendship.JOIN_ALERTS : Friendship.LEAVE_ALERTS;
        var notified = new HashSet<UUID>();
        for (UUID id : friends) {
            P viewer = platform.find(id);
            if (viewer == null || id.equals(subject) || !receives(id, key) || done(state.isIgnoring(id, subject))) continue;
            SettingsPanel.friendPresence(dashboard(viewer), name, joined);
            notified.add(id);
        }
        return notified;
    }

    public boolean childAvailable(P player, String child) {
        String command = ChatCommandNames.canonical(child);
        return switch (command) {
            case "help" -> true;
            case "settings" -> link.settings().utilitiesEnabled() && platform.allowed(player, DialogSettings.PERMISSION);
            case "staff" -> link.settings().utilitiesEnabled() && staffAvailable(player);
            case "doctor", "debug", "network", "reload" -> platform.allowed(player, PREFIX + command);
            default -> link.settings().utilitiesEnabled() && canRun(player, command);
        };
    }

    public boolean offersSetting(P player, String key) {
        return SettingsPanel.offersArgument(key, node -> platform.allowed(player, node), option -> offers(player, option));
    }

    public boolean staffAvailable(P sender) {
        return SettingsPanel.staffAvailable(key -> offers(sender, key));
    }

    private boolean offers(P sender, String key) {
        if (SettingsPanel.NOTICES.contains(key)) {
            return true;
        }
        if (key.equals("combattimer")) return utilities != null && link.settings().utilitiesEnabled()
                && link.settings().utilities().combatLogSeconds() > 0 && !platform.allowed(sender, Gameplay.COMBAT_BYPASS);
        if (Gameplay.PERMISSIONS.contains(key)) {
            return utilities != null && link.settings().utilitiesEnabled() && platform.allowed(sender, Gameplay.permission(key))
                    && (!key.equals("sitting") || utilities.offers(sender, "sit"));
        }
        if (key.equals("autoafk") && (utilities == null || link.settings().utilities().afkSeconds() == 0)) return false;
        if (key.equals(GroupVoice.AUTO_JOIN) && !voice.available()) return false;
        String name = SettingsPanel.command(key);
        if (Set.of("tpa", "tpahere", "tpauto", "tptoggle", "vanish", "fullbright", "powertooltoggle", "seen").contains(name)
                && (utilities == null || !link.settings().utilitiesEnabled())) {
            return false;
        }
        return platform.allowed(sender, permission(name)) && !link.settings().utilities().disabled(name)
                && !link.settings().commands().hides("moonbase:" + name, java.util.List.of("moonbase"), p -> platform.allowed(sender, p));
    }

    private String activeChannelName(P sender) {
        String channel = settings(sender).activeChannel();
        return GroupChannels.groupId(channel).flatMap(group -> done(state.memberships(platform.id(sender))).stream()
                .map(GroupMembership::group).filter(g -> g.id().equals(group)).map(Group::name).findFirst())
                .orElse(channelName(channel));
    }

    void dialogSettings(P sender, DialogActions.Selection selection) {
        if (!platform.allowed(sender, permission("moonbase"))) {
            tell(sender, "no-permission", "<red>You do not have permission to do that.</red>", Map.of());
            return;
        }
        panel(sender, false, selection.arguments().toArray(String[]::new), selection.input());
    }

    private void panel(P sender, boolean staff, String[] args) {
        panel(sender, staff, args, null);
    }

    private void panel(P sender, boolean staff, String[] args, String input) {
        try {
            var menu = utilities == null ? DialogSettings.DISABLED : link.settings().utilities().menu();
            done(panel(sender).open(staff, args, menu, input));
        } catch (CompletionException failure) {
            tell(sender, "storage-error", "<red>Moonbase could not save that change. Please try again or contact an administrator.</red>", Map.of());
        }
    }

    public List<String> suggestions(P sender, String alias, List<String> typed, CommandSyntax.Slot slot) {
        if (alias.equals("moonbase") && !typed.isEmpty()) {
            if (!childAvailable(sender, typed.getFirst())) return List.of();
            if (typed.getFirst().equals("settings")) {
                return done(panel(sender).suggestions(typed.subList(1, typed.size())));
            }
        }
        if (utilities != null && !typed.isEmpty() && (alias.equals("moonbase") ? typed.size() == 2
                && ChatCommandNames.canonical(typed.getFirst()).equals("group")
                : typed.size() == 1 && ChatCommandNames.canonical(alias).equals("group"))
                && Set.of("home", "delhome").contains(typed.getLast())) {
            return done(state.groupForMember(platform.id(sender)))
                    .filter(member -> typed.getLast().equals("home") || member.role() != GroupRole.MEMBER)
                    .map(member -> utilities.groupHomeNames(member.group().id())).orElse(List.of());
        }
        return switch (slot.kind()) {
            case FRIEND_PLAYER -> friendTargets(sender, typed.getLast());
            case GROUP_PLAYER -> groupTargets(sender, typed.getLast());
            case GROUP -> groupSuggestions(sender, slot.name());
            case CHANNEL -> slot.choices().isEmpty() ? selectableChannels(sender) : List.of();
            default -> List.of();
        };
    }

    private List<String> selectableChannels(P sender) {
        boolean others = platform.allowed(sender, PREFIX + "channel.others");
        var names = new java.util.ArrayList<String>();
        for (String name : List.of("local", "global")) {
            if (others || channelAllowed(sender, name, "send")) names.add(name);
        }
        if (others || channelAllowed(sender, "group", "send")) {
            if (others || groupOf(sender) != null) names.add("group");
            names.addAll(membershipNames(sender));
        }
        return names;
    }

    public java.util.List<String> friendTargets(P sender, String action) {
        return done(panel(sender).friendTargets(action));
    }

    private SettingsPanel panel(P sender) {
        UUID id = platform.id(sender);
        var controls = new SettingsPanel.Controls() {
            public boolean menuPermission(String node) {
                return platform.allowed(sender, node);
            }

            public boolean available(String key) {
                return key.equals("friends") || SettingsPanel.FRIEND_SETTINGS.contains(key) ? canOpen("friends") : offers(sender, key);
            }

            public boolean enabled(String key) {
                return switch (key) {
                    case "fullbright" -> utilities.fullbrightSelected(id);
                    case "dmtoggle" -> settings(sender).directMessagesEnabled();
                    case "tpauto", "tptoggle" -> utilities.teleportPreference(sender, key);
                    case "socialspy" -> spies.contains(id);
                    case "vanish" -> platform.vanished(sender);
                    case "tpconfirm", "deathcoords", "coordinates", "direction", "biome", "clock", "refill", "sitting", "durability" -> done(state.preferences(id)).getOrDefault(key, false);
                    case "powertooltoggle" -> utilities.powerToolsEnabled(id);
                    default -> receives(id, key);
                };
            }

            public Map<String, Boolean> preferences() {
                return done(state.preferences(id));
            }

            public int serverAfkSeconds() {
                return link.settings().utilities().afkSeconds();
            }

            public CompletionStage<Void> setValues(Map<String, Boolean> changes) {
                return state.setPreferences(id, changes).thenRun(() -> utilities.refreshGameplay(sender));
            }

            public CompletionStage<Void> setAudience(String key, RequestAudience audience) {
                return state.setPreferences(id, audience.flags(key));
            }

            public CompletionStage<Void> set(String key, boolean on) {
                switch (key) {
                    case "combattimer", "coordinates", "direction", "biome", "clock", "refill", "sitting", "durability" -> { return setValues(Map.of(key, on)); }
                    case "fullbright" -> { return utilities.setFullbright(sender, on); }
                    case "dmtoggle" -> { return state.setDirectMessagesEnabled(id, on); }
                    case "tpauto", "tptoggle", "powertooltoggle" -> {
                        try {
                            if (key.equals("powertooltoggle")) utilities.powerToolsEnabled(id, on);
                            else utilities.setTeleportPreference(sender, key, on);
                        } catch (IOException failure) {
                            return java.util.concurrent.CompletableFuture.failedFuture(failure);
                        }
                    }
                    case "socialspy" -> spy(sender, new String[]{on ? "on" : "off"});
                    case "vanish" -> utilities.execute(sender, "vanish", new String[]{on ? "on" : "off"});
                    default -> { return state.setPreference(id, key, on); }
                }
                return java.util.concurrent.CompletableFuture.completedFuture(null);
            }

            public CompletionStage<Void> unblock(UUID target) {
                return state.setIgnoring(id, target, false);
            }

            public UUID visibleVisitor(String name) {
                P visitor = target(sender, name);
                return visitor != null && platform.name(visitor).equalsIgnoreCase(name) ? platform.id(visitor) : null;
            }

            public String onlineName(UUID target) {
                P other = platform.find(target);
                return other != null && platform.canSee(sender, other) ? platform.name(other) : null;
            }

            public CompletionStage<Void> message(UUID target, String text) {
                direct(sender, platform.find(target), text);
                return CompletableFuture.completedFuture(null);
            }

            public CompletionStage<Void> mail(MailCommands.Recipient recipient, String text) {
                return mail.send(mailSender(sender), recipient, text);
            }

            public CompletionStage<String> lastSeen(UUID target) {
                return CompletableFuture.completedFuture(utilities.lastSeen(target));
            }

            public CompletionStage<java.util.List<TeleportMenu.Target>> teleportTargets(UUID only, boolean visit, boolean summon) {
                return CompletableFuture.completedFuture(utilities.teleportTargets(sender, only, visit, summon));
            }

            public void teleportRequest(UUID target, boolean here) {
                utilities.requestTeleportToPlayer(sender, target, here);
            }

            public Set<UUID> onlinePlayers() {
                return platform.players().stream().map(platform::id).collect(java.util.stream.Collectors.toUnmodifiableSet());
            }

            public String requestTargetName(UUID target) {
                P other = platform.find(target);
                return other != null && !target.equals(id) && !platform.concealed(other)
                        && platform.canSee(sender, other) && platform.canSee(other, sender) ? platform.name(other) : null;
            }

            public void friendChanged(UUID target, Friendship action) {
                P other = platform.find(target);
                if (other != null && platform.canSee(other, sender)) {
                    SettingsPanel.friendNotice(dashboard(other), platform.name(sender), action, key -> receives(target, key));
                }
            }

            public Set<UUID> trusted() {
                return utilities.teleportPreferences().get(id).trusted();
            }

            public CompletionStage<Void> trust(UUID visitor, boolean allow) {
                try {
                    utilities.teleportPreferences().trust(id, visitor, allow);
                    return java.util.concurrent.CompletableFuture.completedFuture(null);
                } catch (IOException failure) {
                    return java.util.concurrent.CompletableFuture.failedFuture(failure);
                }
            }

            public CompletionStage<Void> clearFriendTrust(UUID target) {
                if (utilities == null) return CompletableFuture.completedFuture(null);
                try {
                    utilities.teleportPreferences().trust(id, target, false);
                    utilities.teleportPreferences().trust(target, id, false);
                    return CompletableFuture.completedFuture(null);
                } catch (IOException failure) {
                    return CompletableFuture.failedFuture(failure);
                }
            }

            public Map<String, String> channels(boolean sending) {
                var result = new java.util.TreeMap<String, String>();
                for (String name : CHANNELS) {
                    if (channelAllowed(sender, name, sending ? "send" : "receive")) result.put(name, name);
                }
                if (sending && channelAllowed(sender, "group", "send")) {
                    membershipNames(sender).forEach(name -> result.putIfAbsent(name, name));
                }
                return result;
            }

            public CompletionStage<Void> show(String json) {
                if (!utilities.showDialog(sender, json)) panel(sender, false, new String[]{"text"});
                return CompletableFuture.completedFuture(null);
            }

            public CompletionStage<Void> homes(String action) {
                if (!utilities.homeMenu(sender, action)) panel(sender, false, new String[]{"text"});
                return CompletableFuture.completedFuture(null);
            }

            public CompletionStage<Void> profile(String name, UUID friend) {
                return show(utilities.profileDialog(sender, name, friend));
            }

            public CompletionStage<PlayerActivity.Ranking> ranking(String filter, int offset, int limit) {
                return CompletableFuture.completedFuture(utilities.ranking(sender, filter, offset, limit));
            }

            public GroupDialogs.Actions groups() {
                return new GroupDialogs.Actions() {
                    public java.time.Instant now() { return clock.instant(); }
                    public int inviteMinutes() { return link.settings().utilities().groupInviteMinutes(); }
                    public boolean reserved(String name) { return StandaloneChat.reserved(name); }
                    public void privacyChanged(GroupChange change) {} // Standalone reads the repository directly.
                    public GroupVoice voice() { return voice; }
                    public Dashboard.Output output() { return dashboard(sender); }
                    public void created(Group group) { voice.create(group.id()); }
                    public void joined(Group group) { groupNotice(sender, "Joined " + group.name() + "."); }
                    public void invited(Group group, UUID target) {
                        P other = platform.find(target);
                        if (other != null && platform.canSee(sender, other)) notifyInvited(sender, group, other);
                    }
                    public CompletionStage<Void> select(Group group) {
                        return selectDefaultGroup(sender, group);
                    }
                    public void changed(Group group, GroupAction action, UUID target, String value, GroupChange result) {
                        groupChanged(sender, group, action, target, value, result);
                    }
                };
            }

            public String channel() {
                return activeChannelName(sender);
            }
        };
        return new SettingsPanel(id, state, controls, dashboard(sender));
    }

    private void root(P sender, String[] args, java.util.List<String> utilities) {
        if (args.length > 0 && (args[0].equals("settings") || args[0].equals("staff"))) {
            if (link.settings().utilitiesEnabled()) {
                panel(sender, args[0].equals("staff"), Arrays.copyOfRange(args, 1, args.length));
            } else {
                tell(sender, "disabled", "<red>Moonbase utilities are currently unavailable on this server.</red>", Map.of());
            }
            return;
        }
        if (args.length > 0 && Set.of("doctor", "debug", "network").contains(args[0])) {
            String command = args[0];
            if (!childAvailable(sender, command)) {
                tell(sender, "no-permission", "<red>You do not have permission to do that.</red>", Map.of());
            } else if (command.equals("debug")) {
                P player = args.length == 2 ? target(sender, args[1]) : null;
                if (player == null) {
                    tell(sender, "debug-usage", "<red>Usage: /moonbase debug [online player]</red>", Map.of());
                    return;
                }
                var report = new Diagnostics(dashboard(sender), platform.name(player));
                String route = GroupChannels.groupId(settings(player).activeChannel()).isPresent()
                        ? "Group chat" : activeChannelName(player);
                report.player(route, settings(player).directMessagesEnabled(),
                        platform.vanished(player), node -> platform.allowed(player, node));
                if (this.utilities != null) {
                    report.row("Teleport requests", this.utilities.teleportPreferences().get(platform.id(player)).description());
                    report.row("Activity", this.utilities.away(platform.id(player)) ? "AFK" : "Active");
                }
            } else {
                var report = new Diagnostics(dashboard(sender), "Standalone");
                report.row("Backend link", "Standalone · local configuration");
                if (command.equals("doctor")) {
                    report.row("Utilities", link.settings().utilitiesEnabled() ? "Enabled" : "Disabled");
                    boolean writable = java.nio.file.Files.isWritable(directory);
                    report.check("Data directory", writable ? "Writable" : "Not writable", writable);
                    report.finish();
                }
            }
            return;
        }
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
                        "<red>Moonbase could not reload config.yml or messages.yml. Check the server console for details.</red>", Map.of());
            }
            return;
        }
        if (args.length == 0) {
            var current = link.settings();
            if (current.utilitiesEnabled()) {
                UUID id = platform.id(sender);
                Group selected = groupOf(sender);
                var summary = new Dashboard.Summary(selected == null ? "None" : selected.name(), activeChannelName(sender),
                        this.utilities == null ? "None" : this.utilities.homePreview(sender),
                        done(state.invitations(id, clock.instant())).size(), done(mail.unread(id)));
                Dashboard.menu(dashboard(sender), platform.name(sender), command -> switch (command) {
                    case "settings", "staff" -> childAvailable(sender, command);
                    case "friends" -> childAvailable(sender, command) && offers(sender, command);
                    default -> (ChatCommandNames.COMMANDS.contains(command) || utilities.contains(command))
                            && offers(sender, command);
                }, summary);
            } else {
                Dashboard.HELP.send(dashboard(sender));
            }
            return;
        }
        if (args[0].equalsIgnoreCase("help")) {
            String names = java.util.stream.Stream.concat(
                    ChatCommandNames.COMMANDS.stream().filter(alias -> canRun(sender, alias)),
                    utilities.stream().filter(alias -> platform.allowed(sender, PREFIX + UtilityCommands.canonical(alias))))
                    .filter(alias -> !alias.equals("moonbase") && link.settings().utilitiesEnabled()
                            && link.settings().available(alias) && !link.settings().commands().hides("moonbase:" + alias,
                            List.of("moonbase"), node -> platform.allowed(sender, node)))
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
            for (String name : java.util.List.of("local", "global")) {
                if (channelAllowed(sender, name, "send")) {
                    Dashboard.CHANNEL.send(dashboard(sender), Map.of("channel", name));
                }
            }
            if (channelAllowed(sender, "group", "send")) {
                membershipNames(sender).forEach(name -> Dashboard.CHANNEL.send(dashboard(sender), Map.of("channel", name)));
            }
            return;
        }
        if (args.length > 2) {
            usage(sender, "/channel [local|global|group] [player]");
            return;
        }
        String requested = args[0].toLowerCase(Locale.ROOT);
        String canonical = ChatCommandNames.canonical(requested);
        String name = CHANNELS.contains(canonical) ? canonical : requested;
        if (args.length == 1) {
            select(sender, sender, name);
            return;
        }
        boolean all = UtilityCommands.allPlayers(args[1]);
        if (!platform.allowed(sender, PREFIX + "channel.others")
                || all && !platform.allowed(sender, PREFIX + "channel.all")) {
            tell(sender, "no-permission", "<red>You do not have permission to do that.</red>", Map.of());
            return;
        }
        if (all) {
            int total = 0;
            int updated = 0;
            for (P subject : platform.players()) {
                if (!platform.canSee(sender, subject)) continue;
                total++;
                String selected = changeChannel(subject, name);
                if (selected != null) {
                    updated++;
                    if (subject != sender) channelNotice(subject, selected);
                }
            }
            Dashboard.channelSummary(dashboard(sender), name, updated, total);
            return;
        }
        P subject = target(sender, args[1]);
        if (subject == null) {
            unavailable(sender);
            return;
        }
        select(sender, subject, name);
    }

    private void select(P sender, P subject, String name) {
        String selected = changeChannel(subject, name);
        if (selected == null) {
            unavailable(sender);
            return;
        }
        channelNotice(subject, selected);
        if (subject != sender) channelNotice(sender, selected);
    }

    private String changeChannel(P subject, String name) {
        if (CHANNELS.contains(name)) {
            if (!channelAllowed(subject, name, "send")) return null;
            done(state.setActiveChannel(platform.id(subject), name));
            return name;
        }
        Group group = name.equals("group") ? groupOf(subject) : membership(subject, name);
        if (group == null || !channelAllowed(subject, "group", "send")) return null;
        done(state.setActiveGroupChannel(platform.id(subject), group.id()));
        return group.name();
    }

    private void channelNotice(P player, String channel) {
        tell(player, "standalone-channel", "<gray>Current channel: <channel>.</gray>", Map.of("channel", channel));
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
        if (!settings(recipient).directMessagesEnabled() || ignored(recipient, sender)
                || !done(RequestAudience.accepts(state, platform.id(recipient), platform.id(sender), "dmtoggle"))) {
            unavailable(sender);
            return;
        }
        text = ChatTokens.expand(text, text.contains("[ping]") ? platform.ping(sender) : -1);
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
                P online = target(player, recipient);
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
                        && !done(state.isIgnoring(recipient.id(), id))
                        && done(RequestAudience.accepts(state, recipient.id(), id, "dmtoggle"));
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

    private Dashboard.Output dashboard(P player) {
        return (key, fallback, values) -> {
            var settings = link.settings();
            if (passwordPrompt != null && key.equals(Dashboard.LOCKED.key())) {
                Dashboard.LOCKED_DIALOG.send(dashboard(player), values);
                return;
            }
            if (passwordPrompt != null && key.equals(Dashboard.PRIVACY.key())) {
                Dashboard.PRIVACY_DIALOG.send(dashboard(player), values);
                return;
            }
            platform.message(player, Dashboard.continuation(key) ? "" : settings.prefix(),
                    Dashboard.template(key, settings.messages().get(key), fallback, values), values);
        };
    }

    private boolean prompt(P sender, String action, String[] args) {
        if (passwordPrompt == null) {
            return false;
        }
        boolean setting = action.equals("password") && args.length == 1
                || action.equals("privacy") && args.length == 2 && args[1].equalsIgnoreCase("password");
        boolean creating = action.equals("create");
        if (!setting && !((creating || action.equals("join")) && args.length == 3 && args[2].equals("?"))) {
            return false;
        }
        Group selected = setting ? groupOf(sender) : null;
        if (setting && (selected == null || !selected.ownerId().equals(platform.id(sender)))) {
            groupNotice(sender, "Select a group you own to set its password.");
            return true;
        }
        String title = setting ? "Set password for " + selected.name() : (creating ? "Create " : "Join ") + args[1];
        passwordPrompt.open(sender, title, password -> {
            if (!link.settings().available("group") || link.settings().commands().blocks("group",
                    java.util.List.of("moonbase"), permission -> platform.allowed(sender, permission))) {
                tell(sender, "no-permission", "<red>You do not have permission to do that.</red>", Map.of());
                return;
            }
            if (setting && !selected.equals(groupOf(sender))) {
                groupNotice(sender, "Your selected group changed. Open its settings again.");
                return;
            }
            try {
                dev.tkkr.moonbase.core.service.GroupPasswords.validate(password);
            } catch (IllegalArgumentException invalid) {
                groupNotice(sender, "Enter a password of 4–64 characters without spaces.");
                return;
            }
            if (creating && password.equals("--invite-only")) {
                groupNotice(sender, "Choose another password. This value is reserved.");
                return;
            }
            execute(sender, "group", setting ? new String[]{"password", password}
                    : new String[]{action, args[1], password}, UtilityCommands.COMMANDS);
        });
        return true;
    }

    private void group(P sender, String[] args) {
        UUID actor = platform.id(sender);
        String action = args.length == 0 ? "status" : args[0].toLowerCase(Locale.ROOT);
        if (prompt(sender, action, args)) {
            return;
        }
        switch (action) {
            case "status" -> {
                Group group = groupOf(sender);
                groupNotice(sender, group == null ? selectionHint(sender) : "Group: " + group.name() + " · " + group.visibility().description());
                GroupDashboard.overview(dashboard(sender), group == null ? null : group.name());
                if (group != null) voice.controls(dashboard(sender));
            }
            case "voice" -> voice.execute(actor, groupOf(sender), args, () -> platform.find(actor) == sender,
                    id -> {
                        P other = platform.find(id);
                        return other != null && platform.canSee(sender, other) ? platform.name(other) : null;
                    }, dashboard(sender));
            case "members", "settings" -> done(GroupDashboard.open(dashboard(sender), state, actor, args, clock.instant()));
            case "list" -> {
                boolean bypass = platform.allowed(sender, "moonbase.bypass.private_groups");
                var page = ChatPage.of(done(state.listGroups(bypass)), args.length > 1 ? args[1] : "1");
                for (Group group : page.entries()) {
                    Dashboard row = group.passwordProtected() && !bypass ? Dashboard.LOCKED : Dashboard.PUBLIC;
                    row.send(dashboard(sender), Map.of("group", group.name(), "access", group.visibility().description()));
                }
                page.controls(dashboard(sender), "/group list");
                Dashboard.BACK.send(dashboard(sender));
            }
            case "create" -> {
                if (args.length < 2 || args.length > 3 || reserved(args[1])) {
                    usage(sender, "/group create [name] [password]");
                    return;
                }
                String password = args.length == 3 ? args[2] : null;
                Group group = done(state.createGroup(actor, args[1], GroupVisibility.creationMode(password), password));
                voice.create(group.id());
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
            case "invite" -> invite(sender, args);
            case "invites" -> invitations(sender, args);
            case "decline" -> {
                if (args.length != 2) {
                    usage(sender, "/group decline <group>");
                    return;
                }
                done(state.declineInvite(actor, args[1], clock.instant()));
                groupNotice(sender, "Declined the invitation to " + args[1] + ".");
            }
            case "homes", "home", "sethome", "delhome" -> {
                var membership = done(state.groupForMember(actor)).orElse(null);
                if (membership == null || utilities == null) {
                    groupNotice(sender, selectionHint(sender));
                    return;
                }
                try {
                    GroupHome request = GroupHome.of(membership, args);
                    if (request.command().equals("home") && args.length < 3 && utilities.confirmTravel(sender)) {
                        utilities.confirm(sender, request.confirmation());
                        return;
                    }
                    utilities.groupHome(sender, request, () -> done(state.memberships(actor)).stream()
                            .anyMatch(m -> m.group().id().equals(request.group())));
                } catch (IOException failure) {
                    groupNotice(sender, "Could not save the group home.");
                } catch (IllegalArgumentException invalid) {
                    usage(sender, "/group " + action + (action.equals("homes") ? " [page]" : " [name]"));
                }
            }
            case "tag", "colour", "color" -> {
                Group group = groupOf(sender);
                if (group == null) {
                    groupNotice(sender, selectionHint(sender));
                    return;
                }
                try {
                    var change = done(state.updateGroup(actor, group.id(), GroupUpdate.Appearance.parse(args)));
                    GroupDashboard.appearance(dashboard(sender), change.group());
                } catch (IllegalArgumentException invalid) {
                    GroupDashboard.appearanceUsage(dashboard(sender));
                }
            }
            case "privacy", "listing", "password" -> {
                Group group = groupOf(sender);
                if (group == null || !actor.equals(group.ownerId())) {
                    groupNotice(sender, "Only the group owner can change privacy.");
                    return;
                }
                var result = done(state.changePrivacy(actor, group.id(), GroupPrivacy.parse(args)));
                groupNotice(sender, "Updated " + group.name() + " access to " + result.group().visibility().description() + ".");
            }
            case "bans" -> {
                Group group = groupOf(sender);
                if (group == null || !actor.equals(group.ownerId())) {
                    groupNotice(sender, "Only the group owner can view bans.");
                    return;
                }
                var ids = done(state.bannedPlayers(group.id()));
                var names = done(state.playerNames(ids));
                var banned = ids.stream().map(id -> names.getOrDefault(id, id.toString()))
                        .sorted(String.CASE_INSENSITIVE_ORDER).toList();
                groupNotice(sender, "Banned from " + group.name() + ": " + banned.size());
                GroupDashboard.bans(dashboard(sender), banned, args);
            }
            case "mine" -> {
                var all = done(state.memberships(actor));
                if (all.isEmpty()) {
                    groupNotice(sender, "You are not in a group.");
                }
                for (GroupMembership m : all) {
                    Dashboard.MEMBERSHIP.send(dashboard(sender), Map.of("group", m.group().name(),
                            "role", m.role().name().toLowerCase(Locale.ROOT), "active", m.inactive() ? "" : "★"));
                }
                Dashboard.BACK.send(dashboard(sender));
            }
            case "switch", "send" -> {
                boolean send = action.equals("send");
                if (send ? args.length < 3 : args.length != 2) {
                    usage(sender, send ? "/group send <group> <message>" : "/group switch <group>");
                    return;
                }
                Group selected = membership(sender, args[1]);
                if (selected == null) {
                    groupNotice(sender, "You are not in that group.");
                } else if (send) {
                    send(sender, GroupChannels.id(selected.id()), "standalone-chat", words(args, 2), false);
                } else {
                    done(selectDefaultGroup(sender, selected));
                    groupNotice(sender, "Selected " + selected.name() + " for group commands and /gc.");
                }
            }
            case "ban", "unban", "revoke", "leave", "kick", "promote", "demote", "transfer", "rename", "disband" ->
                    manage(sender, GroupAction.valueOf(action.toUpperCase(Locale.ROOT)), args);
            case "chat" -> groupChat(sender, words(args, 1));
            default -> usage(sender, "/group [create|list|mine|members|settings|voice|homes|home|sethome|delhome|tag|colour|switch|join|invite|invites|accept|decline|revoke|leave|chat|send|kick|ban|unban|bans|promote|demote|transfer|rename|privacy|password|listing|disband]");
        }
    }

    private static final String INVITE_BUTTONS = ClickArguments.run("/group accept <group>", "[Accept]", "green")
            + " " + ClickArguments.run("/group decline <group>", "[Decline]", "red");

    private void invite(P sender, String[] args) {
        if (args.length != 2) {
            usage(sender, "/group invite <player>");
            return;
        }
        Group group = groupOf(sender);
        if (group == null) {
            groupNotice(sender, selectionHint(sender));
            return;
        }
        P online = target(sender, args[1]);
        MailCommands.Recipient target = online == null ? known.apply(args[1])
                : new MailCommands.Recipient(platform.id(online), platform.name(online));
        if (target == null || target.id().equals(platform.id(sender))) {
            unavailable(sender);
            return;
        }
        done(state.recordPlayerName(target.id(), target.name()));
        done(state.invite(group.id(), platform.id(sender), target.id(),
                clock.instant().plus(Duration.ofMinutes(link.settings().utilities().groupInviteMinutes()))));
        notifyInvited(sender, group, online);
        groupNotice(sender, "Invitation sent to " + target.name() + ".");
    }

    private void notifyInvited(P sender, Group group, P online) {
        if (online != null && platform.canSee(online, sender)) {
            tell(online, "standalone-invite", "<yellow><sender> invited you to <group>. " + INVITE_BUTTONS + "</yellow>",
                    Map.of("sender", platform.name(sender), "group", group.name()));
        }
    }

    private void invitations(P sender, String[] args) {
        UUID id = platform.id(sender);
        if (args.length == 2 && (args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
            boolean enabled = args[1].equalsIgnoreCase("on");
            done(state.setInvitesEnabled(id, enabled));
            groupNotice(sender, enabled ? "Group invitations enabled." : "New group invitations disabled.");
        } else if (args.length == 1) {
            var now = clock.instant();
            var pending = done(state.invitations(id, now));
            Dashboard.PREFERENCES.send(dashboard(sender));
            if (pending.isEmpty()) {
                groupNotice(sender, "No pending group invitations.");
            }
            for (var invite : pending) {
                tell(sender, "standalone-pending-invite", "<gray><group> · <minutes> min left " + INVITE_BUTTONS + "</gray>",
                        Map.of("group", invite.group().name(), "minutes",
                                Long.toString(Duration.between(now, invite.expiresAt()).plusSeconds(59).toMinutes())));
            }
        } else {
            usage(sender, "/group invites [on|off]");
        }
    }

    private static boolean reserved(String name) {
        String normalized = GroupNames.normalize(name);
        return normalized.equals("group") || CHANNELS.contains(ChatCommandNames.canonical(normalized));
    }

    private Group membership(P sender, String name) {
        return done(state.memberships(platform.id(sender))).stream().map(GroupMembership::group)
                .filter(group -> group.name().equalsIgnoreCase(name)).findFirst().orElse(null);
    }

    public java.util.List<String> membershipNames(P sender) {
        return done(state.memberships(platform.id(sender))).stream().map(m -> m.group().name())
                .sorted(String.CASE_INSENSITIVE_ORDER).toList();
    }

    private void manage(P sender, GroupAction action, String[] args) {
        Group group = groupOf(sender);
        UUID actor = platform.id(sender);
        if (group == null) {
            groupNotice(sender, "Select a group with /group switch <group>.");
            return;
        }
        if (action.needsConfirmation(group, args)) {
            if (group.ownerId().equals(actor)) {
                groupNotice(sender, "Type /group disband " + group.name() + " to confirm.");
            } else {
                groupNotice(sender, "Only the group owner can do that.");
            }
            return;
        }
        if (!action.validArguments(args)) {
            usage(sender, "/group " + args[0] + (action == GroupAction.LEAVE ? "" :
                    action == GroupAction.RENAME ? " <name>" : " <player>"));
            return;
        }
        String value = args.length == 2 ? args[1] : "";
        UUID target = actor;
        if (action == GroupAction.RENAME) {
            if (reserved(value)) {
                groupNotice(sender, "That name is reserved for a chat channel.");
                return;
            }
        } else if (action != GroupAction.DISBAND && action != GroupAction.LEAVE) {
            P online = target(sender, value);
            MailCommands.Recipient offline = online == null ? known.apply(value) : null;
            target = online != null ? platform.id(online) : offline == null ? null : offline.id();
            if (target == null) {
                unavailable(sender);
                return;
            }
            done(state.recordPlayerName(target, online != null ? platform.name(online) : offline.name()));
        }
        var result = done(state.manage(actor, group.id(), action, target, value));
        groupChanged(sender, group, action, target, value, result);
    }

    private void groupChanged(P sender, Group group, GroupAction action, UUID target, String value, GroupChange result) {
        UUID actor = platform.id(sender);
        voice.changed(action, result);
        String message = switch (action) {
            case BAN -> "Banned " + value + " from " + group.name();
            case UNBAN -> "Unbanned " + value + " from " + group.name();
            case REVOKE -> "Revoked the invitation to " + group.name() + " for " + value;
            case KICK -> "Removed " + value + " from " + group.name();
            case PROMOTE -> "Promoted " + value + " to manager of " + group.name();
            case DEMOTE -> "Changed " + value + " to a member of " + group.name();
            case TRANSFER -> "Transferred ownership of " + group.name() + " to " + value;
            case RENAME -> "Renamed " + group.name() + " to " + value;
            case LEAVE -> "Left " + group.name();
            case DISBAND -> "Disbanded " + group.name();
        };
        groupNotice(sender, message + ".");
        if (action == GroupAction.REVOKE || action == GroupAction.UNBAN) {
            return;
        }
        for (P other : platform.players()) {
            UUID id = platform.id(other);
            if (!id.equals(actor) && (id.equals(target) || result.deleted() && result.affectedMembers().contains(id))) {
                groupNotice(other, message + ".");
            }
        }
    }

    public java.util.List<String> groupTargets(P sender, String action) {
        return done(GroupDashboard.targets(state, platform.id(sender),
                GroupAction.valueOf(action.toUpperCase(Locale.ROOT)), clock.instant()));
    }

    public java.util.List<String> groupSuggestions(P sender, String slot) {
        return switch (slot) {
            case "invitation" -> done(state.invitations(platform.id(sender), clock.instant())).stream()
                    .map(invite -> invite.group().name()).toList();
            case "group" -> groupNames(sender);
            default -> membershipNames(sender);
        };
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

    private void alert(P sender, String[] args) {
        Alert next = Alert.parse(args, false);
        if (next == null) {
            tell(sender, "alert-usage", Alert.USAGE, Map.of());
            return;
        }
        alert = next;
        alertStart = clock.millis();
        tickAlert();
        if (next.sends("chat")) {
            for (P viewer : platform.players()) {
                tell(viewer, "alert-chat", "<gold><message></gold>", Map.of("message", next.title(next.seconds())));
            }
        }
        tell(sender, "alert-updated", "<green>Alert updated.</green>", Map.of());
    }

    public void tickAlert() {
        if (alert == null) return;
        Alert.Frame frame = link.settings().utilitiesEnabled() ? alert.frame(clock.millis() - alertStart) : null;
        platform.alert(frame);
        if (frame == null) alert = null;
    }

    private void groupChat(P sender, String text) {
        Group group = groupOf(sender);
        if (group == null) {
            groupNotice(sender, selectionHint(sender));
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
        Group group = groupId.isEmpty() ? null : done(state.memberships(platform.id(sender))).stream()
                .map(GroupMembership::group).filter(g -> g.id().equals(groupId.get())).findFirst().orElseThrow();
        text = ChatTokens.expand(text, text.contains("[ping]") ? platform.ping(sender) : -1);
        var mentions = MENTIONS.findNameStarts(text);
        Group selected = group == null && key.equals("standalone-chat") ? groupOf(sender) : null;
        String display = group == null ? route : group.label();
        Map<String, String> values = Map.of("sender", platform.name(sender), "channel", display, "message", text,
                "tag", selected == null ? "" : selected.tag());
        String fallback = switch (key) {
            case "standalone-action" -> "<gray>* <sender></gray> <message>";
            case "standalone-broadcast" -> "<gold>[Broadcast]</gold> <message>";
            default -> "<gray>[<channel>] <click:run_command:\"/profile <sender>\"><sender></click> »</gray> <message>";
        };
        String template = link.settings().messages().getOrDefault(key, fallback);
        if (group != null) {
            template = ClickArguments.styleLabel(template, "<channel>", group.styled("<channel>"));
        } else if (selected != null && !selected.tag().isEmpty()) {
            template = ClickArguments.styleLabel(template, "<sender>", selected.styled("[<tag>]") + " <sender>");
        }
        for (P viewer : platform.players()) {
            if (!broadcast && group == null && viewer != sender && !receives(platform.id(viewer), "channel-" + route)) continue;
            if (group != null && viewer != sender && members.contains(platform.id(viewer))
                    && !receives(platform.id(viewer), "group-" + group.id())) {
                continue;
            }
            if (broadcast || (!ignored(viewer, sender)
                    && channelAllowed(viewer, route, "receive")
                    && (groupId.isEmpty() || members.contains(platform.id(viewer))))) {
                if (viewer != sender && MentionMatcher.matchesName(text, mentions, platform.name(viewer))) {
                    if (receives(platform.id(viewer), "sounds")) {
                        platform.mentionSound(viewer);
                    }
                    if (receives(platform.id(viewer), "highlights")) {
                        highlight(viewer, template, values);
                        continue;
                    }
                }
                platform.message(viewer, "", template, values);
            } else if (groupId.isPresent() && spies.contains(platform.id(viewer))
                    && platform.allowed(viewer, PREFIX + "socialspy")) {
                tell(viewer, "standalone-group-spy", "<gray>[Spy] [<channel>] <sender> »</gray> <message>", values);
            }
        }
    }

    private boolean channelAllowed(P player, String route, String direction) {
        return platform.allowed(player, "moonbase.channel." + route + "." + direction)
                || platform.allowed(player, "moonbase.bypass.channel_restrictions");
    }

    // Only trusted formatting enters the template. Every slice of chat remains a literal placeholder.
    private void highlight(P viewer, String template, Map<String, String> values) {
        String text = values.get("message");
        var matcher = MENTIONS.highlightPattern(platform.name(viewer)).matcher(text);
        var parts = new HashMap<>(values);
        var tags = new StringBuilder();
        int offset = 0;
        int index = 0;
        while (matcher.find()) {
            parts.put("part" + index, text.substring(offset, matcher.start()));
            parts.put("tag" + index, matcher.group());
            tags.append("<part").append(index).append("><yellow><tag").append(index).append("></yellow>");
            offset = matcher.end();
            index++;
        }
        parts.put("tail", text.substring(offset));
        platform.message(viewer, "", template.replace("<message>", tags.append("<tail>").toString()), parts);
    }

    private boolean ignored(P viewer, P sender) {
        return done(state.isIgnoring(platform.id(viewer), platform.id(sender)));
    }

    private boolean valid(P sender, String text) {
        if (DialogActions.messageValid(text)) {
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

    private String selectionHint(P player) {
        return membershipNames(player).isEmpty() ? "You are not in a group." : "Select a group with /group switch <group>.";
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
