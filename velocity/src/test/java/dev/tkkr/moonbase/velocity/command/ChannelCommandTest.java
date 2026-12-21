package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.permission.Tristate;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.ChannelScope;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.InMemorySocialRepository;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.AppConfig;
import dev.tkkr.moonbase.velocity.config.ConfigLoader;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ChannelCommandTest {
    @TempDir
    Path directory;

    @Test
    void playerSuggestionsMatchCaseInsensitivelyAndFilterIneligibleNamesBeforeSorting() {
        var hidden = player("Ivy", Set.of()).player();
        var online = proxy(List.of(player("iris", Set.of()).player(), hidden, player("Ian", Set.of()).player(),
                player("Alice", Set.of()).player()));
        for (String prefix : List.of("I", "i")) {
            assertEquals(List.of("Ian", "iris"), PlayerLookup.suggestions(online, prefix, target -> target != hidden));
        }
    }

    @Test
    void changingAnotherPlayerRequiresTheAdditionalPermission() throws Exception {
        Fixture fixture = fixture(Set.of());

        fixture.command().execute(invocation(
                fixture.actor().player(), "channel", "local", "Target"));

        assertEquals("global", fixture.states().activeChannel(fixture.target().id()));
        assertEquals(List.of("Moonbase » You do not have permission to use this command."),
                plain(fixture.actor().messages()));
        assertEquals(List.of(), fixture.target().messages());
    }

    @Test
    void permittedSenderForcesTheTargetChannelAndNotifiesBothPlayers() throws Exception {
        Fixture fixture = fixture(Set.of(Permissions.CHANNEL_OTHERS));

        fixture.command().execute(invocation(
                fixture.actor().player(), "channel", "local", "target"));

        assertEquals("local", fixture.states().activeChannel(fixture.target().id()));
        assertEquals(List.of("Moonbase » Set Target's active channel to Local."),
                plain(fixture.actor().messages()));
        assertEquals(List.of("Moonbase » Your active channel was set to Local."),
                plain(fixture.target().messages()));
    }

    @Test
    void wildcardRequiresBothPermissionsAndOnlySuggestsVisiblePlayers() throws Exception {
        for (String permission : List.of(Permissions.CHANNEL_OTHERS, Permissions.CHANNEL_ALL)) {
            var fixture = fixture(Set.of(permission));
            var command = invocation(fixture.actor().player(), "ch", "l", "*");
            assertEquals(List.of(), fixture.command().suggest(command));
            fixture.command().execute(command);
            assertEquals("global", fixture.states().activeChannel(fixture.actor().id()));
            assertEquals("global", fixture.states().activeChannel(fixture.target().id()));
            assertEquals(List.of("Moonbase » You do not have permission to use this command."),
                    plain(fixture.actor().messages()));
        }

        var fixture = fixture(Set.of(Permissions.CHANNEL_OTHERS, Permissions.CHANNEL_ALL), false);
        var actor = fixture.actor().player();
        assertEquals(List.of("Actor", "*"), fixture.command().suggest(invocation(actor, "channel", "local", "")));
        fixture.command().execute(invocation(actor, "channel", "local", "*"));
        assertEquals("local", fixture.states().activeChannel(fixture.actor().id()));
        assertEquals("global", fixture.states().activeChannel(fixture.target().id()));
        assertEquals(List.of("Moonbase » Channel Local · Updated 1 · Skipped 0"), plain(fixture.actor().messages()));
        assertEquals(List.of(), fixture.target().messages());
    }

    @Test
    void wildcardUsesTheChannelAliasAndSendsOneSummaryEvenWithUnloadedPlayers() throws Exception {
        var fixture = fixture(Set.of(Permissions.CHANNEL_OTHERS, Permissions.CHANNEL_ALL));
        var actor = fixture.actor().player();
        assertEquals(List.of("*"), fixture.command().suggest(invocation(actor, "ch", "l", "*")));
        fixture.command().execute(invocation(actor, "ch", "l", "*"));
        assertEquals("local", fixture.states().activeChannel(fixture.actor().id()));
        assertEquals("local", fixture.states().activeChannel(fixture.target().id()));
        assertEquals(List.of("Moonbase » Channel Local · Updated 2 · Skipped 0"), plain(fixture.actor().messages()));
        assertEquals(List.of("Moonbase » Your active channel was set to Local."), plain(fixture.target().messages()));

        fixture.states().remove(fixture.target().id());
        fixture.command().execute(invocation(actor, "channel", "global", "**"));
        assertEquals("local", fixture.states().activeChannel(fixture.actor().id()));
        assertEquals("Moonbase » That player is not online.", plain(fixture.actor().messages()).getLast());
        fixture.command().execute(invocation(actor, "channel", "global", "*"));
        assertEquals("global", fixture.states().activeChannel(fixture.actor().id()));
        assertEquals("Moonbase » Channel Global · Updated 1 · Skipped 1", plain(fixture.actor().messages()).getLast());
        assertEquals(1, fixture.target().messages().size());
    }

    @Test
    void wildcardWaitsForDelayedWritesAndCountsFailuresWithoutNotifyingFailedTargets() throws Exception {
        var delayed = new CompletableFuture<Void>();
        var repository = new InMemorySocialRepository("global") {
            UUID fail;
            @Override
            public CompletionStage<Void> setActiveChannel(UUID id, String channel) {
                return id.equals(fail) ? delayed : super.setActiveChannel(id, channel);
            }
        };
        var fixture = fixture(Set.of(Permissions.CHANNEL_OTHERS, Permissions.CHANNEL_ALL), true, repository);
        repository.fail = fixture.target().id();
        fixture.command().execute(invocation(fixture.actor().player(), "channel", "local", "*"));
        assertEquals(List.of(), fixture.actor().messages());
        delayed.completeExceptionally(new IllegalStateException("storage unavailable"));
        assertEquals("local", fixture.states().activeChannel(fixture.actor().id()));
        assertEquals("global", fixture.states().activeChannel(fixture.target().id()));
        assertEquals(List.of(), fixture.target().messages());
        assertEquals(List.of("Moonbase » Channel Local · Updated 1 · Skipped 1"), plain(fixture.actor().messages()));
    }

    @Test
    void wildcardResolvesEachPlayersOwnGroupWithoutListingPrivateNames() throws Exception {
        var fixture = fixture(Set.of(Permissions.CHANNEL_OTHERS, Permissions.CHANNEL_ALL));
        var target = fixture.target().id();
        fixture.repository().createGroup(target, "Builders", GroupVisibility.PRIVATE, "test-password").toCompletableFuture().join();
        fixture.states().load(target).toCompletableFuture().join();
        assertEquals(List.of("group"), fixture.command().suggest(invocation(fixture.actor().player(), "channel", "gr")));
        assertEquals(List.of(), fixture.command().suggest(invocation(fixture.actor().player(), "channel", "b")));
        assertEquals(List.of("builders"), fixture.command().suggest(invocation(fixture.target().player(), "channel", "b")));
        fixture.command().execute(invocation(fixture.actor().player(), "channel", "group", "*"));
        assertEquals("global", fixture.states().activeChannel(fixture.actor().id()));
        assertEquals("Builders", fixture.states().activeDisplayName(target));
        assertEquals(List.of("Moonbase » Channel group · Updated 1 · Skipped 1"), plain(fixture.actor().messages()));
        assertEquals(List.of("Moonbase » Your active channel was set to Builders."), plain(fixture.target().messages()));
    }

    @Test
    void targetSuggestionsArePermissionAware() throws Exception {
        Fixture denied = fixture(Set.of());
        Fixture permitted = fixture(Set.of(Permissions.CHANNEL_OTHERS));

        assertEquals(List.of(), denied.command().suggest(invocation(
                denied.actor().player(), "channel", "local", "Ta")));
        assertEquals(List.of("Target"), permitted.command().suggest(invocation(
                permitted.actor().player(), "channel", "local", "Ta")));
        assertEquals(List.of("local", "l"), permitted.command().suggest(invocation(
                permitted.actor().player(), "channel", "l")));
    }

    @Test
    void hiddenOnlineOnlyTargetsBehaveLikeAbsentPlayers() throws Exception {
        Fixture fixture = fixture(Set.of(Permissions.CHANNEL_OTHERS), false);
        Player actor = fixture.actor().player();
        for (String name : List.of("Target", "Absent")) {
            fixture.command().execute(invocation(actor, "channel", "local", name));
            fixture.ignore().execute(invocation(actor, "ignore", name));
        }
        var replies = plain(fixture.actor().messages());
        assertEquals(4, replies.size());
        assertEquals(replies.subList(0, 2), replies.subList(2, 4));
        assertEquals("global", fixture.states().activeChannel(fixture.target().id()));
        assertEquals(false, fixture.states().isIgnoring(fixture.actor().id(), fixture.target().id()));
        assertEquals(List.of(), fixture.target().messages());
    }

    private Fixture fixture(Set<String> actorPermissions) throws Exception {
        return fixture(actorPermissions, true);
    }

    private Fixture fixture(Set<String> actorPermissions, boolean visible) throws Exception {
        return fixture(actorPermissions, visible, new InMemorySocialRepository("global"));
    }

    private Fixture fixture(Set<String> actorPermissions, boolean visible, InMemorySocialRepository repository) throws Exception {
        ChannelRegistry channels = new ChannelRegistry(List.of(
                channel("global", "Global", "g"),
                channel("local", "Local", "l")));
        PlayerStateService states = new PlayerStateService(repository, channels, "global");
        TestPlayer actor = player("Actor", actorPermissions);
        TestPlayer target = player("Target", Set.of());
        for (TestPlayer player : List.of(actor, target)) {
            states.activate(player.id());
            states.load(player.id()).toCompletableFuture().join();
        }
        ProxyServer proxy = proxy(List.of(actor.player(), target.player()));
        AppConfig config = new ConfigLoader().load(directory);
        ResponseService responses = new ResponseService(
                config.formats.responsePrefix, config.messages);
        ChannelCommand command = new ChannelCommand(
                proxy, channels, states, (player, permission) -> false, responses, (viewer, other) -> viewer == other || visible);
        var ignore = new IgnoreCommand(proxy, states, responses, (viewer, other) -> visible);
        return new Fixture(command, states, actor, target, ignore, repository);
    }

    private static ChannelDefinition channel(String id, String displayName, String alias) {
        return new ChannelDefinition(
                id, displayName, ChannelScope.GLOBAL,
                "moonbase.channel." + id + ".send",
                "moonbase.channel." + id + ".receive",
                Permissions.BYPASS_CHANNEL_RESTRICTIONS,
                List.of(alias), "<message>");
    }

    private static TestPlayer player(String username, Set<String> permissions) {
        UUID id = UUID.randomUUID();
        ArrayList<Component> messages = new ArrayList<>();
        Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[]{Player.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getUniqueId" -> id;
                    case "getUsername" -> username;
                    case "getPermissionValue" -> permissions.contains(arguments[0])
                            ? Tristate.TRUE : Tristate.FALSE;
                    case "hasPermission" -> permissions.contains(arguments[0]);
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
        Map<String, Player> byName = players.stream().collect(java.util.stream.Collectors.toMap(
                player -> player.getUsername().toLowerCase(Locale.ROOT),
                player -> player));
        return (ProxyServer) Proxy.newProxyInstance(
                ProxyServer.class.getClassLoader(),
                new Class<?>[]{ProxyServer.class},
                (proxy, method, arguments) -> switch (method.getName()) {
                    case "getPlayer" -> arguments[0] instanceof String name
                            ? Optional.ofNullable(byName.get(name.toLowerCase(Locale.ROOT)))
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

    private record Fixture(
            ChannelCommand command,
            PlayerStateService states,
            TestPlayer actor,
            TestPlayer target,
            IgnoreCommand ignore,
            InMemorySocialRepository repository
    ) {
    }
}
