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
