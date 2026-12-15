package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.GroupNames;
import dev.tkkr.moonbase.core.service.GroupPasswords;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CompletionException;
import java.util.function.BiPredicate;

public final class GroupCommand implements SimpleCommand {
    private record GroupRoster(Group group, Set<UUID> members, Set<UUID> invitees) {
    }

    private record NamedMember(String name, boolean invited, boolean online) {
    }

    private record GroupStatus(Group group, NamedMember owner, List<NamedMember> members) {
    }

    private record ListedGroup(Group group, NamedMember owner) {
    }

    private final ProxyServer proxy;
    private final SocialRepository repository;
    private final VelocityChatService chat;
    private final PlayerStateService states;
    private final ChannelRegistry channels;
    private final BiPredicate<Player, String> hasPermission;
    private final ResponseService responses;

    public GroupCommand(
            ProxyServer proxy,
            SocialRepository repository,
            VelocityChatService chat,
            PlayerStateService states,
            ChannelRegistry channels,
            VelocityAccessController access,
            ResponseService responses
    ) {
        this(proxy, repository, chat, states, channels, access::hasPermission, responses);
    }

    GroupCommand(
            ProxyServer proxy,
            SocialRepository repository,
            VelocityChatService chat,
            PlayerStateService states,
            ChannelRegistry channels,
            BiPredicate<Player, String> hasPermission,
            ResponseService responses
    ) {
        this.proxy = proxy;
        this.repository = repository;
        this.chat = chat;
        this.states = states;
        this.channels = channels;
        this.hasPermission = hasPermission;
        this.responses = responses;
    }

    @Override
    public void execute(Invocation invocation) {
        if (!(invocation.source() instanceof Player player)) {
            invocation.source().sendMessage(responses.message(ResponseKey.GROUP_PLAYER_ONLY));
            return;
        }
        if (!states.isLoaded(player.getUniqueId())) {
            player.sendMessage(responses.denial(dev.tkkr.moonbase.core.model.DenialReason.NOT_READY));
            return;
        }
        String[] args = invocation.arguments();
        if (args.length == 0) {
            showStatus(player);
            return;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "create" -> create(player, args);
            case "list" -> list(player);
            case "join" -> join(player, args);
            case "invite" -> invite(player, args);
            case "accept" -> accept(player, args);
            case "leave" -> leave(player);
            case "chat" -> groupChat(player, args);
            default -> usage(player);
        }
    }

    private void showStatus(Player player) {
        repository.groupForMember(player.getUniqueId()).thenCompose(membership -> {
            if (membership.isEmpty()) {
                return CompletableFuture.completedFuture((GroupStatus) null);
            }
            Group group = membership.get().group();
            CompletionStage<Set<UUID>> members = repository.groupMembers(group.id());
            CompletionStage<Set<UUID>> invitees = repository.groupInvitees(group.id(), Instant.now());
            return members.thenCombine(invitees, (accepted, invited) ->
                            new GroupRoster(group, accepted, invited))
                    .thenCompose(this::resolveRoster);
        }).whenComplete((status, error) -> {
            if (error != null) {
                player.sendMessage(responses.message(ResponseKey.GROUP_STORAGE_UNAVAILABLE));
            } else if (status == null) {
                player.sendMessage(responses.message(ResponseKey.GROUP_STATUS_NONE));
            } else {
                Group group = status.group();
                player.sendMessage(responses.message(
                        ResponseKey.GROUP_STATUS_MEMBER,
                        ResponseService.text("group", group.name()),
                        ResponseService.text("visibility",
                                group.visibility().name().toLowerCase(Locale.ROOT)),
                        ResponseService.component("button", switchButton(group))));
                player.sendMessage(responses.message(
                        ResponseKey.GROUP_STATUS_OWNER,
                        ResponseService.component("owner", playerComponent(status.owner()))));
                player.sendMessage(responses.message(
                        ResponseKey.GROUP_STATUS_MEMBERS,
                        ResponseService.component("members", rosterComponent(status.members()))));
            }
        });
    }

