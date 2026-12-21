package dev.tkkr.moonbase.velocity.command;

import com.velocitypowered.api.command.SimpleCommand;
import com.velocitypowered.api.proxy.Player;
import com.velocitypowered.api.proxy.ProxyServer;
import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupAction;
import dev.tkkr.moonbase.core.model.GroupChange;
import dev.tkkr.moonbase.utility.GroupDialogs;
import dev.tkkr.moonbase.core.model.GroupException;
import dev.tkkr.moonbase.core.model.GroupFailure;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.service.ChannelRegistry;
import dev.tkkr.moonbase.core.service.GroupNames;
import dev.tkkr.moonbase.core.service.GroupPasswords;
import dev.tkkr.moonbase.core.service.GroupPrivacy;
import dev.tkkr.moonbase.core.service.GroupUpdate;
import dev.tkkr.moonbase.core.service.SocialRepository;
import dev.tkkr.moonbase.utility.ChatPage;
import dev.tkkr.moonbase.utility.CommandSyntax;
import dev.tkkr.moonbase.utility.Dashboard;
import dev.tkkr.moonbase.utility.GroupDashboard;
import dev.tkkr.moonbase.utility.GroupHome;
import dev.tkkr.moonbase.utility.GroupVoice;
import dev.tkkr.moonbase.velocity.Permissions;
import dev.tkkr.moonbase.velocity.config.ResponseKey;
import dev.tkkr.moonbase.velocity.integration.VelocityAccessController;
import dev.tkkr.moonbase.velocity.link.NetworkUtilities;
import dev.tkkr.moonbase.velocity.service.AsyncFailures;
import dev.tkkr.moonbase.velocity.service.ResponseService;
import dev.tkkr.moonbase.velocity.service.VelocityChatService;
import dev.tkkr.moonbase.velocity.state.PlayerStateService;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;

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
import java.util.function.BiPredicate;

public final class GroupCommand implements SimpleCommand {
    private record GroupRoster(Group group, Map<UUID, GroupRole> members, Set<UUID> invitees) {
    }

    private record NamedMember(String name, boolean invited, boolean online, boolean manager) {
    }

    private record GroupStatus(Group group, NamedMember owner, List<NamedMember> members) {
    }

    private record ListedGroup(Group group, NamedMember owner) {
    }

    private final GroupVoice voice;
    private final int inviteMinutes;
    private final ProxyServer proxy;
    private final SocialRepository repository;
    private final VelocityChatService chat;
    private final PlayerStateService states;
    private final ChannelRegistry channels;
    private final BiPredicate<Player, String> hasPermission;
    private final ResponseService responses;
    private final BiPredicate<Player, Player> visible;

    private java.util.function.Supplier<NetworkUtilities> network = () -> null;

    public GroupCommand(
            ProxyServer proxy,
            SocialRepository repository,
            VelocityChatService chat,
            PlayerStateService states,
            ChannelRegistry channels,
            VelocityAccessController access,
            ResponseService responses, int inviteMinutes, java.util.function.Supplier<NetworkUtilities> network, GroupVoice voice
    ) {
        this(proxy, repository, chat, states, channels, access::hasPermission, responses, chat::canSee, inviteMinutes, voice);
        this.network = network;
    }

    GroupCommand(
            ProxyServer proxy,
            SocialRepository repository,
            VelocityChatService chat,
            PlayerStateService states,
            ChannelRegistry channels,
            BiPredicate<Player, String> hasPermission,
            ResponseService responses,
            BiPredicate<Player, Player> visible, int inviteMinutes, GroupVoice voice
    ) {
        this.voice = voice;
        this.inviteMinutes = inviteMinutes;
        this.visible = visible;
        this.proxy = proxy;
        this.repository = repository;
        this.chat = chat;
        this.states = states;
        this.channels = channels;
        this.hasPermission = hasPermission;
        this.responses = responses;
    }

