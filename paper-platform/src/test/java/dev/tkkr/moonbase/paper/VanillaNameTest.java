package dev.tkkr.moonbase.paper;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VanillaNameTest {
    @Test
    void recognisesTheMoonbaseNamespaceInParseInput() {
        assertTrue(PaperUtilities.namespaced("moonbase:gamemode creative"));
        assertTrue(PaperUtilities.namespaced("/MOONBASE:gamemode"));
        assertFalse(PaperUtilities.namespaced("gamemode creative"));
        assertFalse(PaperUtilities.namespaced("minecraft:gamemode creative"));
    }
}