    private CompletionStage<GroupStatus> resolveRoster(GroupRoster roster) {
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        ids.add(roster.group().ownerId());
        ids.addAll(roster.members());
        ids.addAll(roster.invitees());
        return repository.playerNames(Set.copyOf(ids)).thenApply(names -> {
            Comparator<NamedMember> byName = Comparator.comparing(
                    NamedMember::name, String.CASE_INSENSITIVE_ORDER);
            List<NamedMember> accepted = orderedMembers(
                    roster.group(), roster.members(), names);
            List<NamedMember> invited = roster.invitees().stream()
                    .filter(id -> !roster.members().contains(id))
                    .map(id -> namedMember(id, names, true))
                    .sorted(byName)
                    .toList();
            NamedMember owner = accepted.getFirst();
            List<NamedMember> displayed = new ArrayList<>(accepted.size() + invited.size());
            displayed.addAll(accepted);
            displayed.addAll(invited);
            return new GroupStatus(roster.group(), owner, List.copyOf(displayed));
        });
    }

    private CompletionStage<List<NamedMember>> resolveCurrentMembers(Group group) {
        return repository.groupMembers(group.id()).thenCompose(members -> {
            LinkedHashSet<UUID> ids = new LinkedHashSet<>();
            ids.add(group.ownerId());
            ids.addAll(members);
            return repository.playerNames(Set.copyOf(ids))
                    .thenApply(names -> orderedMembers(group, members, names));
        });
    }

    private List<NamedMember> orderedMembers(
            Group group,
            Set<UUID> members,
            Map<UUID, String> names
    ) {
        Comparator<NamedMember> byName = Comparator.comparing(
                NamedMember::name, String.CASE_INSENSITIVE_ORDER);
        List<NamedMember> others = members.stream()
                .filter(id -> !id.equals(group.ownerId()))
                .map(id -> namedMember(id, names, false))
                .sorted(byName)
                .toList();
        ArrayList<NamedMember> ordered = new ArrayList<>(1 + others.size());
        ordered.add(namedMember(group.ownerId(), names, false));
        ordered.addAll(others);
        return List.copyOf(ordered);
    }

    private NamedMember namedMember(
            UUID playerId,
            Map<UUID, String> storedNames,
            boolean invited
    ) {
        Player online = proxy.getPlayer(playerId).orElse(null);
        if (online != null) {
            return new NamedMember(online.getUsername(), invited, true);
        }
        return new NamedMember(storedNames.getOrDefault(playerId, playerId.toString()),
                invited, false);
    }

    private Component rosterComponent(List<NamedMember> members) {
        Component roster = Component.empty();
        for (int index = 0; index < members.size(); index++) {
            if (index > 0) {
                roster = roster.append(Component.text(", "));
            }
            NamedMember member = members.get(index);
            roster = roster.append(playerComponent(member));
        }
        return roster;
    }

    private Component playerComponent(NamedMember member) {
        Component result = Component.text(member.name(),
                member.online() ? NamedTextColor.WHITE : NamedTextColor.GRAY);
        if (member.invited()) {
            result = result.append(responses.content(ResponseKey.GROUP_STATUS_INVITED_TAG));
        }
        if (!member.online()) {
            result = result.append(responses.content(ResponseKey.GROUP_STATUS_OFFLINE_TAG));
        }
        return result;
    }

    private void create(Player player, String[] args) {
        if (args.length < 2 || args.length > 3) {
            player.sendMessage(responses.message(ResponseKey.GROUP_CREATE_USAGE));
            return;
        }
        String name = args[1];
        String password = args.length == 3 ? args[2] : null;
        GroupVisibility visibility = password == null ? GroupVisibility.PUBLIC : GroupVisibility.PRIVATE;

        String normalizedName;
        try {
            normalizedName = GroupNames.normalize(name);
        } catch (IllegalArgumentException invalid) {
            player.sendMessage(responses.message(ResponseKey.GROUP_INVALID_NAME));
            return;
        }
        if (visibility == GroupVisibility.PRIVATE) {
            try {
                GroupPasswords.validate(password);
            } catch (IllegalArgumentException invalid) {
                player.sendMessage(responses.message(ResponseKey.GROUP_INVALID_PASSWORD));
                return;
            }
        }
        if (normalizedName.equals("group") || channels.find(normalizedName).isPresent()) {
            player.sendMessage(responses.message(ResponseKey.GROUP_RESERVED_NAME));
            return;
        }

        repository.createGroup(player.getUniqueId(), name, visibility, password)
                .whenComplete((group, error) -> {
                    if (error != null) {
                        sendFailure(player, error);
                        return;
                    }
                    states.setGroupMembership(player.getUniqueId(), group, GroupRole.OWNER);
                    player.sendMessage(responses.message(
                            ResponseKey.GROUP_CREATED,
                            ResponseService.text("visibility", visibility.name().toLowerCase(Locale.ROOT)),
                            ResponseService.text("group", group.name()),
                            ResponseService.component("button", switchButton(group))));
                });
    }

