package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.CommandSource;
import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.ChannelDefinition;
import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.utility.Dashboard;
import dev.tkkr.moonbase.utility.UtilityCommands;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.function.BiPredicate;
import java.util.stream.Stream;

public final class ChannelCommand implements SimpleCommand {
    private final ProxyServer proxy;
    private final ChannelRegistry channels;
    private final PlayerStateService states;
    private final BiPredicate<Player, String> hasPermission;
    private final ResponseService responses;
    private final BiPredicate<Player, Player> visible;

    /** {@code visible} decides which players a viewer is offered, so vanished players stay hidden. */
    public ChannelCommand(
            ProxyServer proxy,
            ChannelRegistry channels,
            PlayerStateService states,
            VelocityAccessController access,
            ResponseService responses,
            BiPredicate<Player, Player> visible
    ) {
        this(proxy, channels, states, access::hasPermission, responses, visible);
    }

    ChannelCommand(
            ProxyServer proxy,
            ChannelRegistry channels,
            PlayerStateService states,
            BiPredicate<Player, String> hasPermission,
            ResponseService responses
    ) {
        this(proxy, channels, states, hasPermission, responses, (viewer, target) -> true);
    }

    ChannelCommand(
            ProxyServer proxy,
            ChannelRegistry channels,
            PlayerStateService states,
            BiPredicate<Player, String> hasPermission,
            ResponseService responses,
            BiPredicate<Player, Player> visible
    ) {
        this.proxy = proxy;
        this.channels = channels;
        this.states = states;
        this.hasPermission = hasPermission;
        this.responses = responses;
        this.visible = visible;
    }

    @Override
    public void execute(Invocation invocation) {
        String[] arguments = invocation.arguments();
        if (arguments.length == 0) {
            if (!(invocation.source() instanceof Player player)) {
                invocation.source().sendMessage(responses.message(ResponseKey.CHANNEL_PLAYER_ONLY));
                return;
            }
            if (!states.isLoaded(player.getUniqueId())) {
                player.sendMessage(responses.denial(dev.tkkr.moonbase.core.model.DenialReason.NOT_READY));
                return;
            }
            player.sendMessage(responses.message(
                    ResponseKey.CHANNEL_STATUS_ACTIVE,
                    ResponseService.text("channel", states.activeDisplayName(player.getUniqueId()))));
            player.sendMessage(responses.message(
                    ResponseKey.CHANNEL_STATUS_AVAILABLE,
                    ResponseService.component("channels", channelButtons(player))));
            return;
        }
        if (arguments.length > 2) {
            invocation.source().sendMessage(responses.message(ResponseKey.CHANNEL_USAGE));
            return;
        }

        String requested = arguments[0].toLowerCase(Locale.ROOT);
        boolean forced = arguments.length == 2;
        Player target;
        if (forced) {
            boolean all = UtilityCommands.allPlayers(arguments[1]);
            if (!invocation.source().hasPermission(Permissions.CHANNEL_OTHERS)
                    || all && !invocation.source().hasPermission(Permissions.CHANNEL_ALL)) {
                invocation.source().sendMessage(responses.message(ResponseKey.GENERAL_NO_PERMISSION));
                return;
            }
            if (all) {
                selectAll(invocation.source(), requested);
                return;
            }
            target = PlayerLookup.visible(proxy, invocation.source(), arguments[1], visible).orElse(null);
            if (target == null) {
                invocation.source().sendMessage(responses.message(ResponseKey.CHANNEL_TARGET_OFFLINE));
                return;
            }
        } else if (invocation.source() instanceof Player player) {
            target = player;
        } else {
            invocation.source().sendMessage(responses.message(ResponseKey.CHANNEL_PLAYER_ONLY));
            return;
        }

        select(invocation.source(), target, requested, channels.find(requested).orElse(null), forced);
    }

    private Stream<Player> visiblePlayers(CommandSource source) {
        return proxy.getAllPlayers().stream()
                .filter(target -> !(source instanceof Player viewer) || visible.test(viewer, target));
    }

    private void selectAll(CommandSource source, String requested) {
        ChannelDefinition channel = channels.find(requested).orElse(null);
        var changes = visiblePlayers(source).map(target -> changeChannel(target, requested, channel)
                .handle((name, error) -> {
                    if (error != null || name == null) return false;
                    if (source != target) notifyTarget(target, name);
                    return true;
                }).toCompletableFuture()).toList();
        if (changes.isEmpty()) {
            source.sendMessage(responses.message(ResponseKey.CHANNEL_TARGET_OFFLINE));
            return;
        }
        CompletableFuture.allOf(changes.toArray(CompletableFuture[]::new)).thenRun(() -> {
            int updated = (int) changes.stream().filter(CompletableFuture::join).count();
            Dashboard.channelSummary(responses.dashboard(source::sendMessage),
                    channel == null ? requested : channel.displayName(), updated, changes.size());
        });
    }

