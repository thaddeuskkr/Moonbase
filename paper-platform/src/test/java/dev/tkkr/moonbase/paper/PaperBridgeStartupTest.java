package dev.tkkr.moonbase.paper;

import org.bukkit.Server;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.messaging.Messenger;
import org.junit.jupiter.api.Test;
import org.slf4j.Logger;

import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PaperBridgeStartupTest {
    @org.junit.jupiter.api.io.TempDir
    java.nio.file.Path dataPath;

    @Test
    void enablesBridgeAndCreatesStandaloneSettings() {
        MoonbasePaperPlugin plugin = mock(MoonbasePaperPlugin.class);
        Server server = mock(Server.class);
        PluginManager pluginManager = mock(PluginManager.class);
        Messenger messenger = mock(Messenger.class);
        Logger logger = mock(Logger.class);
        when(plugin.getServer()).thenReturn(server);
        when(plugin.getDataPath()).thenReturn(dataPath);
        when(plugin.getSLF4JLogger()).thenReturn(logger);
        when(server.getPluginManager()).thenReturn(pluginManager);
        when(server.getMessenger()).thenReturn(messenger);
        doCallRealMethod().when(plugin).onEnable();

        plugin.onEnable();

        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.isRegularFile(dataPath.resolve("config.yml")));
        org.junit.jupiter.api.Assertions.assertTrue(java.nio.file.Files.isRegularFile(dataPath.resolve("messages.yml")));
        verify(plugin, never()).saveDefaultConfig();
        verify(pluginManager).registerEvents(plugin, plugin);
        verify(messenger).registerIncomingPluginChannel(plugin, "moonbase:item", plugin);
        verify(messenger).registerOutgoingPluginChannel(plugin, "moonbase:item");
        verify(messenger).registerIncomingPluginChannel(plugin, "moonbase:coords", plugin);
        verify(messenger).registerOutgoingPluginChannel(plugin, "moonbase:coords");
    }
}
