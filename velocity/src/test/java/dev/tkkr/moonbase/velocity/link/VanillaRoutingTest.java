package dev.tkkr.moonbase.velocity.link;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaRoutingTest {
    @Test
    void namespacedAliasesAlwaysBelongToMoonbase() {
        assertTrue(NetworkUtilities.namespaced("moonbase:tp"));
        assertTrue(NetworkUtilities.namespaced("Moonbase:List"));
        assertFalse(NetworkUtilities.namespaced("tp"));
        assertFalse(NetworkUtilities.namespaced("minecraft:tp"));
        assertFalse(NetworkUtilities.namespaced(null));
    }

    @Test
    void onlyBareVanillaNamesFallBackToTheBackend() {
        assertEquals("tp", NetworkUtilities.root("/TP 0 64 0"));
        assertEquals("teleport", NetworkUtilities.root("teleport @s ~ ~ ~"));
        assertEquals("list", NetworkUtilities.root("list"));
        assertTrue(NetworkUtilities.vanillaName("tp"));
        assertTrue(NetworkUtilities.vanillaName("teleport"));
        assertTrue(NetworkUtilities.vanillaName("list"));
        assertFalse(NetworkUtilities.vanillaName("moonbase:tp"));
        assertFalse(NetworkUtilities.vanillaName("tpa"));
    }
}