    /** Resolve group names against the target's memberships. A null result means the selection was unavailable. */
    private CompletionStage<String> changeChannel(Player target, String requested, ChannelDefinition channel) {
        var id = target.getUniqueId();
        if (!states.isLoaded(id)) return CompletableFuture.completedFuture(null);
        if (channel != null) {
            return states.setActiveChannel(id, channel.id()).thenApply(ignored -> channel.displayName());
        }
        Group group = requested.equals("group") ? states.group(id).orElse(null)
                : states.groups(id).stream().filter(g -> requested.equals(g.normalizedName())).findFirst().orElse(null);
        return group == null ? CompletableFuture.completedFuture(null)
                : states.setActiveGroup(id, group).thenApply(ignored -> group.name());
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        String[] arguments = invocation.arguments();
        if (arguments.length <= 1) {
            String prefix = arguments.length == 0
                    ? ""
                    : arguments[0].toLowerCase(Locale.ROOT);
            Stream<String> names = invocation.source() instanceof Player player
                    ? (invocation.source().hasPermission(Permissions.CHANNEL_OTHERS)
                    ? allSelectableNames(player)
                    : selectableNames(player).stream())
                    : configuredNames();
            return names.filter(channel -> channel.startsWith(prefix)).toList();
        }
        if (arguments.length == 2
                && invocation.source().hasPermission(Permissions.CHANNEL_OTHERS)) {
            String prefix = arguments[1].toLowerCase(Locale.ROOT);
            Stream<String> names = visiblePlayers(invocation.source()).map(Player::getUsername)
                    .sorted(String.CASE_INSENSITIVE_ORDER);
            if (invocation.source().hasPermission(Permissions.CHANNEL_ALL)) {
                names = Stream.concat(names, Stream.of("*"));
            }
            return names.filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }
        return List.of();
    }

    void select(Player player, ChannelDefinition channel) {
        select(player, player, channel.id(), channel, false);
    }

    private void select(
            CommandSource source,
            Player target,
            String requested,
            ChannelDefinition channel,
            boolean forced
    ) {
        if (!states.isLoaded(target.getUniqueId())) {
            source.sendMessage(forced
                    ? responses.message(ResponseKey.CHANNEL_TARGET_NOT_READY)
                    : responses.denial(dev.tkkr.moonbase.core.model.DenialReason.NOT_READY));
            return;
        }
        if (!forced && channel != null && !canUse(target, channel)) {
            target.sendMessage(responses.message(ResponseKey.CHANNEL_NO_ACCESS));
            return;
        }
        changeChannel(target, requested, channel).whenComplete((name, error) -> {
            if (error != null) {
                source.sendMessage(responses.message(channel == null
                        ? ResponseKey.CHANNEL_GROUP_SAVE_FAILED : ResponseKey.CHANNEL_SAVE_FAILED));
            } else if (name == null) {
                source.sendMessage(responses.message(ResponseKey.CHANNEL_UNKNOWN,
                        ResponseService.text("channels", String.join(", ", forced
                                ? allChannelLabels(target) : visibleChannelLabels(target)))));
            } else {
                sendSuccess(source, target, name, forced);
            }
        });
    }

    private void sendSuccess(
            CommandSource source,
            Player target,
            String channel,
            boolean forced
    ) {
        if (!forced) {
            target.sendMessage(responses.message(
                    ResponseKey.CHANNEL_ACTIVE_SET,
                    ResponseService.text("channel", channel)));
            return;
        }
        source.sendMessage(responses.message(
                ResponseKey.CHANNEL_ACTIVE_SET_OTHER,
                ResponseService.text("player", target.getUsername()),
                ResponseService.text("channel", channel)));
        if (source != target) notifyTarget(target, channel);
    }

    private void notifyTarget(Player target, String channel) {
        target.sendMessage(responses.message(ResponseKey.CHANNEL_ACTIVE_SET_FORCED,
                ResponseService.text("channel", channel)));
    }

    private List<String> selectableNames(Player player) {
        Stream<String> configured = channels.all().stream()
                .filter(channel -> canUse(player, channel))
                .flatMap(channel -> Stream.concat(Stream.of(channel.id()), channel.aliases().stream()));
        Stream<String> group = states.groups(player.getUniqueId()).stream().map(Group::normalizedName);
        return Stream.concat(configured, group).toList();
    }

    private Stream<String> configuredNames() {
        return channels.all().stream()
                .flatMap(channel -> Stream.concat(Stream.of(channel.id()), channel.aliases().stream()));
    }

    private Stream<String> allSelectableNames(Player player) {
        Stream<String> group = states.groups(player.getUniqueId()).stream().map(Group::normalizedName);
        return Stream.concat(configuredNames(), group).distinct();
    }

    private Component channelButtons(Player player) {
        Component result = Component.empty();
        for (String label : visibleChannelLabels(player)) {
            String command = "/channel " + label.split(" ", 2)[0];
            if (!result.children().isEmpty()) {
                result = result.append(Component.text(", "));
            }
            result = result.append(Component.text(label).clickEvent(ClickEvent.runCommand(command))
                    .hoverEvent(HoverEvent.showText(Component.text(command))));
        }
        return result;
    }

    private List<String> visibleChannelLabels(Player player) {
        Stream<String> configured = channels.all().stream()
                .filter(channel -> canUse(player, channel))
                .map(channel -> channel.aliases().isEmpty()
                        ? channel.id()
                        : channel.id() + " (" + String.join(", ", channel.aliases()) + ")");
        Stream<String> group = states.groups(player.getUniqueId()).stream().map(Group::normalizedName);
        return Stream.concat(configured, group).toList();
    }

    private List<String> allChannelLabels(Player player) {
        Stream<String> configured = channels.all().stream()
                .map(channel -> channel.aliases().isEmpty()
                        ? channel.id()
                        : channel.id() + " (" + String.join(", ", channel.aliases()) + ")");
        Stream<String> group = states.groups(player.getUniqueId()).stream().map(Group::normalizedName);
        return Stream.concat(configured, group).toList();
    }

    private boolean canUse(Player player, ChannelDefinition channel) {
        return hasPermission.test(player, channel.sendPermission())
                || hasPermission.test(player, channel.bypassPermission())
                || hasPermission.test(player, Permissions.BYPASS_CHANNEL_RESTRICTIONS);
    }
}
