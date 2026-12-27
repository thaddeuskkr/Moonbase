package dev.tkkr.moonbase.utility;

import dev.tkkr.moonbase.core.service.AtomicFiles;
import dev.tkkr.moonbase.link.BackendSettings;
import dev.tkkr.moonbase.link.MoonbaseLog;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Only the static menu survives a missing link. Live permissions and gameplay still require Velocity. */
public final class PauseMenuCache {
    private final Path file;
    private final String backend;
    private final MoonbaseLog log;
    private DialogSettings saved;

    public PauseMenuCache(Path directory, String backend, MoonbaseLog log) {
        this.file = directory.resolve("pause-menu-cache.properties");
        this.backend = backend;
        this.log = log;
    }

    DialogSettings discover(BackendSettings settings) {
        if (settings != BackendSettings.UNAVAILABLE) return remember(settings);
        DialogSettings cached = read();
        if (cached == null) {
            log.warn("Velocity settings unavailable during data pack discovery and no usable pause menu cache. "
                    + "Restart the backend after it connects to Velocity to enable the pause menu.");
            return DialogSettings.DISABLED;
        }
        log.warn("Velocity settings unavailable during data pack discovery. Using the cached pause menu for "
                + backend + (cached.enabled() ? "." : " (disabled)."));
        return cached;
    }

    /** Called by the configuration worker after a verified response, including a late first connection. */
    public DialogSettings remember(BackendSettings settings) {
        if (settings == BackendSettings.UNAVAILABLE) return DialogSettings.DISABLED;
        var menu = settings.utilitiesEnabled() ? settings.utilities().menu() : DialogSettings.DISABLED;
        if (saved == null) saved = read();
        if (!menu.equals(saved)) {
            try {
                AtomicFiles.store(file, encode(menu), "Moonbase pause menu from Velocity");
                saved = menu;
            } catch (IOException | SecurityException error) {
                log.warnLimited("pause-menu-cache", "Could not save the pause menu cache: " + error.getMessage());
            }
        }
        return menu;
    }

    private Properties encode(DialogSettings menu) {
        var values = new Properties();
        values.setProperty("backend", backend);
        menu.write(values);
        return values;
    }

    private DialogSettings read() {
        try (var reader = Files.newBufferedReader(file)) {
            var values = new Properties();
            values.load(reader);
            var menu = DialogSettings.read(values);
            // The link decoder supplies defaults for omitted keys. Never enable an incomplete or foreign cache.
            if (!values.equals(encode(menu))) throw new IOException("incomplete or mismatched settings");
            return menu;
        } catch (java.nio.file.NoSuchFileException missing) {
            return null;
        } catch (IOException | IllegalArgumentException | SecurityException error) {
            log.warn("Ignoring pause menu cache " + file + ": " + error.getMessage());
            return null;
        }
    }
}
