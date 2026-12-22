package dev.tkkr.moonbase.utility;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeatPositionTest {
    @Test
    void flatSeatsUseTheirOwnSurfaceAndLeaveUnsupportedCentresAlone() {
        for (double y : new double[]{1.0 / 16, 0.5, 0.875, 1}) {
            assertEquals(new SeatPosition(0.5, y + 1.0 / 16, 0.5),
                    SeatPosition.on("example:bench", false, (x, z) -> y, 1));
        }
        assertNull(SeatPosition.on("minecraft:air", false, (x, z) -> 0, 0));
        assertNull(SeatPosition.on("minecraft:oak_trapdoor", false, (x, z) -> Double.NEGATIVE_INFINITY, 1));
        assertNull(SeatPosition.on("example:tall", false, (x, z) -> 1.5, 1.5));
    }

    @Test
    void usesTheVisibleSurfaceWhenFootingDiffers() {
        for (var id : new String[]{"mud", "honey_block", "soul_sand", "oak_fence", "cobblestone_wall"}) {
            double collision = id.equals("honey_block") ? 0.9375 : id.equals("mud") || id.equals("soul_sand") ? 0.875 : 1.5;
            assertEquals(1.0625, SeatPosition.markerHeight("minecraft:" + id, false, collision, 1));
        }
        assertEquals(0.1875, SeatPosition.on("minecraft:snow", false, (x, z) -> 0, 0.125).y());
        assertEquals(0.5625, SeatPosition.markerHeight("minecraft:snow", false, 0.375, 0.5));
        assertEquals(0.53125, SeatPosition.markerHeight("minecraft:oak_stairs", true, 0.5, 1));
        assertEquals(1.0625, SeatPosition.markerHeight("minecraft:oak_stairs", true, 1, 1));
    }

    @Test
    void commandNeedsActualFootingAndIncludesTheEdgesOfThePlayersFeet() {
        assertNull(SeatPosition.atFeet("minecraft:oak_trapdoor", false, 0.5, 0.5, 0.5, (x, z) -> 0, 1));
        assertNull(SeatPosition.atFeet("minecraft:stone_slab", false, 0.5, 0.75, 0.5, (x, z) -> 0.5, 0.5));
        assertEquals(new SeatPosition(0.5, 0.1875, 0.5),
                SeatPosition.atFeet("minecraft:snow", false, 0.5, 0, 0.5, (x, z) -> 0, 0.125));
        assertTrue(SeatPosition.overlaps(0.5, 0.65, 0.3, 0, 0, 1, 0.5));
        assertFalse(SeatPosition.overlaps(0.5, 0.8, 0.3f, 0, 0, 1, 0.5));
    }

    @Test
    void stateChangesKeepTheSeatOnlyWhenItsSurfaceStillMatches() {
        var fence = SeatPosition.on("minecraft:oak_fence", false, (x, z) -> 1.5, 1);
        assertTrue(fence.stillSupported(true, "minecraft:oak_fence", false, (x, z) -> 1.5, 1));
        var stairs = SeatPosition.on("minecraft:oak_stairs", true, (x, z) -> z < 0.5 ? 1 : 0.5, 1);
        assertFalse(stairs.stillSupported(true, "minecraft:oak_stairs", true, (x, z) -> z < 0.5 ? 0.5 : 1, 1));
        var trapdoor = SeatPosition.atFeet("minecraft:oak_trapdoor", false, 0.5, 0.1875, 0.5, (x, z) -> 0.1875, 0.1875);
        assertFalse(trapdoor.stillSupported(false, "minecraft:oak_trapdoor", false, (x, z) -> 0, 1));
    }

    @Test
    void clicksUseTheRimButTheCommandStaysInside() {
        assertEquals(1.0625, SeatPosition.on("minecraft:composter", false, (x, z) -> 0.125, 1).y());
        assertEquals(0.1875, SeatPosition.markerHeight("minecraft:composter", false, 0.125, 1));
    }
}
