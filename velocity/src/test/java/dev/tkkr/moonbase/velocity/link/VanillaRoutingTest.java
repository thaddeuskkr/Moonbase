package dev.tkkr.apolune.velocity.link;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaRoutingTest {
    @Test
    void namespacedAliasesAlwaysBelongToApolune() {
        assertTrue(NetworkUtilities.namespaced("apolune:tp"));
        assertTrue(NetworkUtilities.namespaced("Apolune:List"));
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
        assertFalse(NetworkUtilities.vanillaName("apolune:tp"));
        assertFalse(NetworkUtilities.vanillaName("tpa"));
    }
}