    boolean voiceAvailable() {
        return voice.available();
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
            case "list" -> list(player, args.length > 1 ? args[1] : "1");
            case "voice" -> voice.execute(player.getUniqueId(), states.group(player.getUniqueId()).orElse(null), args,
                    () -> proxy.getPlayer(player.getUniqueId()).orElse(null) == player,
                    () -> network.get() != null && network.get().hidden(player),
                    id -> proxy.getPlayer(id).filter(other -> visible.test(player, other)).map(Player::getUsername).orElse(null),
                    responses.dashboard(player::sendMessage));
            case "members", "settings" -> GroupDashboard.open(responses.dashboard(player::sendMessage), repository,
                    player.getUniqueId(), args, Instant.now()).exceptionally(error -> {
                        sendFailure(player, error);
                        return null;
                    });
            case "join" -> join(player, args);
            case "invite" -> invite(player, args);
            case "invites" -> invitations(player, args);
            case "decline" -> decline(player, args);
            case "home", "homes", "sethome", "delhome" -> groupHome(player, args);
            case "colour", "color", "tag" -> appearance(player, args);
            case "privacy", "password", "listing" -> privacy(player, args);
            case "bans" -> bans(player, args);
            case "accept" -> accept(player, args);
            case "mine" -> mine(player);
            case "switch", "send" -> select(player, args);
            case "ban", "unban", "revoke", "kick", "promote", "demote", "transfer", "rename", "leave", "disband" ->
                    manage(player, GroupAction.valueOf(args[0].toUpperCase(Locale.ROOT)), args);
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
            CompletionStage<Map<UUID, GroupRole>> members = repository.groupRoles(group.id());
            CompletionStage<Set<UUID>> invitees = repository.groupInvitees(group.id(), Instant.now());
            return members.thenCombine(invitees, (accepted, invited) ->
                            new GroupRoster(group, accepted, invited))
                    .thenCompose(roster -> resolveRoster(player, roster));
        }).whenComplete((status, error) -> {
            if (error != null) {
                player.sendMessage(responses.message(ResponseKey.GROUP_STORAGE_UNAVAILABLE));
            } else if (status == null) {
                player.sendMessage(responses.message(states.groups(player.getUniqueId()).isEmpty()
                        ? ResponseKey.GROUP_STATUS_NONE : ResponseKey.GROUP_NO_SELECTION));
                GroupDashboard.overview(responses.dashboard(player::sendMessage), null);
            } else {
                Group group = status.group();
                player.sendMessage(responses.message(
                        ResponseKey.GROUP_STATUS_MEMBER,
                        ResponseService.text("group", group.name()),
                        ResponseService.text("visibility",
                                group.visibility().label()),
                        ResponseService.component("button", switchButton(group))));
                player.sendMessage(responses.message(
                        ResponseKey.GROUP_STATUS_OWNER,
                        ResponseService.component("owner", playerComponent(status.owner()))));
                player.sendMessage(responses.message(
                        ResponseKey.GROUP_STATUS_MEMBERS,
                        ResponseService.component("members", rosterComponent(status.members().stream().limit(6).toList())
                                .append(Component.text(status.members().size() > 6 ? " …" : "")))));
                GroupDashboard.overview(responses.dashboard(player::sendMessage), group.name());
                voice.controls(responses.dashboard(player::sendMessage));
            }
        });
    }

    private CompletionStage<GroupStatus> resolveRoster(Player viewer, GroupRoster roster) {
        LinkedHashSet<UUID> ids = new LinkedHashSet<>();
        ids.add(roster.group().ownerId());
        ids.addAll(roster.members().keySet());
        ids.addAll(roster.invitees());
        return repository.playerNames(Set.copyOf(ids)).thenApply(names -> {
            Comparator<NamedMember> byName = Comparator.comparing(
                    NamedMember::name, String.CASE_INSENSITIVE_ORDER);
            List<NamedMember> accepted = orderedMembers(
                    viewer, roster.group(), roster.members(), names);
            List<NamedMember> invited = roster.invitees().stream()
                    .filter(id -> !roster.members().containsKey(id))
                    .map(id -> namedMember(viewer, id, names, true, false))
                    .sorted(byName)
                    .toList();
            NamedMember owner = accepted.getFirst();
            List<NamedMember> displayed = new ArrayList<>(accepted.size() + invited.size());
            displayed.addAll(accepted);
            displayed.addAll(invited);
            return new GroupStatus(roster.group(), owner, List.copyOf(displayed));
        });
    }

    private CompletionStage<List<NamedMember>> resolveCurrentMembers(Player viewer, Group group) {
        return repository.groupRoles(group.id()).thenCompose(members -> {
            LinkedHashSet<UUID> ids = new LinkedHashSet<>();
            ids.add(group.ownerId());
            ids.addAll(members.keySet());
            return repository.playerNames(Set.copyOf(ids))
                    .thenApply(names -> orderedMembers(viewer, group, members, names));
        });
    }

    private List<NamedMember> orderedMembers(
            Player viewer, Group group,
            Map<UUID, GroupRole> members,
            Map<UUID, String> names
    ) {
        Comparator<NamedMember> byName = Comparator.comparing(
                NamedMember::name, String.CASE_INSENSITIVE_ORDER);
        List<NamedMember> others = members.keySet().stream()
                .filter(id -> !id.equals(group.ownerId()))
                .map(id -> namedMember(viewer, id, names, false, members.get(id) == GroupRole.MANAGER))
                .sorted(byName)
                .toList();
        ArrayList<NamedMember> ordered = new ArrayList<>(1 + others.size());
        ordered.add(namedMember(viewer, group.ownerId(), names, false, false));
        ordered.addAll(others);
        return List.copyOf(ordered);
    }

    private NamedMember namedMember(
            Player viewer, UUID playerId,
            Map<UUID, String> storedNames,
            boolean invited, boolean manager
    ) {
        Player online = proxy.getPlayer(playerId).orElse(null);
        if (online != null && visible.test(viewer, online)) {
            return new NamedMember(online.getUsername(), invited, true, manager);
        }
        return new NamedMember(storedNames.getOrDefault(playerId, playerId.toString()),
                invited, false, manager);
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
        if (member.name().matches("[a-zA-Z0-9_.-]+")) {
            result = result.clickEvent(ClickEvent.runCommand("/profile " + member.name()));
        }
        if (member.manager()) {
            result = result.append(responses.content(ResponseKey.GROUP_MANAGER_TAG));
        }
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
        GroupVisibility visibility = GroupVisibility.creationMode(password);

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
                    voice.create(group.id());
                    states.setGroupMembership(player.getUniqueId(), group, GroupRole.OWNER);
                    player.sendMessage(responses.message(
                            ResponseKey.GROUP_CREATED,
                            ResponseService.text("visibility", visibility.label()),
                            ResponseService.text("group", group.name()),
                            ResponseService.component("button", switchButton(group))));
                });
    }

    private void list(Player player, String requested) {
        boolean includePrivate = isGroupAdmin(player);
        repository.listGroups(includePrivate)
                .thenApply(groups -> ChatPage.of(groups, requested))
                .thenCompose(page -> resolveGroupOwners(player, page.entries())
                        .thenApply(entries -> new ChatPage<>(entries, page.number(), page.total())))
                .whenComplete((page, error) -> {
                    if (error != null) {
                        player.sendMessage(responses.message(ResponseKey.GROUP_STORAGE_UNAVAILABLE));
                        return;
                    }
                    if (page.entries().isEmpty()) {
                        player.sendMessage(responses.message(ResponseKey.GROUP_LIST_EMPTY));
                        return;
                    }
                    player.sendMessage(responses.message(includePrivate
                            ? ResponseKey.GROUP_LIST_HEADING_ALL
                            : ResponseKey.GROUP_LIST_HEADING_PUBLIC));
                    page.entries().forEach(listed -> {
                        Group group = listed.group();
                        Component ownerAndButton = responses.content(
                                        ResponseKey.GROUP_LIST_OWNER,
                                        ResponseService.component(
                                                "owner", playerComponent(listed.owner())))
                                .append(joinButton(group, includePrivate));
                        player.sendMessage(responses.message(
                                includePrivate || group.passwordProtected()
                                        ? ResponseKey.GROUP_LIST_ENTRY
                                        : ResponseKey.GROUP_LIST_PUBLIC_ENTRY,
                                ResponseService.text("group", group.name()),
                                ResponseService.text("visibility",
                                        group.visibility().label()),
                                ResponseService.component("button", ownerAndButton)));
                    });
                    page.controls(responses.dashboard(player::sendMessage), "/group list");
                    Dashboard.BACK.send(responses.dashboard(player::sendMessage));
                });
    }

    private CompletionStage<List<ListedGroup>> resolveGroupOwners(Player viewer, List<Group> groups) {
        if (groups.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        Set<UUID> ownerIds = groups.stream()
                .map(Group::ownerId)
                .collect(java.util.stream.Collectors.toUnmodifiableSet());
        return repository.playerNames(ownerIds).thenApply(names -> groups.stream()
                .map(group -> new ListedGroup(
                        group, namedMember(viewer, group.ownerId(), names, false, false)))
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
                                && group.visibility() != GroupVisibility.PUBLIC
                                && privateGroupBypass)));
    }

    private void invite(Player player, String[] args) {
        if (args.length != 2) {
            player.sendMessage(responses.message(ResponseKey.GROUP_INVITE_USAGE));
            return;
        }
        UUID actor = player.getUniqueId();
        Group group = states.group(actor).orElse(null);
        if (group == null) {
            showStatus(player);
            return;
        }
        Player online = PlayerLookup.visible(proxy, player, args[1], visible).orElse(null);
        CompletionStage<Optional<UUID>> lookup = online == null ? repository.knownPlayer(args[1])
                : CompletableFuture.completedFuture(Optional.of(online.getUniqueId()));
        lookup.thenCompose(found -> {
            UUID id = found.orElse(null);
            Player target = id == null ? null : proxy.getPlayer(id).filter(p -> visible.test(player, p)).orElse(null);
            if (id == null || id.equals(actor)) {
                player.sendMessage(responses.message(ResponseKey.GROUP_TARGET_UNAVAILABLE));
                return CompletableFuture.completedFuture(null);
            }
            return repository.invite(group.id(), actor, id, Instant.now().plus(Duration.ofMinutes(inviteMinutes)))
                    .thenRun(() -> {
                        player.sendMessage(responses.message(ResponseKey.GROUP_INVITE_SENT,
                                ResponseService.text("player", target == null ? args[1] : target.getUsername())));
                        notifyInvited(player, group, id, target);
                    });
        }).exceptionally(error -> {
            sendFailure(player, error);
            return null;
        });
    }

    private void notifyInvited(Player player, Group group, UUID id, Player target) {
        if (target != null && proxy.getPlayer(id).orElse(null) == target && visible.test(target, player)) {
            target.sendMessage(responses.message(ResponseKey.GROUP_INVITE_RECEIVED,
                    ResponseService.text("player", player.getUsername()),
                    ResponseService.text("group", group.name()),
                    ResponseService.component("button", inviteButtons(group))));
            sendInviteMembers(target, group);
        }
    }

    GroupDialogs.Actions dialogs(Player player) {
        UUID actor = player.getUniqueId();
        return new GroupDialogs.Actions() {
            public Instant now() { return Instant.now(); }
            public int inviteMinutes() { return inviteMinutes; }
            public boolean reserved(String name) { return name.equals("group") || channels.find(name).isPresent(); }
            public void privacyChanged(GroupChange change) {
                states.updateGroup(change, GroupMembership::role);
            }
            public GroupVoice voice() { return voice; }
            public Dashboard.Output output() { return responses.dashboard(player::sendMessage); }
            public void created(Group group) {
                voice.create(group.id());
                states.setGroupMembership(actor, group, GroupRole.OWNER);
            }
            public void joined(Group group) {
                GroupCommand.this.joined(player, group, null, bypassesJoinNotifications(player));
            }
            public void invited(Group group, UUID id) {
                notifyInvited(player, group, id, proxy.getPlayer(id).filter(p -> visible.test(player, p)).orElse(null));
            }
            public CompletionStage<Void> select(Group group) {
                return states.selectGroup(actor, group, false);
            }
            public void changed(Group group, GroupAction action, UUID target, String value, GroupChange result) {
                GroupCommand.this.changed(player, group, action, target, value, result);
            }
        };
    }

    private void changed(Player player, Group group, GroupAction action, UUID id, String value, GroupChange result) {
        UUID actor = player.getUniqueId();
        voice.changed(action, result);
        switch (action) {
            case UNBAN, REVOKE -> { }
            case BAN, KICK, LEAVE, DISBAND -> result.affectedMembers().forEach(removed -> {
                states.clearGroupMembership(removed, group.id());
                if (!removed.equals(actor)) {
                    proxy.getPlayer(removed).ifPresent(other -> other.sendMessage(responses.message(
                            result.deleted() ? ResponseKey.GROUP_DISBAND_NOTICE : ResponseKey.GROUP_KICKED,
                            ResponseService.text("group", group.name()))));
                }
            });
            case RENAME, TRANSFER, PROMOTE, DEMOTE -> states.updateGroup(result, action, actor, id);
        }
        ResponseKey key = switch (action) {
            case LEAVE -> ResponseKey.GROUP_LEFT;
            case DISBAND -> ResponseKey.GROUP_DISBANDED;
            case RENAME -> ResponseKey.GROUP_RENAME;
            case TRANSFER -> ResponseKey.GROUP_TRANSFER;
            case PROMOTE -> ResponseKey.GROUP_PROMOTE;
            case DEMOTE -> ResponseKey.GROUP_DEMOTE;
            case BAN -> ResponseKey.GROUP_BAN;
            case UNBAN -> ResponseKey.GROUP_UNBAN;
            case REVOKE -> ResponseKey.GROUP_REVOKE;
            case KICK -> ResponseKey.GROUP_KICK;
        };
        Component reply = responses.message(key, ResponseService.text("player", value),
                ResponseService.text("group", result.group().name()));
        player.sendMessage(reply);
        if (action == GroupAction.PROMOTE || action == GroupAction.DEMOTE || action == GroupAction.TRANSFER) {
            proxy.getPlayer(id).ifPresent(other -> other.sendMessage(reply));
        }
    }

    private void invitations(Player player, String[] args) {
        UUID id = player.getUniqueId();
        if (args.length == 2 && (args[1].equalsIgnoreCase("on") || args[1].equalsIgnoreCase("off"))) {
            boolean enabled = args[1].equalsIgnoreCase("on");
            repository.setInvitesEnabled(id, enabled).whenComplete((ignored, error) -> {
                if (error != null) {
                    sendFailure(player, error);
                } else {
                    player.sendMessage(responses.message(enabled ? ResponseKey.GROUP_INVITES_ON : ResponseKey.GROUP_INVITES_OFF));
                }
            });
        } else if (args.length == 1) {
            Instant now = Instant.now();
            repository.invitations(id, now).whenComplete((pending, error) -> {
                if (error != null) {
                    sendFailure(player, error);
                    return;
                }
                Dashboard.PREFERENCES.send(responses.dashboard(player::sendMessage));
                if (pending.isEmpty()) {
                    player.sendMessage(responses.message(ResponseKey.GROUP_INVITES_EMPTY));
                } else {
                    pending.forEach(invite -> player.sendMessage(responses.message(ResponseKey.GROUP_PENDING,
                            ResponseService.text("group", invite.group().name()),
                            ResponseService.text("minutes", Duration.between(now, invite.expiresAt()).plusSeconds(59).toMinutes()),
                            ResponseService.component("button", inviteButtons(invite.group())))));
                }
            });
        } else {
            usage(player);
        }
    }

    private void decline(Player player, String[] args) {
        if (args.length != 2) {
            usage(player);
            return;
        }
        repository.declineInvite(player.getUniqueId(), args[1], Instant.now()).whenComplete((ignored, error) -> {
            if (error != null) {
                sendFailure(player, error);
            } else {
                player.sendMessage(responses.message(ResponseKey.GROUP_DECLINED, ResponseService.text("group", args[1])));
            }
        });
    }

    private CompletableFuture<List<String>> homeSuggestions(Player player, boolean editing, String prefix) {
        var utilities = network.get();
        var origin = player.getCurrentServer().orElse(null);
        var id = player.getUniqueId();
        var selected = states.group(id);
        if (utilities == null || origin == null || selected.isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        var group = selected.get().id();
        // Read only names from the current backend. A selection change or loss of membership invalidates the reply.
        return utilities.groupHomeNames(origin, group).thenCompose(names -> {
            if (names.isEmpty()) return CompletableFuture.completedFuture(List.<String>of());
            return repository.groupForMember(id).thenApply(member -> {
                if (!player.isActive() || player.getCurrentServer().orElse(null) != origin
                        || states.group(id).filter(active -> active.id().equals(group)).isEmpty()
                        || member.filter(m -> m.group().id().equals(group) && (!editing || m.role() != GroupRole.MEMBER)).isEmpty()) {
                    return List.<String>of();
                }
                return names.stream().filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
            });
        }).exceptionally(error -> List.of());
    }

    private void groupHome(Player player, String[] args) {
        UUID id = player.getUniqueId();
        var connection = player.getCurrentServer().orElse(null);
        var utilities = network.get();
        repository.groupForMember(id).thenAccept(current -> {
            if (current.isEmpty()) {
                showStatus(player);
            } else if (utilities == null || connection == null || player.getCurrentServer().orElse(null) != connection) {
                player.sendMessage(responses.backend("group-home-disabled", "<red>Group homes are disabled here.</red>"));
            } else {
                try {
                    GroupHome request = GroupHome.of(current.get(), args);
                    if (request.command().equals("home") && args.length < 3 && states.enabled(id, "tpconfirm")) {
                        utilities.confirmTravel(player, request.confirmation());
                        return;
                    }
                    utilities.groupHome(player, request, () -> repository.memberships(id).thenApply(members ->
                            members.stream().anyMatch(m -> m.group().id().equals(request.group()))).toCompletableFuture());
                } catch (IllegalArgumentException invalid) {
                    player.sendMessage(responses.backend("group-home-usage",
                            "<red>Use /group homes [page] or /group home|sethome|delhome [name].</red>"));
                }
            }
        }).exceptionally(error -> {
            sendFailure(player, error);
            return null;
        });
    }

    private void appearance(Player player, String[] args) {
        UUID id = player.getUniqueId();
        Group group = states.group(id).orElse(null);
        if (group == null) {
            showStatus(player);
            return;
        }
        var out = responses.dashboard(player::sendMessage);
        try {
            repository.updateGroup(id, group.id(), GroupUpdate.Appearance.parse(args)).whenComplete((change, error) -> {
                if (error != null && AsyncFailures.unwrap(error) instanceof IllegalArgumentException) {
                    GroupDashboard.appearanceUsage(out);
                } else if (error != null) {
                    sendFailure(player, error);
                } else {
                    states.updateGroup(change, GroupMembership::role);
                    GroupDashboard.appearance(out, change.group());
                }
            });
        } catch (IllegalArgumentException invalid) {
            GroupDashboard.appearanceUsage(out);
        }
    }

    private void privacy(Player player, String[] args) {
        UUID actor = player.getUniqueId();
        Group group = states.group(actor).orElse(null);
        if (group == null) {
            showStatus(player);
        } else if (!actor.equals(group.ownerId())) {
            player.sendMessage(responses.message(ResponseKey.GROUP_FAILURE_NOT_OWNER));
        } else {
            CompletableFuture.supplyAsync(() -> GroupPrivacy.parse(args))
                    .thenCompose(change -> repository.changePrivacy(actor, group.id(), change))
                    .whenComplete((result, error) -> {
                        if (error != null && AsyncFailures.unwrap(error) instanceof IllegalArgumentException) {
                            boolean password = args.length == 2 && args[0].equalsIgnoreCase("password")
                                    || args.length == 3 && args[1].equalsIgnoreCase("password");
                            player.sendMessage(responses.message(password
                                    ? ResponseKey.GROUP_INVALID_PASSWORD : ResponseKey.GROUP_PRIVACY_USAGE));
                        } else if (error != null) {
                            sendFailure(player, error);
                        } else {
                            states.updateGroup(result, GroupMembership::role);
                            player.sendMessage(responses.message(ResponseKey.GROUP_PRIVACY_SET,
                                    ResponseService.text("group", result.group().name()),
                                    ResponseService.text("visibility", result.group().visibility().description())));
                        }
                    });
        }
    }

    private void bans(Player player, String[] args) {
        Group group = states.group(player.getUniqueId()).orElse(null);
        if (group == null || !group.ownerId().equals(player.getUniqueId())) {
            player.sendMessage(responses.message(ResponseKey.GROUP_FAILURE_NOT_OWNER));
            return;
        }
        repository.bannedPlayers(group.id()).thenCompose(ids -> repository.playerNames(ids)
                .thenApply(names -> ids.stream().map(id -> names.getOrDefault(id, id.toString()))
                        .sorted(String.CASE_INSENSITIVE_ORDER).toList())).whenComplete((names, error) -> {
            if (error != null) {
                sendFailure(player, error);
            } else {
                player.sendMessage(responses.message(ResponseKey.GROUP_BANS, ResponseService.text("group", group.name()),
                        ResponseService.text("players", Integer.toString(names.size()))));
                GroupDashboard.bans(responses.dashboard(player::sendMessage), names, args);
            }
        });
    }

    private void sendInviteMembers(Player target, Group group) {
        resolveCurrentMembers(target, group).whenComplete((members, error) -> {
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
                    .filter(member -> visible.test(member, joiningPlayer))
                    .forEach(member -> member.sendMessage(notification));
        });
    }

    private void mine(Player player) {
        states.memberships(player.getUniqueId()).whenComplete((all, error) -> {
            if (error != null) {
                sendFailure(player, error);
            } else if (all.isEmpty()) {
                player.sendMessage(responses.message(ResponseKey.GROUP_STATUS_NONE));
            } else {
                all.stream().sorted(Comparator.comparing(m -> m.group().normalizedName())).forEach(m ->
                        player.sendMessage(responses.message(ResponseKey.GROUP_MINE,
                                ResponseService.text("group", m.group().name()),
                                ResponseService.text("role", m.role().name().toLowerCase(Locale.ROOT)),
                                ResponseService.text("active", m.inactive() ? "" : "★"))));
                Dashboard.BACK.send(responses.dashboard(player::sendMessage));
            }
        });
    }

    private void select(Player player, String[] args) {
        boolean send = args[0].equalsIgnoreCase("send");
        if (send ? args.length < 3 : args.length != 2) {
            usage(player);
            return;
        }
        Group group = states.groups(player.getUniqueId()).stream()
                .filter(g -> g.name().equalsIgnoreCase(args[1])).findFirst().orElse(null);
        if (group == null) {
            player.sendMessage(responses.message(ResponseKey.GROUP_UNKNOWN_MEMBERSHIP));
        } else if (send) {
            chat.group(player, group.id(), String.join(" ", java.util.Arrays.copyOfRange(args, 2, args.length)));
        } else {
            states.selectGroup(player.getUniqueId(), group, false).whenComplete((ignored, error) -> {
                if (error != null) {
                    sendFailure(player, error);
                } else {
                    player.sendMessage(responses.message(ResponseKey.GROUP_SELECTED, ResponseService.text("group", group.name())));
                }
            });
        }
    }

    private CompletionStage<UUID> member(Player viewer, Group group, String name) {
        return repository.groupMembers(group.id()).thenCompose(ids ->
                repository.playerNames(ids).thenApply(names -> {
                    List<UUID> matches = ids.stream().filter(id -> name.equalsIgnoreCase(
                            proxy.getPlayer(id).filter(p -> visible.test(viewer, p))
                                    .map(Player::getUsername).orElse(names.get(id)))).toList();
                    if (matches.size() != 1) {
                        throw new GroupException(GroupFailure.INVALID_TARGET, "Unknown or ambiguous member");
                    }
                    return matches.getFirst();
                }));
    }

    private void manage(Player player, GroupAction action, String[] args) {
        UUID actor = player.getUniqueId();
        Group group = states.group(actor).orElse(null);
        if (group == null) {
            showStatus(player);
            return;
        }
        if (action.needsConfirmation(group, args)) {
            player.sendMessage(responses.message(group.ownerId().equals(actor)
                            ? ResponseKey.GROUP_CONFIRM : ResponseKey.GROUP_FAILURE_NOT_OWNER,
                    ResponseService.text("group", group.name())));
            return;
        }
        if (!action.validArguments(args)) {
            usage(player);
            return;
        }
        String value = args.length == 2 ? args[1] : "";
        if (action == GroupAction.RENAME) {
            try {
                String normalized = GroupNames.normalize(value);
                if (normalized.equals("group") || channels.find(normalized).isPresent()) {
                    player.sendMessage(responses.message(ResponseKey.GROUP_RESERVED_NAME));
                    return;
                }
            } catch (IllegalArgumentException invalid) {
                player.sendMessage(responses.message(ResponseKey.GROUP_INVALID_NAME));
                return;
            }
        }
        CompletionStage<UUID> target = switch (action) {
            case LEAVE, DISBAND, RENAME -> CompletableFuture.completedFuture(actor);
            case BAN, UNBAN, REVOKE -> {
                Player online = PlayerLookup.visible(proxy, player, value, visible).orElse(null);
                yield online == null ? repository.knownPlayer(value).thenApply(found -> found.orElseThrow(() ->
                        new GroupException(GroupFailure.INVALID_TARGET, "Unknown player")))
                        : CompletableFuture.completedFuture(online.getUniqueId());
            }
            default -> member(player, group, value);
        };
        target.thenCompose(id -> repository.manage(actor, group.id(), action, id, value).thenAccept(result -> {
            changed(player, group, action, id, value, result);
        })).exceptionally(error -> {
            sendFailure(player, error);
            return null;
        });
    }

    private void groupChat(Player player, String[] args) {
        if (args.length < 2) {
            player.sendMessage(responses.message(ResponseKey.GROUP_CHAT_USAGE));
            return;
        }
        states.group(player.getUniqueId()).ifPresentOrElse(
                group -> chat.group(player, group.id(), String.join(" ", java.util.Arrays.copyOfRange(args, 1, args.length))),
                () -> showStatus(player));
    }

    private Component inviteButtons(Group group) {
        Component accept = actionButton(
                ResponseKey.GROUP_ACTION_ACCEPT_LABEL,
                "/moonbase group accept " + group.normalizedName(),
                ResponseKey.GROUP_ACTION_ACCEPT_HOVER, group);
        return accept.append(Component.space()).append(actionButton(ResponseKey.GROUP_DECLINE_LABEL,
                "/moonbase group decline " + group.normalizedName(), ResponseKey.GROUP_DECLINE_HOVER, group));
    }

    private Component joinButton(Group group, boolean bypass) {
        String command = "/moonbase group join " + group.normalizedName();
        if (group.passwordProtected() && !bypass) {
            return actionButton(ResponseKey.GROUP_ACTION_JOIN_LABEL, command,
                    ResponseKey.GROUP_ACTION_JOIN_PRIVATE_HOVER, group).clickEvent(ClickEvent.suggestCommand(command + " "));
        }
        return actionButton(ResponseKey.GROUP_ACTION_JOIN_LABEL, command, ResponseKey.GROUP_ACTION_JOIN_HOVER, group);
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
        Throwable cause = AsyncFailures.unwrap(error);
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
                case INVALID_TARGET -> ResponseKey.GROUP_INVALID_TARGET;
                case OWNER_LIMIT -> ResponseKey.GROUP_OWNER_LIMIT;
                case MEMBER_LIMIT -> ResponseKey.GROUP_MEMBER_LIMIT;
                case OWNER_LEAVE -> ResponseKey.GROUP_OWNER_LEAVE;
                case NOT_AUTHORIZED -> ResponseKey.GROUP_NOT_AUTHORIZED;
                case BANNED -> ResponseKey.GROUP_BANNED;
                case INVITES_DISABLED -> ResponseKey.GROUP_INVITES_DISABLED;
                case PASSWORD_REQUIRED -> ResponseKey.GROUP_PASSWORD_REQUIRED;
                case NOT_OWNER -> ResponseKey.GROUP_FAILURE_NOT_OWNER;
            }));
            return;
        }
        player.sendMessage(responses.message(ResponseKey.GROUP_STORAGE_UNAVAILABLE));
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
     * {@code join}. Only the recipient sees pending invitations in accept and decline suggestions.
     */
    @Override
    public CompletableFuture<List<String>> suggestAsync(Invocation invocation) {
        String[] args = invocation.arguments();
        if (args.length <= 1) {
            String prefix = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
            return CompletableFuture.completedFuture(
                    CommandSyntax.branches("group").keySet().stream()
                            .filter(value -> value.startsWith(prefix)).toList());
        }
        if (args.length != 2 || !(invocation.source() instanceof Player player)) {
            return CompletableFuture.completedFuture(List.of());
        }
        String prefix = args[1].toLowerCase(Locale.ROOT);
        return switch (args[0].toLowerCase(Locale.ROOT)) {
            case "voice" -> CompletableFuture.completedFuture(CommandSyntax.branches("group").get("voice")
                    .getFirst().choices().stream().filter(value -> value.startsWith(prefix)).toList());
            case "color", "colour" -> CompletableFuture.completedFuture(
                    CommandSyntax.branches("group").get("colour").getFirst().choices().stream()
                            .filter(value -> value.startsWith(prefix)).toList());
            case "home", "delhome" -> homeSuggestions(player, args[0].equalsIgnoreCase("delhome"), prefix);
            case "accept", "decline" -> repository.invitations(player.getUniqueId(), Instant.now())
                    .thenApply(invitations -> invitations.stream().map(invite -> invite.group().name())
                            .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix))
                            .sorted(String.CASE_INSENSITIVE_ORDER).toList())
                    .exceptionally(error -> List.of()).toCompletableFuture();
            case "send", "switch" -> CompletableFuture.completedFuture(states.groups(player.getUniqueId()).stream()
                    .filter(group -> group.normalizedName().startsWith(prefix)).map(Group::name)
                    .sorted(String.CASE_INSENSITIVE_ORDER).toList());
            case "revoke", "unban", "promote", "demote", "transfer", "kick" ->
                    GroupDashboard.targets(repository, player.getUniqueId(),
                                    GroupAction.valueOf(args[0].toUpperCase(Locale.ROOT)), Instant.now())
                            .thenApply(names -> names.stream()
                                    .filter(name -> name.toLowerCase(Locale.ROOT).startsWith(prefix)).toList())
                            .exceptionally(error -> List.of()).toCompletableFuture();
            case "invite", "ban" -> CompletableFuture.completedFuture(PlayerLookup.suggestions(proxy, prefix,
                    target -> target != player && visible.test(player, target)));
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
