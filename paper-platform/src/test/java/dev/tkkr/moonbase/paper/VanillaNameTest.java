package dev.tkkr.apolune.paper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaNameTest {
    @Test
    void recognisesTheApoluneNamespaceInParseInput() {
        assertTrue(PaperUtilities.namespaced("apolune:gamemode creative"));
        assertTrue(PaperUtilities.namespaced("/APOLUNE:gamemode"));
        assertFalse(PaperUtilities.namespaced("gamemode creative"));
        assertFalse(PaperUtilities.namespaced("minecraft:gamemode creative"));
    }
}
