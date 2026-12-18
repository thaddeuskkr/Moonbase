package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeleportPreferencesTest {
    @TempDir Path directory;

    @Test
    void trustedVisitorsCanOnlyComeToYouAndRespectAvailability() throws Exception {
        var file = directory.resolve("preferences.properties");
        UUID owner = UUID.randomUUID(), visitor = UUID.randomUUID();
        var settings = new TeleportPreferences(file);
        settings.trust(owner, visitor, true);
        settings = new TeleportPreferences(file);
        assertTrue(settings.get(owner).accepts(visitor, false));
        assertFalse(settings.get(owner).accepts(visitor, true));
        assertFalse(settings.get(visitor).accepts(owner, false));
        assertFalse(settings.get(owner).accepts(UUID.randomUUID(), false));
        settings.update(owner, false, false);
        assertFalse(settings.get(owner).accepts(visitor, false));
        settings.update(owner, false, true);
        assertTrue(settings.get(owner).accepts(visitor, false));
        settings.trust(owner, visitor, false);
        assertTrue(new TeleportPreferences(file).all().isEmpty());
    }

    @Test
    void persistsIndependentTeleportAndAutoAcceptToggles() throws Exception {
        var file = directory.resolve("preferences.properties");
        UUID player = UUID.randomUUID();
        var defaults = new TeleportPreferences(file);
        assertTrue(defaults.allowsTeleport(player));
        assertFalse(defaults.autoAccept(player));
        assertFalse(defaults.update(player, false, null));
        assertTrue(defaults.update(player, true, true));

        var restored = new TeleportPreferences(file);
        assertFalse(restored.allowsTeleport(player));
        assertTrue(restored.autoAccept(player));
        assertTrue(restored.update(player, false, true));
        assertFalse(restored.update(player, true, false));

        var reset = new TeleportPreferences(file);
        assertTrue(reset.allowsTeleport(player));
        assertFalse(reset.autoAccept(player));
    }
}
