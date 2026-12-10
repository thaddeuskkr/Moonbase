package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GroupCommandTest {
    @TempDir
    Path directory;

    @Test
    void baseCommandShowsOwnerVisibilityMembersAndUnexpiredInvitees() throws Exception {
        Instant now = Instant.now();
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer owner = player("Owner");
        UUID memberId = UUID.randomUUID();
        UUID invitedId = UUID.randomUUID();
        UUID expiredInviteeId = UUID.randomUUID();
        var group = repository.createGroup(
                owner.id(), "Builders", GroupVisibility.PRIVATE, "secret-pass")
                .toCompletableFuture().join();
        repository.joinGroup(memberId, group.name(), "secret-pass", false, now)
                .toCompletableFuture().join();
        repository.invite(group.id(), owner.id(), invitedId, now.plusSeconds(300))
                .toCompletableFuture().join();
        repository.invite(group.id(), owner.id(), expiredInviteeId, now.minusSeconds(1))
                .toCompletableFuture().join();
        repository.recordPlayerName(memberId, "Member").toCompletableFuture().join();
        repository.recordPlayerName(invitedId, "Pending").toCompletableFuture().join();
        repository.recordPlayerName(expiredInviteeId, "Expired").toCompletableFuture().join();

        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "moonbase.channel.global.send", "moonbase.channel.global.receive",
                "moonbase.bypass.channel_restrictions", List.of("g"), "<message>")));
        PlayerStateService states = new PlayerStateService(repository, channels, "global");
        states.activate(owner.id());
        states.load(owner.id()).toCompletableFuture().join();
        ProxyServer proxy = proxy(List.of(owner.player()));
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                config.formats.responsePrefix, config.messages);
        GroupCommand command = new GroupCommand(
                proxy, repository, null, states, channels,
                (player, permission) -> false,
                responses);

        command.execute(invocation(owner.player(), "group"));

        assertEquals(List.of(
                "Moonbase » Group: Builders · private [Switch channel]",
                "Moonbase » Owner: Owner",
                "Moonbase » Members: Owner, Member (offline), Pending [invited] (offline)"),
                plain(owner.messages()));
        assertEquals(NamedTextColor.WHITE,
                textColor(owner.messages().get(2), "Owner", null).orElseThrow());
        assertEquals(NamedTextColor.GRAY,
                textColor(owner.messages().get(2), "Member", null).orElseThrow());
        assertEquals(NamedTextColor.GRAY,
                textColor(owner.messages().get(2), "Pending", null).orElseThrow());
    }

    @Test
    void listShowsOnlyPublicGroupsWithoutVisibilityForRegularPlayers() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer viewer = player("Viewer");
        TestPlayer onlineOwner = player("OnlineOwner");
        UUID offlineOwnerId = UUID.randomUUID();
        repository.createGroup(
                offlineOwnerId, "Builders", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.createGroup(
                onlineOwner.id(), "Creators", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.createGroup(
                UUID.randomUUID(), "Secret", GroupVisibility.PRIVATE, "secret-pass")
                .toCompletableFuture().join();
        repository.recordPlayerName(offlineOwnerId, "OfflineOwner")
                .toCompletableFuture().join();

        AtomicInteger nameLookups = new AtomicInteger();
        SocialRepository countedRepository = (SocialRepository) Proxy.newProxyInstance(
                SocialRepository.class.getClassLoader(),
                new Class<?>[]{SocialRepository.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("playerNames")) {
                        nameLookups.incrementAndGet();
                    }
                    try {
                        return method.invoke(repository, arguments);
                    } catch (java.lang.reflect.InvocationTargetException error) {
                        throw error.getCause();
                    }
                });
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "moonbase.channel.global.send", "moonbase.channel.global.receive",
                "moonbase.bypass.channel_restrictions", List.of("g"), "<message>")));
        PlayerStateService states = new PlayerStateService(repository, channels, "global");
        states.activate(viewer.id());
        states.load(viewer.id(), viewer.player().getUsername()).toCompletableFuture().join();
        ProxyServer proxy = proxy(List.of(viewer.player(), onlineOwner.player()));
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                config.formats.responsePrefix, config.messages);
        GroupCommand command = new GroupCommand(
                proxy, countedRepository, null, states, channels,
                (player, permission) -> false,
                responses);

        command.execute(invocation(viewer.player(), "group", "list"));

        assertEquals(List.of(
                "Moonbase » Public groups:",
                "Moonbase »  • Builders · Owner: OfflineOwner (offline) [Join]",
                "Moonbase »  • Creators · Owner: OnlineOwner [Join]"),
                plain(viewer.messages()));
        assertEquals(NamedTextColor.GRAY,
                textColor(viewer.messages().get(1), "OfflineOwner", null).orElseThrow());
        assertEquals(NamedTextColor.WHITE,
                textColor(viewer.messages().get(2), "OnlineOwner", null).orElseThrow());
        assertEquals(1, nameLookups.get());
    }

    @Test
    void listShowsAllGroupsAndVisibilityForPrivateGroupBypass() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer viewer = player("Admin");
        UUID publicOwnerId = UUID.randomUUID();
        UUID privateOwnerId = UUID.randomUUID();
        repository.createGroup(publicOwnerId, "Open", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.createGroup(
                privateOwnerId, "Secret", GroupVisibility.PRIVATE, "secret-pass")
                .toCompletableFuture().join();
        repository.recordPlayerName(publicOwnerId, "PublicOwner").toCompletableFuture().join();
        repository.recordPlayerName(privateOwnerId, "PrivateOwner").toCompletableFuture().join();

        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "moonbase.channel.global.send", "moonbase.channel.global.receive",
                "moonbase.bypass.channel_restrictions", List.of("g"), "<message>")));
        PlayerStateService states = new PlayerStateService(repository, channels, "global");
        states.activate(viewer.id());
        states.load(viewer.id(), viewer.player().getUsername()).toCompletableFuture().join();
        ProxyServer proxy = proxy(List.of(viewer.player()));
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                config.formats.responsePrefix, config.messages);
        GroupCommand command = new GroupCommand(
                proxy, repository, null, states, channels,
                (player, permission) -> permission.equals(Permissions.BYPASS_PRIVATE_GROUPS),
                responses);

        command.execute(invocation(viewer.player(), "group", "list"));

        assertEquals(List.of(
                "Moonbase » Groups:",
                "Moonbase »  • Open (public) · Owner: PublicOwner (offline) [Join]",
                "Moonbase »  • Secret (private) · Owner: PrivateOwner (offline) [Join]"),
                plain(viewer.messages()));
    }

    @Test
    void inviteShowsTheCurrentAcceptedMembersWithOneBatchedNameLookup() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        UUID ownerId = UUID.randomUUID();
        TestPlayer inviter = player("Member");
        TestPlayer target = player("Target");
        var group = repository.createGroup(
                ownerId, "Builders", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.joinGroup(inviter.id(), group.name(), null, false, Instant.now())
                .toCompletableFuture().join();
        repository.recordPlayerName(ownerId, "Owner").toCompletableFuture().join();

        AtomicInteger nameLookups = new AtomicInteger();
        SocialRepository countedRepository = (SocialRepository) Proxy.newProxyInstance(
                SocialRepository.class.getClassLoader(),
                new Class<?>[]{SocialRepository.class},
                (proxy, method, arguments) -> {
                    if (method.getName().equals("playerNames")) {
                        nameLookups.incrementAndGet();
                    }
                    try {
                        return method.invoke(repository, arguments);
                    } catch (java.lang.reflect.InvocationTargetException error) {
                        throw error.getCause();
                    }
                });
        ChannelRegistry channels = new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "moonbase.channel.global.send", "moonbase.channel.global.receive",
                "moonbase.bypass.channel_restrictions", List.of("g"), "<message>")));
        PlayerStateService states = new PlayerStateService(repository, channels, "global");
        states.activate(inviter.id());
        states.load(inviter.id(), inviter.player().getUsername()).toCompletableFuture().join();
        ProxyServer proxy = proxy(List.of(inviter.player(), target.player()));
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                config.formats.responsePrefix, config.messages);
        GroupCommand command = new GroupCommand(
                proxy, countedRepository, null, states, channels,
                (player, permission) -> false,
                responses);

        command.execute(invocation(inviter.player(), "group", "invite", "Target"));

        assertEquals(List.of("Moonbase » Invited Target to your group."), plain(inviter.messages()));
        assertEquals(List.of(
                "Moonbase » Member invited you to Builders. [Accept]",
                "Moonbase » Current members: Owner (offline), Member"),
                plain(target.messages()));
        assertEquals(NamedTextColor.GRAY,
                textColor(target.messages().get(1), "Owner", null).orElseThrow());
        assertEquals(NamedTextColor.WHITE,
                textColor(target.messages().get(1), "Member", null).orElseThrow());
        assertEquals(1, nameLookups.get());
        assertEquals(java.util.Set.of(target.id()),
                repository.groupInvitees(group.id(), Instant.now()).toCompletableFuture().join());
    }

    @Test
    void publicJoinNotifiesEveryOnlineExistingMember() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer owner = player("Owner");
        TestPlayer member = player("Member");
        TestPlayer joining = player("Joining");
        var group = repository.createGroup(
                owner.id(), "Builders", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();
        repository.joinGroup(member.id(), group.name(), null, false, Instant.now())
                .toCompletableFuture().join();

        ChannelRegistry channels = channels();
        PlayerStateService states = loadedStates(repository, channels, joining);
        ProxyServer proxy = proxy(List.of(owner.player(), member.player(), joining.player()));
        GroupCommand command = command(
                proxy, repository, states, channels, (player, permission) -> false);

        command.execute(invocation(joining.player(), "group", "join", "Builders"));

        assertEquals(List.of("Moonbase » Joined Builders. [Switch channel]"),
                plain(joining.messages()));
        assertEquals(List.of("Moonbase » Joining joined Builders."), plain(owner.messages()));
        assertEquals(List.of("Moonbase » Joining joined Builders."), plain(member.messages()));
    }

    @Test
    void acceptingInviteNotifiesEveryOnlineExistingMember() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer owner = player("Owner");
        TestPlayer member = player("Member");
        TestPlayer joining = player("Joining");
        var group = repository.createGroup(
                owner.id(), "Builders", GroupVisibility.PRIVATE, "secret-pass")
                .toCompletableFuture().join();
        repository.joinGroup(member.id(), group.name(), "secret-pass", false, Instant.now())
                .toCompletableFuture().join();
        repository.invite(
                        group.id(), member.id(), joining.id(), Instant.now().plusSeconds(300))
                .toCompletableFuture().join();

        ChannelRegistry channels = channels();
        PlayerStateService states = loadedStates(repository, channels, joining);
        ProxyServer proxy = proxy(List.of(owner.player(), member.player(), joining.player()));
        GroupCommand command = command(
                proxy, repository, states, channels, (player, permission) -> false);

        command.execute(invocation(joining.player(), "group", "accept", "Builders"));

        assertEquals(List.of("Moonbase » Joined Builders. [Switch channel]"),
                plain(joining.messages()));
        assertEquals(List.of("Moonbase » Joining joined Builders."), plain(owner.messages()));
        assertEquals(List.of("Moonbase » Joining joined Builders."), plain(member.messages()));
    }

    @Test
    void joinNotificationBypassMakesPublicJoinSilent() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer owner = player("Owner");
        TestPlayer joining = player("Admin");
        repository.createGroup(owner.id(), "Builders", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();

        ChannelRegistry channels = channels();
        PlayerStateService states = loadedStates(repository, channels, joining);
        ProxyServer proxy = proxy(List.of(owner.player(), joining.player()));
        GroupCommand command = command(proxy, repository, states, channels,
                (player, permission) -> permission.equals(
                        Permissions.BYPASS_GROUP_JOIN_NOTIFICATIONS));

        command.execute(invocation(joining.player(), "group", "join", "Builders"));

        assertEquals(List.of("Moonbase » Joined Builders. [Switch channel]"),
                plain(joining.messages()));
        assertEquals(List.of(), plain(owner.messages()));
    }

    @Test
    void privateGroupBypassDoesNotSilencePublicJoin() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer owner = player("Owner");
        TestPlayer joining = player("Admin");
        repository.createGroup(owner.id(), "Builders", GroupVisibility.PUBLIC, null)
                .toCompletableFuture().join();

        ChannelRegistry channels = channels();
        PlayerStateService states = loadedStates(repository, channels, joining);
        ProxyServer proxy = proxy(List.of(owner.player(), joining.player()));
        GroupCommand command = command(proxy, repository, states, channels,
                (player, permission) -> permission.equals(Permissions.BYPASS_PRIVATE_GROUPS));

        command.execute(invocation(joining.player(), "group", "join", "Builders"));

        assertEquals(List.of("Moonbase » Admin joined Builders."), plain(owner.messages()));
    }

    @Test
    void privateGroupBypassMakesPasswordlessJoinSilent() throws Exception {
        InMemorySocialRepository repository = new InMemorySocialRepository("global");
        TestPlayer owner = player("Owner");
        TestPlayer joining = player("Admin");
        repository.createGroup(
                        owner.id(), "Builders", GroupVisibility.PRIVATE, "secret-pass")
                .toCompletableFuture().join();

        ChannelRegistry channels = channels();
        PlayerStateService states = loadedStates(repository, channels, joining);
        ProxyServer proxy = proxy(List.of(owner.player(), joining.player()));
        GroupCommand command = command(proxy, repository, states, channels,
                (player, permission) -> permission.equals(Permissions.BYPASS_PRIVATE_GROUPS));

        command.execute(invocation(joining.player(), "group", "join", "Builders"));

        assertEquals(List.of("Moonbase » Joined Builders. [Switch channel]"),
                plain(joining.messages()));
        assertEquals(List.of(), plain(owner.messages()));
    }

    private ChannelRegistry channels() {
        return new ChannelRegistry(List.of(new ChannelDefinition(
                "global", "Global", ChannelScope.GLOBAL,
                "moonbase.channel.global.send", "moonbase.channel.global.receive",
                "moonbase.bypass.channel_restrictions", List.of("g"), "<message>")));
    }

    private PlayerStateService loadedStates(
            InMemorySocialRepository repository,
            ChannelRegistry channels,
            TestPlayer player
    ) {
        PlayerStateService states = new PlayerStateService(repository, channels, "global");
        states.activate(player.id());
        states.load(player.id(), player.player().getUsername()).toCompletableFuture().join();
        return states;
    }

    private GroupCommand command(
            ProxyServer proxy,
            SocialRepository repository,
            PlayerStateService states,
            ChannelRegistry channels,
            java.util.function.BiPredicate<Player, String> hasPermission
    ) throws Exception {
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                config.formats.responsePrefix, config.messages);
        return new GroupCommand(
                proxy, repository, null, states, channels, hasPermission, responses);
    }

    private static TestPlayer player(String username) {
        UUID id = UUID.randomUUID();
        ArrayList<Component> messages = new ArrayList<>();
        Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getUsername" -> username;
                    case "sendMessage" -> {
                        if (arguments != null) {
                            for (Object argument : arguments) {
                                if (argument instanceof Component component) {
                                    messages.add(component);
                                }
                            }
                        }
                        yield null;
                    }
                    case "toString" -> username;
                    case "hashCode" -> id.hashCode();
                    case "equals" -> proxy == arguments[0];
                    default -> defaultValue(method.getReturnType());
                });
        return new TestPlayer(id, player, messages);
    }

    private static ProxyServer proxy(List<Player> players) {
        Map<UUID, Player> byId = players.stream().collect(java.util.stream.Collectors.toMap(
                Player::getUniqueId, player -> player));
        Map<String, Player> byName = players.stream().collect(java.util.stream.Collectors.toMap(
                player -> player.getUsername().toLowerCase(java.util.Locale.ROOT),
                player -> player));
        return (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(),
                new Class<?>[]{ProxyServer.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getPlayer" -> arguments[0] instanceof UUID id
                            ? Optional.ofNullable(byId.get(id))
                            : arguments[0] instanceof String name
                            ? Optional.ofNullable(byName.get(name.toLowerCase(java.util.Locale.ROOT)))
                            : Optional.empty();
                    case "getAllPlayers" -> (Collection<Player>) players;
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static SimpleCommand.Invocation invocation(
            CommandSource source,
            String alias,
            String... arguments
    ) {
        return new SimpleCommand.Invocation() {
            @Override
            public CommandSource source() {
                return source;
            }

            @Override
            public String[] arguments() {
                return arguments;
            }

            @Override
            public String alias() {
                return alias;
            }
        };
    }

    private static List<String> plain(List<Component> messages) {
        PlainTextComponentSerializer serializer = PlainTextComponentSerializer.plainText();
        return messages.stream().map(serializer::serialize).toList();
    }

    private static Optional<TextColor> textColor(
            Component root,
            String content,
            TextColor inheritedColor
    ) {
        TextColor effectiveColor = root.color() == null ? inheritedColor : root.color();
        if (root instanceof TextComponent text && text.content().contains(content)) {
            return Optional.ofNullable(effectiveColor);
        }
        for (Component child : root.children()) {
            Optional<TextColor> found = textColor(child, content, effectiveColor);
            if (found.isPresent()) {
                return found;
            }
        }
        return Optional.empty();
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == char.class) {
            return '\0';
        }
        return 0;
    }

    private record TestPlayer(UUID id, Player player, List<Component> messages) {
    }
}