    private void list(Player player) {
        boolean includePrivate = isGroupAdmin(player);
        repository.listGroups(includePrivate)
                .thenCompose(this::resolveGroupOwners)
                .whenComplete((groups, error) -> {
                    if (error != null) {
                        player.sendMessage(responses.message(ResponseKey.GROUP_STORAGE_UNAVAILABLE));
                        return;
                    }
                    if (groups.isEmpty()) {
                        player.sendMessage(responses.message(ResponseKey.GROUP_LIST_EMPTY));
                        return;
                    }
                    player.sendMessage(responses.message(includePrivate
                            ? ResponseKey.GROUP_LIST_HEADING_ALL
                            : ResponseKey.GROUP_LIST_HEADING_PUBLIC));
                    groups.forEach(listed -> {
                        Group group = listed.group();
                        Component ownerAndButton = responses.content(
                                        ResponseKey.GROUP_LIST_OWNER,
                                        ResponseService.component(
                                                "owner", playerComponent(listed.owner())))
                                .append(joinButton(group, includePrivate));
                        player.sendMessage(responses.message(
                                includePrivate
                                        ? ResponseKey.GROUP_LIST_ENTRY
                                        : ResponseKey.GROUP_LIST_PUBLIC_ENTRY,
                                ResponseService.text("group", group.name()),
                                ResponseService.text("visibility",
                                        group.visibility().name().toLowerCase(Locale.ROOT)),
                                ResponseService.component("button", ownerAndButton)));
                    });
                });
    }

