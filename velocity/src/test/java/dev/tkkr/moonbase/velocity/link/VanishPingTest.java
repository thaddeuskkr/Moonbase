package dev.tkkr.moonbase.velocity.link;

import com.velocitypowered.api.proxy.server.ServerPing;
import net.kyori.adventure.text.Component;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

class VanishPingTest {
    @Test
    void filtersLocalCountsOnlyOnceAndPreservesSmallerBackendCounts() {
        var hidden = new ServerPing.SamplePlayer("Hidden", UUID.randomUUID());
        var shown = new ServerPing.SamplePlayer("Shown", UUID.randomUUID());
        var local = ServerPing.builder().description(Component.text("Server")).maximumPlayers(20)
                .onlinePlayers(3).samplePlayers(hidden, shown).build();
        var excluded = Set.of(hidden.getId());
        var filtered = NetworkUtilities.visiblePing(local, 3, excluded);
        assertEquals(2, filtered.asBuilder().getOnlinePlayers());
        assertEquals(List.of(shown), filtered.asBuilder().getSamplePlayers());
        assertEquals(2, NetworkUtilities.visiblePing(filtered, 3, excluded).asBuilder().getOnlinePlayers());
        var backend = filtered.asBuilder().onlinePlayers(1).build();
        assertEquals(1, NetworkUtilities.visiblePing(backend, 3, excluded).asBuilder().getOnlinePlayers());
        var omitted = local.asBuilder().nullPlayers().build();
        assertSame(omitted, NetworkUtilities.visiblePing(omitted, 3, excluded));
    }
}
