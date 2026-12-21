package dev.tkkr.moonbase.utility;

import su.plo.voice.api.addon.AddonInitializer;
import su.plo.voice.api.addon.AddonLoaderScope;
import su.plo.voice.api.addon.InjectPlasmoVoice;
import su.plo.voice.api.addon.ServerAddonsLoader;
import su.plo.voice.api.addon.annotation.Addon;
import su.plo.voice.api.addon.annotation.Dependency;
import su.plo.voice.api.event.EventPriority;
import su.plo.voice.api.event.EventSubscribe;
import su.plo.voice.api.server.PlasmoBaseVoiceServer;
import su.plo.voice.api.server.event.connection.UdpClientConnectedEvent;
import su.plo.voice.api.server.player.VoicePlayer;
import su.plo.voice.groups.api.Group;
import su.plo.voice.groups.api.GroupsApi;
import su.plo.voice.groups.api.event.GroupDeletedEvent;
import su.plo.voice.groups.api.event.GroupInviteEvent;
import su.plo.voice.groups.api.event.PlayerJoinedGroupEvent;
import su.plo.voice.groups.api.result.CreateResult;
import su.plo.voice.groups.api.result.JoinResult;
import su.plo.voice.groups.api.result.LeaveResult;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/** Optional API boundary. The same add-on runs on the proxy or a standalone server, never a linked backend. */
@Addon(id = "pv-addon-moonbase", scope = AddonLoaderScope.ANY_SERVER, version = "1.0.0", authors = "tkkr",
        dependencies = @Dependency(id = "pv-addon-groups"))
public final class PlasmoGroups implements AddonInitializer, GroupVoice.Channels {
    @InjectPlasmoVoice
    private PlasmoBaseVoiceServer voice;
    private final GroupVoice owner;
    private GroupsApi api;
    private final Map<UUID, Group> rooms = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> managed = new ConcurrentHashMap<>();
    private record Admission(Group group, VoicePlayer player) {}
    private final ThreadLocal<Admission> joining = new ThreadLocal<>();

    // Groups fires these callbacks synchronously under its own lock. Never acquire the Moonbase lock here.
    private final GroupDeletedEvent.Callback deleted = room -> {
        UUID group = managed.remove(room.getId());
        if (group != null) rooms.remove(group, room);
    };
    private final GroupInviteEvent.Callback invites = (group, inviter, target) -> {
        if (managed.containsKey(group.getId())) group.cancelInvite(target.getInstance().getUuid());
    };
    private final PlayerJoinedGroupEvent.Callback joins = (group, player) -> {
        if (!managed.containsKey(group.getId())) return;
        Admission expected = joining.get();
        if (expected == null || expected.group() != group || expected.player() != player) {
            group.kick(player.getInstance().getUuid());
        }
    };

    private PlasmoGroups(GroupVoice owner) {
        this.owner = owner;
    }

    static Runnable load(GroupVoice owner) {
        PlasmoGroups addon = new PlasmoGroups(owner);
        ServerAddonsLoader.INSTANCE.load(addon);
        return () -> ServerAddonsLoader.INSTANCE.unload(addon);
    }

    @Override
    public void onAddonInitialize() {
        api = GroupsApi.instance();
        GroupDeletedEvent.INSTANCE.registerListener(deleted);
        GroupInviteEvent.INSTANCE.registerListener(invites);
        PlayerJoinedGroupEvent.INSTANCE.registerListener(joins);
        owner.ready(this);
    }

    @Override
    public void create(UUID group) {
        Group existing = rooms.get(group);
        if (existing != null && !existing.isDeleted()) return;
        // Plasmo exposes room names in its browser. Never publish a private name or reuse a chat password.
        var result = api.createGroup().name("Moonbase " + UUID.randomUUID().toString().substring(0, 8))
                .password(UUID.randomUUID().toString()).persistent(false).create();
        if (!(result instanceof CreateResult.Success success)) throw new IllegalStateException("Voice room creation failed");
        managed.put(success.getGroup().getId(), group);
        rooms.put(group, success.getGroup());
    }

    @EventSubscribe(priority = EventPriority.HIGHEST)
    public void onConnected(UdpClientConnectedEvent event) {
        owner.connected(event.getConnection().getPlayer().getInstance().getUuid());
    }

    @Override
    public boolean connected(UUID id) {
        return voice.getPlayerManager().getPlayerById(id).filter(VoicePlayer::hasVoiceChat).isPresent();
    }

    @Override
    public Dashboard join(UUID id, UUID group, GroupVoice.Action action) {
        VoicePlayer player = voice.getPlayerManager().getPlayerById(id).orElse(null);
        if (player == null || !player.hasVoiceChat() || player.isVoiceDisabled()) return Dashboard.VOICE_CONNECT;
        if (action.automatic()) {
            Group current = api.getPlayerGroup(id);
            // Only a deliberate group switch can move an existing Moonbase participant.
            if (current != null && (action == GroupVoice.Action.LOGIN || !managed.containsKey(current.getId()))) {
                return Dashboard.VOICE_ALREADY;
            }
        }
        create(group); // Plasmo removes nonpersistent rooms when the last participant leaves.
        Group room = rooms.get(group);
        joining.set(new Admission(room, player));
        try {
            var result = api.join(player, room, room.getPassword());
            if (result instanceof JoinResult.AlreadyInGroup) return Dashboard.VOICE_ALREADY;
            return result instanceof JoinResult.Success ? Dashboard.VOICE_JOINED : Dashboard.VOICE_FAILED;
        } finally {
            joining.remove();
        }
    }

    @Override
    public boolean leave(UUID player, UUID group) {
        Group room = api.getPlayerGroup(player);
        if (room == null) return false;
        UUID current = managed.get(room.getId());
        if (current == null || group != null && !group.equals(current)) return false;
        return api.leave(player) instanceof LeaveResult.Success;
    }

    @Override
    public void revoke(UUID player, UUID group) {
        Group room = rooms.get(group);
        if (room != null && !room.isDeleted()) room.kick(player);
    }

    @Override
    public void delete(UUID group) {
        Group room = rooms.get(group);
        if (room == null) return;
        if (!room.isDeleted()) api.deleteGroup(room);
        rooms.remove(group, room);
    }

    @Override
    public Map<UUID, Boolean> participants(UUID group) {
        Group room = rooms.get(group);
        Map<UUID, Boolean> players = new HashMap<>();
        if (room != null && !room.isDeleted()) {
            for (VoicePlayer player : room.getOnlinePlayers()) {
                players.put(player.getInstance().getUuid(), player.getActiveActivations().stream()
                        .anyMatch(activation -> "groups".equals(activation.getName())));
            }
        }
        return players;
    }

    @Override
    public Map<UUID, Set<UUID>> occupied() {
        Map<UUID, Set<UUID>> result = new HashMap<>();
        rooms.forEach((id, room) -> {
            if (!room.isDeleted() && room.getPlayerCount() > 0) {
                result.put(id, room.getPlayers().stream().map(profile -> profile.getId()).collect(Collectors.toSet()));
            }
        });
        return result;
    }

    @Override
    public void close() {
        rooms.keySet().forEach(this::delete);
        GroupDeletedEvent.INSTANCE.unregisterListener(deleted);
        GroupInviteEvent.INSTANCE.unregisterListener(invites);
        PlayerJoinedGroupEvent.INSTANCE.unregisterListener(joins);
    }
}