    private CompletionStage<List<ListedGroup>> resolveGroupOwners(List<Group> groups) {
        if (groups.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        Set<UUID> ownerIds = groups.stream()
                .map(Group::ownerId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return repository.playerNames(ownerIds).thenApply(names -> groups.stream()
                .map(group -> new ListedGroup(
                        group, namedMember(group.ownerId(), names, false)))
                .toList());
    }

    private void join(Player player, String[] args) {
        if (args.length < 2 || args.length > 3) {
            player.sendMessage(responses.message(ResponseKey.GROUP_JOIN_USAGE));
            return;
        }
        boolean privateGroupBypass = isGroupAdmin(player);
        String password = args.length == 3 ? args[2] : null;
        boolean notificationBypass = bypassesJoinNotifications(player);
        repository.joinGroup(
                        player.getUniqueId(), args[1], password, privateGroupBypass, Instant.now())
                .whenComplete((group, error) -> joined(
                        player,
                        group,
                        error,
                        notificationBypass || (group != null
                                && group.visibility() == GroupVisibility.PRIVATE
                                && privateGroupBypass)));
    }

    private void invite(Player player, String[] args) {
        if (args.length != 2) {
            player.sendMessage(responses.message(ResponseKey.GROUP_INVITE_USAGE));
            return;
        }
        Player target = proxy.getPlayer(args[1]).orElse(null);
        if (target == null || target.equals(player)) {
            player.sendMessage(responses.message(ResponseKey.GROUP_TARGET_UNAVAILABLE));
            return;
        }
        repository.groupForMember(player.getUniqueId()).thenCompose(membership -> {
            if (membership.isEmpty()) {
                throw new GroupException(GroupFailure.NOT_MEMBER, "Inviter is not in a group");
            }
            Group group = membership.get().group();
            return repository.invite(group.id(), player.getUniqueId(), target.getUniqueId(),
                            Instant.now().plus(Duration.ofMinutes(5)))
                    .thenRun(() -> {
                        player.sendMessage(responses.message(
                                ResponseKey.GROUP_INVITE_SENT,
                                ResponseService.text("player", target.getUsername())));
                        target.sendMessage(responses.message(
                                ResponseKey.GROUP_INVITE_RECEIVED,
                                ResponseService.text("player", player.getUsername()),
                                ResponseService.text("group", group.name()),
                                ResponseService.component("button", acceptButton(group))));
                        sendInviteMembers(target, group);
                    });
        }).exceptionally(error -> {
            sendFailure(player, error);
            return null;
        });
    }

    private void sendInviteMembers(Player target, Group group) {
        resolveCurrentMembers(group).whenComplete((members, error) -> {
            if (error != null) {
                target.sendMessage(responses.message(
                        ResponseKey.GROUP_INVITE_MEMBERS_UNAVAILABLE));
                return;
            }
            target.sendMessage(responses.message(
                    ResponseKey.GROUP_INVITE_MEMBERS,
                    ResponseService.component("members", rosterComponent(members))));
        });
    }

    private void accept(Player player, String[] args) {
        if (args.length != 2) {
            player.sendMessage(responses.message(ResponseKey.GROUP_ACCEPT_USAGE));
            return;
        }
        repository.acceptInvite(player.getUniqueId(), args[1], Instant.now())
                .whenComplete((group, error) -> joined(
                        player, group, error, bypassesJoinNotifications(player)));
    }

    private void joined(Player player, Group group, Throwable error, boolean silent) {
        if (error != null) {
            sendFailure(player, error);
            return;
        }
        states.setGroupMembership(player.getUniqueId(), group, GroupRole.MEMBER);
        player.sendMessage(responses.message(
                ResponseKey.GROUP_JOINED,
                ResponseService.text("group", group.name()),
                ResponseService.component("button", switchButton(group))));
        if (!silent) {
            notifyMembersJoined(player, group);
        }
    }

    private void notifyMembersJoined(Player joiningPlayer, Group group) {
        repository.groupMembers(group.id()).whenComplete((memberIds, error) -> {
            if (error != null) {
                return;
            }
            Component notification = responses.message(
                    ResponseKey.GROUP_MEMBER_JOINED,
                    ResponseService.text("player", joiningPlayer.getUsername()),
                    ResponseService.text("group", group.name()));
            memberIds.stream()
                    .filter(memberId -> !memberId.equals(joiningPlayer.getUniqueId()))
                    .map(proxy::getPlayer)
                    .flatMap(Optional::stream)
                    .forEach(member -> member.sendMessage(notification));
        });
    }

    private void leave(Player player) {
        repository.leaveGroup(player.getUniqueId()).whenComplete((result, error) -> {
            if (error != null) {
                sendFailure(player, error);
                return;
            }
            result.affectedMembers().forEach(memberId -> {
                states.clearGroupMembership(memberId, result.group().id());
                if (result.deleted() && !memberId.equals(player.getUniqueId())) {
                    proxy.getPlayer(memberId).ifPresent(member -> member.sendMessage(responses.message(
                            ResponseKey.GROUP_DISBAND_NOTICE,
                            ResponseService.text("group", result.group().name()))));
                }
            });
            player.sendMessage(responses.message(
                    result.deleted() ? ResponseKey.GROUP_DISBANDED : ResponseKey.GROUP_LEFT,
                    ResponseService.text("group", result.group().name())));
        });
    }

    private void groupChat(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(responses.message(ResponseKey.GROUP_CHAT_USAGE));
            return;
        }
        chat.group(player, String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length)));
    }

    private Component acceptButton(Group group) {
        return actionButton(
                ResponseKey.GROUP_ACTION_ACCEPT_LABEL,
                "/moonbase group accept " + group.normalizedName(),
                ResponseKey.GROUP_ACTION_ACCEPT_HOVER,
                group);
    }

    private Component joinButton(Group group, boolean bypass) {
        String command = "/moonbase group join " + group.normalizedName();
        ResponseKey hover = group.visibility() == GroupVisibility.PRIVATE && !bypass
                ? ResponseKey.GROUP_ACTION_JOIN_PRIVATE_HOVER
                : ResponseKey.GROUP_ACTION_JOIN_HOVER;
        return actionButton(ResponseKey.GROUP_ACTION_JOIN_LABEL, command, hover, group);
    }

    private Component switchButton(Group group) {
        return actionButton(
                ResponseKey.GROUP_ACTION_SWITCH_LABEL,
                "/moonbase channel " + group.normalizedName(),
                ResponseKey.GROUP_ACTION_SWITCH_HOVER,
                group);
    }

    private Component actionButton(
            ResponseKey label,
            String command,
            ResponseKey hover,
            Group group
    ) {
        return responses.content(label, ResponseService.text("group", group.name()))
                .clickEvent(ClickEvent.runCommand(command))
                .hoverEvent(HoverEvent.showText(responses.content(
                        hover,
                        ResponseService.text("group", group.name()))));
    }

    private void sendFailure(Player player, Throwable error) {
        Throwable cause = unwrap(error);
        if (cause instanceof GroupException groupError) {
            player.sendMessage(responses.message(switch (groupError.failure()) {
                case NAME_TAKEN -> ResponseKey.GROUP_FAILURE_NAME_TAKEN;
                case ALREADY_MEMBER -> ResponseKey.GROUP_FAILURE_ALREADY_MEMBER;
                case NOT_FOUND -> ResponseKey.GROUP_FAILURE_NOT_FOUND;
                case INVITE_REQUIRED -> ResponseKey.GROUP_FAILURE_INVITE_REQUIRED;
                case PASSWORD_RATE_LIMITED -> ResponseKey.GROUP_FAILURE_PASSWORD_RATE_LIMITED;
                case INVALID_PASSWORD -> ResponseKey.GROUP_FAILURE_INVALID_PASSWORD;
                case INVITE_MISSING_OR_EXPIRED -> ResponseKey.GROUP_FAILURE_INVITE_EXPIRED;
                case NOT_MEMBER -> ResponseKey.GROUP_FAILURE_NOT_MEMBER;
                case NOT_OWNER -> ResponseKey.GROUP_FAILURE_NOT_OWNER;
            }));
            return;
        }
        player.sendMessage(responses.message(ResponseKey.GROUP_STORAGE_UNAVAILABLE));
    }

    private static Throwable unwrap(Throwable error) {
        Throwable current = error;
        while ((current instanceof CompletionException || current instanceof java.util.concurrent.ExecutionException)
                && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    private boolean isGroupAdmin(Player player) {
        return hasPermission.test(player, Permissions.BYPASS_PRIVATE_GROUPS);
    }

    private boolean bypassesJoinNotifications(Player player) {
        return hasPermission.test(player, Permissions.BYPASS_GROUP_JOIN_NOTIFICATIONS);
    }

    private void usage(Player player) {
        player.sendMessage(responses.message(ResponseKey.GROUP_ROOT_USAGE));
    }

    @Override
    public List<String> suggest(Invocation invocation) {
        return suggestAsync(invocation).join();
    }

    /**
     * Suggests the action, then visible players for {@code invite} and the groups the player may see for
     * {@code join}. Pending invitations have no lookup by player, so {@code accept} offers nothing.
     */
    @Override
    public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return CompletableFuture.completedFuture(
                    List.of("create", "list", "join", "invite", "accept", "leave", "chat").stream()
                            .filter(value -> value.startsWith(prefix)).toList());
        }
        if (args.length != 2 || !(invocation.source() instanceof Player player)) {
            return CompletableFuture.completedFuture(List.of());
        }
        String prefix = args[1].toLowerCase(Locale.ROOT);
        return switch (args[0].toLowerCase(Locale.ROOT)) {
            case "invite" -> CompletableFuture.completedFuture(proxy.getAllPlayers().stream()
                    .filter(target -> target != player && chat.canSee(player, target))
                    .map(Player::getUsername)
                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .sorted(String.CASE_INSENSITIVE_ORDER)
                    .toList());
            case "join" -> repository.listGroups(isGroupAdmin(player))
                    .thenApply(groups -> groups.stream().map(Group::name)
                            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                            .sorted(String.CASE_INSENSITIVE_ORDER)
                            .toList())
                    .exceptionally(error -> List.of())
                    .toCompletableFuture();
            default -> CompletableFuture.completedFuture(List.of());
        };
    }
}
