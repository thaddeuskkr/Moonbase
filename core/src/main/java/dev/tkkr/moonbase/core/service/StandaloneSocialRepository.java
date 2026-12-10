package dev.tkkr.moonbase.core.service;

import dev.tkkr.moonbase.core.model.Group;
import dev.tkkr.moonbase.core.model.GroupMembership;
import dev.tkkr.moonbase.core.model.GroupRole;
import dev.tkkr.moonbase.core.model.GroupVisibility;
import dev.tkkr.moonbase.core.model.PlayerSettings;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.Stream;

public final class StandaloneSocialRepository extends InMemorySocialRepository {
    private final Path path;
    private long revision;

    public StandaloneSocialRepository(Path path) throws IOException {
        super("local");
        this.path = path;
        if (!Files.exists(path)) {
            return;
        }
        Properties data = new Properties();
        try (var reader = Files.newBufferedReader(path)) {
            data.load(reader);
            Map<UUID, StoredGroup> groups = new HashMap<>();
            for (String key : data.stringPropertyNames()) {
                if (!key.startsWith("group.")) {
                    continue;
                }
                UUID id = UUID.fromString(key.substring(6));
                String[] fields = data.getProperty(key).split(" ", -1);
                String hash = fields[4].isEmpty() ? null : fields[4];
                groups.put(id, new StoredGroup(new Group(id, fields[0], fields[1], UUID.fromString(fields[2]),
                        GroupVisibility.valueOf(fields[3]), hash != null), hash));
            }
            Map<UUID, PlayerSettings> settings = new HashMap<>();
            Map<UUID, GroupMembership> members = new HashMap<>();
            Map<String, Invite> invites = new HashMap<>();
            Map<UUID, Set<UUID>> ignores = new HashMap<>();
            for (String key : data.stringPropertyNames()) {
                String[] fields = data.getProperty(key).split(" ");
                int separator = key.indexOf('.');
                String type = key.substring(0, separator);
                String id = key.substring(separator + 1);
                switch (type) {
                    case "settings" -> {
                        UUID player = UUID.fromString(id);
                        settings.put(player, new PlayerSettings(player, fields[0], Boolean.parseBoolean(fields[1])));
                    }
                    case "member" -> {
                        UUID player = UUID.fromString(id);
                        members.put(player, new GroupMembership(groups.get(UUID.fromString(fields[0])).group(),
                                player, GroupRole.valueOf(fields[1])));
                    }
                    case "invite" -> invites.put(id, new Invite(UUID.fromString(fields[0]), UUID.fromString(fields[1]),
                            UUID.fromString(fields[2]), Instant.ofEpochMilli(Long.parseLong(fields[3]))));
                    case "ignore" -> ignores.put(UUID.fromString(id),
                            Stream.of(fields).map(UUID::fromString).collect(Collectors.toUnmodifiableSet()));
                    default -> { }
                }
            }
            restore(new Snapshot(0, settings, Map.of(), groups, members, invites, ignores));
        } catch (RuntimeException malformed) {
            throw new IOException("Could not read standalone Moonbase chat state", malformed);
        }
    }

    public synchronized void save() throws IOException {
        Snapshot latest = snapshotAfter(revision);
        if (latest == null) {
            return;
        }
        Properties data = new Properties();
        latest.settings().forEach((id, settings) -> data.setProperty("settings." + id,
                settings.activeChannel() + " " + settings.directMessagesEnabled()));
        latest.groups().forEach((id, stored) -> {
            Group group = stored.group();
            data.setProperty("group." + id, String.join(" ", group.name(), group.normalizedName(),
                    group.ownerId().toString(), group.visibility().name(), stored.passwordHash() == null ? "" : stored.passwordHash()));
        });
        latest.memberships().forEach((id, member) -> data.setProperty("member." + id,
                member.group().id() + " " + member.role()));
        latest.invites().forEach((id, invite) -> data.setProperty("invite." + id,
                invite.groupId() + " " + invite.inviterId() + " " + invite.invitedId() + " " + invite.expiresAt().toEpochMilli()));
        latest.ignores().forEach((id, ignored) -> {
            if (!ignored.isEmpty()) {
                data.setProperty("ignore." + id, ignored.stream().map(UUID::toString).sorted().collect(Collectors.joining(" ")));
            }
        });
        Files.createDirectories(path.getParent());
        Path temporary = Files.createTempFile(path.getParent(), ".social-", ".tmp");
        try {
            try (var writer = Files.newBufferedWriter(temporary)) {
                data.store(writer, "Moonbase standalone chat state");
            }
            Files.move(temporary, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            revision = latest.revision();
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
